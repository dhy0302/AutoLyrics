/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.perf

import org.eu.dinghongyu.autolyrics.lyric.CandidateMatcher
import org.eu.dinghongyu.autolyrics.lyric.parser.LyricParser
import org.eu.dinghongyu.autolyrics.util.TextMatch
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 性能基准测试（v1.19.70 补充任务三新增）。
 *
 * ## 这套测试的定位
 *
 * **不是**为了证明"性能已经优化"——目前一个算法都没改。
 * 它是为了**建立可比较的基线**：将来任何人改了解析器/匹配器，
 * 跑一遍就知道是不是变慢了。
 *
 * ## 怎么读结果
 *
 * 每个基准都跑多轮，输出：
 *  - 总耗时
 *  - 单次平均耗时
 *  - 是否超过**宽松上限**（只防"慢一个数量级"，不卡死具体数字）
 *
 * 上限设得刻意宽松（通常是实测值的 5~10 倍），原因：
 * - CI runner 性能波动大（共享 CPU、无保证）
 * - 目标不是"精确卡点"，而是"别退化成 O(n²)"
 *
 * ## ⚠️ 权威性边界（必须声明）
 *
 * - 在 CI 的共享 runner 上跑，**数字只在同一 runner 类型间可比**，
 *   不能当作真机性能。
 * - 这些是**微基准**，没有 JMH 的 warmup/防死代码消除机制。
 *   所以绝对值只作参考，**趋势**才有意义。
 * - 真机上的实际体验（帧率、耗电）**不在本测试的覆盖范围**。
 */
class PerformanceBaselineTest {

    private companion object {
        /**
         * 运行环境标注。
         *
         * 写死在代码里而不是读环境变量，是因为这个类**只会在 CI 的
         * JVM 单测里跑**；如果在别的环境跑，这个标签会明显不对，
         * 反而提醒读者"数字不能跨环境比较"。
         */
        const val ENV_LABEL = "CI-ubuntu-latest-JDK21 (shared runner)"
    }

    // ---------------- 工具 ----------------

    /**
     * 【旧方法，保留】只取最快一轮。
     *
     * ## 为什么保留
     *
     * 任务书要求「保留现有测试，不要直接删除」。而且它对**发现严重退化**
     * 仍然有效：如果一个操作从 2ms 变成 200ms，min-of-5 照样能看出来。
     *
     * ## 为什么它不够（第三阶段审计 P0-2）
     *
     * 1. 取 min 会**系统性低估**真实耗时：它反映的是"最理想调度"。
     * 2. 丢失分布信息——某一轮被 GC 打断，min 把这次噪音藏起来了，
     *    代价是 5 个样本只用了 1 个。
     * 3. 在 CI 共享 runner 上，有可能**偶然取到一次极快值**，
     *    从而掩盖中位数已经退化。
     *
     * 新增的 [benchStats] 用中位数 + 分位数解决这些问题。
     */
    private inline fun bench(
        name: String,
        rounds: Int = 5,
        block: () -> Unit,
    ): Long {
        // 预热一轮：JIT 编译与类加载不计入
        block()

        var best = Long.MAX_VALUE
        repeat(rounds) {
            val t0 = System.nanoTime()
            block()
            val elapsed = System.nanoTime() - t0
            if (elapsed < best) best = elapsed
        }
        // 取最快一轮（受 GC/调度噪音影响最小）
        println("[bench] $name: best=${best / 1_000_000.0} ms (legacy min-of-$rounds)")
        return best
    }

    /** 一次多轮测量的统计结果。 */
    private data class BenchStats(
        val name: String,
        val warmup: Int,
        val rounds: Int,
        val minMs: Double,
        val medianMs: Double,
        val p90Ms: Double,
        val p95Ms: Double,
        val maxMs: Double,
    ) {
        /** 一行摘要，带上环境标注与"这只是回归门槛"的声明。 */
        fun report(): String = buildString {
            append("[bench-stats] name=$name warmup=$warmup rounds=$rounds\n")
            append(
                "              min=%.3fms median=%.3fms p90=%.3fms p95=%.3fms max=%.3fms\n"
                    .format(minMs, medianMs, p90Ms, p95Ms, maxMs)
            )
            append("              env=$ENV_LABEL  (REGRESSION GUARD — not device perf)")
        }
    }

