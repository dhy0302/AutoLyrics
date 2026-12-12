/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.analysis

import kotlin.math.max
import kotlin.math.min

/**
 * 频段能量分析（v1.19.63 新增）。
 *
 * 把 FFT 幅度谱按频率区间汇总成 4 个频段的能量，并归一化到 0~1。
 *
 * ## 频段划分与「不能宣称的内容」
 *
 * | 频段 | 范围 | 能说明什么 | **不能**说明什么 |
 * | --- | --- | --- | --- |
 * | 低频 | 20~150 Hz | 有强烈低频冲击 | 不是「识别出了底鼓」 |
 * | 低中频 | 150~500 Hz | 有低中频厚度 | 不是「贝斯轨」 |
 * | 中频 | 500~2000 Hz | 人声/吉他/钢琴的主要区域 | 不是「人声识别」 |
 * | 高频 | 2000~10000 Hz | 镲片、齿音、空气感 | 不是「镲片识别」 |
 *
 * `AudioPlaybackCapture` 给的是混音，任何「分轨识别」的宣称都是假的。
 * 这些频段只能作为触感的粗略依据。
 *
 * ## 频率上限与 Nyquist
 *
 * 高频上限要按实际采样率截断：44.1kHz 的 Nyquist 是 22050Hz，
 * 若硬写 10000Hz 没问题；但若采样率降到 16kHz（Nyquist 8000），
 * 请求 2000~10000Hz 就会越界。
 */
