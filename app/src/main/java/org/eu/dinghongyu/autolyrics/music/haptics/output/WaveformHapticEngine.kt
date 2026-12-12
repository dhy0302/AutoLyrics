/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.output

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import org.eu.dinghongyu.autolyrics.music.haptics.model.MusicHapticEvent
import org.eu.dinghongyu.autolyrics.music.haptics.model.VibratorCapabilities

/**
 * 传统波形触感输出（v1.19.63 新增）。
 *
 * 用 `VibrationEffect.createOneShot`（API 26+）输出单次振动。
 * 这是**所有设备都必须能工作**的兜底方案，规格明确要求
 * 「传统振动方案必须可以在不支持高级触感的设备上正常工作」。
 *
 * ## 能力查询
 *
 * Android 12（API 31）起 `VibratorManager.defaultVibrator` 是正确取法；
 * 更早版本用 `getSystemService(Vibrator)`。这里两个分支都处理。
 *
 * ## 异常处理
 *
 * 规格第 10 条：「不能因振动接口异常导致整个音频分析服务崩溃」。
 * 所以 [play] 内部捕获所有异常并记入 [lastError]，**不向上抛**。
 * 注意这里捕获 `Throwable` 是刻意的例外——振动是纯输出副作用，
 * 失败不应影响分析；但仍记录错误供诊断页显示，不静默吞掉。
 */
class WaveformHapticEngine(context: Context) : HapticOutputEngine {

    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(VibratorManager::class.java)
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
    }.getOrNull()

    /** 设备能力快照。 */
    val capabilities: VibratorCapabilities = runCatching {
        val v = vibrator ?: return@runCatching VibratorCapabilities.NONE
        if (!v.hasVibrator()) return@runCatching VibratorCapabilities.NONE
        val amp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.hasAmplitudeControl()
        } else {
            false
        }
        VibratorCapabilities(
            hasVibrator = true,
            hasAmplitudeControl = amp,
            supportsEnvelopeEffects = false, // 由 EnvelopeHapticEngine 判断
            supportedFrequencyRange = null,
            maxAmplitude = if (amp) 255 else 0,
        )
    }.getOrDefault(VibratorCapabilities.NONE)

    /** 最近一次异常信息，供诊断页显示；null 表示无错误。 */
    @Volatile
    var lastError: String? = null
        private set

    /**
     * v1.19.65：诊断用——最近一次实际下发的参数。
     *
     * 用户反馈「点测试振动完全没反应」，但代码路径看起来是对的。
     * 把 duration/amplitude 记下来，配着错误信息就能判断是
     * 「根本没调用到」「参数非法被系统丢弃」还是「调用了但硬件不响应」。
     */
    @Volatile
    var lastPlayedSummary: String? = null
        private set

    override val displayName: String = "Waveform"

    override fun play(event: MusicHapticEvent) {
        val v = vibrator ?: return
        if (!capabilities.hasVibrator) return

        try {
            val duration = event.durationMs.coerceIn(8L, 120L)
            val amplitude = if (capabilities.hasAmplitudeControl) {
                (event.intensity.coerceIn(0f, 1f) * capabilities.maxAmplitude)
                    .toInt().coerceIn(1, 255)
            } else {
                // 不支持振幅控制时，只能给默认振幅（255）。
                // 此时「强度档位」在观感上无效——这是设备限制，
                // 界面上说明即可，不要伪造出调幅效果。
                VibrationEffect.DEFAULT_AMPLITUDE
            }
            val effect = VibrationEffect.createOneShot(duration, amplitude)
            v.vibrate(effect)
            lastPlayedSummary = "oneShot ${duration}ms amp=$amplitude (max=${capabilities.maxAmplitude})"
            lastError = null
        } catch (t: Throwable) {
            // 刻意捕获 Throwable：振动失败绝不能影响音频分析。
            lastError = t.javaClass.simpleName + ": " + (t.message ?: "")
        }
    }

    override fun cancel() {
        try {
            vibrator?.cancel()
        } catch (_: Throwable) {
            // 取消失败无需上报
        }
    }

    override fun release() {
        cancel()
    }
}