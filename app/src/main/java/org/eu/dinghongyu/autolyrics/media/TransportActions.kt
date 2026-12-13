/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.media

/**
 * 播放控制能力的位运算判定（第十二轮任务六，从 `MediaSessionWatcher` 抽出）。
 *
 * ## 为什么值得单独抽 + 测
 *
 * 它决定界面上哪些按钮**可点**。判错的后果是：
 * - 漏判 → 按钮灰掉，用户以为播放器不支持（实际支持）
 * - 多判 → 按钮可点但点击无反应，用户以为 App 坏了
 *
 * ## 运算符优先级（这里最容易出错）
 *
 * Kotlin 里 `and` 是**中缀函数**，它的优先级**高于** `!=`：
 * ```
 * it and action != 0L     ==   (it and action) != 0L     ✅ 正确
 * ```
 * 而 `&&` / `||` 的优先级低于 `!=`，混写时才是坑：
 * ```
 * a and b || c != 0       ==   (a and b) || (c != 0)     ⚠️ 易误读
 * ```
 *
 * 所以这里的实现**显式加括号**，不依赖读者记住优先级表。
 */
object TransportActions {

    /**
     * `actions` 位掩码里是否包含某一位。
     *
     * @param actions `PlaybackState.getActions()` 的值；`null` 表示播放器未上报
     * @param action 单个 action 位（如 `ACTION_SEEK_TO`）
     */
    fun has(actions: Long?, action: Long): Boolean {
        // 未上报能力时一律返回 false —— 宁可按钮灰掉，也不要点了没反应。
        if (actions == null) return false
        // 显式括号：不依赖 "and 的优先级高于 !=" 这条记忆。
        return (actions and action) != 0L
    }

    /**
     * 是否**完全**没有上报能力（`actions == 0`）。
     *
     * 与 `actions == null` 区分：0 是"报了，但什么都不会"，
     * null 是"没报"。前者可以据此隐藏传输栏，后者应当保留按钮但禁用。
     */
    fun isReportedEmpty(actions: Long?): Boolean = actions != null && actions == 0L
}