class BandEnergyAnalyzer(
    private val sampleRate: Int,
    private val fftSize: Int,
) {
    private val binCount = fftSize / 2

    /** 每 Hz 对应的 bin 索引跨度。 */
    private val hzPerBin = sampleRate.toFloat() / fftSize

    /** 实际可分析的最高频率（Nyquist）。 */
    private val nyquist = sampleRate / 2f

    /** 各频段的 bin 区间，构造时算好避免每帧重复计算。 */
    private val bassRange = binRange(20f, 150f)
    private val lowMidRange = binRange(150f, 500f)
    private val midRange = binRange(500f, 2000f)
    private val highRange = binRange(2000f, 10000f)

    /**
     * 把频率区间换算成 bin 索引区间，并夹到 [0, binCount)。
     *
     * 若某频段完全超出 Nyquist（如低采样率下的 2k~10k），
     * 返回空区间（start == end），对应能量恒为 0 —— 这比报错更合理，
     * 因为降采样下高频确实不存在，不是错误。
     */
    private fun binRange(loHz: Float, hiHz: Float): IntRange {
        val lo = max(0, (loHz / hzPerBin).toInt())
        val hi = min(binCount - 1, (min(hiHz, nyquist) / hzPerBin).toInt())
        return if (lo > hi) IntRange.EMPTY else lo..hi
    }

    /** 各频段的上一次原始能量，用于计算相对变化（谱通量）。 */
    private var prevBass = 0f
    private var prevLowMid = 0f
    private var prevMid = 0f
    private var prevHigh = 0f

    /** 各频段的归一化基准（自适应峰值跟踪），避免固定阈值不适用。 */
    private var peakBass = 1f
    private var peakLowMid = 1f
    private var peakMid = 1f
    private var peakHigh = 1f
    private var prevSpectrum: FloatArray? = null

    private companion object {
        /** 峰值跟踪的释放系数：缓慢下降，让安静段落也能拿到合理归一化。 */
        const val PEAK_DECAY = 0.9995f

        /** 峰值下限，避免除以接近 0 的数。 */
        const val PEAK_FLOOR = 1e-4f
    }

    /** 一次分析的结果（避免为每个频段单独返回，减少对象分配）。 */
    class BandResult {
        var bass = 0f
        var lowMid = 0f
        var mid = 0f
        var high = 0f

        /** 全频段谱通量（人声、镲片、所有东西都算）。 */
        var spectralFlux = 0f

        /**
         * v1.19.65：**仅低频段**的谱通量。
         *
         * ## 为什么必须单独算
         *
         * 用户实测：抖音有声音时触感在振，但"看不出规律"。原因就是
         * 全频段谱通量被人声、齿音、镲片淹没——口播视频里人声的能量
         * 远大于背景音乐的鼓点，于是瞬态检测检出的全是说话的音节，
         * 根本构不成节拍。
         *
         * 底鼓（kick）的能量集中在 40~120Hz，它的 onset 才是节奏的
         * 物理来源。只看这个频段的通量，就能把人声的干扰排除掉。
         */
        var bassFlux = 0f
    }

    private val result = BandResult()

    /**
     * 从幅度谱计算频段能量。
     *
     * @param magnitude [FftAnalyzer.magnitudeSpectrum] 的结果
     * @return 复用的 [BandResult]（调用方不要长期持有）
     */
    fun analyze(magnitude: FloatArray): BandResult {
        val bassRaw = sumRange(magnitude, bassRange)
        val lowMidRaw = sumRange(magnitude, lowMidRange)
        val midRaw = sumRange(magnitude, midRange)
        val highRaw = sumRange(magnitude, highRange)

        // --- 谱通量：与上一帧逐 bin 的正向差之和 ---
        // 只累加「上升」的部分（正差），因为瞬态的本质是能量突然出现；
        // 衰减段不算瞬态。这是 Spectral Flux 的标准定义。
        //
        // v1.19.65：同时算一份**只在低频段内**的通量（bassFlux）。
        // 全频段通量受人声/镲片主导，用它做节拍检测会被说话声带跑偏；
        // 低频通量才对应底鼓，是节奏的物理来源。
        var flux = 0f
        var bassFlux = 0f
        prevSpectrum?.let { prev ->
            val n = min(magnitude.size, prev.size)
            val bassEnd = min(bassRange.last, n - 1)
            for (i in 0 until n) {
                val d = magnitude[i] - prev[i]
                if (d > 0f) {
                    flux += d
                    if (i <= bassEnd) bassFlux += d
                }
            }
        }
        if (prevSpectrum == null) prevSpectrum = FloatArray(magnitude.size)
        magnitude.copyInto(prevSpectrum!!, 0, 0, min(magnitude.size, prevSpectrum!!.size))

        // --- 自适应归一化 ---
        peakBass = updatePeak(peakBass, bassRaw)
        peakLowMid = updatePeak(peakLowMid, lowMidRaw)
        peakMid = updatePeak(peakMid, midRaw)
        peakHigh = updatePeak(peakHigh, highRaw)

        result.bass = (bassRaw / peakBass).coerceIn(0f, 1f)
        result.lowMid = (lowMidRaw / peakLowMid).coerceIn(0f, 1f)
        result.mid = (midRaw / peakMid).coerceIn(0f, 1f)
        result.high = (highRaw / peakHigh).coerceIn(0f, 1f)

        // 谱通量也用自适应峰值归一化
        val fluxPeak = max(prevFluxPeak * PEAK_DECAY, max(flux, PEAK_FLOOR))
        prevFluxPeak = fluxPeak
        result.spectralFlux = (flux / fluxPeak).coerceIn(0f, 1f)

        // 低频通量独立归一化：它自己有自己的动态范围，
        // 套用全频段的峰值会让它永远显示成很小的值。
        val bassFluxPeak = max(prevBassFluxPeak * PEAK_DECAY, max(bassFlux, PEAK_FLOOR))
        prevBassFluxPeak = bassFluxPeak
        result.bassFlux = (bassFlux / bassFluxPeak).coerceIn(0f, 1f)

        prevBass = bassRaw; prevLowMid = lowMidRaw
        prevMid = midRaw; prevHigh = highRaw

        return result
    }

    private var prevFluxPeak = 1f
    private var prevBassFluxPeak = 1f

    /** 峰值跟踪：遇到更大值立刻抬高，否则缓慢衰减。 */
    private fun updatePeak(peak: Float, current: Float): Float {
        val decayed = peak * PEAK_DECAY
        return max(max(decayed, current), PEAK_FLOOR)
    }

    /** 累加某个 bin 区间的幅度。 */
    private fun sumRange(mag: FloatArray, range: IntRange): Float {
        if (range.isEmpty()) return 0f
        var acc = 0f
        val end = min(range.last, mag.size - 1)
        for (i in range.first..end) acc += mag[i]
        return acc
    }

    /** 重置历史（切歌时必须调用，否则上一首的峰值会压住新歌的归一化）。 */
    fun reset() {
        prevBass = 0f; prevLowMid = 0f; prevMid = 0f; prevHigh = 0f
        peakBass = 1f; peakLowMid = 1f; peakMid = 1f; peakHigh = 1f
        prevFluxPeak = 1f
        prevBassFluxPeak = 1f
        prevSpectrum = null
    }
}