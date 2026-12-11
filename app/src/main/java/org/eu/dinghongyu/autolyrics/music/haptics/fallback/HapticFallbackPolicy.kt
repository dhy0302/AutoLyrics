/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.fallback

import android.content.Context
import org.eu.dinghongyu.autolyrics.music.haptics.model.MusicHapticEvent
import org.eu.dinghongyu.autolyrics.music.haptics.output.EnvelopeHapticEngine
import org.eu.dinghongyu.autolyrics.music.haptics.output.HapticOutputEngine
import org.eu.dinghongyu.autolyrics.music.haptics.output.WaveformHapticEngine

/**
 * 触感输出降级策略（v1.19.63 新增）。
 *
 * ## 选择顺序
 *
 * 1. 设备支持 Envelope（API 36+ 且系统声明支持）→ 用 [EnvelopeHapticEngine]
 * 2. 否则 → [WaveformHapticEngine]
 * 3. 连振动器都没有 → 输出为空操作（但不崩，界面显示「无振动能力」）
 *
 * ## 运行中降级
 *
 * Envelope 可能在**第一次真正播放时**才失败（`areEnvelopeEffectsSupported()`
 * 返回 true 但马达仍拒绝）。此时自动切到 Waveform 并**记住这个决定**，
 * 不再每次尝试 —— 否则每个事件都要先失败一次，观感是「前几下没反应」。
 */
class HapticFallbackPolicy(context: Context) {

    private val envelope = EnvelopeHapticEngine(context)
    private val waveform = WaveformHapticEngine(context)

    /** 是否已经决定不用 Envelope（运行中降级过）。 */
    @Volatile
    private var envelopeDisabled = false

    /** 当前实际使用的引擎。 */
    val activeEngine: HapticOutputEngine
        get() = if (envelope.isUsable && !envelopeDisabled) envelope else waveform

    /** 当前输出模式的显示名（诊断页用）。 */
    val activeModeName: String
        get() = when {
            !waveform.capabilities.hasVibrator -> "No vibrator"
            envelope.isUsable && !envelopeDisabled -> "Fine waveform"
            else -> "Waveform"
        }

    /** 设备能力（以 waveform 引擎的查询为准，两者取同一个 Vibrator）。 */
    val capabilities get() = waveform.capabilities

    /** 是否发生过降级（诊断页可提示原因）。 */
    val degradedFromEnvelope: Boolean
        get() = envelopeDisabled

    /**
     * 输出一个事件。
     *
     * 若 Envelope 播放失败，自动降级到 Waveform 并用同一事件重试一次。
     */
    fun play(event: MusicHapticEvent) {
        val engine = activeEngine
        engine.play(event)

        if (engine === envelope) {
            val err = envelope.lastError
            if (err != null) {
                // Envelope 实际不可用：记住并立刻用 Waveform 重放这一次，
                // 避免用户感觉「这一下漏了」。
                envelopeDisabled = true
                waveform.play(event)
            }
        }
    }

    /** 取消所有待执行触感。 */
    fun cancel() {
        envelope.cancel()
        waveform.cancel()
    }

    /** 释放资源。 */
    fun release() {
        envelope.release()
        waveform.release()
    }
}