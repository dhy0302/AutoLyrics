/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.theme

import androidx.compose.runtime.compositionLocalOf

/**
 * 全局**实际生效**的明暗状态（v1.19.72 第四轮整改新增）。
 *
 * ## 三个概念必须分清（这是本轮所有主题 bug 的总根源）
 *
 * | 名称 | 含义 | 举例 |
 * | --- | --- | --- |
 * | [Settings.darkMode] | 用户**手动选择的**值 | 用户从没手动切过 → `false` |
 * | [Settings.darkModeFollowSystem] | 是否跟随系统 | 用户打开了跟随 → `true` |
 * | [LocalEffectiveDark] | **当前真正生效**的明暗 | 系统夜间 + 跟随 → `true` |
 *
 * `darkMode` **不等于**当前实际主题。把它当成"当前是否深色"来用，
 * 就会在"跟随系统 + 系统夜间 + 手动值 false"时全部判错。
 *
 * ## 修复前的错误结构
 *
 * 修复前 `effectiveDark` 被**独立实现了三遍**，其中一遍是错的：
 *
 * | 位置 | 实现 |
 * | --- | --- |
 * | `MainActivity` | `if (followSystem) isSystemInDarkTheme() else darkMode` ✅ |
 * | `SettingsScreen` | 同上（重复） ✅ |
 * | `AppearancePage` | `if (followSystem) **false** else darkMode` ❌ |
 *
 * 三份独立实现意味着"改对一处、漏掉两处"，而且已经漏了一次。
 * 用 CompositionLocal 提供**唯一来源**，从结构上消除这种可能。
 *
 * ## 为什么用 `compositionLocalOf` 而不是 `staticCompositionLocalOf`
 *
 * 系统主题变化时 `effectiveDark` 会真的改变，需要触发重组。
 * `staticCompositionLocalOf` 在值变化时会重组**整棵**子树，
 * 而这里只需要"读它的地方"重组。用动态版本更精确。
 *
 * ## 为什么默认值是 `false`
 *
 * 任何在 [ProvideEffectiveDark] 之外读取它的组件都会拿到"浅色"——
 * 这是个**安全默认**（浅色不会出现"白字白底"看不见的情况）。
 * 同时它也是一处"漏了 Provide"的可检测信号：若某个页面显示异常浅色，
 * 先查它是否在 Provider 覆盖范围外。
 */
val LocalEffectiveDark = compositionLocalOf { false }