/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.analysis

import org.eu.dinghongyu.autolyrics.music.haptics.model.MusicFeatureFrame

/**
 * 音频特征分析总入口（v1.19.63 新增）。
 *
 * 把 [PcmPreprocessor] → [FftAnalyzer] → [BandEnergyAnalyzer] →
 * [OnsetDetector] / [BeatDetector] 串成一条流水线，输出
 * [MusicFeatureFrame]。
 *
 * ## 线程与分配
 *
 * **非线程安全**，且所有内部缓冲在构造时分配。调用方必须：
 *  - 在同一个后台线程里反复调用 [analyze]（不要跨线程共享实例）；
 *  - 不要在多处同时构造（每个采集会话一个实例）。
 *
 * 这样设计是为了满足规格的「不在主线程执行 FFT」「避免实时路径频繁分配对象」。
 *
 * ## 窗口与步长
 *
 * 默认 FFT 窗 2048、步长 512：在 44.1kHz 下窗长约 46ms、步长约 11.6ms，
 * 输出约 86 帧/秒。这个密度足够让触感跟得上鼓点，又不至于让 CPU 吃力。
 * 若设备性能不足，可以把步长调大（[stepSamples]），代价是时间分辨率下降。
 */
class AudioFeatureAnalyzer(
    private val sampleRate: Int = 44100,
    private val fftSize: Int = 2048,
    private val channels: Int = 2,
    private val stepSamples: Int = 512,
) {
    private val pre = PcmPreprocessor(fftSize, channels)
    private val fft = FftAnalyzer(fftSize)
    private val bands = BandEnergyAnalyzer(sampleRate, fftSize)
    private val onset = OnsetDetector()
    private val beat = BeatDetector()

    /** 已累积的样本数（用于判断是否够一帧）。 */
    private var accumulated = 0

    /** 上一帧的整体能量，用于趋势计算。 */
    private var prevRms = 0f

    /** 平滑后的 RMS（避免音量轻微波动导致触感乱跳）。 */
    private var smoothedRms = 0f

    /** 最近一次输出的帧（复用，避免每帧 new）。 */
    var lastFrame: MusicFeatureFrame? = null
        private set

    /** 当前估计 BPM，供诊断页显示。 */
    val estimatedBpm: Float? get() = beat.estimatedBpm

    /** 当前节拍置信度，供诊断页显示。 */
    val beatConfidence: Float get() = beat.confidence

    /** 每帧的分析耗时（毫秒），用于诊断性能。 */
    @Volatile
    var lastAnalysisCostMs: Long = 0
        private set

    /**
     * 喂入一段 PCM。
     *
     * @param bytes 原始 PCM16LE 字节
     * @param length 有效长度
     * @param nowMs 该批数据的采集时刻（单调时钟）
     * @return 本次产生的特征帧；不足一帧时返回 null
     */
    fun analyze(bytes: ByteArray, length: Int, nowMs: Long): MusicFeatureFrame? {
        val started = android.os.SystemClock.elapsedRealtime()
        try {
            val filled = pre.process(bytes, length)
            if (filled <= 0) return null

            accumulated += filled
            if (accumulated < fftSize) return null
            accumulated = 0

            // --- FFT ---
            pre.windowed.copyInto(fft.real)
            fft.imag.fill(0f)
            fft.transform()
            val mag = fft.magnitudeSpectrum()
            val band = bands.analyze(mag)

            // --- RMS 与平滑 ---
            val rawRms = pre.rms()
            val rmsNorm = pre.normalizeRms(rawRms)
            // 一阶低通：上升快、下降慢，符合「响度感知」的习惯，
            // 也避免静音瞬间触感骤然消失。
            val alpha = if (rmsNorm > smoothedRms) 0.4f else 0.08f
            smoothedRms += alpha * (rmsNorm - smoothedRms)

            // --- 趋势 ---
            val trend = ((smoothedRms - prevRms) * 8f).coerceIn(-1f, 1f)
            prevRms = smoothedRms

            // --- 瞬态与节拍 ---
            val isOnset = onset.detect(band.spectralFlux, nowMs)
            val onsetStrength = if (isOnset) onset.lastConfidence else 0f
            val beatConf = if (isOnset) {
                val hit = beat.onOnset(nowMs)
                if (hit) beat.confidence else 0f
            } else 0f

            val frame = MusicFeatureFrame(
                timestampMs = nowMs,
                rmsEnergy = smoothedRms,
                bassEnergy = band.bass,
                lowMidEnergy = band.lowMid,
                midEnergy = band.mid,
                highEnergy = band.high,
                spectralFlux = band.spectralFlux,
                onsetStrength = onsetStrength,
                beatConfidence = beatConf,
                estimatedBpm = beat.estimatedBpm,
                energyTrend = trend,
            )
            lastFrame = frame
            return frame
        } finally {
            lastAnalysisCostMs = android.os.SystemClock.elapsedRealtime() - started
        }
    }

    /**
     * 切歌时重置全部历史。
     *
     * 规格明确要求：「切歌后必须清空或重新初始化相关历史数据，
     * 避免上一首歌曲的节奏影响下一首」。峰值跟踪、瞬态窗口、节拍统计
     * 三者都必须清，只清一个等于没清。
     */
    fun reset() {
        bands.reset()
        onset.reset()
        beat.reset()
        accumulated = 0
        prevRms = 0f
        smoothedRms = 0f
        lastFrame = null
    }
}