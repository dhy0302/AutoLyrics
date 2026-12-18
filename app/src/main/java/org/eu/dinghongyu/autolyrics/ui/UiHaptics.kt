/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import org.eu.dinghongyu.autolyrics.util.SettingsStore

/**
 * UI 点击触觉反馈的唯一入口（v1.21.0）。
 *
 * ## 为什么抽成一处
 *
 * 触觉散落在各组件里手写 `performHapticFeedback(...)` 有三个问题：
 *
 * 1. **开关判断会漏**。`uiHapticsEnabled` 需要在**每个**调用点判断，
 *    新增一处忘了判，用户关掉开关后仍会被震 —— 这类"关不干净"的反馈
 *    比没有反馈更让人恼火。
 * 2. **类型会漂移**。这里用 `TextHandleMove`、那里用 `LongPress`，
 *    同一套 UI 出现强弱不一的震动，用户会觉得"有些按钮特别重"。
 * 3. **调用点无法被检索**。想知道"哪些操作会震"，得全项目 grep；
 *    收敛到这一个函数后，grep 它的调用点即可枚举全部会震的操作。
 *
 * ## 为什么用 `TextHandleMove`
 *
 * - 它是 Compose 里**最轻**的一档触觉，语义是"光标移动"，
 *   与"轻轻确认一下"的意图一致；不会像 `LongPress` 那样被误解成
 *   "长按触发了某个操作"。
 * - `HapticFeedbackType.ToggleOn` / `ToggleOff` 是 **API 34** 才加入的常量，
 *   而本项目 `minSdk = 26` —— 用它们等于大量设备拿不到，且要额外做版本分支。
 *   `TextHandleMove` 在 API 26 起就有，全版本行为一致。
 *
 * ## 为什么不做成 Modifier
 *
 * 试过 `Modifier.hapticClick { }`，但各调用点的点击语义差异太大
 * （有的在 `clickable` 里、有的在 `onCheckedChange` 里、有的是滑条跨档），
 * 包成 Modifier 反而要在每处再拆开。直接暴露函数更直白。
 *
 * ## 关于 `LocalHapticFeedback` 在悬浮窗里是否可用
 *
 * 悬浮窗是 `ComposeView` 直接挂在 `WindowManager` 上、**脱离 Activity**。
 * 已确认这不影响本函数：`LocalHapticFeedback` 由 Compose 的
 * `AndroidComposeView`/平台根层提供，不依赖 Activity 存在
 * （本项目悬浮窗里已在用同类的 `LocalDensity`、`MaterialTheme`，均正常）。
 *
 * 即使将来某个环境缺失，[androidx.compose.ui.hapticfeedback.HapticFeedback]
 * 的调用本身也不抛异常 —— 系统在关闭振动或无振动硬件时只是静默不执行。
 */
@Composable
fun rememberUiHaptics(): () -> Unit {
    // LocalHapticFeedback 在同一窗口内是稳定引用。
    val haptics = LocalHapticFeedback.current
    // ⚠️ 这一行是**订阅点**：开关一切换，调用方重组，
    // 下面 remember 的 key 变化 → 重新产出闭包。
    val settings by SettingsStore.settings.collectAsState()
    val enabled = settings.uiHapticsEnabled

    return remember(haptics, enabled) {
        // 显式标注类型：两个分支若各自推断，函数类型可能不一致。
        val fire: () -> Unit = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        val noop: () -> Unit = {}
        if (enabled) fire else noop
    }
}