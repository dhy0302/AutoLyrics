/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.model

/**
 * 音乐触感的工作模式（v1.19.63 新增）。
 *
 * 用户已确定产品选择为 [ALL]（完整音乐分析）。[LYRIC_ASSIST_ONLY] 是
 * **降级方案**，只在音频捕获不可用时由用户手动选择，不允许自动伪装成 [ALL]。
 */
enum class MusicHapticMode {
    /**
     * 完整音乐分析：从系统音频捕获取 PCM，本地 DSP 分析。
     *
     * 注意：这不是「分轨分析」。能拿到的是符合捕获条件的应用混音。
     */
    ALL,

    /**
     * 歌词辅助：不做音频分析，用现有逐字歌词时间轴产生轻微触感。
     *
     * 规格明确要求：**不能**把这种模式标记为「完整音乐分析」，
     * 界面上也要说清楚「这不是音乐分析」。
     */
    LYRIC_ASSIST_ONLY,
    ;

    companion object {
        fun fromId(raw: String?): MusicHapticMode =
            entries.firstOrNull { it.name == raw } ?: ALL
    }
}