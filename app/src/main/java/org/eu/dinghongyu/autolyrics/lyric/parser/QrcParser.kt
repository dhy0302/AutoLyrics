/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 *
 * 部分歌词格式的解析流程参考了以下开源项目（详见 BUILD.md 的调研记录）：
 *   - lyswhut/lx-music-desktop (Apache-2.0)
 *   - Robotxm/ESLyric-LyricsSource (GPL-3.0)
 *   - jsososo/QQMusicApi (GPL-3.0)
 */

package org.eu.dinghongyu.autolyrics.lyric.parser

import org.eu.dinghongyu.autolyrics.data.Lyric
import org.eu.dinghongyu.autolyrics.data.LyricLine
import org.eu.dinghongyu.autolyrics.data.LyricWord

/**
 * QQ 音乐逐字歌词（QRC）解析。
 *
 * 一行 QRC 长这样：
 * ```
 * [0,3210]<0,320,0>我<320,280,0>是<600,300,0>谁
 * ```
 * - `[行起始, 行时长]`：毫秒
 * - `<字起始, 字时长, 标记>`：个别版本用圆括号 `(字起始,字时长)`，这里两种都认
 *
 * 关于「字起始」是相对行首还是绝对时间：两种版本都出现过，所以这里用
 * 「行时长」做判据——把两种解释分别算出本行结束时间，取更贴近 `[行起始+行时长]` 的那个。
 * 这样无论接口返回哪种口径都能正确对齐。
 */
object QrcParser {

    private val LINE_TAG = Regex("""^\s*\[(\d+)\s*,\s*(\d+)\s*]\s*""")
    private val WORD_TAG = Regex("""[<(]\s*(\d+)\s*,\s*(\d+)\s*(?:,\s*\d+\s*)?[)>]""")
    private val OFFSET_TAG = Regex("""\[\s*offset\s*:\s*(-?\d+)\s*]""", RegexOption.IGNORE_CASE)

    private val LYRIC_CONTENT_XML = Regex("LyricContent\\s*=\\s*\"([^\"]*)\"")

    fun parse(raw: String?, translation: String? = null, sourceId: String = ""): Lyric {
        val content = unwrap(raw)
        if (content.isBlank()) return Lyric(sourceId = sourceId)

        val transIndex = LyricParser.buildTranslationIndex(translation)
        val lines = ArrayList<LyricLine>()
        var offset = 0L
        // 按「整份文档」判定，而不是逐行：同一份载荷里偶尔会有首字无文本的
        // 时间片（罗马音常见），逐行判定会被它带偏。
        val textBeforeTag = usesTextBeforeTag(content)

        content.replace("\r\n", "\n").replace('\r', '\n').lines().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach

            OFFSET_TAG.find(line)?.let {
                offset = it.groupValues[1].toLongOrNull() ?: 0L
                return@forEach
            }

            val head = LINE_TAG.find(line) ?: return@forEach
            val lineStart = head.groupValues[1].toLongOrNull() ?: return@forEach
            val lineDuration = head.groupValues[2].toLongOrNull() ?: 0L
            val body = line.substring(head.range.last + 1)

            val parsed = parseLine(body, lineStart, lineDuration, textBeforeTag)
            val text = parsed.text.ifBlank {
                // 取不到逐字文本时的兜底：剥掉时间标签，而不是把原始标签当歌词
                WORD_TAG.replace(body, "").trim()
            }
            if (text.isBlank()) return@forEach

            lines += LyricLine(
                timeMs = lineStart,
                text = text,
                translation = LyricParser.nearestTranslation(transIndex, lineStart),
                words = parsed.words,
                durationMs = lineDuration,
            )
        }

        if (lines.isEmpty()) return Lyric(sourceId = sourceId, offsetMs = offset)

