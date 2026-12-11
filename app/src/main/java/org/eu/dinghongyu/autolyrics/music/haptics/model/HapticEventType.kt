/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.model

/**
 * 触感事件类型（v1.19.63 新增）。
 *
 * ## 声明顺序即优先级（高 → 低）
 *
 * [ordinal] 被 [org.eu.dinghongyu.autolyrics.music.haptics.engine.HapticEventPriority]
 * 直接用作优先级比较：声明越靠前，优先级越高。这样加新类型时只要插到
 * 合适位置，优先级规则自动跟上，不会出现「枚举加了、优先级表忘了改」。
 *
 * 规格给出的优先级链是：
 * `STRONG_BEAT / BASS_IMPACT > BEAT > ONSET > ENERGY_CHANGE`
 * 与这里的声明顺序一致。
 */
enum class HapticEventType {
    /** 强拍：高置信度 + 高能量，驱动最明显的短触。 */
    STRONG_BEAT,

    /** 低频冲击：低频段突增，通常对应底鼓/低音重击。 */
    BASS_IMPACT,

    /** 普通节拍。 */
    BEAT,

    /** 瞬态：能量突跳但节奏规律性不足（可能是人声辅音、吉他扫弦、钢琴敲击）。 */
    ONSET,

    /** 能量上升：渐变提示，不是脉冲。 */
    ENERGY_RISE,

    /** 能量下降：渐变衰减。 */
    ENERGY_FALL,

    /**
     * 段落变化：长时间静音后重新进入，或能量结构整体切换。
     *
     * 规格里叫 SECTION_CHANGE，这里保留同一语义。
     */
    SECTION_CHANGE,
}