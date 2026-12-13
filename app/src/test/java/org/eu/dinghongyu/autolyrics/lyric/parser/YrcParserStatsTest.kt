/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [YrcParser] 的解析质量统计与阈值行为（v1.20.4，第八轮 P1-7）。
 *
 * ## 修复的问题
 *
 * `parseLine` 失败只是 `return@forEach` **静默跳过** —— 不计数、不上报。
 * 网易云某天改字段结构时，症状是"歌词只剩一半"而不是"解析失败"：
 * 用户以为歌词本来就这样，作者也无从归因。
 *
 * ## 现在的行为
 *
 * 记录候选/成功/失败行数，并在**失败率超过 1/3** 时返回空 `Lyric`
 *（由上层回退到 LRC）。理由：残缺的逐字比完整的整行更糟。
 *
 * ## 阈值为什么是 1/3
 *
 * 正常载荷里偶有 1~2 行元信息是常见的（不该因此丢弃整份），
 * 但超过三分之一失败意味着结构已经变了。
 */
class YrcParserStatsTest {

    /** 一行合法的 YRC。 */
    private fun line(t: Long, texts: List<String>) =
        """{"t":$t,"c":[${texts.joinToString(",") { """{"t":100,"tx":"$it"}""" }}]}"""

    /** 结构正常：全部行都能解析。 */
    @Test
    fun `all valid lines are parsed`() {
        val raw = listOf(
            line(0, listOf("你", "好")),
            line(1000, listOf("世", "界")),
            line(2000, listOf("再", "见")),
        ).joinToString("\n")

        val (lyric, stats0) = YrcParser.parseWithStats(raw, null, "netease")

        assertEquals("三行都应解析出来", 3, lyric.lines.size)
        val stats = stats0
        assertEquals("候选行 3", 3, stats.candidateLines)
        assertEquals("成功 3", 3, stats.parsedLines)
        assertEquals("失败 0", 0, stats.failedLines)
        assertEquals("失败率 0", 0.0, stats.failureRatio, 0.0001)
    }

    /** ⭐ 少量坏行不应导致整份失败（正常载荷里元信息行很常见）。 */
    @Test
    fun `few bad lines do not fail the whole document`() {
        val raw = listOf(
            line(0, listOf("你", "好")),
            """{"broken":true}""",              // 缺 t，parseLine 返回 null
            line(1000, listOf("世", "界")),
            line(2000, listOf("再", "见")),
        ).joinToString("\n")

        val (lyric, stats0) = YrcParser.parseWithStats(raw, null, "netease")

        assertEquals("3 行成功", 3, lyric.lines.size)
        val stats = stats0
        assertEquals("候选 4", 4, stats.candidateLines)
        assertEquals("失败 1", 1, stats.failedLines)
        assertTrue("失败率 1/4 = 0.25，低于阈值，不该整份失败", stats.failureRatio < 1.0 / 3.0)
    }

    /**
     * ⭐⭐ **失败率过高 ⇒ 整份失败**（返回空 Lyric）。
     *
     * 这是修复的核心：宁可让上层回退到 LRC 拿到完整整行，
     * 也不要给用户一份"只剩三分之一"的逐字歌词。
     */
    @Test
    fun `high failure ratio fails the whole document`() {
        val raw = listOf(
            line(0, listOf("你", "好")),
            """{"broken":1}""",
            """{"broken":2}""",
            """{"broken":3}""",
        ).joinToString("\n")

        val (lyric, stats0) = YrcParser.parseWithStats(raw, null, "netease")

        assertEquals(
            "失败率 3/4 = 0.75 > 1/3，应判定整份失败（让上层回退 LRC）",
            0,
            lyric.lines.size,
        )
        assertEquals(3, stats0.failedLines)
    }

    /** 全部坏行 ⇒ 空结果（不是"部分内容"）。 */
    @Test
    fun `all bad lines yield empty lyric`() {
        val raw = listOf(
            """{"broken":1}""",
            """{"broken":2}""",
        ).joinToString("\n")

        val (lyric, stats0) = YrcParser.parseWithStats(raw, null, "netease")
        assertEquals(0, lyric.lines.size)
        assertEquals(2, stats0.failedLines)
        assertEquals(2, stats0.candidateLines)
    }

