/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 交叉淡化状态机的测试（v1.19.210）。
 *
 * ## 背景：这段逻辑写了三版都没生效过
 *
 * v1.19.34 就实现了 500ms 交叉淡化，但用户一直觉得"切歌很突兀"。
 * 到 v1.19.210 才查出根因：淡化状态挂在 `FlowingLightFrames` 实例上，
 * 而那个实例每次换封面都被 `remember(current, ...)` 重建 ——
 * 状态全部归零，`onCoverChanged()` 一次都走不到淡化分支。
 *
 * 也就是说：**这段代码从来没有被执行过**，包括它自己的正确性。
 *
 * 所以这里的测试不是"配套"，而是它第一次被真正验证。
 */
class CrossFadeStateTest {

    /**
     * 测试自己的时长常量。
     *
     * 刻意**不复用** `FlowingLightFrames.FADE_DURATION_MS`：
     * 这样状态机的正确性不随产品调时长而变 —— 500 改 700 时，
     * 这些断言仍然验证"中点=一半""到点=结束"这些**语义**，
     * 而不是某个具体毫秒数。
     *
     * 产品值另有它的断言（见最后一条）。
     */
    private val DUR = 500f

    /**
     * ⭐⭐ 核心：请求后第一帧就该是 0f（旧画面全显）。
     *
     * 若实现把"请求"和"开始计时"分成两帧处理，第一帧会短暂显示
     * `progress = 1`（新画面全显）再跳回 0 —— 观感是"闪一下"。
     * 这正是 `advance` 内部"先消费 pending 再算进度"要保证的。
     */
    @Test
    fun `request immediately yields zero progress`() {
        val s = CrossFadeState()
        assertEquals("初始应无淡化", 1f, s.progress, 0.001f)

        s.request()
        val finished = s.advance(nowMs = 1_000L, durationMs = DUR)

        assertEquals("请求后第一帧必须是 0（旧画面全显）", 0f, s.progress, 0.001f)
        assertFalse("第一帧当然还没结束", finished)
        assertTrue("应处于淡化中", s.isFading)
    }

    /**
     * ⭐⭐ 时长必须是真的 500ms —— 中点处进度应为 0.5。
     *
     * 这条防的是"时长写错"（比如把 `FADE_DURATION_MS` 的单位搞混成秒）。
     * 那种错误在真机上只表现为"太快/太慢"，很难判断，但一测就出来。
     */
    @Test
    fun `halfway is half progress`() {
        val s = CrossFadeState()
        s.request()
        s.advance(nowMs = 0L, durationMs = DUR)      // 启动，progress=0
        s.advance(nowMs = 250L, durationMs = DUR)    // 250ms 后
        assertEquals("250ms 应是一半", 0.5f, s.progress, 0.001f)
    }

    /** 到点必须结束，并**恰好**返回一次 true（调用方据此释放旧画面）。 */
    @Test
    fun `reaching duration finishes exactly once`() {
        val s = CrossFadeState()
        s.request()
        s.advance(nowMs = 0L, durationMs = DUR)

        val atEnd = s.advance(nowMs = 500L, durationMs = DUR)
        assertTrue("刚好到时长应结束", atEnd)
        assertEquals("结束时进度为 1", 1f, s.progress, 0.001f)
        assertFalse("结束后不再淡化", s.isFading)

        // ⭐ 再推进一次必须是 false —— 否则调用方每帧都会去清 previous
        // （虽然清 null 无害，但语义不对；而且若将来 previous 换成别的
        //  「结束动作」，重复触发就是 bug）
        val again = s.advance(nowMs = 600L, durationMs = DUR)
        assertFalse("结束后不得重复报告", again)
    }

    /**
     * ⭐ 超过时长也应当结束（不能只在"恰好等于"时才结束）。
     *
     * 合成是 24fps（42ms 一帧），500ms 通常落在两帧之间 ——
     * 实际到达的 now 几乎不会正好等于 500。若判据写成 `== duration`，
     * 淡化就永远结束不了，`previous` 会一直留着（泄漏 + 永远淡化）。
     */
    @Test
    fun `overshooting duration also finishes`() {
        val s = CrossFadeState()
        s.request()
        s.advance(nowMs = 0L, durationMs = DUR)
        val done = s.advance(nowMs = 42L * 12, durationMs = DUR)   // 504ms
        assertTrue("超出时长必须结束", done)
        assertEquals(1f, s.progress, 0.001f)
    }

