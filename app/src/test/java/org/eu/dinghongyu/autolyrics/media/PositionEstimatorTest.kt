/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.media

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 播放位置外推（第十二轮任务六）。
 *
 * ## 为什么这段值得单独测
 *
 * 它是整条逐字时间轴的**起点**：羽化、行切换、进度条都建立在它之上。
 * 一个 300ms 的外推错误会让所有歌词源一起偏 300ms，
 * 而那种偏差最难归因 —— 看起来像"解析器错了"。
 *
 * 而在此之前，这段逻辑**从未被测过**：它是 `MediaSessionWatcher` 里的
 * 一个 `private fun`，直接读 `SystemClock.elapsedRealtime()`。
 */
class PositionEstimatorTest {

    /** 正常播放：外推应补上"上报时刻到现在"的差值。 */
    @Test
    fun playingExtrapolates() {
        val p = PositionEstimator.estimate(
            playing = true,
            reported = 10_000,
            updateTime = 500_000,
            now = 500_120,          // 距上报过了 120ms
        )
        assertEquals("10000 + 120 = 10120", 10_120L, p)
    }

    /**
     * ⭐⭐ **暂停时绝不能外推**。
     *
     * 若暂停也加差值，位置会继续"走" —— 表现为暂停后歌词还在往下滚。
     * 这是最容易犯的错，因为代码上"加一个差值"看着无害。
     */
    @Test
    fun pausedDoesNotExtrapolate() {
        val p = PositionEstimator.estimate(
            playing = false,
            reported = 10_000,
            updateTime = 500_000,
            now = 560_000,          // 已过 60 秒
        )
        assertEquals("暂停时位置必须原地不动", 10_000L, p)
    }

    /**
     * ⭐ **`updateTime <= 0` 时不外推**（播放器没给基准）。
     *
     * 有些播放器上报 `position` 但 `lastPositionUpdateTime` 是 0。
     * 此时若仍用 `now - 0` 外推，会得到"距开机以来的毫秒数"这种天文数字。
     */
    @Test
    fun missingUpdateTimeDoesNotExtrapolate() {
        assertEquals(
            "updateTime=0 → 原样返回",
            10_000L,
            PositionEstimator.estimate(true, 10_000, 0, 500_000),
        )
        assertEquals(
            "updateTime 为负 → 原样返回",
            10_000L,
            PositionEstimator.estimate(true, 10_000, -5, 500_000),
        )
    }

    /**
     * ⭐ **负的 reported 视为无效 → 0**。
     *
     * 部分播放器在尚未就绪时上报 -1。若直接返回 -1，
     * 下游 `indexAt(-1)` 会返回 -1（"还没到第一行"），看起来"歌词不显示"。
     */
    @Test
    fun negativeReportedBecomesZero() {
        assertEquals(
            "reported=-1（未就绪）应归零",
            0L,
            PositionEstimator.estimate(true, -1, 500_000, 500_100),
        )
    }

    /**
     * ⭐ **时钟回退（now < updateTime）外推 0，不产生负数**。
     *
     * `elapsedRealtime` 是单调的，理论上不会回退，但 `updateTime` 来自
     * 播放器进程 —— 跨进程的时钟可能有细微不一致。若算出负的经过时间，
     * 位置会**倒退**，表现为歌词往回跳一行。
     */
    @Test
    fun clockGoingBackwardsClampsToZero() {
        val p = PositionEstimator.estimate(
            playing = true,
            reported = 10_000,
            updateTime = 500_000,
            now = 499_900,          // now 比 updateTime 还早 100ms
        )
        assertEquals("回退时外推量应为 0，不能倒退", 10_000L, p)
    }

    /** 刚上报（now == updateTime）时不加任何增量。 */
    @Test
    fun zeroElapsedAddsNothing() {
        assertEquals(
            10_000L,
            PositionEstimator.estimate(true, 10_000, 500_000, 500_000),
        )
    }

    /**
     * 长时间未更新时外推量会很大 —— 这是**设计如此**，不是 bug。
     *
     * 若播放器 3 秒没上报，位置就该前进 3 秒（只要还在播放）。
     * 调用方（`PlaybackMonitor`）另有 `FALLBACK_MAX_AGE_MS` 之类的保护，
     * 不在本函数职责内。
     */
    @Test
    fun longGapExtrapolatesFully() {
        assertEquals(
            "3 秒未上报 → 外推 3 秒",
            13_000L,
            PositionEstimator.estimate(true, 10_000, 500_000, 503_000),
        )
    }

    /**
     * ⭐ **等价性**：新实现必须与旧实现逐值一致。
     *
     * 旧实现（v1.19.137）：
     * ```
     * if (reported < 0) return 0L
     * if (stateCode != STATE_PLAYING || updateTime <= 0L) return reported
     * return reported + (elapsedRealtime() - updateTime).coerceAtLeast(0L)
     * ```
     * 这条用一组参数穷举，保证重构没有改变行为。
     */
    @Test
    fun matchesLegacyImplementation() {
        fun legacy(stateCode: Int, reported: Long, updateTime: Long, now: Long): Long {
            if (reported < 0) return 0L
            // 3 = PlaybackState.STATE_PLAYING
            if (stateCode != 3 || updateTime <= 0L) return reported
            return reported + (now - updateTime).coerceAtLeast(0L)
        }

        val reports = listOf(-1L, 0L, 1_000L, 123_456L)
        val updateTimes = listOf(-1L, 0L, 1L, 500_000L)
        val nows = listOf(0L, 499_999L, 500_000L, 500_001L, 900_000L)
        val states = listOf(3, 2, 0)   // PLAYING / PAUSED / NONE

        var checked = 0
        for (st in states) for (r in reports) for (u in updateTimes) for (n in nows) {
            val expected = legacy(st, r, u, n)
            val actual = PositionEstimator.estimate(st == 3, r, u, n)
            assertEquals(
                "state=$st reported=$r updateTime=$u now=$n 必须与旧实现一致",
                expected,
                actual,
            )
            checked++
        }
        assertEquals("应覆盖全部组合（3 state × 4 reported × 4 updateTime × 5 now）", 240, checked)
    }
}