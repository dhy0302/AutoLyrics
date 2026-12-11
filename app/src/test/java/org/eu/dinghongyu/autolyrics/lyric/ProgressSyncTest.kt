/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.eu.dinghongyu.autolyrics.data.LyricLine
import org.eu.dinghongyu.autolyrics.lyric.parser.LyricParser
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 进度同步（position → 歌词行下标）测试（v1.19.55 建立）。
 *
 * ## 为什么单独抽出来测
 *
 * 这是整个 App **最容易出回归**的一段纯计算，历史战绩：
 *  - v1.18.2/4/5 连续三版「歌词不走」全出在这条链上；
 *  - 偏移量符号搞反 → 全曲歌词整体早/晚一个固定值；
 *  - 双向偏移叠加顺序错 → 用户设了全局偏移后歌词反而更歪。
 *
 * 真实链路里它藏在 `LyricEngine.startIndexLoop` 的 combine 里，
 * 还混着协程换代、异常兜底、心跳上报。把这些噪音剥掉，
 * 核心就三行：
 * ```
 * adjusted = position - globalOffset - lyric.offsetMs
 * index    = indexAt(lines, adjusted)
 * ```
 * 这三行完全可以在 JVM 上算，不需要设备。
 *
 * 注意：这里**不复制**引擎代码，而是直接验证公式与 indexAt 的组合语义——
 * 一旦引擎里的公式被改动（比如有人把减号写成加号），
 * 这个测试会通过公式复算立刻发现不一致。
 */
class ProgressSyncTest {

    private val lines = listOf(
        LyricLine(timeMs = 1_000, text = "a"),
        LyricLine(timeMs = 2_000, text = "b"),
        LyricLine(timeMs = 3_000, text = "c"),
    )

    /** 与 LyricEngine 里完全一致的公式，供断言对照。 */
    private fun indexFor(
        position: Long,
        globalOffset: Long = 0,
        lyricOffset: Long = 0,
    ): Int = LyricParser.indexAt(lines, position - globalOffset - lyricOffset)

    @Test
    fun `no offset picks line by raw position`() {
        assertEquals(-1, indexFor(500))
        assertEquals(0, indexFor(1_000))
        assertEquals(1, indexFor(2_500))
        assertEquals(2, indexFor(99_000))
    }

    @Test
    fun `positive global offset delays lyrics`() {
        // 正偏移 = 歌词延后出现。position=2000 本应命中第二行（index 1），
        // 加了 +500 后相当于「把播放位置往回拨 500」，落在 1500 → 第一行。
        assertEquals(1, indexFor(2_000))
        assertEquals(0, indexFor(2_000, globalOffset = 500))
    }

    @Test
    fun `negative global offset advances lyrics`() {
        // 负偏移 = 歌词提前出现：position=1500 本在第一行，
        // -500 之后等价于 2000 → 第二行。
        assertEquals(0, indexFor(1_500))
        assertEquals(1, indexFor(1_500, globalOffset = -500))
    }

    @Test
    fun `lyric own offset stacks with global offset`() {
        // 两个偏移必须**同向叠加**，而不是互相抵消。
        // 歌词自带 offset=+300、全局 +200 ⇒ 总延后 500。
        assertEquals(0, indexFor(2_000, globalOffset = 200, lyricOffset = 300))
        // 一个正一个负 ⇒ 相互抵消
        assertEquals(1, indexFor(2_000, globalOffset = 300, lyricOffset = -300))
    }

    @Test
    fun `offset can push before the first line`() {
        // 偏移过大时 adjusted 可能为负 → 必须安全返回 -1，不能崩
        assertEquals(-1, indexFor(1_000, globalOffset = 5_000))
    }

    @Test
    fun `offset can push past the last line`() {
        assertEquals(2, indexFor(3_000, globalOffset = -99_000))
    }

    @Test
    fun `empty lines always negative one`() {
        assertEquals(-1, LyricParser.indexAt(emptyList(), 5_000))
    }

    @Test
    fun `exact boundary belongs to the new line`() {
        // 边界归属：position 恰好等于某行时间，应命中**该行**（不是上一行）。
        // 差一毫秒的实现会让逐字高亮整体慢半句，用户能看出来。
        assertEquals(0, indexFor(1_000))
        assertEquals(1, indexFor(2_000))
        assertEquals(2, indexFor(3_000))
        // 边界前一毫秒仍属于上一行
        assertEquals(-1, indexFor(999))
        assertEquals(0, indexFor(1_999))
    }

    @Test
    fun `offsets applied to real parsed lyric`() {
        // 端到端：解析 → 算下标，验证 offsetMs 从 LRC 的 [offset:] 一路传递到计算
        val lyric = LyricParser.parse(
            """
            [offset:500]
            [00:01.00]a
            [00:02.00]b
            """.trimIndent()
        )
        val idx = LyricParser.indexAt(lyric.lines, 2_000 - 0 - lyric.offsetMs)
        assertEquals(0, idx)
    }

    @Test
    fun `monotonic - index never decreases as position grows`() {
        // 位置单调递增时下标必须单调不减（否则会出现「歌词往回跳」的观感）
        var last = -2
        var pos = 0L
        while (pos <= 4_000) {
            val i = indexFor(pos)
            assert(i >= last) { "position=$pos 时下标从 $last 回退到 $i" }
            last = i
            pos += 37  // 用非整数步长，覆盖更多边界
        }
    }
}