/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 拖动位移残差累积器的测试（v1.19.201）。
 *
 * ## 为什么这组测试是修 bug 的一部分而不是"配套"
 *
 * "不跟手"的病因是**每帧向零截断丢弃零头**。这个 bug 的特征是：
 * 编译通过、不抛异常、单帧位移大时完全正常 —— 只有"慢速拖动"
 * 才暴露。所以修复如果没有一个**能区分两种实现**的测试，
 * 下一次有人把它简化回 `params.y += dy.toInt()` 时，
 * 所有现有测试仍然全绿。
 *
 * 因此下面几条是**证伪型**用例：它们断言的是"总位移守恒"，
 * 而那正是截断实现唯一做不到的事。
 */
class OverlayDragAccumulatorTest {

    /**
     * ⭐⭐ 核心：慢速拖动必须**累积**出位移。
     *
     * 0.4 px × 10 帧 = 4 px。
     *
     * - 截断实现（修复前）：每帧 `toInt()` = 0 → 总位移 **0 px**，窗口不动
     * - 累积实现：第 3、5、8、10 帧各出 1 px → 总位移 **4 px**
     *
     * 这是"慢速拖完全没反应"的直接复现。
     */
    @Test
    fun `slow drag accumulates into real movement`() {
        val acc = OverlayDragAccumulator()
        var total = 0
        repeat(10) {
            total += acc.consume(0.4f, 0f).x
        }
        assertEquals("0.4px × 10 帧必须累积成 4px（截断实现这里会是 0）", 4, total)
    }

    /**
     * ⭐⭐ 总位移守恒：任意若干帧的和，与浮点总和只在**末帧残差**内不同。
     *
     * 这是本类唯一的正确性契约：**零头不会被丢弃，只会被延后**。
     * 上界 1 px 是因为最后一定留着 < 1 px 还没交出去。
     */
    @Test
    fun `total displacement is conserved within one pixel`() {
        val acc = OverlayDragAccumulator()
        var emitted = 0
        var expected = 0f
        val deltas = listOf(1.7f, 2.3f, 0.4f, 0.9f, 3.1f, 0.2f, 1.1f)
        for (d in deltas) {
            emitted += acc.consume(d, 0f).x
            expected += d
        }
        val gap = abs(expected - emitted)
        assertTrue(
            "总位移必须守恒（手指走了 ${expected}px，窗口走了 ${emitted}px，差 $gap）",
            gap < 1f,
        )
    }

    /** 反向拖动同理 —— 负数的 `toInt()` 也向零截断，不能靠正数用例蒙过去。 */
    @Test
    fun `negative slow drag accumulates too`() {
        val acc = OverlayDragAccumulator()
        var total = 0
        repeat(10) {
            total += acc.consume(-0.4f, 0f).x
        }
        assertEquals("向左慢拖同样必须累积", -4, total)
    }

    /**
     * ⭐ 不得重复计数：`consume` 交出去的像素不能留在残差里。
     *
     * 若实现写成 `remainderX += dx` 后忘了 `-= stepX`，位移会**指数膨胀** ——
     * 这个用例就是拦它。
     */
    @Test
    fun `no double counting`() {
        val acc = OverlayDragAccumulator()
        // 每帧恰好 1px：应当是 1px/帧，不多不少
        val steps = (1..20).map { acc.consume(1f, 0f).x }
        assertTrue("每帧 1px 就该每帧输出 1px", steps.all { it == 1 })
        assertEquals("20 帧共 20px", 20, steps.sum())
    }

    /**
     * 大位移不能被"平滑"掉。
     *
     * 残差累积只该影响**零头**，不能对整数部分做任何节流/限速 ——
     * 快速滑动时窗口必须原样跟上，否则修复本身会引入新的"不跟手"。
     */
    @Test
    fun `large deltas pass through unchanged`() {
        val acc = OverlayDragAccumulator()
        assertEquals("一次 37px 就该走 37px", 37, acc.consume(37f, 0f).x)
        assertEquals("一次 200px 就该走 200px", 200, acc.consume(200f, 0f).x)
    }

