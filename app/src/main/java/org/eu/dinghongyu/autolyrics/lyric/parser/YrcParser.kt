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
import org.json.JSONObject

/**
 * 网易云逐字歌词（YRC）解析。
 *
 * 每行是一个独立 JSON：
 * ```
 * {"t":1234,"c":[{"t":120,"c":"我"},{"t":0,"c":"，"},{"t":200,"c":"爱"}]}
 * ```
 * - 行的 `t` 是行起始时间（毫秒）
 * - 每个字的 `t` 是该字的**持续时长**（不是起始时间），所以字起始时间要累加
 *
 * 解析失败或无内容时返回空 [Lyric]，调用方会自动退回普通 LRC。
 */
object YrcParser {

    /**
     * 最近一次解析的质量统计（v1.20.4，第八轮 P1-7）。
     *
     * ## 为什么需要
     *
     * 修复前 `parseLine` 失败只是 `return@forEach` **静默跳过该行** ——
     * 不计数、不上报。于是网易云某天改了字段结构时，症状是
     * "**歌词只剩一半**"而不是"解析失败"：用户以为歌词本来就这样，
     * 作者也无从归因。
     *
     * 现在记录候选行数 / 成功数 / 失败数，并在失败率过高时
     * **判定整份解析失败**（返回空 [Lyric]），让调用方回退到 LRC
     * —— 残缺的逐字比完整的整行更糟。
     *
     * ⚠️ 这是 `object` 上的可变字段，与 `parse` 不是原子的。
     * 它**只用于诊断与阈值判定**，不参与数据流；并发解析时
     * 读到的可能是任意一次的统计。可接受（诊断数据的价值在于"有没有异常"，
     * 不在于"精确属于哪一次"）。
     */
    data class ParseStats(
        /** 以 `{` 开头、被认为是 YRC 行的数量。 */
        val candidateLines: Int,
        /** JSON 解析成功且**有有效文本**的行数（最终进入歌词的行）。 */
        val parsedLines: Int,
        /** 解析抛异常或结构不符（缺 `t`、JSON 坏）的行数。 */
        val failedLines: Int,
        /**
         * JSON 能解析、但**没有可用歌词文本**的行数（v1.20.5，第九轮 P1-3）。
         *
         * 包含三种情况：
         * - `c` 缺失
         * - `c` 是空数组
         * - `c` 里所有 word 的 `tx`/`c` 都是空串
         *
         * ## 为什么要单独计数
         *
         * 修复前这类行被算进 `parsedLines` —— 于是 `parse` 认为"解析成功"，
         * 但歌词里没有它的文本。一份全是这种行的载荷会得到
         * `parsedLines == N` 而 `lines.size == 0`，统计与实际内容不符，
         * 阈值判定也跟着失准。
         */
        val emptyContentLines: Int = 0,
    ) {
        val total: Int get() = candidateLines

        /**
         * 失败率：**只算真的解析失败**，不算"JSON 正常但没内容"。
         *
         * 为什么这样定：网易云真实载荷里存在大量"纯装饰"行
         *（`{"t":..,"c":[]}`，用于维持时间轴占位）。把它们计入失败率会让
         * 正常载荷被误判为损坏 → 整份回退 LRC → 用户失去逐字。
         *
         * 反之，`failedLines` 才是"结构变了"的信号。
         */
        val failureRatio: Double get() = if (candidateLines == 0) 0.0
        else failedLines.toDouble() / candidateLines

        /** 有效内容占比：用于诊断"这份载荷到底有多少能显示"。 */
        val contentRatio: Double get() = if (candidateLines == 0) 0.0
        else parsedLines.toDouble() / candidateLines
    }

    /** 最近一次 [parse] 的统计。 */
    @Volatile
    var lastStats: ParseStats = ParseStats(0, 0, 0)
        private set

    /**
     * 失败率超过这个比例就判定整份解析失败。
     *
     * 为什么是 1/3：正常载荷里偶有 1~2 行元信息或空行是常见的（不该因此丢弃整份），
     * 但**超过三分之一**失败意味着结构已经变了 —— 此时返回残缺歌词比返回空更糟：
     * 用户会看到"歌词只有一半"，而实际上换成 LRC 能拿到完整的整行歌词。
     */
    private const val MAX_FAILURE_RATIO = 1.0 / 3.0

