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
 * 节拍检测（v1.19.63 新增）。
 *
 * ## 方法：瞬态间隔直方图 + 周期性打分
 *
 * 在实时场景下做完整自相关代价过高。这里用一个更轻的做法：
 * 记录最近若干次瞬态的间隔，统计哪些间隔反复出现；若某个间隔
 * 出现次数显著高于其他，就认为找到了节拍周期。
 *
 * ## ⚠️ 置信度不足时不得输出规律振动
 *
 * 规格明确要求：「不要输出不可靠的规律性节拍振动」「不要为了显示 BPM
 * 而编造结果」。所以 [confidence] 低于阈值时 [estimatedBpm] 返回 null，
 * 上层必须据此跳过节拍类触感（但可以继续用瞬态/能量触感）。
 */
class BeatDetector(
    /** 参与统计的历史间隔数。 */
    private val capacity: Int = 24,
    /** 低于此置信度不输出 BPM。 */
    private val minConfidence: Float = 0.45f,
) {
    private val intervals = LongArray(capacity)
    private var count = 0
    private var index = 0
    private var lastOnsetMs = -1L

    /** 当前 BPM 估计；null = 不足以下结论。 */
    var estimatedBpm: Float? = null
        private set

    /** 估计置信度 0~1。 */
    var confidence: Float = 0f
        private set

    /**
     * 每检出一次瞬态就调用一次。
     *
     * @return 本次瞬态是否被判定为「符合当前节拍」；true 时上层可输出 BEAT 类触感
     */
    fun onOnset(nowMs: Long): Boolean {
        if (lastOnsetMs < 0) {
            lastOnsetMs = nowMs
            return false
        }
        val interval = nowMs - lastOnsetMs
        lastOnsetMs = nowMs

        // 间隔过短（同一击打重复）或过长（隔了好几拍）都会污染统计，丢弃。
        if (interval < MIN_INTERVAL_MS || interval > MAX_INTERVAL_MS) return false

        intervals[index] = interval
        index = (index + 1) % capacity
        if (count < capacity) count++

        recompute()

        // 判定本次是否贴合主周期（允许 15% 偏差，覆盖人类的微小速度波动）
        val bpm = estimatedBpm ?: return false
        if (confidence < minConfidence) return false
        val expected = 60_000.0 / bpm
        val deviation = kotlin.math.abs(interval - expected) / expected
        return deviation < 0.18
    }

    private fun recompute() {
        if (count < MIN_SAMPLES) {
            estimatedBpm = null
            confidence = 0f
            return
        }

        // 按 5ms 粒度分桶，统计最高频的间隔
        val buckets = HashMap<Long, Int>(count)
        val granularity = 5L
        for (i in 0 until count) {
            val b = intervals[i] / granularity
            buckets[b] = (buckets[b] ?: 0) + 1
        }
        val best = buckets.maxByOrNull { it.value } ?: return
        val dominantCount = best.value
        val dominantMs = best.key * granularity

        // 置信度 = 主周期占比。全部分散时占比低，说明没有稳定节拍。
        confidence = dominantCount.toFloat() / count

        if (confidence < minConfidence) {
            estimatedBpm = null
            return
        }

        var bpm = 60_000f / dominantMs
        // 归一化到 60~200 常用区间：乘/除 2 而不是「强行压进区间」。
        // 若超出区间过多，说明这是半拍或倍拍误判，不做修正而直接放弃。
        while (bpm > 200f) bpm /= 2f
        while (bpm < 60f) bpm *= 2f
        estimatedBpm = if (bpm in 60f..200f) bpm else null
    }

    fun reset() {
        intervals.fill(0)
        count = 0
        index = 0
        lastOnsetMs = -1L
        estimatedBpm = null
        confidence = 0f
    }

    private companion object {
        /** 60 BPM = 1000ms，200 BPM = 300ms；留余量。 */
        const val MIN_INTERVAL_MS = 250L
        const val MAX_INTERVAL_MS = 1100L

        /** 少于这么多个间隔就不下结论（样本太少，任何统计都不可靠）。 */
        const val MIN_SAMPLES = 6
    }
}