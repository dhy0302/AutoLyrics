/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.analysis

import kotlin.math.max

/**
 * 瞬态（onset）检测（v1.19.63 新增）。
 *
 * ## 用谱通量 + 自适应阈值，不用固定阈值
 *
 * 固定阈值在安静段落会永远不触发，在激烈段落会连续误触发。
 * 这里用「局部均值 + 局部标准差」构成自适应阈值：
 * `threshold = mean + k * std`，其中 mean/std 来自最近 [WINDOW] 帧。
 * 这是音频 onset 检测里最常用也最稳的做法（Bello 等的经典方案）。
 *
 * ## ⚠️ 瞬态 ≠ 鼓点
 *
 * 一个瞬态可能来自底鼓，也可能来自人声的爆破音、吉他扫弦、钢琴敲击。
 * 规格明确要求「不能将所有瞬态都直接当作强拍」。所以本类只输出
 * 「这里有一个能量突跳」+ 置信度，**不**断言是鼓。
 * 是否升级为节拍，交给 [BeatDetector] 用周期性证据判断。
 */
class OnsetDetector(
    /** 自适应阈值的窗口帧数。约 1 秒（步长 ~11.6ms @44.1k/512）。 */
    private val windowFrames: Int = 43,
    /** 阈值系数：越大越保守。 */
    private val k: Float = 1.6f,
    /** 两次瞬态的最小间隔（毫秒），抑制同一击打被重复检出。 */
    private val minGapMs: Long = 60L,
) {
    private val history = FloatArray(windowFrames)
    private var historyCount = 0
    private var historyIndex = 0

    /** 上一次通过判定的瞬态时刻。 */
    private var lastOnsetMs = -100_000L

    /** 输出置信度，[detect] 后读取。 */
    var lastConfidence: Float = 0f
        private set

    /**
     * 判断当前帧是否是一个瞬态。
     *
     * @param flux 当前帧的谱通量（0~1）
     * @param nowMs 单调时钟毫秒
     * @return true 表示检出瞬态；通过 [lastConfidence] 取置信度
     */
    fun detect(flux: Float, nowMs: Long): Boolean {
        lastConfidence = 0f

        // 窗口未填满时只累积，不判定 —— 样本太少算出的均值/方差不可信，
        // 否则开头几帧会疯狂误触发。
        val ready = historyCount >= windowFrames
        if (ready) {
            var sum = 0f
            var sumSq = 0f
            for (v in history) {
                sum += v
                sumSq += v * v
            }
            val mean = sum / windowFrames
            val variance = max(0f, sumSq / windowFrames - mean * mean)
            val std = kotlin.math.sqrt(variance)
            val threshold = mean + k * std

            val gapOk = nowMs - lastOnsetMs >= minGapMs
            if (gapOk && flux > threshold && flux > MIN_ABS_FLUX) {
                // 置信度 = 超出阈值的相对幅度，夹到 0~1。
                // 用 (flux - threshold) / (1 - threshold) 而不是 flux 本身，
                // 这样「刚好过线」得低分、「远超阈值」得高分，符合直觉。
                val headroom = max(1e-3f, 1f - threshold)
                lastConfidence = ((flux - threshold) / headroom).coerceIn(0f, 1f)
                lastOnsetMs = nowMs
                pushHistory(flux)
                return true
            }
        }
        pushHistory(flux)
        return false
    }

    private fun pushHistory(v: Float) {
        history[historyIndex] = v
        historyIndex = (historyIndex + 1) % windowFrames
        if (historyCount < windowFrames) historyCount++
    }

    /** 切歌时清空历史，避免上一首的统计量影响新歌。 */
    fun reset() {
        history.fill(0f)
        historyCount = 0
        historyIndex = 0
        lastOnsetMs = -100_000L
        lastConfidence = 0f
    }

    private companion object {
        /**
         * 绝对下限：极安静段落里谱通量的绝对波动很小，
         * 单纯的相对阈值会把它放大成「瞬态」。这个下限把它压住。
         */
        const val MIN_ABS_FLUX = 0.02f
    }
}

/**
 * 节拍检测（v1.19.63 新增，v1.19.65 重写）。
 *
 * ## v1.19.65：为什么推翻旧实现
 *
 * 用户实测：「抖音有声音时会振，但看不出规律」。诊断显示
 * BPM 置信度只有 0.17。旧实现用「瞬态间隔直方图」找最高频的间隔，
 * 这在真实音乐里几乎不可能成立：
 *  - 鼓点间隔不是恒定的（常见 200/400/200/600ms 这种）；
 *  - 强拍/弱拍/加花会让间隔分布非常分散；
 *  - 直方图要求某个**具体间隔值**反复出现，而真实节拍是**周期性**，
 *    不是一个固定数字。
 *
 * ## 新方法：低频 onset 序列的周期性搜索（自相关）
 *
 * 把最近 [HISTORY] 个低频 onset 的时间记录成序列，然后：
 *  1. 对候选周期 p（对应 BPM 60~200）计算「相位一致性」：
 *     每个 onset 相对网格的偏差越小，得分越高；
 *  2. 取得分最高的 p 作为主周期，得分即置信度；
 *  3. 置信度不足时**不输出 BPM**（规格要求，不编造）。
 *
 * 这个方法不要求间隔恒定，只要「落在同一个节拍网格附近」就算命中，
 * 因此能容忍切分音与加花。
 *
 * ## ⚠️ 置信度不足时不得输出规律振动
 *
 * 规格明确禁止「为了显示 BPM 而编造结果」。所以 [estimatedBpm] 为 null 时，
 * 上层必须跳过节拍类触感（但可以继续用瞬态/低频冲击触感）。
 */
