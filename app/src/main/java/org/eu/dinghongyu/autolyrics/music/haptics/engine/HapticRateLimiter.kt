/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.engine

import org.eu.dinghongyu.autolyrics.music.haptics.model.HapticEventType

/**
 * 事件优先级（v1.19.63 新增）。
 *
 * 直接复用 [HapticEventType] 的声明顺序：ordinal 越小优先级越高。
 * 这样新增类型时只要插到正确位置，优先级规则自动跟上，
 * 不会出现「枚举加了、优先级表忘了改」。
 *
 * 规格给出的链：`STRONG_BEAT / BASS_IMPACT > BEAT > ONSET > ENERGY_CHANGE`
 */
object HapticEventPriority {

    /**
     * 是否允许 [candidate] 抢占已排队的 [queued]。
     *
     * 规则：严格更高优先级才能抢占；同级不抢占（先到先得），
     * 否则两个强拍挨得近时会互相顶掉。
     */
    fun canOverride(
        candidate: HapticEventType,
        queued: HapticEventType,
    ): Boolean = candidate.ordinal < queued.ordinal

    /** 是否为「强」事件（允许覆盖、允许更短间隔）。 */
    fun isStrong(type: HapticEventType): Boolean =
        type == HapticEventType.STRONG_BEAT || type == HapticEventType.BASS_IMPACT
}

/**
 * 触感限流（v1.19.63 新增）。
 *
 * ## 为什么必须有它
 *
 * 音频分析 86 帧/秒，理论上每秒能产出几十个事件。不加限流会出现两种灾难：
 *  1. **振动器过载**：连续调用 `vibrate()` 在多数设备上要么被系统丢弃，
 *     要么变成持续抖动，完全失去节奏感；
 *  2. **耗电失控**：马达持续工作是本功能最大的耗电来源。
 *
 * 规格给的初始参数：普通触感最小间隔 100ms、最大不超过 10 次/秒。
 *
 * ## 强事件走独立通道
 *
 * 若强拍也被 100ms 的普通间隔卡住，密集鼓点会全部丢失。
 * 所以强事件用更短的间隔（[STRONG_MIN_GAP_MS]），但仍有上限。
 */
class HapticRateLimiter {

    /** 上次触感时刻。 */
    private var lastMs = -100_000L

    /** 每秒计数窗口。 */
    private var windowStartMs = 0L
    private var windowCount = 0

    /**
     * 判断是否放行。
     *
     * @param type 事件类型（强事件走更短间隔）
     * @param nowMs 单调时钟
     * @return true 表示可以输出
     */
    fun allow(type: HapticEventType, nowMs: Long): Boolean {
        val strong = HapticEventPriority.isStrong(type)
        val minGap = if (strong) STRONG_MIN_GAP_MS else NORMAL_MIN_GAP_MS

        if (nowMs - lastMs < minGap) return false

        // 每秒上限：强事件不该占满配额，但也不能完全不限。
        if (nowMs - windowStartMs >= 1000L) {
            windowStartMs = nowMs
            windowCount = 0
        }
        val cap = if (strong) MAX_STRONG_PER_SECOND else MAX_PER_SECOND
        if (windowCount >= cap) return false

        windowCount++
        lastMs = nowMs
        return true
    }

    /** 切歌/停止时重置，避免上一首的限流状态卡住新歌的第一个触感。 */
    fun reset() {
        lastMs = -100_000L
        windowStartMs = 0L
        windowCount = 0
    }

    private companion object {
        /** 普通触感最小间隔（规格：100ms）。 */
        const val NORMAL_MIN_GAP_MS = 100L

        /**
         * 强拍最小间隔。
         *
         * 比普通更短（鼓点密集时不丢），但不低于 55ms——
         * 再快的话绝大多数马达来不及完成一次起振就收到下一个命令，
         * 观感上会糊成连续震动而不是「一下一下」。
         */
        const val STRONG_MIN_GAP_MS = 55L

        /** 每秒普通触感上限（规格：不超过 10 次/秒）。 */
        const val MAX_PER_SECOND = 10

        /** 强拍每秒上限，比普通略高。 */
        const val MAX_STRONG_PER_SECOND = 14
    }
}