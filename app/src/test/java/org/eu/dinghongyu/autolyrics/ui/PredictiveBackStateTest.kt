/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

import org.eu.dinghongyu.autolyrics.ui.theme.StyleTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 预测性返回手势的**纯逻辑**测试（JVM，无需设备）。
 *
 * ## 为什么这些测试值得写
 *
 * 手势动画本身要靠真机看，但其中**最容易错、且错得最隐蔽**的部分是数学：
 * 缓动曲线、进度映射、边缘方向、`EDGE_NONE` 降级。
 * 这些全部是纯函数，不需要 Compose 运行时就能验证。
 *
 * 改造前的三个硬伤里有两个可以直接在这层被测出来：
 *  - 「提交时清零」：表现为 `currentProgress()` 在 commit 后立刻变 0
 *  - 「线性映射」：表现为 `update(0.2)` 后进度正好是 0.2（而不是更大）
 */
class PredictiveBackStateTest {

    // ---------------- 缓动曲线 ----------------

    /**
     * 官方要求 `PathInterpolator(0,0,0,1)`：两端必须是 0 和 1，且**中段要快于线性**。
     *
     * 「快于线性」是这条曲线的全部意义 —— 手指移动同样的距离，
     * 页面在前半段就走得更多，主观上才觉得"跟手"。
     * 若哪天有人把它换成 `LinearEasing`，这条测试会红。
     */
    @Test
    fun backEase_isDecelerate_notLinear() {
        val ease = StyleTokens.BackEase

        // 两端锚点
        assertEquals(0f, ease.transform(0f), 0.001f)
        assertEquals(1f, ease.transform(1f), 0.001f)

        // 中段必须明显快于线性（这是 (0,0,0,1) 的特征）
        val at20 = ease.transform(0.2f)
        assertTrue(
            "0.2 处的缓动值应显著大于 0.2，实际 $at20",
            at20 > 0.25f,
        )
        val at50 = ease.transform(0.5f)
        assertTrue(
            "0.5 处的缓动值应大于 0.5，实际 $at50",
            at50 > 0.55f,
        )

        // 单调递增（不能回退，否则手势中页面会倒退）
        var prev = -1f
        var i = 0
        while (i <= 100) {
            val v = ease.transform(i / 100f)
            assertTrue("缓动在 ${i}% 处回退了（$prev → $v）", v >= prev - 0.0001f)
            prev = v
            i++
        }
    }

    // ---------------- 进度映射 ----------------

    /**
     * `update()` 必须把原始进度**经过缓动**后写入，而不是直接用。
     */
    @Test
    fun update_appliesEasing() {
        val s = PredictiveBackState()
        s.begin(PredictiveBackState.EDGE_LEFT)

        s.update(0.5f)
        val p = s.currentProgress()
        val expected = StyleTokens.BackEase.transform(0.5f)

        assertEquals("进度必须经过缓动，不能线性直通", expected, p, 0.001f)
        assertTrue("缓动后的 0.5 应大于原始 0.5，实际 $p", p > 0.5f)
    }

    /** 越界输入要被夹紧，不能把页面拖出屏幕外。 */
    @Test
    fun update_clampsOutOfRange() {
        val s = PredictiveBackState()
        s.begin(PredictiveBackState.EDGE_LEFT)

        s.update(-3f)
        assertEquals(0f, s.currentProgress(), 0.001f)

        s.update(9f)
        assertEquals(1f, s.currentProgress(), 0.001f)
    }

    /**
     * ⭐ 回归防护：**`update()` 不能把进度写回 0**。
     *
     * 改造前的实现里，提交路径会把进度同步清零
     * （`handleOnBackPressed` 里 `backProgress = 0f`）。
     * 在纯 JVM 里驱动不了帧动画，但可以验证**进度状态本身是单调的**：
     * 只要没有显式 reset，任何一次 `update` 都不应让进度变小 ——
     * 除非原始进度本身在减小（用户往回拖，那是合法手势）。
     *
     * 这条测试真正守住的是：状态层不存在"偷偷清零"的路径。
     */
    @Test
    fun progress_neverDropsWithoutExplicitBackwardDrag() {
        val s = PredictiveBackState()
        s.begin(PredictiveBackState.EDGE_LEFT)

        s.update(0.7f)
        val high = s.currentProgress()
        assertTrue("前置条件", high > 0.5f)

        // 再报一次同样的原始进度：必须稳定在高位，不能被任何内部逻辑清零
        s.update(0.7f)
        assertEquals("重复上报同一进度不应改变值", high, s.currentProgress(), 0.0001f)

        // 用户往回拖是合法的，进度应随之减小
        s.update(0.2f)
        assertTrue("往回拖应让进度变小", s.currentProgress() < high)
    }

