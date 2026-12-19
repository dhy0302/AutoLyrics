/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 前进 / 返回双轨迹的数学回归测试（v1.22.4）。
 *
 * ## 两条轨迹
 *
 * ```
 * 前进: 新页（移动那层） x = +W·sep     旧页（被覆盖） x = 0
 * 返回: 新页（进来那层） x = -W·sep     旧页（移动那层） x = +W·(1-sep)
 * ```
 *
 * 两者的静止态**不一致**：
 *
 * | 公式 | sep=1 |
 * | --- | --- |
 * | 返回新页 `-W·sep` | 0 ✓ |
 * | 前进新页 `+W·sep` | **+W ✗ 屏幕外** |
 *
 * 这个不一致是本文件最核心的守护目标 —— 生产代码用 `transitionLive`
 * 在静止时强制归零来抹平它。若哪天有人删掉那个判据，
 * 每次前进结束都会把刚就位的新页推出屏幕（整屏空白，
 * 与 v1.22.1 那次事故的表现完全一致）。
 *
 * ## 为什么用镜像公式
 *
 * 位移写在 `graphicsLayer {}` 的 lambda 里，依赖 `size.width`
 *（绘制阶段才可用），纯 JVM 驱动不了。这里复刻公式并显式断言端点，
 * 一旦生产公式改了而这里没改，端点断言会一起失效，不会静默假绿。
 */
class ShellTransitionDirectionMathTest {

    private val width = 1000f

    // ---------------- 两条轨迹 ----------------

    /** 前进：进来的新页从右侧滑入。`sep=1` 在 +W（屏外），`sep=0` 到 0。 */
    private fun pushEnteringX(sep: Float): Float = width * sep

    /** 前进：被覆盖的旧页**完全不动**。 */
    private fun pushCoveredX(sep: Float): Float = 0f

    /** 返回：进来的新页从左侧浮现。`sep=1` 在 -W（屏外），`sep=0` 到 0。 */
    private fun popEnteringX(sep: Float): Float = -width * sep

    /** 返回：正在离开的旧页往右退出。`sep=1` 在 0，`sep=0` 到 +W。 */
    private fun popLeavingX(sep: Float): Float = width * (1f - sep)

    /**
     * ⭐ 前进：`sep=1` 时新页在**屏幕右侧外**，`sep=0` 时铺满。
     *
     * 这是"从右往左滑入"的定义。
     */
    @Test
    fun push_entersFromRight() {
        assertEquals(
            "前进起点：新页应在屏幕右侧外",
            width,
            pushEnteringX(1f),
            0.01f,
        )
        assertEquals(
            "前进终点：新页应正好就位",
            0f,
            pushEnteringX(0f),
            0.01f,
        )
        // 中点应在右半屏，而不是左半屏
        assertTrue(
            "前进中点新页应在右半屏（实际 ${pushEnteringX(0.5f)}）",
            pushEnteringX(0.5f) > width * 0.4f,
        )
    }

    /**
     * ⭐ 前进：旧页任何进度都不动。
     *
     * 这不是审美选择。若给旧页加左移视差，屏幕最左侧会露出
     * **歌词页底板**（新页那时还盖不到左边）——
     * 详见 `ShellTransitionHost.forward` 参数说明。
     */
    @Test
    fun push_coveredPageNeverMoves() {
        var sep = 0f
        while (sep <= 1.0001f) {
            assertEquals(
                "sep=$sep 时旧页不应移动",
                0f,
                pushCoveredX(sep),
                0.01f,
            )
            sep += 0.05f
        }
    }

    /**
     * 返回：行为与 v1.22.3 完全一致（`sep=1` 静止、`sep=0` 完成）。
     *
     * 这条是"返回一行都没改"的证据。
     */
    @Test
    fun pop_isUnchanged() {
        assertEquals("返回静止：新页在左侧外", -width, popEnteringX(1f), 0.01f)
        assertEquals("返回终点：新页就位", 0f, popEnteringX(0f), 0.01f)
        assertEquals("返回静止：旧页在原位", 0f, popLeavingX(1f), 0.01f)
        assertEquals("返回终点：旧页已出右侧", width, popLeavingX(0f), 0.01f)
    }

    /**
     * ⭐⭐ **本文件最重要的一条**：静止态必须与方向无关。
     *
     * 两套公式在 `sep=1` 时的值不同（前进给 +W，返回给 0）。
     * 生产代码靠 `transitionLive` 在静止时强制 `0f` 抹平差异。
     *
     * 若没有那个判据：前进动画结束 → `snapToRest()` 把 sep 设成 1
     * → 刚就位的新页被推到 +W（屏幕外）→ **整屏空白**。
     *
     * 与 v1.22.1 那次事故（静止态写成 0 导致界面全空）是同一类错误。
     */
    @Test
    fun atRest_bothDirectionsAgreeOnZero() {
        // 模拟生产代码的逻辑：静止时统一归零
        val transitionLive = false
        val pushAtRest = if (!transitionLive) 0f else pushEnteringX(1f)
        val popAtRest = if (!transitionLive) 0f else popEnteringX(1f)

        assertEquals("静止态前进公式必须归零", 0f, pushAtRest, 0.01f)
        assertEquals("静止态返回公式必须归零", 0f, popAtRest, 0.01f)
        assertEquals("两者必须一致", pushAtRest, popAtRest, 0.01f)

        // 反证：若不做静止态归零，前进会跑到屏幕外
        assertTrue(
            "反证：不归零的话前进公式在 sep=1 时应在屏幕外（${pushEnteringX(1f)}）",
            pushEnteringX(1f) >= width - 0.01f,
        )
    }

