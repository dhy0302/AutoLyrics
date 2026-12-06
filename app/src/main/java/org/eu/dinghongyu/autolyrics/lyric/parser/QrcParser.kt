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

    /**
     * 「文字在前、时间标签在后」：`红(0,300)豆(300,280)`。
     *
     * QQ 的 QRC 就是这种写法；网易云 `yrc` 的正文是反过来的
     * `(0,300)红(300,280)豆`。两种必须分开解析，否则会把每个字的文本
     * 配给前一个时间片，行首那个字整行丢掉（v1.19.3 用户实测案例）。
     */
    private val WORD_BEFORE = Regex("""([^<(]*)[<(]\s*(\d+)\s*,\s*(\d+)\s*(?:,\s*\d+\s*)?[)>]""")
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
     * 每个时间标签的**前缀文本**才是它对应的字。行末若还有未打标签的
     * 文字，按上一段的处理方式无法定位时间，直接并入最后一个字，
     * 避免整段丢掉。
     */
    private fun parseTextBeforeTag(body: String, lineStart: Long, lineDuration: Long): ParsedLine {
        val matches = WORD_BEFORE.findAll(body).toList()
        if (matches.isEmpty()) return ParsedLine(body.trim(), emptyList())

        val items = ArrayList<Triple<Long, Long, String>>(matches.size)
        for (m in matches) {
            val text = m.groupValues[1].trim()
            val start = m.groupValues[2].toLongOrNull() ?: continue
            val duration = m.groupValues[3].toLongOrNull() ?: 0L
            items += Triple(start, duration, text)
        }
        if (items.isEmpty()) return ParsedLine(body.trim(), emptyList())

        // 行末未打标签的尾巴：挂到最后一个字上，否则又丢一个词
        val lastMatchEnd = matches.last().range.last + 1
        val tail = if (lastMatchEnd < body.length) body.substring(lastMatchEnd).trim() else ""
        if (tail.isNotEmpty()) {
            val last = items.last()
            items[items.size - 1] = Triple(last.first, last.second, last.third + tail)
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