    /**
     * 多轮统计测量（v1.19.71 新增，第三阶段 P0-2）。
     *
     * ## 方法
     *
     * - 预热 [warmup] 轮（默认 3）：让 JIT 达到稳定状态，不计入统计
     * - 正式测量 [rounds] 轮（默认 30）：记录每一轮耗时
     * - 输出 min / median / P90 / P95 / max
     *
     * ## 为什么断言用中位数
     *
     * - **min** 会被"偶然的一次好调度"带偏，系统性低估
     * - **mean** 会被一次 GC 严重拉高
     * - **median** 对两者都稳健：一半样本比它快，一半比它慢
     *
     * ## ⚠️ P95 的样本量限制
     *
     * 30 个样本下 P95 只有约 1.5 个样本在它之上，统计意义有限。
     * 输出它主要是为了**发现长尾**（例如偶发的 10 倍慢），
     * 不用于精确断言。断言只看中位数。
     *
     * ## ⚠️ 这**不是**设备性能报告
     *
     * CI 是共享 runner，CPU 型号、邻居负载、cgroup 限额都不可控。
     * 数字只在**同一类 runner 的多次运行之间**可比，
     * 不能与真机、也不能与本地开发机比较。
     */
    // 注意：**不能加 inline** —— 函数体里定义了局部函数 pct()，
    // Kotlin 不允许 inline 函数包含局部函数。
    private fun benchStats(
        name: String,
        warmup: Int = 3,
        rounds: Int = 30,
        block: () -> Unit,
    ): BenchStats {
        repeat(warmup) { block() }

        val samples = LongArray(rounds)
        for (i in 0 until rounds) {
            val t0 = System.nanoTime()
            block()
            samples[i] = System.nanoTime() - t0
        }
        val sorted = samples.sortedArray()
        fun pct(p: Double): Double {
            // 最近秩法：p=0.95、n=30 → 索引 28（0-based），即第 29 个
            val idx = ((sorted.size - 1) * p).toInt().coerceIn(0, sorted.size - 1)
            return sorted[idx] / 1_000_000.0
        }
        val stats = BenchStats(
            name = name,
            warmup = warmup,
            rounds = rounds,
            minMs = sorted.first() / 1_000_000.0,
            medianMs = pct(0.50),
            p90Ms = pct(0.90),
            p95Ms = pct(0.95),
            maxMs = sorted.last() / 1_000_000.0,
        )
        println(stats.report())
        return stats
    }

    // ---------------- 歌词解析 ----------------

    /**
     * LRC 解析吞吐。
     *
     * 输入：200 行标准 LRC（约等于一首长歌的 5 倍）。
     * 实际场景里解析只发生一次（取到词时），所以这里的目的是
     * 防止「解析器被改成 O(n²)」——比如每次都重新排序整个列表。
     */
    @Test
    fun benchParseLrc200Lines() {
        val lrc = buildString {
            for (i in 0 until 200) {
                val m = i / 60
                val s = i % 60
                append("[%02d:%02d.00]第 %d 行的歌词内容测试\n".format(m, s, i))
            }
        }

        val ns = bench("parse 200-line LRC", rounds = 5) {
            repeat(10) { LyricParser.parse(lrc) }
        }
        val perParseMs = ns / 1_000_000.0 / 10
        println("[bench] 单次解析 ≈ $perParseMs ms")

        // 极宽松上限：单次解析 200 行不应超过 50ms（实测通常 <5ms）
        assertTrue(
            "200 行 LRC 单次解析耗时 ${perParseMs}ms，超过 50ms 上限，疑似退化为 O(n²)",
            perParseMs < 50.0,
        )

        // v1.19.71：中位数口径（比 min 更抗噪音）
        val st = benchStats("parse200Lrc", warmup = 3, rounds = 30) {
            LyricParser.parse(lrc)
        }
        assertTrue(
            "parse200Lrc 中位数 ${st.medianMs}ms 超过 50ms 回归门槛",
            st.medianMs < 50.0,
        )
    }

    /** 序列化往返：磁盘缓存写入路径的性能下限。 */
    @Test
    fun benchSerializeRoundTrip() {
        val lines = (0 until 100).map {
            org.eu.dinghongyu.autolyrics.data.LyricLine(
                timeMs = it * 2000L,
                text = "第 $it 行",
            )
        }
        val ns = bench("serialize 100 lines", rounds = 5) {
            repeat(10) {
                LyricParser.serialize(lines)
            }
        }
        val perMs = ns / 1_000_000.0 / 10
        assertTrue("序列化 100 行 ${perMs}ms 超上限", perMs < 20.0)
    }

    // ---------------- 候选匹配 ----------------

