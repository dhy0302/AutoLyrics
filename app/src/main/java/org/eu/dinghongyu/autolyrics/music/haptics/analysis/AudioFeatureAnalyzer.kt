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
 * 音频特征分析总入口（v1.19.63 新增，v1.19.64 重写为流式处理）。
 *
 * 把 [PcmPreprocessor] → [FftAnalyzer] → [BandEnergyAnalyzer] →
 * [OnsetDetector] / [BeatDetector] 串成一条流水线，输出
 * [MusicFeatureFrame]。
 *
 * ## v1.19.64：为什么必须重写（用户实测「帧率 5.4Hz、能量全 0」）
 *
 * 旧实现有两个硬伤：
 *
 * 1. **丢掉数据**：`process(bytes, length)` 只解码**前 fftSize 个样本**，
 *    而 `read()` 一次可能读到远超一帧的字节，多出来的被直接丢弃。
 *    音频被切断后，分析出的能量自然趋近 0。
 * 2. **累积判断错误**：用 `accumulated += filled` 判断「够不够一帧」，
 *    但 `filled` 已经是「这一批处理了多少样本」，而处理本身又按整帧做了，
 *    `accumulated` 与真实可用样本数完全脱节，导致帧率被压到个位数。
 *
 * 现在改成**真正的流式**：
 *  - 有一个滑动缓冲；
 *  - 每次喂入的字节**全部**解码追加进去；
 *  - 只要够 fftSize 个样本就分析一帧，然后滑动 [stepSamples]；
 *  - 一批数据可能产出 0 到多帧，不丢弃任何样本。
 *
 * 44.1kHz / 步长 512 时理论帧率约 86Hz。
 *
 * ## 线程与分配
 *
 * **非线程安全**，所有内部缓冲在构造时分配。调用方必须固定在一个
 * 后台线程反复调用（规格：不在主线程执行 FFT / 读取 PCM）。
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
    /** 全频段瞬态检测（人声、镲片、吉他都会触发）。 */
    private val onset = OnsetDetector()

    /**
     * 低频专用瞬态检测（v1.19.65）。
     *
     * 参数比全频段的更保守（k 更大、最小间隔更长）：底鼓不会像人声
     * 那样密集出现，如果门槛太松会把「低频的持续音」当成连续击打。
     */
    private val bassOnset = OnsetDetector(
        windowFrames = 43,
        k = 1.3f,
        minGapMs = 120L,
    )
    private val beat = BeatDetector()

    /** 滑动样本缓冲（已解码的单声道浮点）。 */
    private var ring = FloatArray(fftSize * 4)

    /** ring 里的有效样本数。 */
    private var ringCount = 0

    /** 解码临时缓冲。 */
    private var decodeBuf = FloatArray(8192)

    private var prevRms = 0f
    private var smoothedRms = 0f

    /** 最近一帧（一批可能多帧，这里只留最后一帧）。 */
    var lastFrame: MusicFeatureFrame? = null
        private set

    /** 本批产出的帧数，供调用方统计真实帧率。 */
    var framesLastBatch: Int = 0
        private set

    val estimatedBpm: Float? get() = beat.estimatedBpm
    val beatConfidence: Float get() = beat.confidence

    @Volatile
    var lastAnalysisCostMs: Long = 0
        private set

    /**
     * 喂入一段 PCM，返回本批产生的**所有**帧。
     *
     * 用列表而非单帧：一次 read 可能包含几十毫秒音频（多个分析帧），
     * 丢掉任何一帧都会让瞬态漏检。
     *
     * @param bytes 原始 PCM16LE 字节
     * @param length 有效长度
     * @param nowMsBase 本批数据**起始**时刻（单调时钟）
     * @param out 输出列表（调用方负责 clear、可复用）
     */
    fun analyzeAll(
        bytes: ByteArray,
        length: Int,
        nowMsBase: Long,
        out: MutableList<MusicFeatureFrame>,
    ): MutableList<MusicFeatureFrame> {
        val started = android.os.SystemClock.elapsedRealtime()
        framesLastBatch = 0
        try {
            // ---- 1) 解码整批（不丢数据）----
            val decoded = decodeAll(bytes, length)
            if (decoded <= 0) return out

            // ---- 2) 追加到 ring ----
            ensureRingCapacity(ringCount + decoded)
            System.arraycopy(decodeBuf, 0, ring, ringCount, decoded)
            ringCount += decoded

            // ---- 3) 逐帧滑动分析 ----
            // 帧时间按「批起点 + 帧在批内偏移」推算。不能用 SystemClock.now()：
            // 那会把整批算成同一时刻，瞬态间隔失真，BPM 直接算错。
            val msPerSample = 1000.0 / sampleRate
            var offset = 0
            while (ringCount - offset >= fftSize) {
                val frameNow = nowMsBase + (offset * msPerSample).toLong()

                System.arraycopy(ring, offset, pre.mono, 0, fftSize)
                pre.applyWindowAndTrackDc()

                pre.windowed.copyInto(fft.real)
                fft.imag.fill(0f)
                fft.transform()
                val mag = fft.magnitudeSpectrum()
                val band = bands.analyze(mag)

                val rawRms = pre.rmsOfMono()
                val rmsNorm = pre.normalizeRms(rawRms)
                val alpha = if (rmsNorm > smoothedRms) 0.4f else 0.08f
                smoothedRms += alpha * (rmsNorm - smoothedRms)

                val trend = ((smoothedRms - prevRms) * 8f).coerceIn(-1f, 1f)
                prevRms = smoothedRms

                // v1.19.65：节拍检测改用**低频通量**（bassFlux），
                // 全频段通量留给「瞬态触感」用。
                // 口播/人声密集的内容里，全频段通量检出的全是音节，
                // 用它算 BPM 只会得到 0.1x 的置信度（用户实测）。
                val isBassOnset = bassOnset.detect(band.bassFlux, frameNow)
                val isAnyOnset = onset.detect(band.spectralFlux, frameNow)

                // 节拍只认低频击打
                val beatConf = if (isBassOnset) {
                    if (beat.onOnset(frameNow)) beat.confidence else 0f
                } else 0f

                // 瞬态触感：低频优先（更强的物理感），否则退到全频段
                val onsetStrength = when {
                    isBassOnset -> maxOf(bassOnset.lastConfidence, 0.55f)
                    isAnyOnset -> onset.lastConfidence * 0.7f
                    else -> 0f
                }

                val frame = MusicFeatureFrame(
                    timestampMs = frameNow,
                    rmsEnergy = smoothedRms,
                    bassEnergy = band.bass,
                    lowMidEnergy = band.lowMid,
                    midEnergy = band.mid,
                    highEnergy = band.high,
                    spectralFlux = band.spectralFlux,
                    bassFlux = band.bassFlux,
                    onsetStrength = onsetStrength,
                    beatConfidence = beatConf,
                    estimatedBpm = beat.estimatedBpm,
                    energyTrend = trend,
                )
                out.add(frame)
                lastFrame = frame
                framesLastBatch++

                offset += stepSamples
            }

            // ---- 4) 移出已消费部分 ----
            if (offset > 0) {
                val remaining = ringCount - offset
                if (remaining > 0) System.arraycopy(ring, offset, ring, 0, remaining)
                ringCount = remaining
            }
            return out
        } finally {
            lastAnalysisCostMs = android.os.SystemClock.elapsedRealtime() - started
        }
    }

    /** 兼容单帧调用：返回本批最后一帧。 */
    fun analyze(bytes: ByteArray, length: Int, nowMs: Long): MusicFeatureFrame? {
        val tmp = ArrayList<MusicFeatureFrame>(8)
        analyzeAll(bytes, length, nowMs, tmp)
        return tmp.lastOrNull()
    }

    /**
     * 整批解码成单声道浮点样本（真正不丢数据的关键）。
     */
    private fun decodeAll(bytes: ByteArray, length: Int): Int {
        val bytesPerSample = 2
        val frameBytes = bytesPerSample * channels
        if (frameBytes <= 0 || length < frameBytes) return 0
        val frames = length / frameBytes
        ensureDecodeCapacity(frames)

        for (i in 0 until frames) {
            var sum = 0f
            for (c in 0 until channels) {
                val off = i * frameBytes + c * bytesPerSample
                val lo = bytes[off].toInt() and 0xFF
                val hi = bytes[off + 1].toInt()
                sum += ((hi shl 8) or lo).toShort().toFloat()
            }
            decodeBuf[i] = sum / channels
        }
        return frames
    }

    private fun ensureDecodeCapacity(need: Int) {
        if (decodeBuf.size >= need) return
        var cap = decodeBuf.size
        while (cap < need) cap *= 2
        decodeBuf = FloatArray(cap)
    }

    private fun ensureRingCapacity(need: Int) {
        if (ring.size >= need) return
        var cap = ring.size
        while (cap < need) cap *= 2
        val next = FloatArray(cap)
        System.arraycopy(ring, 0, next, 0, ringCount)
        ring = next
    }

    /**
     * 切歌时重置全部历史（峰值跟踪、瞬态窗口、节拍统计、ring 都要清）。
     */
    fun reset() {
        bands.reset()
        onset.reset()
        bassOnset.reset()
        beat.reset()
        ringCount = 0
        prevRms = 0f
        smoothedRms = 0f
        lastFrame = null
        framesLastBatch = 0
    }
}