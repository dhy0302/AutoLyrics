/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 歌词解析测试（v1.19.68 工程整改新增）。
 *
 * ## 覆盖范围
 *
 * 聚焦**最容易出错的边界**，而不是穷举所有格式：
 *  - 标准 LRC 时间戳解析与排序
 *  - 一行多个时间戳（`[00:01.00][00:05.00]副歌`）
 *  - `[offset:]` 偏移标签
 *  - 异常/畸形输入不崩溃
 *  - 空歌词
 *
 * ## 不做的事（如实声明）
 *
 * - **不测** QRC / YRC / KRC 的加解密与逐字位运算：它们依赖具体编码实现，
 *   在无真实样本时构造断言等于自欺。相关逻辑有独立测试覆盖（`NewSourcesTest`）。
 * - **不测** 繁简转换：需要 Context 加载词表。
 */
class LyricParserTest {

    // ---------------- 基础解析 ----------------

    /** 标准 LRC 应解析出正确的行数与时间。 */
    @Test
    fun `standard lrc parses lines and timestamps`() {
        val lrc = """
            [00:01.00]第一行
            [00:03.50]第二行
            [00:06.20]第三行
        """.trimIndent()

        val lyric = LyricParser.parse(lrc)
        assertEquals(3, lyric.lines.size)
        assertEquals(1_000L, lyric.lines[0].timeMs)
        assertEquals(3_500L, lyric.lines[1].timeMs)
        assertEquals(6_200L, lyric.lines[2].timeMs)
        assertEquals("第一行", lyric.lines[0].text)
    }

    /** 时间戳乱序时应按时间升序排列（播放依赖有序）。 */
    @Test
    fun `lines are sorted by time`() {
        val lrc = """
            [00:06.20]第三
            [00:01.00]第一
            [00:03.50]第二
        """.trimIndent()

        val lyric = LyricParser.parse(lrc)
        assertEquals(3, lyric.lines.size)
        assertEquals(listOf(1_000L, 3_500L, 6_200L), lyric.lines.map { it.timeMs })
        assertEquals("第一", lyric.lines[0].text)
    }

    /** 一行多个时间戳应展开成多行（副歌重复的标准写法）。 */
    @Test
    fun `multiple timestamps on one line expand`() {
        val lrc = "[00:01.00][00:05.00][00:09.00]副歌"
        val lyric = LyricParser.parse(lrc)
        assertEquals("应展开成 3 行", 3, lyric.lines.size)
        assertEquals(listOf(1_000L, 5_000L, 9_000L), lyric.lines.map { it.timeMs })
        assertTrue("三行文本应相同", lyric.lines.all { it.text == "副歌" })
    }

    /** `[offset:]` 标签应被记录（正=延后）。 */
    @Test
    fun `offset tag is captured`() {
        val lrc = """
            [offset:+500]
            [00:01.00]第一行
        """.trimIndent()
        val lyric = LyricParser.parse(lrc)
        assertEquals("offset 应被读出", 500L, lyric.offsetMs)
        assertEquals("offset 不应成为歌词行", 1, lyric.lines.size)
    }

    /** 毫秒精度（两位/三位小数）都要能解析。 */
    @Test
    fun `centisecond and millisecond precisions both parse`() {
        val lrc = """
            [00:01.5]两位
            [00:02.25]两位
            [00:03.125]三位
        """.trimIndent()
        val lyric = LyricParser.parse(lrc)
        assertEquals(3, lyric.lines.size)
        // 允许实现把 .5 解释为 500ms 或 50ms（不同实现有差异），
        // 这里只断言单调递增 —— 这是播放正确性的必要条件
        val times = lyric.lines.map { it.timeMs }
        assertEquals(times.sorted(), times)
    }

    // ---------------- 异常与边界 ----------------

    /** null 输入不应崩溃，返回空歌词。 */
    @Test
    fun `null input yields empty lyric`() {
        val lyric = LyricParser.parse(null)
        assertNotNull(lyric)
        assertTrue("null 输入应得到空行表", lyric.lines.isEmpty())
    }

    /** 空串不应崩溃。 */
    @Test
    fun `blank input yields empty lyric`() {
        val lyric = LyricParser.parse("   \n\n  ")
        assertNotNull(lyric)
        assertTrue(lyric.lines.isEmpty())
    }