    /**
     * 候选评分吞吐。
     *
     * 实际场景：一首歌 × 5 个源 × 每源最多 10 个候选 = 最多 50 次评分。
     * 这里跑 500 次，检查不会慢到影响取词响应。
     */
    @Test
    fun benchCandidateScoring() {
        val track = org.eu.dinghongyu.autolyrics.data.TrackInfo(
            title = "晴天",
            artist = "周杰伦",
            durationMs = 269_000,
        )
        val candidates = (0 until 10).map {
            org.eu.dinghongyu.autolyrics.lyric.Candidate(
                sourceId = "test",
                id = "$it",
                title = "晴天" + if (it % 3 == 0) " (Live)" else "",
                artist = "周杰伦",
                durationMs = 269_000L + it * 1000,
            )
        }

        val ns = bench("score 10 candidates × 50 rounds", rounds = 5) {
            repeat(50) {
                for (c in candidates) CandidateMatcher.score(track, c)
            }
        }
        val totalMs = ns / 1_000_000.0
        println("[bench] 500 次评分 ≈ $totalMs ms（实际单曲只需 ~50 次）")
        assertTrue("500 次评分 ${totalMs}ms 超上限", totalMs < 200.0)
    }

    /**
     * 文本归一化（最热路径之一）。
     *
     * 为什么它最热：每首歌每源约调 240 次（多候选取词比对时反复调）。
     * 曾经因为在函数体里重编译正则导致明显变慢（v1.12.1 修过），
     * 这条基准就是防止那个问题回来。
     */
    @Test
    fun benchNormalize() {
        val title = "Shape of You (feat. Somebody) - Remastered 2009"
        val ns = bench("normalize × 5000", rounds = 5) {
            repeat(5000) { TextMatch.normalize(title) }
        }
        val perMs = ns / 1_000_000.0
        val perCallUs = ns / 5000.0 / 1000.0
        println("[bench] 5000 次归一化 ≈ $perMs ms（单次 $perCallUs μs）")
        // 单次应远小于 100μs（实测约 5~15μs）
        assertTrue(
            "单次归一化 ${perCallUs}μs 超 100μs 上限，疑似正则被重新编译",
            perCallUs < 100.0,
        )

        // v1.19.71：归一化是最热路径（每首歌每源约 240 次），
        // 用中位数守住。500 次一组，30 组。
        val st = benchStats("normalize500", warmup = 3, rounds = 30) {
            repeat(500) { TextMatch.normalize(title) }
        }
        val perCallUsMedian = st.medianMs * 1000.0 / 500.0
        assertTrue(
            "归一化中位数 ${perCallUsMedian}μs/次 超 100μs 回归门槛（疑似正则被重编译）",
            perCallUsMedian < 100.0,
        )
    }

    /** 相似度计算（Levenshtein，O(n×m)）。 */
    @Test
    fun benchSimilarity() {
        val a = "shape of you somebody remastered"
        val b = "shape of you"
        val ns = bench("similarity × 2000", rounds = 5) {
            repeat(2000) { TextMatch.similarity(a, b) }
        }
        val perCallUs = ns / 2000.0 / 1000.0
        println("[bench] 单次相似度 ≈ $perCallUs μs")
        assertTrue("相似度 ${perCallUs}μs 超上限", perCallUs < 200.0)
    }

    // ---------------- 音频分析 ----------------

    /**
     * FFT 单帧耗时。
     *
     * 实际场景：44.1kHz / 步长 512 → 约 86 帧/秒。
     * 所以单帧必须远小于 11.6ms（1000/86），否则分析跟不上实时。
     *
     * **这是本文件里唯一有硬实时约束的基准。**
     */
    @Test
    fun benchFftFrame() {
        val n = 2048
        val fft = org.eu.dinghongyu.autolyrics.music.haptics.analysis.FftAnalyzer(n)

        val ns = bench("FFT 2048 × 500 frames", rounds = 3) {
            repeat(500) {
                for (i in 0 until n) fft.real[i] = (i % 100).toFloat()
                fft.imag.fill(0f)
                fft.transform()
                fft.magnitudeSpectrum()
            }
        }
        val perFrameUs = ns / 500.0 / 1000.0
        println("[bench] 单帧 FFT(2048) ≈ $perFrameUs μs")
        println("[bench] 实时预算 11600 μs/帧（86 帧/秒），占用 ${perFrameUs / 11600.0 * 100}%")

        assertTrue(
            "单帧 FFT ${perFrameUs}μs 超过 11.6ms 实时预算，分析会跟不上",
            perFrameUs < 11_600.0,
        )

        // v1.19.71：FFT 单独记录中位数与长尾。
        // 这是**唯一有硬实时约束**的基准：44.1kHz / 步长 512 → 86 帧/秒
        // → 单帧必须 < 11.6ms，否则分析跟不上实时，触感会滞后。
        // 长尾（p95/max）在这里比中位数更值得警惕：
        // 偶发的 20ms 单帧会造成一次可感知的卡顿。
        val st = benchStats("fft2048", warmup = 3, rounds = 30) {
            for (i in 0 until n) fft.real[i] = (i % 100).toFloat()
            fft.imag.fill(0f)
            fft.transform()
            fft.magnitudeSpectrum()
        }
        assertTrue(
            "FFT 中位数 ${st.medianMs}ms 超过 11.6ms 实时预算",
            st.medianMs < 11.6,
        )
        println("[bench-stats] FFT 长尾检查：p95=${st.p95Ms}ms max=${st.maxMs}ms " +
            "（实时阈值 11.6ms，p95 接近阈值说明抖动偏大）")
    }

