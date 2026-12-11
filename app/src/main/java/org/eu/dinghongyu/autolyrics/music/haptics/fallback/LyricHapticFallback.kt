/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.fallback

import android.content.Context
import org.eu.dinghongyu.autolyrics.music.haptics.MusicHapticsStatus
import org.eu.dinghongyu.autolyrics.music.haptics.model.HapticEventType
import org.eu.dinghongyu.autolyrics.music.haptics.model.MusicHapticEvent
import org.eu.dinghongyu.autolyrics.util.SettingsStore

/**
 * 歌词辅助触感（v1.19.63 新增，**降级方案**）。
 *
 * ## 定位：不可伪装的降级
 *
 * 规格第十节说得很清楚：
 *  - 有可靠逐字时间轴 → 按字/短语产生**轻微**触感
 *  - 只有逐句时间轴 → 按句子起点产生低频提示
 *  - 都没有 → **不产生**歌词触感
 *  - **不能被标记为完整音乐分析**
 *
 * 所以本类只做「按时间轴打点」，完全不做任何音频分析，
 * 也不会去读 [MusicHapticsStatus] 里的频谱数据来假装有分析。
 *
 * ## 为什么不做「按字触发」的密集振动
 *
 * 逐字触发在中文歌里可能每秒 3~5 个，密集振动会变成持续嗡嗡声，
 * 既不像音乐也不舒服。所以这里按「短语边界」节流：
 * 至少间隔 [MIN_GAP_MS] 才输出一次，且强度刻意压低（[MAX_INTENSITY]）。
 */
class LyricHapticFallback {

    private var lastEmitMs = -100_000L

    /**
     * 根据歌词行变化产生触感事件。
     *
     * @param lineStartMs 当前行的开始时间（歌词时间轴）
     * @param nowMs 单调时钟
     * @param hasWordLevel 是否有可靠逐字时间轴
     * @return 事件或 null
     */
    fun onLineStart(
        lineStartMs: Long,
        nowMs: Long,
        hasWordLevel: Boolean,
    ): MusicHapticEvent? {
        if (!SettingsStore.current().hapticsLyricFallback) return null
        if (nowMs - lastEmitMs < MIN_GAP_MS) return null
        lastEmitMs = nowMs

        // 强度刻意低：这是「陪伴感」而不是「音乐分析」。
        // 逐字有更细的时间轴，可以稍微明显一点。
        val intensity = if (hasWordLevel) WORD_INTENSITY else LINE_INTENSITY
        return MusicHapticEvent(
            timestampMs = nowMs,
            type = if (hasWordLevel) HapticEventType.ONSET else HapticEventType.ENERGY_FALL,
            intensity = intensity,
            durationMs = if (hasWordLevel) 16L else 24L,
            confidence = 1f,
        )
    }

    /** 标记当前正在使用歌词辅助（界面据此显示「这不是音乐分析」）。 */
    fun markActive(context: Context) {
        MusicHapticsStatus.update { it.copy(usingLyricFallback = true) }
    }

    fun clearActive() {
        MusicHapticsStatus.update { it.copy(usingLyricFallback = false) }
    }

    fun reset() {
        lastEmitMs = -100_000L
    }

    private companion object {
        /** 两次歌词触感的最小间隔，避免逐字触发变嗡嗡声。 */
        const val MIN_GAP_MS = 220L

        /** 有逐字时间轴时的强度（仍低于音乐分析的普通节拍）。 */
        const val WORD_INTENSITY = 0.22f

        /** 只有逐句时间轴时的强度。 */
        const val LINE_INTENSITY = 0.16f
    }
}