class BeatDetector(
    /** 参与分析的历史 onset 数（约覆盖 8~16 秒，足够判断节拍）。 */
    private val historySize: Int = 32,
    /** 低于此置信度不输出 BPM。 */
    private val minConfidence: Float = 0.30f,
) {
    /** onset 时间序列（环形）。 */
    private val times = LongArray(historySize)
    private var count = 0
    private var index = 0

    var estimatedBpm: Float? = null
        private set

    var confidence: Float = 0f
        private set

    /**
     * 每检出一次**低频** onset 就调用一次。
     *
     * @return 本次 onset 是否落在当前节拍网格上（容差 [PHASE_TOLERANCE]）；
     *         true 时上层可输出 BEAT 类触感
     */
    fun onOnset(nowMs: Long): Boolean {
        // 记录到历史
        times[index] = nowMs
        index = (index + 1) % historySize
        if (count < historySize) count++

        recompute()

        val bpm = estimatedBpm ?: return false
        if (confidence < minConfidence) return false

        // 本次 onset 是否贴合网格？用「相对最近网格点的偏差」判断。
        val periodMs = 60_000.0 / bpm
        val sinceFirst = (nowMs - times[(index - count + historySize * 2) % historySize]).toDouble()
        val phase = sinceFirst % periodMs
        val deviation = minOf(phase, periodMs - phase) / periodMs
        return deviation < PHASE_TOLERANCE
    }

    /**
     * 对候选周期做相位一致性搜索（合向量长度 R）。
     *
     * ## 为什么用圆周统计而不是直方图
     *
     * 直方图要求「某个具体间隔反复出现」，但真实鼓点是**周期性**而不是
     * 间隔恒定（常见 200/400/200/600ms）。合向量长度把每个 onset 折算成
     * 相位角度再求向量和：完全对齐时 R=1，完全随机时 R≈1/√n（接近 0）。
     * 它对加花、切分音天然容忍，只要落在网格附近就算命中。
     *
     * ## 三个已验证的处理（用合成信号离线验证过）
     *
     * 1. **跨度要求**：时间跨度至少覆盖 4 个候选周期，否则统计不可信
     *    （两个点总能拟合任何周期）。
     * 2. **周期唯一性**：次优峰若与最优接近（周期不唯一），按差距扣分。
     *    这是拒绝「随机噪声伪造节拍」的关键——纯随机序列的 R 只有 0.28。
     * 3. **常用区间优先**：在得分 ≥ 最优 80% 的候选里，优先取 70~160 BPM。
     *    这是解决倍频歧义的实用做法：60BPM 的 1000ms 间隔同时完美对齐
     *    333ms（180BPM）网格，单纯取最高分会把 60 判成 180；
     *    而绝大多数音乐落在 70~160。
     */
    private fun recompute() {
        if (count < MIN_SAMPLES) {
            estimatedBpm = null
            confidence = 0f
            return
        }

        val valid = ArrayList<Long>(count)
        for (k in 0 until count) {
            val v = times[(index - count + k + historySize * 2) % historySize]
            if (v > 0L) valid.add(v)
        }
        if (valid.size < MIN_SAMPLES) {
            estimatedBpm = null
            confidence = 0f
            return
        }
        valid.sort()

        val base = valid[0].toDouble()
        val span = (valid[valid.size - 1] - valid[0]).toDouble()

        // 候选得分表（R, bpm）
        val scores = ArrayList<Pair<Double, Int>>(160)
        for (bpm in 55..200) {
            val periodMs = 60_000.0 / bpm
            // 跨度不足 4 个周期：这个周期无法被可靠验证，跳过
            if (span < periodMs * 4) continue
            var sumCos = 0.0
            var sumSin = 0.0
            for (t in valid) {
                val phase = ((t - base) % periodMs) / periodMs * 2.0 * Math.PI
                sumCos += kotlin.math.cos(phase)
                sumSin += kotlin.math.sin(phase)
            }
            val r = kotlin.math.sqrt(sumCos * sumCos + sumSin * sumSin) / valid.size
            scores.add(r to bpm)
        }
        if (scores.isEmpty()) {
            estimatedBpm = null
            confidence = 0f
            return
        }
        scores.sortByDescending { it.first }

        val topR = scores[0].first
        // 常用音乐区间优先（得分不显著低于最优时才替换）
        val preferred = scores.filter { it.first >= topR * 0.80 && it.second in 70..160 }
        val chosen = preferred.maxByOrNull { it.first } ?: scores[0]
        val bestR = chosen.first
        val bestBpm = chosen.second

        // 周期唯一性：与最优相差 >5 BPM 的次优峰
        val secondR = scores.firstOrNull {
            kotlin.math.abs(it.second - bestBpm) > 5
        }?.first ?: 0.0
        val margin = (bestR - secondR).coerceAtLeast(0.0)
        val conf = (bestR * (0.5 + minOf(0.5, margin))).toFloat()

        if (conf < minConfidence) {
            estimatedBpm = null
            confidence = conf
            return
        }
        estimatedBpm = bestBpm.toFloat()
        confidence = conf
    }

    fun reset() {
        times.fill(0)
        count = 0
        index = 0
        estimatedBpm = null
        confidence = 0f
    }

    private companion object {
        /** 少于这么多个 onset 不下结论（样本太少，任何统计都不可靠）。 */
        const val MIN_SAMPLES = 10

        /**
         * 相位容差：onset 落在这个比例的网格附近就算「合拍」。
         * 0.12 ≈ ±44ms @120BPM，与人耳可容忍的偏差量级一致。
         */
        const val PHASE_TOLERANCE = 0.12
    }
}
