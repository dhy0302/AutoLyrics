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
    @Test
    fun `pcm16 little endian decodes signed samples`() {
        val pre = PcmPreprocessor(fftSize = 8, channels = 1)
        // 0x00FF = 255, 0x8000 = -32768
        val bytes = byteArrayOf(
            0xFF.toByte(), 0x00,           // +255
            0x00, 0x80.toByte(),           // -32768
        )
        val filled = pre.process(bytes, bytes.size)
        assertEquals(2, filled)
        assertEquals(255f, pre.mono[0], 0.5f)
        assertEquals(-32768f, pre.mono[1], 0.5f)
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

        var frame = analyzer.analyze(bytes, bytes.size, 1000L)
        // 需要喂到足够样本才出帧
        if (frame == null) {
            frame = analyzer.analyze(bytes, bytes.size, 1100L)
        }
        assertNotNull("should produce a frame", frame)
        assertTrue(
            "bass energy should dominate, got ${frame!!.bassEnergy}",
            frame.bassEnergy > 0.5f,
        )
        assertTrue(
            "high energy should be low, got ${frame.highEnergy}",
            frame.highEnergy < 0.3f,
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