/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.model

/**
 * 一帧音乐特征（v1.19.63 新增）。
 *
 * ## 这是「可捕获混音」的特征，不是分轨
 *
 * [AudioPlaybackCapture][android.media.AudioPlaybackCaptureConfiguration] 给出的是
 * **符合条件应用的混音结果**，里面人声、鼓、贝斯、吉他全都叠在一起。
 * 因此本类里的 `bassEnergy` 只能叫「低频能量」，**不能**宣称是「贝斯轨能量」；
 * `beatConfidence` 也只能是「节拍置信度」，不是「已识别鼓点」。
 *
 * ## 归一化约定
 *
 * 除 [estimatedBpm]（真实 BPM 数值）与 [timestampMs]（时间）外，
 * 其余字段一律归一到 **0.0 ~ 1.0**。这样下游映射不需要知道 DSP 内部量纲，
 * 换采样率或改窗口长度都不影响映射表。
 *
 * ## 时间基准
 *
 * [timestampMs] 用**单调时钟**（`SystemClock.elapsedRealtime()`）而非墙上时钟：
 * 墙上时钟会被 NTP 校时、用户改时间、时区切换扰动，用来做节拍调度会出现
 * 「突然快进几秒」这种荒谬现象。
 *
 * @property timestampMs 采集时刻，单调时钟毫秒
 * @property rmsEnergy 整帧 RMS 能量，0~1
 * @property bassEnergy 低频段（约 20~150 Hz）能量，0~1
 * @property lowMidEnergy 低中频段（约 150~500 Hz）能量，0~1
 * @property midEnergy 中频段（约 500~2000 Hz）能量，0~1
 * @property highEnergy 高频段（约 2000~10000 Hz）能量，0~1
 * @property spectralFlux 全频段频谱通量（帧间变化量），0~1
 * @property bassFlux 仅低频段频谱通量，0~1；节拍检测应优先用它
 * @property onsetStrength 瞬态（onset）强度，0~1
 * @property beatConfidence 本次判定为节拍的置信度，0~1；低置信度时不应驱动规律振动
 * @property estimatedBpm 估计 BPM；null 表示**当前不足以估计**（不要编造数值）
 * @property energyTrend 能量趋势，-1（快速下降）~ +1（快速上升）
 */
data class MusicFeatureFrame(
    val timestampMs: Long,
    val rmsEnergy: Float,
    val bassEnergy: Float,
    val lowMidEnergy: Float,
    val midEnergy: Float,
    val highEnergy: Float,
    val spectralFlux: Float,
    /**
     * v1.19.65：仅低频段的谱通量。
     *
     * 与 [spectralFlux] 的区别：后者是全频段，会被人声/齿音/镲片主导。
     * 用户实测「抖音有声音但触感没规律」就是因为用全频段通量做节拍检测，
     * 口播视频里检出的全是说话音节，构不成节拍。
     *
     * 低频通量只反映 20~150Hz 的能量突增，那基本就是底鼓。
     */
    val bassFlux: Float,
    val onsetStrength: Float,
    val beatConfidence: Float,
    val estimatedBpm: Float?,
    val energyTrend: Float,
)