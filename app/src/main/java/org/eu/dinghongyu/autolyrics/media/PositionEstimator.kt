/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.media

/**
 * 播放位置外推（第十二轮任务六，从 `MediaSessionWatcher` 抽出）。
 *
 * ## 为什么把它抽出来
 *
 * 这段逻辑决定"播放位置是多少"，是整条时间轴的**起点** ——
 * 逐字羽化、行切换、进度条全部建立在它之上。
 *
 * 而在本轮专项之前，它一直是 `MediaSessionWatcher` 里的一个 `private fun`：
 * **没有任何单元测试**，因为它依赖 `SystemClock.elapsedRealtime()`，
 * 在 JVM 测试里不可控。
 *
 * 抽出后：时间源变成参数，纯函数可以完整覆盖边界。
 *
 * ## 它要解决什么问题
 *
 * 播放器只在**状态变化**或**定期广播**时上报 `PlaybackState.position`。
 * 两次上报之间，位置是**停住**的。而 UI 每帧都要读位置 ——
 * 不补差值的话，逐字动画会每 100ms 跳一下。
 *
 * 所以用「上报时刻到现在的墙钟时间」补上：
 * ```
 * position = reported + (now - updateTime)
 * ```
 * 这正是 Android 官方 `PlaybackState.Builder` 推荐的读法。
 *
 * ## 什么时候**不能**外推
 *
 * | 情况 | 处理 | 理由 |
 * | --- | --- | --- |
 * | `reported < 0` | 返回 0 | 无效值（部分播放器在未就绪时上报 -1） |
 * | 非播放中（暂停/缓冲/停止） | 返回 `reported` 原值 | 暂停时位置不该继续走 |
 * | `updateTime <= 0` | 返回 `reported` 原值 | 播放器没给时间基准，无从外推 |
 * | `now < updateTime`（时钟回退） | 外推 0 | `coerceAtLeast(0)` —— 负的经过时间没有意义 |
 */
object PositionEstimator {

    /**
     * @param playing 是否处于 `STATE_PLAYING`。
     *   ⚠️ 传布尔而不是 state 码：本函数只关心"是否在走"，
     *   把 Android 的 `PlaybackState.STATE_*` 常量带进来会让它无法在 JVM 测试。
     * @param reported 播放器上报的位置（毫秒）。负值视为无效。
     * @param updateTime 上报时刻（`SystemClock.elapsedRealtime()` 基准，毫秒）。<= 0 视为无基准。
     * @param now 当前时刻（与 [updateTime] 同基准，毫秒）。
     */
    fun estimate(
        playing: Boolean,
        reported: Long,
        updateTime: Long,
        now: Long,
    ): Long {
        if (reported < 0L) return 0L
        if (!playing || updateTime <= 0L) return reported
        val elapsed = (now - updateTime).coerceAtLeast(0L)
        return reported + elapsed
    }
}