    /**
     * ⭐⭐ 快速连续切歌：第二次请求必须**重置**，不能排队。
     *
     * 用户快速连按下一首时，若淡化排队，画面会停留在"半旧半新"更久。
     * 重置的语义是"从当前这一帧重新开始淡化"，观感更利落。
     */
    @Test
    fun `second request restarts instead of queuing`() {
        val s = CrossFadeState()
        s.request()
        s.advance(nowMs = 0L, durationMs = DUR)
        s.advance(nowMs = 400L, durationMs = DUR)
        assertTrue("此时应已淡到 0.8", s.progress > 0.7f)

        // 又来一次换封面
        s.request()
        s.advance(nowMs = 420L, durationMs = DUR)
        assertEquals("重新请求后必须回到 0", 0f, s.progress, 0.001f)
        assertTrue("并且仍在淡化中", s.isFading)
    }

    /**
     * 时间倒流（t < 0）时进度按 0 处理，不能变负。
     *
     * 负进度会让旧画面 alpha = 1 - progress > 1，被 clamp 之后
     * 与"刚开始淡化"一样；但若不 clamp，某些实现会算出异常值。
     * 这里的时钟是 `elapsedRealtime()`，正常不会倒流 ——
     * 但把判据写死，避免将来换成别的时钟源时静默出错。
     */
    @Test
    fun `backwards time clamps to zero`() {
        val s = CrossFadeState()
        s.request()
        s.advance(nowMs = 1_000L, durationMs = DUR)
        // 假装时钟回拨
        s.advance(nowMs = 500L, durationMs = DUR)
        assertEquals("时间倒流时进度应为 0，不能是负数", 0f, s.progress, 0.001f)
    }

    /**
     * `finish()` 立即结束（用于主题/尺寸变化导致整体重建）。
     *
     * 完成后必须是"无淡化"状态：进度 1、非淡化中。
     */
    @Test
    fun `finish jumps to done`() {
        val s = CrossFadeState()
        s.request()
        s.advance(nowMs = 0L, durationMs = DUR)
        s.advance(nowMs = 100L, durationMs = DUR)
        assertTrue(s.isFading)

        s.finish()
        assertEquals(1f, s.progress, 0.001f)
        assertFalse(s.isFading)
    }

    /**
     * ⭐ 没有请求时，`advance` 必须是**纯空转**。
     *
     * 合成循环每帧都调 `advance`（24fps）。若空闲时它有任何副作用
     * （比如把 progress 改成 0），正常播放时画面就会莫名淡化。
     */
    @Test
    fun `advance without request does nothing`() {
        val s = CrossFadeState()
        repeat(10) {
            val done = s.advance(nowMs = it * 42L, durationMs = DUR)
            assertFalse("无请求时不该报告结束", done)
        }
        assertEquals("无请求时进度应恒为 1", 1f, s.progress, 0.001f)
        assertFalse(s.isFading)
    }

    /**
     * 产品时长的合理性。
     *
     * 这条**不**验证某个精确值（那是产品决策，会随观感调整），
     * 只拦住两端明显错误：
     * - 太小（< 200ms）：整屏背景过渡会像硬切，用户看不出在淡
     * - 太大（> 1200ms）：淡化期间要同时绘制两张全屏图，过长会拖累帧率
     *
     * 500 → 700 就是因为用户反馈"有点快"（v1.19.211）。
     */
    @Test
    fun `production duration is in a sane range`() {
        val d = FlowingLightFrames.FADE_DURATION_MS
        assertTrue("整屏背景过渡不应短于 200ms（实际 $d）", d >= 200f)
        assertTrue("不应长于 1200ms（淡化期间双层全屏绘制，过久拖帧率）", d <= 1200f)
    }
}