    /** `x` 与 `y` 必须各自独立累积，不能串味。 */
    @Test
    fun `axes are independent`() {
        val acc = OverlayDragAccumulator()
        var sumX = 0
        var sumY = 0
        // 只在 x 上给位移：y 必须一直是 0
        repeat(3) {
            val s = acc.consume(0.5f, 0f)
            sumX += s.x
            sumY += s.y
        }
        assertEquals("0.5px × 3 在 x 上应累积成 1px", 1, sumX)
        assertEquals("y 全程没有输入，必须一直是 0", 0, sumY)

        // 现在只在 y 上给位移：x 不应再动（它的残差 0.5 不能被 y 兑现）
        var sumX2 = 0
        var sumY2 = 0
        repeat(3) {
            val s = acc.consume(0f, 0.5f)
            sumX2 += s.x
            sumY2 += s.y
        }
        assertEquals("x 没有新输入，不该再产生位移", 0, sumX2)
        assertEquals("y 同样累积成 1px", 1, sumY2)
    }

    // ---------------- 与 `moveBy` 的契约 ----------------

    /**
     * ⭐ `Step.isZero` 必须准确 —— `moveBy` 用它决定是否**跳过整帧**。
     *
     * 若 `isZero` 报错（有位移却说 zero），那帧的位移会被静默丢弃；
     * 反之（没位移却说不 zero）只是浪费一次刷新，不会错位。
     * 所以这里两个方向都要断言。
     */
    @Test
    fun `isZero matches actual movement`() {
        val acc = OverlayDragAccumulator()
        assertTrue("0.3px 不够 1px，应当是 zero", acc.consume(0.3f, 0.3f).isZero)
        val s = acc.consume(0.4f, 0.4f)   // 累计 0.7 / 0.7，仍 < 1
        assertTrue("累计 0.7px 仍不足 1px", s.isZero)
        val s2 = acc.consume(0.4f, 0.4f)  // 累计 1.1 / 1.1 → 各出 1
        assertTrue("累计超过 1px 必须 NOT zero", !s2.isZero)
        assertEquals(1, s2.x)
        assertEquals(1, s2.y)
    }

    /**
     * `reset()` 必须清掉残差 —— 否则上一次拖动的尾巴会漏到下一次。
     *
     * 场景：用户拖 0.9px 抬起（残差 0.9 未兑现），再次轻点拖动 0.2px
     * → 若不 reset，第一帧就跳 1px；用户观感是"刚碰就自己动了一下"。
     */
    @Test
    fun `reset drops pending remainder`() {
        val acc = OverlayDragAccumulator()
        acc.consume(0.9f, 0.9f)          // 攒了 0.9，还没交出去
        acc.reset()
        val s = acc.consume(0.2f, 0.2f)  // reset 之后只有 0.2 → 不该动
        assertTrue("reset 后旧残差不得残留", s.isZero)
    }

    /**
     * 非有限值不得污染累加器。
     *
     * `NaN` 一旦进入 `remainderX`，之后**每一次** `toInt()` 都是 0，
     * 累加器永久失效且无法自愈（`NaN + x == NaN`）。
     * 这类值理论上不该出现，但一次就永久拖不动，所以必须挡在入口。
     */
    @Test
    fun `non finite input is rejected without poisoning`() {
        val acc = OverlayDragAccumulator()
        assertTrue("NaN 不该产生位移", acc.consume(Float.NaN, Float.NaN).isZero)
        assertTrue("Infinity 不该产生位移", acc.consume(Float.POSITIVE_INFINITY, 0f).isZero)
        // ⭐ 关键：被拒绝之后，正常值必须照常工作（证明没被污染）
        val after = acc.consume(2f, 0f)
        assertEquals("被污染的话这里会是 0 —— 那就永久拖不动了", 2, after.x)
    }

    /**
     * 极端但合法的大数不该溢出成负数。
     *
     * 用户快速甩动时单帧位移可能到几百 px（远小于 Int 上限），
     * 这条只是把"不会溢出"钉住。
     */
    @Test
    fun `very large delta does not overflow`() {
        val acc = OverlayDragAccumulator()
        val s = acc.consume(1_000_000f, 0f)
        assertEquals(1_000_000, s.x)
        assertTrue("结果必须为正", s.x > 0)
    }
}