/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.model

/**
 * 一个待输出的触感事件（v1.19.63 新增）。
 *
 * @property timestampMs 事件发生的单调时钟毫秒（不是「计划播放时刻」）
 * @property type 事件类型，同时决定优先级
 * @property intensity 强度 0~1，已包含用户强度档位、灵敏度、特征强度、
 *   事件置信度、设备能力的综合结果 —— 输出层直接当振幅用，不再二次缩放
 * @property durationMs 建议时长；输出层可因设备能力截断
 * @property confidence 该事件的置信度 0~1，调度器用它过滤低质量事件
 */
data class MusicHapticEvent(
    val timestampMs: Long,
    val type: HapticEventType,
    val intensity: Float,
    val durationMs: Long,
    val confidence: Float,
)