    /**
     * 完整分析链路单帧耗时（解码 + 加窗 + FFT + 频段 + 瞬态）。
     *
     * 比单独测 FFT 更有意义：真实路径包含 PCM 解码与特征计算。
     */
    @Test
    fun benchFullAnalysisFrame() {
        val analyzer = org.eu.dinghongyu.autolyrics.music.haptics.analysis
            .AudioFeatureAnalyzer(
                sampleRate = 44_100,
                fftSize = 2048,
                channels = 2,
                stepSamples = 512,
            )
        // 造 4096 字节立体声 PCM（约 23ms 音频）
        val bytes = ByteArray(4096)
        for (i in bytes.indices) {
            bytes[i] = ((i * 7) % 200 - 100).toByte()
        }
        val out = ArrayList<org.eu.dinghongyu.autolyrics.music.haptics.model
            .MusicFeatureFrame>(32)

        val ns = bench("full analyze × 200 batches", rounds = 3) {
            repeat(200) {
                out.clear()
                analyzer.analyzeAll(bytes, bytes.size, it * 23L, out)
            }
        }
        val perBatchUs = ns / 200.0 / 1000.0
        // ⚠️ 注意：不能用 analyzer.lastAnalysisCostMs —— 它内部用
        // android.os.SystemClock，而 JVM 单测里 unitTests.isReturnDefaultValues
        // 让它返回 0。所以耗时一律由本测试自己用 System.nanoTime() 测。
        val framesPerBatch = analyzer.framesLastBatch.coerceAtLeast(1)
        val perFrameUs = perBatchUs / framesPerBatch
        println("[bench] 单批(4096B) ≈ $perBatchUs μs，约 $framesPerBatch 帧")
        println("[bench] 折算单帧 ≈ $perFrameUs μs")

        assertTrue(
            "完整分析单帧 ${perFrameUs}μs 超实时预算",
            perFrameUs < 11_600.0,
        )

        // v1.19.71：完整链路单独记录（与纯 FFT 分开，见任务书 3.7）
        // 完整链路包含 PCM 解码 + 加窗 + FFT + 频段能量 + 瞬态检测，
        // 比纯 FFT 更接近真实负载。
        val st = benchStats("fullAnalyze4096B", warmup = 3, rounds = 30) {
            out.clear()
            analyzer.analyzeAll(bytes, bytes.size, 0L, out)
        }
        val frames = analyzer.framesLastBatch.coerceAtLeast(1)
        val perFrameMedianMs = st.medianMs / frames
        println(
            "[bench-stats] fullAnalyze 中位数 ${st.medianMs}ms/批，" +
                "约 $frames 帧/批 → ${perFrameMedianMs}ms/帧"
        )
        assertTrue(
            "完整分析中位数 ${perFrameMedianMs}ms/帧 超 11.6ms 实时预算",
            perFrameMedianMs < 11.6,
        )
    }

    // ---------------- 无法在此测量的项 ----------------

    /**
     * 本测试类**无法**测量的项（如实声明，不写假测试）：
     *
     * | 项目 | 为什么测不了 |
     * | --- | --- |
     * | 歌词冷/热缓存加载 | 依赖 `Context` 与真实磁盘，需 instrumentation |
     * | 多源并发搜索 | 依赖真实网络，CI 里不可重复 |
     * | 高频歌词状态更新 | 需要 Compose 运行时 + 帧回调 |
     * | Music Haptics 长时间功耗 | 需要真机与电量计 |
     * | 内存分配 / GC 压力 | 需要 JVM profiling agent（CI 无） |
     *
     * 把这些写成"通过"的测试等于伪造数据，所以一条都不写。
     */
    @Test
    fun documentedLimitations() {
        // 这条测试的唯一作用是把上表的说明带进测试报告，
        // 让人看到基准覆盖了哪些、没覆盖哪些。
        assertTrue("说明性测试，恒真", true)
    }
}