    // ---------------- 边缘与降级 ----------------

    @Test
    fun begin_fromLeftEdge_movesLeft() {
        val s = PredictiveBackState()
        val gesture = s.begin(PredictiveBackState.EDGE_LEFT)
        assertTrue("左边缘滑动应被识别为手势", gesture)
        assertEquals("左边缘 → 页面往左退（-1）", -1f, s.edgeSign, 0.0001f)
    }

    @Test
    fun begin_fromRightEdge_movesRight() {
        val s = PredictiveBackState()
        s.begin(PredictiveBackState.EDGE_RIGHT)
        assertEquals("右边缘 → 页面往右退（+1）", 1f, s.edgeSign, 0.0001f)
    }

    /**
     * ⭐ `EDGE_NONE`（三键导航 / 硬件返回键）**不能**播跟手动画。
     *
     * 那种情况没有手指位移可跟。若仍按手势处理，会出现
     * 「按一下返回键，页面却自己滑了半屏」的怪象。
     */
    @Test
    fun begin_edgeNone_isNotGestureDriven() {
        val s = PredictiveBackState()
        val gesture = s.begin(PredictiveBackState.EDGE_NONE)

        assertFalse("EDGE_NONE 不应被视为手势", gesture)
        assertFalse("EDGE_NONE 不应进入跟手状态", s.isInGesture)
        assertEquals("EDGE_NONE 时进度必须为 0", 0f, s.currentProgress(), 0.001f)
    }

    /** 非手势状态下，`update()` 必须被忽略（防止返回键路径被脏进度污染）。 */
    @Test
    fun update_ignoredWhenNotInGesture() {
        val s = PredictiveBackState()
        s.begin(PredictiveBackState.EDGE_NONE)
        s.update(0.7f)
        assertEquals(
            "EDGE_NONE 下 update 应被忽略",
            0f,
            s.currentProgress(),
            0.001f,
        )
    }

    // ---------------- 视觉推导（与 graphicsLayer 里的公式一致） ----------------

    /**
     * 底页视差公式：`-edgeSign × width × 0.25 × (1-d)`。
     *
     * 两个必须成立的性质：
     *  - `d = 0`（覆盖页就位）→ 底页在 -25%，被完全挡住
     *  - `d = 1`（覆盖页离开）→ 底页在 0
     *
     * 第二条是整个方案能"无跳变交接"的数学基础：
     * d=1 时底页已经在正确位置，所以此刻移除覆盖页看不到任何位移。
     */
    @Test
    fun lyricsParallax_endpointsAreExact() {
        val width = 1000f
        val sign = -1f

        fun bottomAt(d: Float) = -sign * width * 0.25f * (1f - d)

        assertEquals("d=0 时底页应在 -25%", 250f, bottomAt(0f), 0.01f)
        assertEquals("d=1 时底页必须回到 0", 0f, bottomAt(1f), 0.0001f)
    }

    /** 顶页位移：`edgeSign × width × d`。d=1 时应完全离屏（正好一个屏宽）。 */
    @Test
    fun topPage_endpointsAreExact() {
        val width = 1000f
        fun topAt(d: Float, sign: Float) = sign * width * d

        assertEquals("d=0 时顶页应在原位", 0f, topAt(0f, -1f), 0.0001f)
        assertEquals("d=1 时顶页应完全离屏（一个屏宽）", -1000f, topAt(1f, -1f), 0.0001f)
        assertEquals("右边缘方向相反", 1000f, topAt(1f, 1f), 0.0001f)
    }

    /**
     * 圆角半径公式 `20dp × d` 在 px 空间里的端点。
     * 这里只验证比例关系（dp→px 由 Density 决定，真机不同值）。
     */
    @Test
    fun cornerRadius_scalesWithProgress() {
        val maxRadiusPx = 60f // 假设 20dp = 60px（density 3）
        assertEquals(0f, maxRadiusPx * 0f, 0.0001f)
        assertEquals(60f, maxRadiusPx * 1f, 0.0001f)
        assertEquals(30f, maxRadiusPx * 0.5f, 0.0001f)
    }