        lines.sortBy { it.timeMs }
        return Lyric(
            lines = lines,
            sourceId = sourceId,
            offsetMs = offset,
            hasTranslation = lines.any { !it.translation.isNullOrBlank() },
            wordLevel = lines.any { it.isWordLevel },
            instrumental = LyricParser.isInstrumental(lines),
        )
    }

    /**
     * 去掉 XML 外壳。部分接口返回的是：
     * `<Lyric_1 LyricType="1" LyricContent="[0,3210]&lt;0,320,0&gt;我…"/>`。
     */
    private fun unwrap(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val m = LYRIC_CONTENT_XML.find(raw) ?: return raw
        return m.groupValues[1]
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
            .replace("\\n", "\n")
    }

    private data class ParsedLine(val text: String, val words: List<LyricWord>)

    /**
     * 判定整份文本是「文字在前」还是「标签在前」。
     *
     * 数一下：取到行首标签时，标签**前面**是否有非空文本。
     * 有 → 该行是文字在前；没有 → 标签在前。多数行决定整份文档的写法。
     */
    private fun usesTextBeforeTag(content: String): Boolean {
        var before = 0
        var after = 0
        for (raw in content.replace("\r\n", "\n").lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val head = LINE_TAG.find(line) ?: continue
            val body = line.substring(head.range.last + 1)
            val firstTag = WORD_TAG.find(body) ?: continue
            if (firstTag.range.first > 0 && body.substring(0, firstTag.range.first).isNotBlank()) {
                before++
            } else {
                after++
            }
        }
        return before > after
    }

    private fun parseLine(
        body: String,
        lineStart: Long,
        lineDuration: Long,
        textBeforeTag: Boolean,
    ): ParsedLine {
        if (textBeforeTag) return parseTextBeforeTag(body, lineStart, lineDuration)
        val tags = WORD_TAG.findAll(body).toList()
        if (tags.isEmpty()) return ParsedLine(body.trim(), emptyList())

        // 逐个字：标签后面到下一个标签之间就是这个字的文本
        val raw = ArrayList<Triple<Long, Long, String>>(tags.size)
        for (i in tags.indices) {
            val start = tags[i].groupValues[1].toLongOrNull() ?: continue
            val duration = tags[i].groupValues[2].toLongOrNull() ?: continue
            val from = tags[i].range.last + 1
            val to = if (i + 1 < tags.size) tags[i + 1].range.first else body.length
            val text = if (to > from) body.substring(from, to) else ""
            raw += Triple(start, duration, text)
        }
        if (raw.isEmpty()) return ParsedLine(body.trim(), emptyList())

        // 相对 / 绝对 时间口径判定
        val span = raw.last().first + raw.last().second
        val target = lineStart + lineDuration
        val asRelative = lineStart + span
        val asAbsolute = span
        val base = if (abs(asRelative - target) <= abs(asAbsolute - target)) lineStart else 0L

        val words = raw.map { (start, duration, text) ->
            LyricWord(startMs = base + start, durationMs = duration, text = text)
        }
        return ParsedLine(words.joinToString("") { it.text }, words)
    }

    /**
     * 「文字在前」的逐字解析（QQ QRC）。
     *
     * # ⚠️ 词文本**绝对不能 `trim()`**（英文单词粘连的唯一来源）
     *
     * QQ 的英文载荷里，词与词之间的空格是**挂在词的尾部**的：
     *
     * ```
     * [21711,4134]I (21711,478)came (22676,600)your (23532,137)danger (23669,736)soul(24405,801)
     *             ↑ "I "、'came '、'your '、'danger ' 的尾空格就是词间分隔
     * ```
     *
     * ## 改前为什么丢空格
     *
     * v1.19.163 及之前，这一行是 `m.groupValues[1].trim()`：
     *
     * ```
     * words = ["I", "came", "your", "danger", "soul"]
     * text  = joinToString("") = "Icameyourdangersoul"
     * ```
     *
     * 用户看到的就是「Ican'tdowntosoul」「BreakingIfindtogo」这种整行粘连。
     * 中文歌词不受影响（中文本来不加空格），所以这个缺陷只在英文/日文
     * 罗马音歌词上暴露。
     *
     * ⚠️ 这与 `KrcParser` 那条**不是同一个 bug**：KRC 是把空格做成**独立词条**
     *（`<176,176,0> <352,176,0>In`），那里的坑是把纯空格词条过滤掉；
     * QRC 是把空格**挂在词尾**，这里的坑是 trim 掉。两者要分别守住，
     * 只有一个判据相同：**不能对词文本做空白裁剪**。
     *
     * ## 那什么该剥
     *
     * 行首/行尾的空白没有语义（行首没有"上一个词"，行尾没有"下一个词"），
     * 但它**可能和第一个词共用同一个词条**，也可能自己就是内容（见
     * [parseTextBeforeTag] 里那段注释）。判据只有一条：
     * **剥完还非空才剥**。这样既清掉行头杂质，又不吃掉带时间标签的空格词条。
     */
    private fun parseTextBeforeTag(body: String, lineStart: Long, lineDuration: Long): ParsedLine {
        // ---- 按时间标签**切分**，而不是用"文本+标签"的复合正则 ----
        //
        // ## 为什么必须改（v1.19.179 修的「（ 显示不出来」）
        //
        // 改前用的是一条复合正则：
        //
        // ```
        // ([^<(]*)[<(]\s*(\d+)\s*,\s*(\d+)\s*(?:,\s*\d+\s*)?[)>]
        //  ↑ 文本部分**不允许**出现 `(` 或 `<`
        // ```
        //
        // 只要歌词文本里出现这两个字符之一，正则就从它**之后**重新开始匹配，
        // 于是那个字符连同它自己的时间标签被整段丢弃。
        //
        // ## 真实数据（`光年之外` 第 1 行，抓自线上接口）
        //
        // ```
        // [0,5791]光(0,624)年(624,305)之(929,294)外 (1224,275)(《(1499,270)太...
        //                                              ↑ 这个 `(` 是独立词条
        // ```
        //
        // 解析后 `(` 的 span 是 (40,41)，而下一个匹配从 41 开始 ——
        // 字符 40 凭空消失。用户看到的标题就成了
        // `《太空旅客（Passengers）》电影中国区主题曲` 少了左边那个 `(`。
        //
        // ## 新做法
        //
        // 用 [WORD_TAG] 找出所有标签的**位置**，标签之间的内容就是文本。
        // 文本里出现什么字符都不影响定位，因为切分点只由标签决定。
        //
        // 这样 `(`、`<`、`>` 全部能正常保留 —— 它们只是普通字符。
        val tags = WORD_TAG.findAll(body).toList()
        if (tags.isEmpty()) return ParsedLine(body.trim(), emptyList())

        val items = ArrayList<Triple<Long, Long, String>>(tags.size)
        for (t in tags) {
            val start = t.groupValues[1].toLongOrNull() ?: continue
            val duration = t.groupValues[2].toLongOrNull() ?: 0L
            // ⚠️ 文本是「上一个标签结束 → 本标签开始」之间的内容。
            // 注意首个标签之前的内容属于**行首杂质**（见下面的处理），
            // 但这里先原样收下，交由统一的"剥完还非空才剥"判据处理。
            val textStart = if (items.isEmpty()) 0 else tags[items.size - 1].range.last + 1
            val text = body.substring(textStart, t.range.first)
            items += Triple(start, duration, text)
        }
        if (items.isEmpty()) return ParsedLine(body.trim(), emptyList())

        // 行末未打标签的尾巴：挂到最后一个字上，否则又丢一个词
        val lastTagEnd = tags.last().range.last + 1
        if (lastTagEnd < body.length) {
            val last = items.last()
            items[items.size - 1] = Triple(last.first, last.second, last.third + body.substring(lastTagEnd))
        }

        // ---- 整行首尾的空白：有条件地剥 ----
        //
        // 行首/行尾的空白没有语义（行首没有"上一个词"，行尾没有"下一个词"）。
        // 但它可能和第一个词共用同一个词条：
        //
        // ```
        // [0,3000]   I(0,300) am(300,300)
        //          ↑ 这三个空格和 "I" 一起被 `[^<(]*` 捕获成 "   I"
        // ```
        //
        // ## ⚠️ 判据必须是"剥完还非空"
        //
        // 因为纯空白词条**可能是真实内容**——载荷里空格可以有独立的时间标签：
        //
        // ```
        // [0,7230]If(0,1205) (1205,1205)-(2410,1205)
        //                    ↑ 这个空格有自己的时间，是行内容的一部分
        // ```
        //
        // 若无条件 trim，这类词条会变成空串；再配一句"空串就删掉"，
        // 它连时间一起消失。`isNotEmpty()` 这个判据同时守住两件事：
        // 剥得掉行首杂质，又不吃掉真实的空格词条。
        if (items.isNotEmpty()) {
            val f = items.first()
            val fs = f.third.trimStart()
            if (fs.isNotEmpty()) items[0] = Triple(f.first, f.second, fs)

            val li = items.size - 1
            val l = items[li]
            val ls = l.third.trimEnd()
            if (ls.isNotEmpty()) items[li] = Triple(l.first, l.second, ls)
        }

        val target = lineStart + lineDuration
        val lastAbs = items.last().first + items.last().second
        val asRelative = lineStart + lastAbs
        val base = if (abs(asRelative - target) <= abs(lastAbs - target)) lineStart else 0L

        val words = ArrayList<LyricWord>(items.size)
        for (i in items.indices) {
            val (start, duration, text) = items[i]
            val end = if (duration > 0) {
                start + duration
            } else {
                items.getOrNull(i + 1)?.first ?: (items.last().first + items.last().second)
            }
            words += LyricWord(
                startMs = base + start,
                durationMs = (end - start).coerceAtLeast(0L),
                text = text,
            )
        }
        return ParsedLine(words.joinToString("") { it.text }, words)
    }

    private fun abs(v: Long): Long = if (v < 0) -v else v
}
