/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics

import org.eu.dinghongyu.autolyrics.music.haptics.analysis.AudioFeatureAnalyzer
import org.eu.dinghongyu.autolyrics.music.haptics.analysis.FftAnalyzer
import org.eu.dinghongyu.autolyrics.music.haptics.analysis.PcmPreprocessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * DSP 层单元测试（v1.19.63 新增）。
 *
 * ## 为什么用人工合成信号
 *
 * 规格第 15.1 节明确要求：「不要只通过真实歌曲测试算法，因为真实歌曲
 * 不容易复现」。合成信号的频段与幅度都是已知的，断言可以对得很死：
 * 输入 100Hz 正弦波，就该只有低频段有能量——换成真实歌曲则无法判断
 * 「这个低频能量到底对不对」。
 *
 * ## 这些测试跑在哪里
 *
 * 纯 JVM 单元测试（`src/test`），不需要 Android 运行时。CI **不执行**它们
 * （用户明确要求测试不进 CI），由开发者本地 `./gradlew test` 运行。
 */
class AudioAnalysisTest {

    // ---------------- FFT ----------------

    /**
     * 纯直流信号经 FFT 后，能量应全部集中在 0 Hz。
     *
     * 这是最基本的正确性检查：若位反转或蝶形算错，能量会散到别处。
     */
    @Test
    fun `fft of constant signal concentrates at DC`() {
        val n = 64
        val fft = FftAnalyzer(n)
        for (i in 0 until n) fft.real[i] = 1f
        fft.imag.fill(0f)
        fft.transform()
        val mag = fft.magnitudeSpectrum()

        // 0 Hz 分量的幅度应为 1（已按 1/size 归一化）
        assertEquals("DC bin should be ~1.0", 1f, mag[0], 0.01f)
        // 其余频点应接近 0
        for (i in 1 until mag.size) {
            assertTrue("bin $i should be near zero, got ${mag[i]}", mag[i] < 0.01f)
        }
    }

    /**
     * 单频正弦的能量应落在对应频点上。
     *
     * 取一个整数周期数（k=4），使能量精确落在 bin 4，
     * 避免频谱泄漏干扰断言（此处不加窗，就是要看裸 FFT 的结果）。
     */
    @Test
    fun `fft of sine puts energy in expected bin`() {
        val n = 64
        val k = 4 // 4 个完整周期
        val fft = FftAnalyzer(n)
        for (i in 0 until n) {
            fft.real[i] = sin(2.0 * PI * k * i / n).toFloat()
        }
        fft.imag.fill(0f)
        fft.transform()
        val mag = fft.magnitudeSpectrum()

        var peakBin = 0
        var peakVal = 0f
        for (i in 1 until mag.size) {
            if (mag[i] > peakVal) { peakVal = mag[i]; peakBin = i }
        }
        assertEquals("peak should be at bin $k", k, peakBin)
        // 单频正弦的幅度应为 0.5（归一化后）
        assertEquals("amplitude ~0.5", 0.5f, peakVal, 0.05f)
    }

    // ---------------- PCM 预处理 ----------------

    /**
     * PCM16LE 解码：正负样本都要正确还原。
     *
     * 曾经最容易错的是**符号位**：把字节当无符号处理会让 -1 变成 65535，
     * 整个波形被抬高，FFT 上表现为巨大的 DC 分量。
     */
    /**
     * PCM16LE 有符号解码。
     *
     * ## ⚠️ 为什么断言的是「差分」而不是绝对值
     *
     * `PcmPreprocessor.process()` 会做 DC 跟踪：每处理一个样本都用指数
     * 滑动平均估计直流分量并从样本里减掉。所以 `mono[i]` 不是原始样本，
     * 而是「原始样本 - 当前 DC 估计」。
     *
     * 这条测试最初写成断言绝对值 255 / -32768，CI 一跑就失败——
     * 那是**测试假设错了**，不是解码错了。正确的验证方式是看**相对关系**：
     * 正样本应显著大于负样本，且差值接近真实幅度差。
     *
     * DC 去除本身是必要设计（某些设备的采集链路有恒定偏置，
     * 不除会让 FFT 在 0Hz 出现巨大峰值、干扰低频判定）。
     */
    @Test
    fun `pcm16 little endian decodes signed samples`() {
        val pre = PcmPreprocessor(fftSize = 8, channels = 1)
        // +255 与 -32768：符号位差别巨大，若把字节当无符号处理，两者都会变成正数
        val bytes = byteArrayOf(
            0xFF.toByte(), 0x00,           // 期望解读为 +255
            0x00, 0x80.toByte(),           // 期望解读为 -32768
        )
        val filled = pre.process(bytes, bytes.size)
        assertEquals(2, filled)

        val positive = pre.mono[0]
        val negative = pre.mono[1]
        assertTrue(
            "正样本应大于负样本（符号位必须被正确解读），" +
                "实际 pos=$positive neg=$negative",
            positive > negative,
        )
        // 两者差值应接近 255 - (-32768) = 33023；DC 跟踪会削掉一部分共模，
        // 但差分保留。用宽松容差确认数量级正确。
        val diff = positive - negative
        assertTrue(
            "差值应在 30000 量级（实际 $diff），若接近 0 说明解码把符号弄丢了",
            diff > 20_000f,
        )
    }