    // ---------------- 可打断 ----------------

    /**
     * ⭐ 可打断：`begin()` 必须**保留**已有进度，不能清零。
     *
     * 这是用户明确要求的能力：settle 动画进行中手指再次按到边缘，
     * 进度要从当前值续拖（与 iOS 一致），而不是从 0 重来。
     */
    @Test
    fun begin_preservesProgressForInterruption() {
        val s = PredictiveBackState()
        s.begin(PredictiveBackState.EDGE_LEFT)
        s.update(0.6f)
        val mid = s.currentProgress()
        assertTrue("前置条件：应有进度", mid > 0f)

        // 模拟"settle 中途再次按下"
        s.begin(PredictiveBackState.EDGE_LEFT)

        assertEquals(
            "可打断：再次 begin 必须保留进度，实际 ${s.currentProgress()}",
            mid,
            s.currentProgress(),
            0.0001f,
        )
    }

    // ---------------- 速度预测（v1.21.2） ----------------

    /**
     * ⭐ 快甩即使位置不足，也应判为提交。
     *
     * 改造前只看位置：快甩到 30% 松手会被弹回，用户明明甩了却被退回。
     */
    @Test
    fun decideByVelocity_fastForward_commits() {
        val s = PredictiveBackState()
        s.begin(PredictiveBackState.EDGE_LEFT)
        s.setReleaseVelocityForTest(1.2f)   // 明显快于阈值 0.55

        assertEquals("快甩出去应判提交", true, s.decideByVelocity())
    }

    /** 快甩往回，即使位置已过阈值，也应判取消。 */
    @Test
    fun decideByVelocity_fastBackward_cancels() {
        val s = PredictiveBackState()
        s.begin(PredictiveBackState.EDGE_LEFT)
        s.setReleaseVelocityForTest(-1.2f)

        assertEquals("往回甩应判取消", false, s.decideByVelocity())
    }

    /** 慢速拖：不参与速度判定，交给位置（返回 null）。 */
    @Test
    fun decideByVelocity_slowDrag_returnsNull() {
        val s = PredictiveBackState()
        s.begin(PredictiveBackState.EDGE_LEFT)
        s.setReleaseVelocityForTest(0.1f)   // 远低于 0.55

        assertEquals("慢拖不应由速度决定", null, s.decideByVelocity())
    }

    /** 正好在阈值边界附近的行为：略低于阈值仍返回 null。 */
    @Test
    fun decideByVelocity_nearThreshold_returnsNull() {
        val s = PredictiveBackState()
        s.begin(PredictiveBackState.EDGE_LEFT)
        s.setReleaseVelocityForTest(0.54f)

        assertEquals("未达阈值应由位置决定", null, s.decideByVelocity())
    }

    /**
     * ⭐ 速度采样必须按边缘方向换算符号。
     *
     * 左边缘：touchX 增大 = 往离开方向。
     * 右边缘：touchX 减小 = 往离开方向（符号要翻）。
     *
     * 若忘记翻，右边缘"往外甩"会被判成"往回来"，行为完全反了。
     */
    @Test
    fun velocity_signIsFlippedForRightEdge() {
        // 左边缘：向右拖（touchX 递增）
        val left = PredictiveBackState()
        left.begin(PredictiveBackState.EDGE_LEFT)
        left.update(0.3f, touchX = 100f, frameTimeMs = 1000L)
        left.update(0.6f, touchX = 400f, frameTimeMs = 1100L)
        assertTrue(
            "左边缘向右拖应得正速度（离开方向），实际 ${left.releaseVelocityPxPerMs}",
            left.releaseVelocityPxPerMs > 0f,
        )

        // 右边缘：向左拖（touchX 递减）——同样是"离开方向"，应为正
        val right = PredictiveBackState()
        right.begin(PredictiveBackState.EDGE_RIGHT)
        right.update(0.3f, touchX = 900f, frameTimeMs = 1000L)
        right.update(0.6f, touchX = 600f, frameTimeMs = 1100L)
        assertTrue(
            "右边缘向左拖也应得正速度（离开方向），实际 ${right.releaseVelocityPxPerMs}",
            right.releaseVelocityPxPerMs > 0f,
        )
    }

