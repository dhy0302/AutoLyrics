/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 交叉淡化"推进频率"的测试（v1.19.212）。
 *
 * ## 为什么这条比时长测试更重要
 *
 * 用户先后两次反馈，第二次是「更好一些，但还有点卡卡的」：
 *
 * 1. 第一次（v1.19.210）：淡化从未生效 ⇒ 修好硬件链路
 * 2. 第二次（v1.19.212）：**推进频率只有 24Hz** ⇒ 修好插值频率
 *
 * 第二次的根因很隐蔽：淡化进度原本在合成循环里推进，而那个循环每 42ms
 * 跑一次（24fps，Salt 同款）。700ms 因此只分成 17 步、每步 alpha 跳 6%。
 * 人眼在大面积上能察觉 0.4~0.6%/255，6% 明显可见 ⇒ 「一格一格」。
 *
 * 这**不是掉帧** —— 帧率始终是稳的 24fps，只是画面变化太跳。
 * 所以任何"看帧率"的排查都不会发现它，只能靠把关系算清楚。
 */
class CrossFadeStepTest {

    /**
     * ⭐⭐⭐ **60Hz 下必须有足够细的步进**。
     *
     * 每步跳变要在人眼阈值附近或以下。60Hz + 700ms = 42 步 ⇒ 2.38%/步，
     * 虽然仍高于 0.6% 的理想值，但已经是 24Hz 的 1/2.5，观感明显改善
     * （用户实测认可）。
     */
    @Test
    fun `60Hz gives fine enough steps`() {
        val jumps = FlowingLightFrames.alphaJumpPerStep(refreshHz = 60f)
        assertEquals(
            "60Hz / 700ms 应为 42 步",
            42f,
            FlowingLightFrames.fadeStepCount(refreshHz = 60f),
            0.5f,
        )
        assertEquals("每步应为 1/42 ≈ 2.38%", 1f / 42f, jumps, 0.001f)
        assertTrue(
            "每步跳变必须明显小于 24Hz 的 6%（实际 ${jumps * 100}%）",
            jumps < 0.03f,
        )
    }

    /**
     * ⭐⭐⭐ **24Hz 的旧行为必须被判为"粗"** —— 这条是防回归的核心。
     *
     * 如果有人为了省电把插值改回合成循环推进（或给动画加 24fps 节流），
     * 这个断言会立刻指出问题：每步 6%，是 60Hz 的 2.5 倍。
     */
    @Test
    fun `24Hz is measurably coarser than 60Hz`() {
        val slow = FlowingLightFrames.alphaJumpPerStep(refreshHz = 24f)
        val fast = FlowingLightFrames.alphaJumpPerStep(refreshHz = 60f)
        assertTrue(
            "24Hz 的步进（${slow * 100}%）必须明显大于 60Hz（${fast * 100}%）",
            slow > fast * 2f,
        )
    }

    /**
     * ⭐⭐ **高刷屏只会更细，不会更粗**。
     *
     * 120Hz 下 84 步、每步 1.19%。这条挡住"把刷新率写死成 60"之类的错误。
     */
    @Test
    fun `higher refresh rate yields finer steps`() {
        val a60 = FlowingLightFrames.alphaJumpPerStep(refreshHz = 60f)
        val a120 = FlowingLightFrames.alphaJumpPerStep(refreshHz = 120f)
        assertTrue("120Hz 应比 60Hz 更细", a120 < a60)
        assertEquals("120Hz 步数应是 60Hz 的两倍", 84f, FlowingLightFrames.fadeStepCount(refreshHz = 120f), 0.5f)
    }

    /**
     * ⭐ **退化输入不能崩，也不能返回无穷**。
     *
     * 刷新率来自系统，理论上不会是 0 或负数，但拿不到时的兜底值
     * 曾经在别的项目里变成 `Float.POSITIVE_INFINITY` 传给动画时长，
     * 结果是动画永远不结束。这里显式约定 0。
     */
    @Test
    fun `degenerate refresh rate returns zero instead of infinity`() {
        assertEquals("0Hz 应返回 0 步", 0f, FlowingLightFrames.fadeStepCount(refreshHz = 0f), 0.0001f)
        assertEquals("负值同理", 0f, FlowingLightFrames.fadeStepCount(refreshHz = -60f), 0.0001f)
        // 步数为 0 时，跳变量退化为 1（即"一步到位"），不能是 NaN/Infinity
        val jump = FlowingLightFrames.alphaJumpPerStep(refreshHz = 0f)
        assertEquals("退化时跳变量应为 1，不是 NaN/Infinity", 1f, jump, 0.0001f)
        assertTrue("必须是有限值", jump.isFinite())
    }

    /**
     * ⭐⭐ **时长与步数成正比** —— 时长翻倍，步数也翻倍。
     *
     * 这条保证"调时长不会意外改变流畅度指标之外的东西"：
     * 时长只影响总时长，每步的细度由刷新率决定。
     */
    @Test
    fun `step count scales linearly with duration`() {
        val base = FlowingLightFrames.fadeStepCount(refreshHz = 60f, durationMs = 700f)
        val doubled = FlowingLightFrames.fadeStepCount(refreshHz = 60f, durationMs = 1400f)
        assertEquals("时长翻倍应使步数翻倍", base * 2f, doubled, 0.5f)
        // 但每步的跳变会减半
        val j1 = FlowingLightFrames.alphaJumpPerStep(refreshHz = 60f, durationMs = 700f)
        val j2 = FlowingLightFrames.alphaJumpPerStep(refreshHz = 60f, durationMs = 1400f)
        assertEquals("时长翻倍应使每步跳变减半", j1 / 2f, j2, 0.001f)
    }
}