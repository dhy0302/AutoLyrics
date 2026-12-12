/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.analysis

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * PCM 预处理（v1.19.63 新增）。
 *
 * 负责把 AudioRecord 读到的原始字节变成「可以直接喂 FFT 的单声道浮点样本」。
 * 每一步都对应一个具体问题，不是形式化流程：
 *
 * 1. **PCM16 解码**：AudioRecord 给的是 16 位有符号小端（PCM16LE）
 *    （Android 上 `ENCODING_PCM_16BIT` 的字节序固定为小端）。
 *    直接当 Byte 用会得到噪音，必须组合两个字节并按**有符号**还原。
 * 2. **双声道混单声道**：`AudioPlaybackCapture` 通常是立体声。
 *    取平均值而不是只取左声道——只取一边会丢掉只在右声道出现的内容。
 * 3. **去 DC 偏移**：某些设备的采集链路有恒定直流偏置，
 *    会让 FFT 在 0 Hz 附近出现巨大峰值，干扰低频能量判定。
 * 4. **Hann 窗**：抑制 FFT 的频谱泄漏（不加强窗时，强低频会把能量
 *    「漏」到相邻频段，低频能量判定会虚高）。
 *
 * 所有缓冲在构造时分配，[process] 稳态零分配。
 */
class PcmPreprocessor(
    private val fftSize: Int,
    private val channels: Int,
) {
    /** 单声道浮点样本（去 DC 后）。 */
    val mono = FloatArray(fftSize)

    /** 加窗后的样本（FFT 输入）。 */
    val windowed = FloatArray(fftSize)

    /**
     * Hann 窗系数。
     *
     * `w[n] = 0.5 * (1 - cos(2πn/(N-1)))`，两端为 0，中间为 1。
     * 用 N-1 而非 N 是周期 Hann 窗的对称写法，保证端点严格为 0——
     * 若用 N，最后一个点不为 0，会在每帧边界产生一个微小跳变，
     * 表现为高频端的持续噪声底。
     */
    private val hann = FloatArray(fftSize) {
        (0.5 * (1.0 - cos(2.0 * PI * it / (fftSize - 1)))).toFloat()
    }

    /** DC 估计（指数滑动平均）。 */
    private var dcEstimate = 0f

    private companion object {
        /** DC 跟踪系数：越小越慢。0.001 在 44.1kHz 下约 20ms 收敛。 */
        const val DC_ALPHA = 0.001f
    }

    /**
     * 把一段 PCM16LE 字节解码进 [mono]，并加窗写入 [windowed]。
     *
     * @param bytes 原始字节
     * @param length 有效字节数（环形缓冲读出的实际长度）
     * @return 填充的样本数；不足一帧时返回实际填充数，调用方决定是否继续累积
     */
    fun process(bytes: ByteArray, length: Int): Int {
        val bytesPerSample = 2
        val frameBytes = bytesPerSample * channels
        if (frameBytes <= 0) return 0

        val frames = length / frameBytes
        if (frames <= 0) return 0

        val n = minOf(frames, fftSize)

        // --- 解码 + 混单声道 + 去 DC ---
        for (i in 0 until n) {
            var sum = 0f
            for (c in 0 until channels) {
                val off = i * frameBytes + c * bytesPerSample
                // PCM16 小端 + 有符号：低字节在前，高字节做符号扩展
                val lo = bytes[off].toInt() and 0xFF
                val hi = bytes[off + 1].toInt()      // 保留符号
                val sample = ((hi shl 8) or lo).toShort().toFloat()
                sum += sample
            }
            val avg = sum / channels

            // DC 跟踪：用指数滑动平均估计直流分量，再减掉。
            // 不能直接「减全局均值」——那需要先扫一遍整段，多一次遍历；
            // 也不能用固定 0 当作无 DC，因为有的设备确实有偏置。
            dcEstimate += DC_ALPHA * (avg - dcEstimate)
            mono[i] = avg - dcEstimate
        }

        // --- 加 Hann 窗 ---
        for (i in 0 until n) {
            windowed[i] = mono[i] * hann[i]
        }
        // 不足一帧的尾部补零（避免读到上一帧残留，产生虚假频谱）
        for (i in n until fftSize) {
            windowed[i] = 0f
        }
        return n
    }

    /**
     * v1.19.64：对**已写入** [mono] 的样本做 DC 跟踪 + 加窗。
     *
     * 流式版本不再由本类解码字节（解码在 AudioFeatureAnalyzer 里做，
     * 因为需要保留全部样本而不是只取一帧），所以把「DC + 加窗」
     * 单独暴露成一步，由调用方在每次拷贝完一帧后调用。
     */
    fun applyWindowAndTrackDc() {
        for (i in 0 until fftSize) {
            val avg = mono[i]
            dcEstimate += DC_ALPHA * (avg - dcEstimate)
            mono[i] = avg - dcEstimate
        }
        for (i in 0 until fftSize) {
            windowed[i] = mono[i] * hann[i]
        }
    }

    /** v1.19.64：计算 [mono] 全帧 RMS（流式版本用）。 */
    fun rmsOfMono(): Float {
        var acc = 0.0
        for (i in 0 until fftSize) {
            val v = mono[i].toDouble()
            acc += v * v
        }
        return sqrt(acc / fftSize).toFloat()
    }

    /** 计算 [mono] 前 [count] 个样本的 RMS（未归一化，单位是 PCM 幅值）。 */
    fun rms(count: Int = fftSize): Float {
        val n = minOf(count, mono.size)
        if (n <= 0) return 0f
        var acc = 0.0
        for (i in 0 until n) {
            val v = mono[i].toDouble()
            acc += v * v
        }
        return sqrt(acc / n).toFloat()
    }

    /**
     * 把 PCM 幅值 RMS 归一化到 0~1。
     *
     * PCM16 满量程是 ±32768。取对数压缩而不是线性除：
     * 人耳对响度的感知接近对数，线性映射会让「小声」几乎无差别、
     * 「大声」全挤在顶部。`log10` 后再用 60dB 动态范围归一到 0~1，
     * 是音频电平表的常用做法。
     */
    fun normalizeRms(rms: Float): Float {
        if (rms <= 1e-6f) return 0f
        // 转 dBFS：满量程 0 dB，量化到 -60 dB
        val dbfs = 20f * kotlin.math.log10(rms / 32768f)
        // -60dB..0dB 映射到 0..1
        val normalized = (dbfs + 60f) / 60f
        return normalized.coerceIn(0f, 1f)
    }
}