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
import kotlin.math.abs

/**
 * 平滑滞后补偿的**核心数学**（v1.20.5，第十一轮）。
 *
 * ## 为什么要单独测这个
 *
 * 补偿逻辑有两条容易错的地方：
 *
 * 1. **补偿量必须实测，不能是常量。**
 *    理论值 `pollMs × (1-α)/α` 只在"匀速推进 + 每次轮询都成功"时成立。
 *    用户明确要求每首歌每次播放单独计算。
 *
 * 2. **实测量的统计方式会决定稳定性。**
 *    取"最后一次"会被单次抖动弹飞；取 EMA 才稳。
 *
 * 本文件用**纯数学模拟**验证这两点，不依赖 Android。
 * 生产实现（`PlaybackMonitor.smooth`）用的是同一套公式，
 * 但那一份跑在 Android 运行时里（`SystemClock` / DataStore），
 * 无法在 JVM 单测里驱动 —— 所以这里验证的是**算法本身**。
 *
 * ⚠️ 明确边界：本文件**不能**证明 `PlaybackMonitor` 里那几行接线正确。
 * 那部分由真机诊断数据验证（见 docs/ROUND11_REALDATA_FINDINGS.md）。
 */
class SmoothLagCompensationTest {

    private val alpha = 0.35
    private val poll = 50L          // PRECISE
    private val snap = 1500L        // SMOOTH_SNAP_THRESHOLD_MS

    /** 模拟一串轮询，返回每次的 (raw, smoothed)。 */
    private fun run(stepMs: Long, count: Int, jitter: (Int) -> Long = { 0 }): List<Pair<Long, Long>> {
        var prev: Long? = null
        val out = ArrayList<Pair<Long, Long>>(count)
        for (n in 1..count) {
            val raw = n * stepMs + jitter(n)
            val next = when {
                prev == null -> raw
                abs(raw - prev!!) > snap -> raw
                else -> prev!! + ((raw - prev!!) * alpha).toLong()
            }
            out += raw to next
            prev = next
        }
        return out
    }

    /**
     * ⭐ **理论稳态滞后 = pollMs × (1-α)/α**。
     *
     * 这条钉死"93ms 是从哪来的" —— 它是公式，不是实测值。
     * 若有人改了 α 或 pollMs，这里会先红。
     */
    @Test
    fun theoreticalSteadyStateLag() {
        val lag = poll * (1 - alpha) / alpha
        assertEquals("PRECISE 档理论滞后约 50 × 0.65/0.35 = 92.86ms", 92.857, lag, 0.01)
    }

    /**
     * 模拟验证：一阶低通在匀速输入下确实收敛到理论滞后。
     *
     * 这不是"重复实现"，而是**验证公式与迭代实现一致** ——
     * 两者若不符，说明对 α 的理解有误。
     */
    @Test
    fun simulationConvergesToTheoreticalLag() {
        val samples = run(stepMs = 50, count = 60)
        val tail = samples.drop(40)   // 取稳态
        val avgLag = tail.map { (raw, sm) -> (raw - sm).toDouble() }.average()

        assertEquals(
            "稳态滞后应收敛到理论值 92.86ms",
            92.857,
            avgLag,
            1.5,   // 允许 1.5ms 的离散化误差（toLong 取整）
        )
    }

    /**
     * ⭐⭐ **补偿后残余滞后接近 0**。
     *
     * 这就是用户要的效果：把实测出来的滞后前移回去。
     */
    @Test
    fun compensationRemovesSteadyStateLag() {
        val samples = run(stepMs = 50, count = 60)
        val tail = samples.drop(40)
        val measured = tail.map { (raw, sm) -> (raw - sm).toDouble() }.average()

        val residual = tail.map { (raw, sm) ->
            // 补偿后位置 = smoothed + measured
            abs((sm + measured) - raw)
        }.average()

        assertEquals("补偿后残余应接近 0（原滞后 $measured ms）", 0.0, residual, 2.0)
    }

    /**
     * ⭐ **实测值必须随 pollMs 变化**，不能是写死的常量。
     *
     * 三个档位理论滞后各不相同 —— 若实现里用了固定 93ms，
     * 换到 200ms 档就会补不够。
     */
    @Test
    fun measuredLagDependsOnPollInterval() {
        val cases = listOf(50L to "PRECISE", 100L to "STANDARD", 200L to "POWER_SAVING")
        val measured = cases.map { (p, name) ->
            val samples = run(stepMs = p, count = 80)
            val lag = samples.drop(60).map { (raw, sm) -> (raw - sm).toDouble() }.average()
            name to lag
        }
        // 三档滞后应互不相同且随 pollMs 递增
        val (n1, l1) = measured[0]
        val (n2, l2) = measured[1]
        val (n3, l3) = measured[2]

        assertEquals("PRECISE 约 93ms", 92.857, l1, 2.0)
        assertEquals("STANDARD 约 186ms", 185.714, l2, 3.0)
        assertEquals("POWER_SAVING 约 371ms", 371.428, l3, 5.0)

        // 证明"写死一个值"必然错：三者相差一倍以上
        assertEquals(
            "$n3 的滞后应是 $n1 的 4 倍（200/50）",
            4.0,
            l3 / l1,
            0.1,
        )
    }

