/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

/**
 * 明暗主题的**有效状态解析**（v1.19.73 第五轮新增）。
 *
 * ## 为什么单独抽出来
 *
 * 这三个概念的区分是第四轮所有主题 bug 的总根源：
 *
 * | 名称 | 含义 |
 * | --- | --- |
 * | `Settings.darkMode` | 用户**手动选择**的值（从未切过就是 false） |
 * | `Settings.darkModeFollowSystem` | 是否跟随系统 |
 * | **有效明暗** | **当前真正显示的是深色还是浅色** |
 *
 * 修复前，"有效明暗"被**独立实现了三遍**：
 * - `MainActivity` ✅
 * - `SettingsScreen` ✅（重复）
 * - `AppearancePage` ❌（跟随系统时硬编码 false）
 *
 * 第四轮用 `LocalEffectiveDark` 统一了**运行时**，但**计算逻辑**
 * 仍内联在 `MainActivity` 里 —— 于是测试只能复制一份同样的 `if`，
 * 那测的是测试自己（任务书 9.2 禁止）。
 *
 * 现在计算逻辑在这里，`MainActivity` 与测试**都调它**。
 * 生产改了、测试没改 → 测试会失败。
 */
object ThemeResolution {

    /**
     * 求当前有效明暗。
     *
     * @param followSystem `Settings.darkModeFollowSystem`
     * @param systemDark 系统当前是否深色（来自 `isSystemInDarkTheme()`）
     * @param manualDark `Settings.darkMode`（**只在跟随关闭时有意义**）
     *
     * 规则：
     * - 跟随开 → 用 [systemDark]，**完全忽略** [manualDark]
     * - 跟随关 → 用 [manualDark]，与系统无关
     *
     * ⚠️ 唯一容易写错的地方：跟随开时**不能**返回 `manualDark`
     * （那样系统转夜间不会生效），也**不能**硬编码 `false`
     * （那是 `AppearancePage` 曾经的 bug，会导致跟随系统时永远浅色）。
     */
    fun effectiveDark(
        followSystem: Boolean,
        systemDark: Boolean,
        manualDark: Boolean,
    ): Boolean = if (followSystem) systemDark else manualDark

    /*
     * v1.19.192：`toggleTarget(currentEffectiveDark)` 已删除。
     *
     * 它就是 `!currentEffectiveDark`，全仓库零调用。注释说
     * 「`SettingsStore.setDarkTheme` 的调用方用它」—— 但那个调用方
     *（`AppearanceSubPages` 的主题开关）早已自己算目标值，
     * 并且在那里留了一整段注释解释为什么**不能**用这种取反写法：
     *
     * ```
     * toggleDarkMode() 翻的是"当前手动值"，不是用户点的目标值
     * ```
     *
     * 也就是说这个函数不仅没人调，它代表的还是**已经被判定为错误**的思路。
     * 留着它比留着一个普通死函数更危险 —— 后来者可能照着它的名字
     * 把那种取反逻辑重新接回主题开关。
     */

    /**
     * OLED 纯黑是否应生效。
     *
     * 任务书 2.1 第 6 条：「OLED 纯黑只能在实际深色模式下生效」。
     *
     * 修复前 `MiuixTheme` 用 `settings.darkMode` 判断"是否深色"，
     * 于是"跟随系统 + 系统夜间 + 手动浅色"时纯黑**完全不生效**。
     *
     * @param oledBlack 用户是否开启了 OLED 纯黑设置
     */
    fun oledActive(effectiveDark: Boolean, oledBlack: Boolean): Boolean =
        effectiveDark && oledBlack
}