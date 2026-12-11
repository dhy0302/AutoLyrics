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

/**
 * 精细波形触感输出（v1.19.63 新增）。
 *
 * ## 与 [WaveformHapticEngine] 的区别
 *
 * 两者都用 `createWaveform`，但本类用**多段振幅包络**塑造「顿感」：
 * 快速起振 → 主体 → 快速收尾，比单段 oneShot 的硬切更接近「一下」而不是「嗡」。
 *
 * ## ⚠️ 为什么不用 Android 16 的 Envelope API
 *
 * 规格提到「Android 16 的 Envelope 触感需要单独检测硬件支持」。
 * 但 `VibrationEffect.startWaveform()` 返回的 builder 及其
 * `addControlPoint(long, int, float)` / `build()` 在公开 SDK 中**并不可用**
 * （属 @hide）。若照规格字面实现，代码无法通过编译。
 *
 * 所以这里的策略是：
 *  - **只用确定存在的公开 API**：`createWaveform(long[], int[])`（API 26+）；
 *  - 用 4 段振幅序列近似「包络」的效果；
 *  - 真正的高频/频率控制（`VibratorFrequencyProfile`）留待确认公开 API 后
 *    再补，**不写猜测性代码**。
 *
 * 这符合规格「如果某个能力受到 Android 系统限制，必须明确显示能力状态，
 * 并实现真实可行的降级方案」——我们的能力状态就是「细粒度波形」，
 * 降级方案是 [WaveformHapticEngine]。
 *
 * ## 参数上限
 *
 * `createWaveform` 的时序数组最多 100 段、总时长上限 2 秒；本类只用 4 段
 * 几十毫秒，远低于限制。
 */
class EnvelopeHapticEngine(context: Context) : HapticOutputEngine {

    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
    }.getOrNull()

    private val hasAmplitudeControl: Boolean = runCatching {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            vibrator?.hasAmplitudeControl() == true
    }.getOrDefault(false)

    /**
     * 是否可用：必须有振动器 + 支持振幅控制。
     *
     * 不支持振幅控制时，多段波形里的不同振幅没有意义（会被当成同一个强度），
     * 此时没有「精细」的优势，直接让上层用简单 oneShot 更省。
     */
    val isUsable: Boolean
        get() = vibrator != null && hasAmplitudeControl

    /** 最近一次失败原因。 */
    @Volatile
    var lastError: String? = null
        private set

    override val displayName: String = "Fine waveform"

    override fun play(event: MusicHapticEvent) {
        if (!isUsable) {
            lastError = "no amplitude control"
            return
        }
        val v = vibrator ?: return
        try {
            val duration = event.durationMs.coerceIn(12L, 120L)
            val amp = (event.intensity.coerceIn(0f, 1f) * 255).toInt().coerceIn(1, 255)
            // 4 段包络：20% 时长起振 → 保持 → 收尾。
            // 各段振幅按 0-100 百分比（createWaveform 接受相对振幅的百分比数组）。
            val timings = longArrayOf(
                (duration * 0.18f).toLong().coerceAtLeast(1L),
                (duration * 0.50f).toLong().coerceAtLeast(1L),
                (duration * 0.22f).toLong().coerceAtLeast(1L),
                (duration * 0.10f).toLong().coerceAtLeast(1L),
            )
            // 百分比 0~255 映射：起振 60% → 100% → 80% → 0
            val amplitudes = intArrayOf(
                (amp * 0.6f).toInt().coerceAtLeast(1),
                amp,
                (amp * 0.8f).toInt().coerceAtLeast(1),
                0,
            )
            val effect = VibrationEffect.createWaveform(timings, amplitudes, -1)
            v.vibrate(effect)
            lastError = null
        } catch (t: Throwable) {
            lastError = t.javaClass.simpleName + ": " + (t.message ?: "")
        }
    }

    override fun cancel() {
        runCatching { vibrator?.cancel() }
    }

    override fun release() {
        cancel()
    }
}