    /** 非 `{` 开头的行（元信息、空行）不计入候选 —— 它们是正常的，不是失败。 */
    @Test
    fun `non json lines are not counted as failures`() {
        val raw = """
            [ti:测试]
            [ar:歌手]

            ${line(0, listOf("你", "好"))}
            [al:专辑]
        """.trimIndent()

        YrcParser.parse(raw, null, "netease")

        val stats = stats0
        assertEquals("只有 1 行是候选", 1, stats.candidateLines)
        assertEquals("那 1 行成功", 1, stats.parsedLines)
        assertEquals("元信息不该算失败", 0, stats.failedLines)
    }

    /** 空输入：统计全部清零，不能保留上一次的残值。 */
    @Test
    fun `empty input resets stats`() {
        // 先跑一次有内容的，留下统计
        YrcParser.parse(line(0, listOf("你")), null, "netease")
        assertTrue("先要有非零统计", YrcParser.lastStats.candidateLines > 0)

        YrcParser.parse("", null, "netease")
        assertEquals(0, YrcParser.lastStats.candidateLines)
        assertEquals(0, YrcParser.lastStats.failedLines)
    }

    /** null 输入同样清零。 */
    @Test
    fun `null input resets stats`() {
        YrcParser.parse(line(0, listOf("你")), null, "netease")
        YrcParser.parse(null, null, "netease")
        assertEquals(0, YrcParser.lastStats.candidateLines)
    }

    /**
     * 边界：恰好 1/3 失败**不该**整份失败（判据是 `>` 不是 `>=`）。
     *
     * 这个区分有意：1/3 是"刚好容忍上限"，不该在这里翻脸。
     */
    @Test
    fun `exactly one third failure is tolerated`() {
        val raw = listOf(
            line(0, listOf("a")),
            line(1000, listOf("b")),
            """{"broken":1}""",
        ).joinToString("\n")

        val (lyric, stats0) = YrcParser.parseWithStats(raw, null, "netease")
        assertEquals("1/3 恰好不超阈值，应正常返回 2 行", 2, lyric.lines.size)
        assertEquals(1.0 / 3.0, stats0.failureRatio, 0.0001)
    }

    /** 正常载荷的失败率统计要能用于诊断（不是只看总数）。 */
    @Test
    fun `stats expose both counts and ratio`() {
        val raw = listOf(
            line(0, listOf("a")),
            """{"broken":1}""",
            line(1000, listOf("b")),
            line(2000, listOf("c")),
            line(3000, listOf("d")),
        ).joinToString("\n")

        val (_, s0) = YrcParser.parseWithStats(raw, null, "netease")
        val s = s0

        assertEquals(5, s.candidateLines)
        assertEquals(4, s.parsedLines)
        assertEquals(1, s.failedLines)
        assertEquals(0.2, s.failureRatio, 0.0001)
        assertEquals("total 与 candidateLines 同义", 5, s.total)
    }

    // ================================================================
    // v1.20.5（第九轮 P1-3）：JSON 能解析 ≠ 有有效歌词
    // ================================================================

    /** ⭐ `c` 缺失：算 failed（结构不符）还是 emptyContent？—— 算 emptyContent。 */
    @Test
    fun missingContentArrayIsEmptyNotFailed() {
        val raw = """{"t":1000}"""   // 没有 c
        val (lyric, s) = YrcParser.parseWithStats(raw, null, "netease")

        assertEquals("没有文本就不是歌词行", 0, lyric.lines.size)
        assertEquals("候选 1", 1, s.candidateLines)
        assertEquals("JSON 解析成功了，不算 failed", 0, s.failedLines)
        assertEquals("应计入 emptyContentLines", 1, s.emptyContentLines)
    }