    /**
     * ⭐ **EMA 必须比"最后一次值"稳**。
     *
     * 播放器上报带抖动的场景：单次 `raw - smoothed` 会跳，
     * EMA 把抖动压下去。这决定了补偿量该用哪种统计。
     */
    @Test
    fun emaIsMoreStableThanLastValue() {
        // 固定伪随机抖动（可复现，不引入 Random 的不确定性）
        val jitterPattern = longArrayOf(0, 7, -5, 9, -8, 3, -6, 8, -7, 5)
        val samples = run(stepMs = 50, count = 60) { n -> jitterPattern[n % jitterPattern.size] }
        val tail = samples.drop(40)

        val lastValues = tail.map { (raw, sm) -> (raw - sm).toDouble() }
        val lastSpread = lastValues.max() - lastValues.min()

        // 模拟 EMA（α=0.05，与生产一致）
        var ema: Double? = null
        val emaSeries = ArrayList<Double>()
        for ((raw, sm) in tail) {
            val instant = (raw - sm).toDouble()
            ema = ema?.let { it + (instant - it) * 0.05 } ?: instant
            emaSeries += ema!!
        }
        val emaSpread = emaSeries.drop(10).let { it.max() - it.min() }

        assertTrue(
            "EMA 波动（$emaSpread）应远小于逐次值波动（$lastSpread）",
            emaSpread < lastSpread / 2,
        )
    }

    /**
     * 直通帧（首帧 / seek 后大跳变）**不计入实测**。
     *
     * 直通时 `raw - smoothed == 0`，若计入会把 EMA 拉向 0 ——
     * 每次 seek 之后补偿量都被冲淡一次。
     */
    @Test
    fun passthroughFramesMustBeExcluded() {
        // 首帧 raw=1000，prev=null → 直通，raw-smoothed=0
        val first = run(stepMs = 50, count = 1)
        val firstRaw: Long = first[0].first
        val firstSm: Long = first[0].second
        assertEquals("首帧是直通，差值为 0", 0L, firstRaw - firstSm)

        // seek：第 20 帧跳到 5000
        // ⚠️ 必须是 null 起步 —— 否则第一帧不会走"直通"，
        // 与生产实现（`prev == null -> raw`）不符。
        var prev: Long? = null
        val lags = ArrayList<Long>()
        for (n in 1..25) {
            val raw: Long = if (n == 20) 5000L else n.toLong() * 50L
            val p: Long = prev ?: raw
            val diff: Long = raw - p
            val direct: Boolean = (prev == null) || (abs(diff) > snap)
            val next: Long = if (direct) raw else p + ((diff.toDouble()) * alpha).toLong()
            if (!direct) lags.add(raw - next)
            prev = next
        }
        assertTrue("seek 那一帧应被排除（不产生 -4000 这种样本）", lags.all { it < 200L })
    }

    /** 补偿量必须钳在非负（滞后不可能是负的）。 */
    @Test
    fun compensationIsClampedNonNegative() {
        val maxCompensation = 500L
        fun clamp(x: Double) = Math.round(x).coerceIn(0L, maxCompensation)

        // 显式写 `as Long` 避免 JUnit 的 long/double 重载在 Kotlin 侧歧义
        assertEquals("负值钳到 0", 0L as Long, clamp(-10.0) as Long)
        assertEquals("正常值保留", 93L as Long, clamp(92.86) as Long)
        assertEquals("异常大值钳到上限", 500L as Long, clamp(9999.0) as Long)
    }

    private fun assertTrue(msg: String, condition: Boolean) {
        org.junit.Assert.assertTrue(msg, condition)
    }

    // ============ v1.21.1：防"测试与生产常量脱节" ============

    /**
     * ⭐⭐⭐ **本文件里的常量必须与生产实现一致**。
     *
     * ## 为什么需要这条
     *
     * 本文件是**模拟**生产算法，而不是调用它 —— 因为
     * `PlaybackMonitor.smooth()` 是 private 且依赖 `SystemClock`，
     * JVM 里跑不起来。
     *
     * 模拟的代价是：有人改了 `SMOOTH_FACTOR`，这里的公式仍按旧值算，
     * **测试照样全绿**，但它验证的已经不是生产行为了。
     *
     * 这条**直接引用**生产常量做对照（不是反射 —— `const` 会被内联，
     * 反射读字段不可靠）。一旦有人改了常量而没同步这里，它立刻红。
     *
     * 它防不住"两边都改但改错了"，但能防住最常见的那种：只改生产、忘了测试。
     */
    @Test
    fun constantsMatchProduction() {
        assertEquals(
            "测试里的 alpha 必须等于生产的 SMOOTH_FACTOR",
            0.35,
            PlaybackMonitor.SMOOTH_FACTOR.toDouble(),
            1e-6,
        )
        assertEquals(
            "测试里的 snap 必须等于生产的 SMOOTH_SNAP_THRESHOLD_MS",
            1_500.0,
            PlaybackMonitor.SMOOTH_SNAP_THRESHOLD_MS.toDouble(),
            1e-6,
        )
        assertEquals(
            "EMA 系数必须等于生产的 LAG_EMA_ALPHA",
            0.05,
            PlaybackMonitor.LAG_EMA_ALPHA,
            1e-6,
        )
        assertEquals(
            "补偿上限必须等于生产的 MAX_COMPENSATION_MS",
            500.0,
            PlaybackMonitor.MAX_COMPENSATION_MS.toDouble(),
            1e-6,
        )
    }
}