    /**
     * 畸形时间戳不应让整个解析失败。
     *
     * 真实歌词源里出现过 `[99:99.999]`、`[ab:cd]` 这类脏数据，
     * 要求"跳过坏行、保留好行"而不是整体抛异常。
     */
    @Test
    fun `malformed timestamps do not crash`() {
        val lrc = """
            [ab:cd]坏行
            [00:02.00]好行
            [:::]再坏
        """.trimIndent()
        val lyric = LyricParser.parse(lrc)
        // 不强制断言行数（实现可能选择保留或丢弃坏行），
        // 但必须能正常返回且好行在
        assertNotNull(lyric)
        assertTrue(
            "正常的行必须保留",
            lyric.lines.any { it.text.contains("好行") },
        )
    }

    /** 纯文本歌词（无时间轴）应走 plainText 而不是丢失。 */
    @Test
    fun `plain text without timestamps is preserved`() {
        val lyric = LyricParser.parse("这一行没有时间戳\n这一行也没有")
        // 两种合理实现：放 plainText，或当作 instrumental/空
        val preserved = !lyric.plainText.isNullOrBlank() || lyric.lines.isNotEmpty()
        assertTrue(
            "无时间轴的文本不应被静默丢弃（plainText=${lyric.plainText}, lines=${lyric.lines.size}）",
            preserved,
        )
    }

    // ---------------- 索引查找 ----------------

    /**
     * [LyricParser.indexAt] 应返回「当前时间所处行」的下标。
     *
     * 边界语义：时间在首行之前返回 -1 或 0（实现自定），
     * 但**必须单调不减**——播放推进时下标不能回退。
     */
    @Test
    fun `indexAt is monotonic`() {
        val lines = listOf(
            org.eu.dinghongyu.autolyrics.data.LyricLine(1_000L, "a"),
            org.eu.dinghongyu.autolyrics.data.LyricLine(3_000L, "b"),
            org.eu.dinghongyu.autolyrics.data.LyricLine(5_000L, "c"),
        )
        var prev = Int.MIN_VALUE
        for (t in 0L..7_000L step 250L) {
            val idx = LyricParser.indexAt(lines, t)
            assertTrue(
                "下标在 t=$t 时回退了：$prev → $idx",
                idx >= prev,
            )
            prev = idx
        }
        // 末行之后应停在最后一行
        assertEquals("超出末尾应停在最后一行", 2, LyricParser.indexAt(lines, 99_000L))
    }

    /** 空行表时 indexAt 不应崩溃。 */
    @Test
    fun `indexAt on empty list is safe`() {
        val idx = LyricParser.indexAt(emptyList(), 1_000L)
        assertTrue("空行表应返回负数或 0，实际 $idx", idx <= 0)
    }

    // ---------------- 序列化往返 ----------------

    /**
     * [LyricParser.serialize] 产出的文本必须能被 [LyricParser.parse] 读回，
     * 且时间与文本保持不变。
     *
     * 这是磁盘缓存正确性的基础：缓存写坏 = 下次播放歌词错位。
     */
    @Test
    fun `serialize and parse round trip`() {
        val original = listOf(
            org.eu.dinghongyu.autolyrics.data.LyricLine(1_000L, "第一行"),
            org.eu.dinghongyu.autolyrics.data.LyricLine(3_500L, "第二行"),
        )
        val text = LyricParser.serialize(original)
        val parsed = LyricParser.parse(text)

        assertEquals("行数应保持", original.size, parsed.lines.size)
        for (i in original.indices) {
            assertEquals(
                "第 $i 行时间应保持",
                original[i].timeMs,
                parsed.lines[i].timeMs,
            )
            assertEquals(
                "第 $i 行文本应保持",
                original[i].text,
                parsed.lines[i].text,
            )
        }
    }

    /** 空行表序列化后应能被安全解析回来（不能产生"有行但空"的幽灵）。 */
    @Test
    fun `empty list round trips`() {
        val text = LyricParser.serialize(emptyList())
        val parsed = LyricParser.parse(text)
        assertTrue("空列表往返后仍应为空", parsed.lines.isEmpty())
    }
}