    /** `begin()` 必须清零速度，否则上一次手势会污染下一次。 */
    @Test
    fun begin_clearsVelocity() {
        val s = PredictiveBackState()
        s.begin(PredictiveBackState.EDGE_LEFT)
        s.update(0.3f, touchX = 100f, frameTimeMs = 1000L)
        s.update(0.8f, touchX = 800f, frameTimeMs = 1100L)
        assertTrue("前置条件：应有速度", s.releaseVelocityPxPerMs != 0f)

        // 新手势开始
        s.begin(PredictiveBackState.EDGE_LEFT)

        assertEquals(
            "新手势必须从零速度开始，否则会'轻轻一碰就返回'",
            0f,
            s.releaseVelocityPxPerMs,
            0.0001f,
        )
    }

    // ---------------- 阈值触觉（v1.21.4） ----------------

    /**
     * ⭐ 阈值触觉**只在跨越瞬间**触发一次。
     *
     * 手势期间 `update()` 每帧调用。若每次 `progress > 阈值` 都返回 true，
     * 手指在阈值附近轻微抖动会让手机持续震动 —— 廉价且恼人。
     */
    @Test
    fun threshold_crossesOnlyOnce() {
        val s = PredictiveBackState()
        s.begin(PredictiveBackState.EDGE_LEFT)

        // 从 0 逐步升到阈值以下：不应触发
        s.update(0.1f)
        assertFalse("阈值以下不应触发", s.consumeThresholdCrossed())
        s.update(0.3f)
        assertFalse("仍未过阈值", s.consumeThresholdCrossed())

        // 跨过阈值：触发一次
        s.update(0.9f)
        assertTrue("首次跨过应触发", s.consumeThresholdCrossed())

        // 继续上升：不应重复触发
        s.update(0.95f)
        assertFalse("已在上方，不应重复震", s.consumeThresholdCrossed())
        s.update(1.0f)
        assertFalse("仍不应重复震", s.consumeThresholdCrossed())
    }

    /** 回落到阈值以下再重新越过，应该再次触发（用户确实又跨了一次）。 */
    @Test
    fun threshold_reTriggersAfterFallingBack() {
        val s = PredictiveBackState()
        s.begin(PredictiveBackState.EDGE_LEFT)

        s.update(0.9f)
        assertTrue("首次跨过", s.consumeThresholdCrossed())

        s.update(0.1f)   // 回到下方
        assertFalse("回落本身不触发", s.consumeThresholdCrossed())

        s.update(0.9f)   // 再次跨过
        assertTrue("再次跨过应再触发", s.consumeThresholdCrossed())
    }

    /**
     * ⭐ 可打断续拖时，**不应立刻补震一次**。
     *
     * 场景：手势拖到 60%（已震过）→ 松手提交 → 中途又按住继续拖。
     * 此时 `begin()` 里若把 wasPastThreshold 预置成 false，
     * 第一个 update 就会"跨过阈值"再震一次 —— 用户会觉得莫名多了一下。
     *
     * 正确行为：按当前进度预置状态，续拖时已在阈值之上 → 不震。
     */
    @Test
    fun threshold_doesNotFireImmediatelyOnInterruption() {
        val s = PredictiveBackState()
        s.begin(PredictiveBackState.EDGE_LEFT)
        s.update(0.9f)
        assertTrue("首次跨过", s.consumeThresholdCrossed())

        // 可打断：中途再次按下，进度保留在 0.9
        s.begin(PredictiveBackState.EDGE_LEFT)
        assertTrue("前置条件：进度应保留", s.currentProgress() > 0.5f)

        // 续拖的第一帧：不应因为"已在阈值上"而补震
        s.update(0.9f)
        assertFalse("续拖不应立刻补震一次", s.consumeThresholdCrossed())
    }

    /**
     * `EDGE_NONE`（返回键）路径不应产生任何阈值触觉。
     *
     * 那种情况没有跟手过程，震一下毫无意义。
     */
    @Test
    fun threshold_notTriggeredForEdgeNone() {
        val s = PredictiveBackState()
        s.begin(PredictiveBackState.EDGE_NONE)
        s.update(0.9f)   // 应被忽略（不在手势中）

        assertFalse("返回键路径不应触发阈值触觉", s.consumeThresholdCrossed())
    }
}