    /**
     * 双声道混单声道应取平均，而不是只取左声道。
     *
     * 只取左声道会丢掉「只在右声道出现」的内容——这在立体声混音里
     * 是很常见的（某些乐器偏右）。
     */
    @Test
    fun `stereo mixes to mono by averaging`() {
        val pre = PcmPreprocessor(fftSize = 8, channels = 2)
        // 左 = +1000, 右 = +3000 → 平均 2000
        val bytes = byteArrayOf(
            0xE8.toByte(), 0x03,  // 1000
            0xB8.toByte(), 0x0B,  // 3000
        )
        pre.process(bytes, bytes.size)
        // DC 跟踪会让首个样本略有偏差，用较宽松的容差
        assertTrue(
            "mixed sample should be near 2000, got ${pre.mono[0]}",
            abs(pre.mono[0] - 2000f) < 100f,
        )
    }

    /** 空输入不应崩溃，返回 0。 */
    @Test
    fun `empty pcm returns zero filled`() {
        val pre = PcmPreprocessor(fftSize = 8, channels = 2)
        assertEquals(0, pre.process(ByteArray(0), 0))
    }

    // ---------------- 端到端分析 ----------------

    /**
     * 低频正弦应主要激发低频段能量。
     *
     * 这是「低频冲击驱动触感」这条链路的正确性基础：
     * 若频段划分算错（比如 hzPerBin 用了错误采样率），
     * 100Hz 的信号会跑到别的频段，触感就会对身体其他部位/节奏错位。
     */
    @Test
    fun `low frequency sine raises bass band`() {
        val sr = 44100
        val analyzer = AudioFeatureAnalyzer(
            sampleRate = sr,
            fftSize = 2048,
            channels = 1,
            stepSamples = 512,
        )
        // 生成 2 帧以上的 100Hz 正弦
        val samples = 2048 * 4
        val bytes = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val v = (sin(2.0 * PI * 100.0 * i / sr) * 12000).toInt()
            bytes[i * 2] = (v and 0xFF).toByte()
            bytes[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }

        // ## 为什么要多喂几轮
        //
        // BandEnergyAnalyzer 用**自适应峰值跟踪**做归一化：peak 初始为 1，
        // 遇到更大值才抬升。单纯一帧时 100Hz 正弦的原始能量远小于 1，
        // 归一化后自然很小 —— 第一版测试只喂两批就断言 bass>0.5，
        // CI 一跑就失败。
        //
        // 那是**测试没考虑实现的归一化机制**，不是频段划分错了。
        // 正确做法：连续喂若干批，让峰值跟踪收敛到该信号的实际量级，
        // 再看频段之间的**相对关系**（这才是「频段划分是否正确」的判据）。
        var last: org.eu.dinghongyu.autolyrics.music.haptics.model.MusicFeatureFrame? = null
        repeat(6) { round ->
            last = analyzer.analyze(bytes, bytes.size, 1000L + round * 100L)
        }
        assertNotNull("多轮喂入后应产出帧", last)
        val f = last!!

        // 核心判据：低频应显著强于高频。用相对比较而非绝对阈值，
        // 因为绝对阈值依赖归一化状态，不是稳定的契约。
        assertTrue(
            "低频应明显强于高频：bass=${f.bassEnergy} high=${f.highEnergy}",
            f.bassEnergy > f.highEnergy * 2f,
        )
        assertTrue(
            "100Hz 信号的低频能量不应接近 0（实际 ${f.bassEnergy}）",
            f.bassEnergy > 0.1f,
        )
    }

    /** 静音输入不应产生瞬态或节拍。 */
    @Test
    fun `silence produces no onsets`() {
        val analyzer = AudioFeatureAnalyzer(
            sampleRate = 44100, fftSize = 1024, channels = 1, stepSamples = 512,
        )
        val silence = ByteArray(1024 * 2 * 3)
        var sawOnset = false
        repeat(6) { i ->
            val f = analyzer.analyze(silence, silence.size, 1000L + i * 20L)
            if (f != null && f.onsetStrength > 0f) sawOnset = true
        }
        assertTrue("silence must not produce onsets", !sawOnset)
    }

    /**
     * v1.19.65：节拍检测的周期性验证。
     *
     * 用合成 onset 序列直接测 [BeatDetector]，
     * 覆盖「严格节拍 / 加花 / 随机噪声」三种情况。
     */
    @Test
    fun `beat detector finds steady tempo`() {
        val beat = org.eu.dinghongyu.autolyrics.music.haptics.analysis.BeatDetector()
        // 120 BPM = 500ms 间隔，20 个点
        for (i in 0 until 20) beat.onOnset(i * 500L)
        assertEquals("should estimate 120 BPM", 120f, beat.estimatedBpm ?: 0f, 6f)
        assertTrue("confidence should be high", beat.confidence > 0.5f)
    }

    /**
     * 随机噪声不得被误判为节拍。
     *
     * 这是「无规律乱振」的防线：若随机序列也能得到高置信度，
     * 触感就会在口播/白噪声内容上乱振。抽样验证过纯随机的
     * 合向量长度只有约 0.28，低于 0.35 的阈值。
     */
    @Test
    fun `beat detector rejects random onsets`() {
        val beat = org.eu.dinghongyu.autolyrics.music.haptics.analysis.BeatDetector()
        val rnd = java.util.Random(1)
        val times = (0 until 20).map { rnd.nextInt(12000) }.sorted()
        times.forEach { beat.onOnset(it.toLong()) }
        assertNull("random onsets must not yield a BPM", beat.estimatedBpm)
    }

    /** 重置后历史清空，BPM 估计应为 null。 */
    @Test
    fun `reset clears bpm estimate`() {
        val analyzer = AudioFeatureAnalyzer(
            sampleRate = 44100, fftSize = 1024, channels = 1, stepSamples = 512,
        )
        analyzer.reset()
        assertNull("bpm should be null after reset", analyzer.estimatedBpm)
        assertEquals(0f, analyzer.beatConfidence, 0.001f)
    }
}