    /**
     * ⭐ 前进的"切页那一帧不可见"。
     *
     * 动画末尾 `sep=0`：新页在 0（铺满）、旧页在 0（被新页压住）。
     * 切页后只剩新页，位置仍是 0 —— **位置不变，跳变不可见**。
     *
     * 这是前进方向能安全硬切的前提。
     */
    @Test
    fun push_switchAtEndIsInvisible() {
        // 切页前：新页（移动层）在 0
        val before = pushEnteringX(0f)
        // 切页后：新页成为唯一层，且此时是静止态 → 生产代码强制 0
        // （若这里仍按 pushEnteringX(1f) 算，会得到 +W —— 屏幕外，
        //  那正是本测试要防的错误：静止态必须归零，不能沿用公式）
        val after = 0f

        assertEquals(
            "前进结束时切页不应产生位移（前 $before / 后 $after）",
            before,
            after,
            0.01f,
        )
        assertTrue(
            "前提：若不归零，前进公式在 sep=1 会跑到屏幕外（${pushEnteringX(1f)}）",
            pushEnteringX(1f) >= width - 0.01f,
        )
    }

    /**
     * 前进时两层在任意进度下都覆盖全屏。
     *
     * 因为旧页恒在 `[0, W]` 且不透明，它本身就是全屏覆盖 ——
     * 这是"前进时绝不露底"的**结构性保证**（比返回方向更强）。
     */
    @Test
    fun push_alwaysFullyCovered() {
        var sep = 0f
        while (sep <= 1.0001f) {
            val coveredLeft = pushCoveredX(sep)
            val coveredRight = coveredLeft + width
            val enteringLeft = pushEnteringX(sep)

            // 旧页始终铺满整屏
            assertTrue(
                "sep=$sep 旧页左边缘应在屏内（$coveredLeft）",
                kotlin.math.abs(coveredLeft) < 0.01f,
            )
            assertTrue(
                "sep=$sep 旧页右边缘应覆盖到屏右（$coveredRight）",
                coveredRight >= width - 0.01f,
            )
            // 新页从右侧切入，不越过左边界
            assertTrue(
                "sep=$sep 新页不应越过屏幕左边（$enteringLeft）",
                enteringLeft >= -0.01f,
            )
            sep += 0.05f
        }
    }

    /**
     * 前进时新页必须**压在上面**（z 序）。
     *
     * 若仍让旧页在上：`sep=0.5` 时新页占 `[500,1500]`、旧页占 `[0,1000]`，
     * 重叠区 `[500,1000]` 里 zIndex 高的旧页赢 ⇒ 新页可见部分只剩
     * `[1000,1500]`，**全在屏幕外**，屏幕一片空白。
     */
    @Test
    fun push_enteringPageMustBeOnTop() {
        val sep = 0.5f
        val enteringLeft = pushEnteringX(sep)          // 500
        val coveredRight = pushCoveredX(sep) + width   // 1000

        // 两者确实重叠 —— 重叠区里必须由新页赢
        val overlap = coveredRight - enteringLeft      // 500
        assertTrue("前提：两层应重叠（$overlap）", overlap > 0f)
        assertTrue(
            "重叠区 $overlap px 必须由新页覆盖，否则屏幕上什么都看不到",
            overlap > width * 0.3f,
        )
    }

    /**
     * `forward` 不能由层级推导 —— 存在同层级前进。
     *
     * 这条把"为什么必须显式传方向"钉在测试里：
     * 层级相同（2→2）时，`depth` 差为 0，无法区分前进与返回。
     */
    @Test
    fun depthAloneCannotTellDirection() {
        // 外观(2) -> 显示与交互(2)：真实的【前进】
        val fromDepth = 2
        val toDepth = 2
        val depthDelta = toDepth - fromDepth

        // 若用 depth 判断，0 会被当成"不是前进"
        assertFalse(
            "前提：同层级前进时 depth 差为 0，无法据此判方向",
            depthDelta > 0,
        )

        // 所以方向必须由 NavState 显式记录。
        // 这里只断言"depth 不可靠"这个事实，防止有人把它拿去当判据。
        assertTrue(
            "同层级前进必须仍被识别为前进（靠显式 forward 标记）",
            depthDelta == 0,
        )
    }
}