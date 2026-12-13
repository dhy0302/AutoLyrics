/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.data

import org.eu.dinghongyu.autolyrics.i18n.tr

/**
 * App 内界面风格，二选一。
 *
 * **作用范围**：设置页 / 歌词源页 / 关于页等 App 内界面。
 * **不碰**歌词页——流光背景、半透明字色、Salt 主题求解是 App 的核心对标
 * 场景（v1.19.41 用整整一版对齐 Salt 白天模式字色），任何风格都不覆盖它；
 * 桌面悬浮窗也始终是深底浅字，与风格无关。
 *
 * 演变史：
 *  - v1.19.48：SALT / EMIL / GLASS 三选一；
 *  - v1.19.49：新增 MIUIX；
 *  - v1.19.50：删除 EMIL 与 GLASS——Glasmio 的依赖链（native 多架构 .so +
 *    SF Symbols 图标库 + navigation3 等）把 release APK 从 2.8MB 撑到 74.9MB；
 *  - v1.19.51：新增 M3E；
 *  - v1.19.53：**删除 SALT**（用户拍板：它与 M3E 太像，没有独立存在的价值）。
 *    默认值与旧配置回退目标都改为 [M3E]——曾选过 "salt" 的用户升级后
 *    自动落到 M3E，观感连续（两者本来就是一脉）。
 */
enum class UiStyle(
    val id: String,
    private val labelZh: String,
    private val labelEn: String,
    private val descZh: String,
    private val descEn: String,
    /** 繁体中文标签（v1.21.2 补：原实现缺此参数，繁体下漏出简体）。 */
    private val labelZhTw: String,
    /** 繁体中文说明。 */
    private val descZhTw: String,
) {
    M3E(
        "m3e",
        "Material 3 Expressive", "Material 3 Expressive",
        "官方 expressive 弹簧动效 + 20dp 大圆角卡片",
        "Official expressive springs + 20dp rounded cards",
        "Material 3 Expressive", "官方 expressive 彈簧動效 + 20dp 大圓角卡片",
    ),
    MIUIX(
        "miuix",
        "Miuix 风格", "Miuix style",
        "MIUI/HyperOS 卡片与开关观感 + 弹性按压反馈",
        "MIUI/HyperOS cards and switches with springy press feedback",
        "Miuix 風格", "MIUI/HyperOS 卡片與開關觀感 + 彈性按壓回饋",
    ),
    ;

    /**
     * v1.19.54：label/description 用 getter 而非构造参数。
     * 枚举项在类初始化时求值一次，若把 tr() 写进构造参数，
     * 切换语言后这两项不会跟着变（详见 PlayerThemeMode 的同款说明）。
     *
     * ⚠️ 必须写在枚举项之后：Kotlin 要求枚举常量先于成员声明。
     */
    val label: String get() = tr(labelZh, labelEn, labelZhTw)
    val description: String get() = tr(descZh, descEn, descZhTw)

    companion object {
        /**
         * 从持久化字符串还原；未知值回退 [M3E]（当前默认），不让脏数据炸掉 App。
         * v1.19.53 起旧配置里的 "salt" 也走这条回退路径。
         */
        fun fromId(raw: String?): UiStyle =
            entries.firstOrNull { it.id == raw } ?: M3E
    }
}
