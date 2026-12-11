/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.model

/**
 * 设备振动能力（v1.19.63 新增）。
 *
 * ## ⚠️ 振幅 100 不等于主观强度相同
 *
 * 不同设备的振动马达差异极大：转子马达（ERM）与线性马达（LRA）的
 * 100/255 主观强度可能相差数倍，同一马达在不同频率上的响应也不同。
 * 所以本类只是**能力声明**，不是强度校准表 —— 真正的强度感受只能靠
 * 真机调试，不能靠一个固定数值假装统一。
 *
 * @property hasVibrator 设备是否有振动器
 * @property hasAmplitudeControl 是否支持振幅控制（`Vibrator.hasAmplitudeControl()`）
 * @property supportsEnvelopeEffects 是否支持 Android 16 的 Envelope 触感
 * @property supportedFrequencyRange 支持的频率范围（Hz）；null = 无法查询
 * @property maxAmplitude 最大振幅（通常 255）；不支持振幅控制时为 0
 */
data class VibratorCapabilities(
    val hasVibrator: Boolean,
    val hasAmplitudeControl: Boolean,
    val supportsEnvelopeEffects: Boolean,
    val supportedFrequencyRange: ClosedFloatingPointRange<Float>?,
    val maxAmplitude: Int,
) {
    companion object {
        /** 完全没有振动能力（模拟器、极少数设备）。 */
        val NONE = VibratorCapabilities(
            hasVibrator = false,
            hasAmplitudeControl = false,
            supportsEnvelopeEffects = false,
            supportedFrequencyRange = null,
            maxAmplitude = 0,
        )
    }
}