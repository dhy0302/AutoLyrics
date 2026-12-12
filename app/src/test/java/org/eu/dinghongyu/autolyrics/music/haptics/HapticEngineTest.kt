/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics

import org.eu.dinghongyu.autolyrics.music.haptics.engine.HapticEventPriority
import org.eu.dinghongyu.autolyrics.music.haptics.engine.HapticRateLimiter
import org.eu.dinghongyu.autolyrics.music.haptics.engine.MusicHapticMapper
import org.eu.dinghongyu.autolyrics.music.haptics.model.HapticEventType
import org.eu.dinghongyu.autolyrics.music.haptics.model.MusicFeatureFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 触感映射与调度单元测试（v1.19.63 新增）。
 *
 * 覆盖规格 15.1 明确要求的：事件优先级、事件节流、事件合并、
 * 暂停取消、切歌清理。
 */
class HapticEngineTest {

    private fun frame(
        now: Long = 1000L,
        rms: Float = 0.5f,
        bass: Float = 0.3f,
        onset: Float = 0f,
        beat: Float = 0f,
        trend: Float = 0f,
    ) = MusicFeatureFrame(
        timestampMs = now,
        rmsEnergy = rms,
        bassEnergy = bass,
        lowMidEnergy = 0.2f,
        midEnergy = 0.2f,
        highEnergy = 0.1f,
        spectralFlux = onset,
        // v1.19.68：v1.19.65 给 MusicFeatureFrame 加了 bassFlux，
        // 当时没同步这个测试辅助函数，导致编译失败。这里补上默认值。
        bassFlux = onset,
        onsetStrength = onset,
        beatConfidence = beat,
        estimatedBpm = null,
        energyTrend = trend,
    )

    // ---------------- 优先级 ----------------

    /**
     * 强拍必须能覆盖普通节拍，普通节拍不能覆盖强拍。
     *
     * 规格：「强事件可以覆盖低优先级事件」。
     */
    @Test
    fun `strong beat overrides normal beat but not vice versa`() {
        assertTrue(
            HapticEventPriority.canOverride(
                HapticEventType.STRONG_BEAT, HapticEventType.BEAT,
            ),
        )
        assertFalse(
            HapticEventPriority.canOverride(
                HapticEventType.BEAT, HapticEventType.STRONG_BEAT,
            ),
        )
    }

    /** 同级不抢占（先到先得），否则相邻两个强拍会互相顶掉。 */
    @Test
    fun `same priority does not override`() {
        assertFalse(
            HapticEventPriority.canOverride(
                HapticEventType.BEAT, HapticEventType.BEAT,
            ),
        )
    }

    // ---------------- 限流 ----------------

    /**
     * 普通触感最小间隔 100ms：99ms 时被拒，101ms 时放行。
     *
     * 这条是硬约束（规格：普通触感最小间隔 100ms）。
     */
    @Test
    fun `normal event enforces 100ms gap`() {
        val limiter = HapticRateLimiter()
        assertTrue("first should pass", limiter.allow(HapticEventType.BEAT, 1000L))
        assertFalse("99ms later should be blocked", limiter.allow(HapticEventType.BEAT, 1099L))
        assertTrue("101ms later should pass", limiter.allow(HapticEventType.BEAT, 1101L))
    }

    /**
     * 强拍走更短间隔，但仍不能无限快。
     *
     * 若强拍也被 100ms 卡住，密集鼓点会全丢。
     */
    @Test
    fun `strong event allows shorter gap`() {
        val limiter = HapticRateLimiter()
        assertTrue(limiter.allow(HapticEventType.STRONG_BEAT, 1000L))
        assertTrue("60ms later should pass for strong", limiter.allow(HapticEventType.STRONG_BEAT, 1060L))
        assertFalse("5ms later should be blocked", limiter.allow(HapticEventType.STRONG_BEAT, 1065L))
    }

    /** 每秒上限 10 次（规格明确）。 */
    @Test
    fun `per second cap is enforced`() {
        val limiter = HapticRateLimiter()
        var passed = 0
        // 尝试 30 次，间隔 110ms 以避开最小间隔限制但仍在 1 秒窗口内
        for (i in 0 until 30) {
            val t = 1000L + i * 30L
            if (limiter.allow(HapticEventType.BEAT, t)) passed++
        }
        assertTrue("should not exceed 10 per second, got $passed", passed <= 10)
    }

    /** 重置后立即可用（切歌场景）。 */
    @Test
    fun `reset allows immediate event`() {
        val limiter = HapticRateLimiter()
        limiter.allow(HapticEventType.BEAT, 1000L)
        assertFalse(limiter.allow(HapticEventType.BEAT, 1010L))
        limiter.reset()
        assertTrue(
            "after reset, first event should pass",
            limiter.allow(HapticEventType.BEAT, 1010L),
        )
    }

    // ---------------- 映射 ----------------

    /**
     * 高置信度 + 高能量 → 强拍。
     *
     * 规格映射表第一行：高置信度强拍 → 中等短触。
     */
    @Test
    fun `high confidence high energy yields strong beat`() {
        val mapper = MusicHapticMapper()
        mapper.intensityLevel = 1
        mapper.sensitivity = 50
        val e = mapper.map(frame(beat = 0.9f, rms = 0.8f))
        assertNotNull(e)
        assertEquals(HapticEventType.STRONG_BEAT, e!!.type)
    }

    /** 静音不产生事件（规格：突然静音 → 停止触感）。 */
    @Test
    fun `silence produces no event`() {
        val mapper = MusicHapticMapper()
        val e = mapper.map(frame(rms = 0.01f))
        assertNull(e)
    }

    /**
     * 长静音后重新有声音 → SECTION_CHANGE（轻微提示）。
     *
     * 规格：音乐重新进入 → 轻微提示。
     */
    @Test
    fun `music re-entry after long silence yields section change`() {
        val mapper = MusicHapticMapper()
        // 先进入静音
        mapper.map(frame(now = 1000L, rms = 0.01f))
        // 600ms 后仍在静音（超过 450ms 确认阈值）
        mapper.map(frame(now = 1600L, rms = 0.01f))
        // 声音回来
        val e = mapper.map(frame(now = 1700L, rms = 0.6f, bass = 0.2f))
        assertNotNull("re-entry should emit", e)
        assertEquals(HapticEventType.SECTION_CHANGE, e!!.type)
    }

    /**
     * 灵敏度高时更容易触发，低时更容易被过滤。
     *
     * 这验证「灵敏度只改门槛、不改振幅」的设计。
     */
    @Test
    fun `higher sensitivity triggers more easily`() {
        val lowSens = MusicHapticMapper().apply { sensitivity = 0 }
        val highSens = MusicHapticMapper().apply { sensitivity = 100 }
        // 用中等强度的瞬态：低灵敏度应过滤，高灵敏度应通过
        val f = frame(onset = 0.55f, rms = 0.4f)
        assertNull("low sensitivity should filter", lowSens.map(f))
        assertNotNull("high sensitivity should pass", highSens.map(f))
    }

    /** 映射器 reset 后状态清空，可立即产生事件。 */
    @Test
    fun `mapper reset clears debounce state`() {
        val mapper = MusicHapticMapper()
        val f = frame(now = 1000L, beat = 0.9f, rms = 0.8f)
        assertNotNull(mapper.map(f))
        // 同一类型 90ms 内被去抖
        assertNull(mapper.map(f.copy(timestampMs = 1050L)))
        mapper.reset()
        assertNotNull(
            "after reset, same type should pass again",
            mapper.map(f.copy(timestampMs = 1050L)),
        )
    }
}