    /**
     * 解析并**把统计与本次结果一起返回**（v1.20.5，第九轮 P1-3 第 8 条）。
     *
     * ## 为什么不再只依赖 object 上的 `lastStats`
     *
     * `YrcParser` 是 object，`lastStats` 是全局字段。并发解析时
     * 后一次会覆盖前一次 —— 诊断里读到的统计**可能不属于你那次请求**。
     *
     * 现在统计随返回值一起出来，调用方拿到的就是"这一次的"。
     * `lastStats` 仍然保留（供诊断页/日志快速查看），但**不再作为判据**。
     *
     * @return 解析结果与本次统计
     */
    fun parseWithStats(
        raw: String?,
        translation: String? = null,
        sourceId: String = "",
    ): Pair<Lyric, ParseStats> {
        if (raw.isNullOrBlank()) {
            val empty = ParseStats(0, 0, 0)
            lastStats = empty
            return Lyric(sourceId = sourceId) to empty
        }

        val transIndex = LyricParser.buildTranslationIndex(translation)
        val lines = ArrayList<LyricLine>()
        var candidates = 0
        var failed = 0
        var emptyContent = 0

        raw.replace("\r\n", "\n").replace('\r', '\n').lines().forEach { rawLine ->
            val line = rawLine.trim()
            // 非 `{` 开头的行不是 YRC 行（元信息/空行），不计入候选
            if (!line.startsWith("{")) return@forEach
            candidates++

            val parsed = parseLine(line)
            if (parsed == null) {
                // JSON 坏 / 缺 `t` ⇒ 真的解析失败
                failed++
                return@forEach
            }

            // ⭐ v1.20.5（第九轮 P1-3）：JSON 能解析 ≠ 有有效歌词。
            //
            // `c` 缺失、`c: []`、所有 word 文本为空 —— 这些行**不应**
            // 被算进 parsedLines。修复前它们会被当成功行，于是
            // "解析成功 N 行"与"歌词里实际有 0 行"自相矛盾。
            if (parsed.text.isBlank()) {
                emptyContent++
                return@forEach
            }

            lines += LyricLine(
                timeMs = parsed.timeMs,
                text = parsed.text,
                translation = LyricParser.nearestTranslation(transIndex, parsed.timeMs),
                words = parsed.words,
                durationMs = parsed.durationMs,
            )
        }

        val stats = ParseStats(
            candidateLines = candidates,
            parsedLines = lines.size,
            failedLines = failed,
            emptyContentLines = emptyContent,
        )
        lastStats = stats

        // ⭐ 失败率过高 ⇒ 判定整份失败。
        //
        // 返回空 Lyric 会让调用方（NeteaseSource → LyricParser 回退链）
        // 认为"YRC 解析不出东西"，改用 LRC —— 用户拿到完整整行歌词，
        // 而不是残缺的逐字。
        // ⭐ 失败率过高 ⇒ 判定整份失败（返回空，让上层回退 LRC）。
        //
        // 注意判据用的是 `stats.failureRatio`（本次的），不是全局 lastStats。
        if (candidates > 0 && stats.failureRatio > MAX_FAILURE_RATIO) {
            return Lyric(sourceId = sourceId) to stats
        }

        if (lines.isEmpty()) return Lyric(sourceId = sourceId) to stats
        lines.sortBy { it.timeMs }
        return Lyric(
            lines = lines,
            sourceId = sourceId,
            hasTranslation = lines.any { !it.translation.isNullOrBlank() },
            wordLevel = lines.any { it.isWordLevel },
            instrumental = LyricParser.isInstrumental(lines),
        ) to stats
    }

    /**
     * 只要解析结果的便捷版本（**保留给现有调用点**）。
     *
     * 与 [parseWithStats] 的区别只是丢弃统计。生产代码若要按统计做判断，
     * 应该用 `parseWithStats` —— 否则并发时读到的 `lastStats` 可能不属于本次。
     */
    fun parse(raw: String?, translation: String? = null, sourceId: String = ""): Lyric =
        parseWithStats(raw, translation, sourceId).first

    private data class ParsedLine(
        val timeMs: Long,
        val text: String,
        val words: List<LyricWord>,
        val durationMs: Long,
    )

    private fun parseLine(json: String): ParsedLine? = try {
        val jo = JSONObject(json)
        val lineStart = jo.optLong("t", -1L)
        if (lineStart < 0) null
        else {
            val arr = jo.optJSONArray("c")
            val words = ArrayList<LyricWord>()
            var cursor = lineStart
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val w = arr.optJSONObject(i) ?: continue
                    val duration = w.optLong("t", 0L).coerceAtLeast(0L)
                    // 网易云真实载荷用 `tx` 存字文本（`c` 是元素的常见写法，
                    // 两种历史版本都出现过），只读一个会让整行字全部取到空串。
                    var text = w.optString("tx")
                    if (text.isEmpty()) text = w.optString("c")
                    if (text.isEmpty()) continue
                    words += LyricWord(startMs = cursor, durationMs = duration, text = text)
                    cursor += duration
                }
            }
            ParsedLine(
                timeMs = lineStart,
                text = words.joinToString("") { it.text },
                words = words,
                durationMs = cursor - lineStart,
            )
        }
    } catch (_: Throwable) {
        null
    }
}