    /** `c` 是空数组：同上。 */
    @Test
    fun emptyContentArrayIsEmptyNotFailed() {
        val raw = """{"t":1000,"c":[]}"""
        val (lyric, s) = YrcParser.parseWithStats(raw, null, "netease")

        assertEquals(0, lyric.lines.size)
        assertEquals(0, s.failedLines)
        assertEquals(1, s.emptyContentLines)
    }

    /** `c` 里所有 word 文本都是空串：同样是空内容。 */
    @Test
    fun allWordsBlankIsEmptyNotFailed() {
        val raw = """{"t":1000,"c":[{"t":100,"tx":""},{"t":100,"tx":""}]}"""
        val (lyric, s) = YrcParser.parseWithStats(raw, null, "netease")

        assertEquals("全空文本不该产生歌词行", 0, lyric.lines.size)
        assertEquals("结构没问题，不算 failed", 0, s.failedLines)
        assertEquals(1, s.emptyContentLines)
    }

    /**
     * ⭐ **全空载荷不该被判成"损坏"** —— 否则会整份回退 LRC，
     * 而用户本来就只有逐字（没有 LRC 可退）。
     *
     * 这是 `failureRatio` 只算 `failedLines` 的直接验证。
     */
    @Test
    fun allEmptyPayloadIsNotTreatedAsCorrupt() {
        val raw = listOf(
            """{"t":0,"c":[]}""",
            """{"t":1000,"c":[]}""",
            """{"t":2000,"c":[]}""",
        ).joinToString("\n")

        val (_, s) = YrcParser.parseWithStats(raw, null, "netease")

        assertEquals("三行都是候选", 3, s.candidateLines)
        assertEquals("但一行都不算 failed", 0, s.failedLines)
        assertEquals("全都算空内容", 3, s.emptyContentLines)
        assertEquals("失败率为 0，不该触发整份回退", 0.0, s.failureRatio, 0.0001)
    }

    /** 混合：1 有效 + 1 空内容 + 1 failed。三类应分别计数。 */
    @Test
    fun mixedPayloadCountsEachCategory() {
        val raw = listOf(
            """{"t":0,"c":[{"t":100,"tx":"有效"}]}""",
            """{"t":1000,"c":[]}""",
            """{"broken":1}""",
        ).joinToString("\n")

        val (lyric, s) = YrcParser.parseWithStats(raw, null, "netease")

        assertEquals("只有 1 行进入歌词", 1, lyric.lines.size)
        assertEquals("候选 3", 3, s.candidateLines)
        assertEquals("1 行成功", 1, s.parsedLines)
        assertEquals("1 行空内容", 1, s.emptyContentLines)
        assertEquals("1 行解析失败", 1, s.failedLines)
    }

    /** `contentRatio` 反映"这份载荷有多少能显示"。 */
    @Test
    fun contentRatioReflectsDisplayableLines() {
        val raw = listOf(
            """{"t":0,"c":[{"t":100,"tx":"A"}]}""",
            """{"t":1000,"c":[]}""",
            """{"t":2000,"c":[]}""",
            """{"t":3000,"c":[]}""",
        ).joinToString("\n")

        val (_, s) = YrcParser.parseWithStats(raw, null, "netease")
        assertEquals("4 行候选只有 1 行能显示", 0.25, s.contentRatio, 0.0001)
        assertEquals("但没有「失败」", 0.0, s.failureRatio, 0.0001)
    }

    /**
     * 并发/连续调用：`parseWithStats` 返回的统计**属于本次**，
     * 不受后续调用影响。
     */
    @Test
    fun statsAreBoundToTheCall() {
        val a = listOf("""{"t":0,"c":[{"t":100,"tx":"甲"}]}""").joinToString("\n")
        val b = listOf(
            """{"broken":1}""",
            """{"broken":2}""",
        ).joinToString("\n")

        val (_, statsA) = YrcParser.parseWithStats(a, null, "netease")
        val (_, statsB) = YrcParser.parseWithStats(b, null, "netease")

        assertEquals("A 的统计不该被 B 覆盖", 1, statsA.candidateLines)
        assertEquals("A 没有失败行", 0, statsA.failedLines)
        assertEquals("B 有 2 行失败", 2, statsB.failedLines)
    }

}