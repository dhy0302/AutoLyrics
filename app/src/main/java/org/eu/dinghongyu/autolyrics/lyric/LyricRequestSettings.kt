/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.eu.dinghongyu.autolyrics.util.Settings

/**
 * 取词所需的最小设置视图（v1.19.57 引入）。
 *
 * ## 为什么要有这个接口
 *
 * [LyricRepository] 原本直接调 `SettingsStore.current()`。这看着无害，实际
 * 带来两个长期问题：
 *
 *  1. **无法替换**：想给取词逻辑喂一组固定设置（做回归测试、复现某个
 *     匹配 bug），只能去动全局单例的存储文件；
 *  2. **依赖方向不清**：数据层（Repository）反过来依赖 UI 层维护的全局状态，
 *     以后把取词逻辑挪到独立 Gradle 模块时，这一行就会拖出一整条 Android 依赖。
 *
 * 接口刻意只暴露**取词真正需要的那几个字段**，不是整个 `Settings`。
 * 这样以后 Settings 增加字段不会让实现方被迫跟着改，
 * 而取词逻辑想多要一个字段时，也必须显式在这里加一条——
 * 依赖关系是看得见的。
 *
 * ## 为什么返回整个 Settings 而不是逐个字段
 *
 * 逐一拆成 `currentSourceOverride()` / `enabledSources()` 会让调用方
 * 跨多个方法取同一时刻的快照，而**三个字段必须来自同一次读取**：
 * 分三次读，中间若有设置变更（用户刚好点了「锁定来源」），
 * 会读到一半新一半旧的状态，出现「候选属于 A 源、但 A 源已不在启用列表」。
 */
fun interface LyricRequestSettings {
    /** 取当前设置快照。实现方必须保证返回的是**同一时刻**的一致视图。 */
    fun snapshot(): Settings
}

/**
 * 默认实现：直接读全局 [org.eu.dinghongyu.autolyrics.util.SettingsStore]。
 *
 * 这是现有行为，保持不变。换实现（测试替身、多用户配置）时
 * 只需在 [LyricRepository] 初始化处换掉这个引用。
 */
internal object GlobalLyricRequestSettings : LyricRequestSettings {
    override fun snapshot(): Settings =
        org.eu.dinghongyu.autolyrics.util.SettingsStore.current()
}