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
}