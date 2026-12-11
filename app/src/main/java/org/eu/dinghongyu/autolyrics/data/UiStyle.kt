/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.data

/**
 * v1.19.48：App 内界面风格（当时三选一）。
 *
 * **作用范围**：设置页 / 歌词源页 / 关于页等 App 内界面。
 * **不碰**歌词页——流光背景、半透明字色、Salt 主题求解是 App 的核心对标
 * 场景（v1.19.41 用整整一版对齐 Salt 白天模式字色），任何风格都不覆盖它；
 * 桌面悬浮窗也始终是深底浅字，与风格无关。
 *
 * v1.19.49：新增 [MIUIX]。
 * v1.19.50：**删除 EMIL 与 GLASS**——Glasmio 的依赖链（native 多架构 .so +
 * SF Symbols 图标库 + navigation3 等）把 release APK 从 2.8MB 撑到 74.9MB，
 * 用户拍板连 Emil 动效一起移除。
 * 旧配置里的 `"glass"` / `"emil"` 由 [fromId] 找不到对应枚举而自动回退 SALT，
 * 不需要显式迁移代码。
 *
 * v1.19.51：新增 [M3E] —— Material 3 Expressive（material3 1.4.0 正式 API）。
 * 零新增依赖：BOM 2026.09.00 里的 material3 1.4.0 本来就带着
 * MaterialExpressiveTheme / MotionScheme.expressive()，只是此前从未启用。
 */
enum class UiStyle(
    val id: String,
    val label: String,
    val description: String,
) {
    SALT("salt", "Salt 经典", "默认样式，克制、无花哨动效"),
    MIUIX("miuix", "Miuix 风格", "MIUI/HyperOS 卡片与开关观感 + 弹性按压反馈"),
    M3E("m3e", "Material 3 Expressive", "M3 富表现力：官方 expressive 弹簧动效 + 大圆角卡片"),
    ;

    companion object {
        /** 从持久化字符串还原；未知值回退默认（SALT），不让脏数据炸掉 App。 */
        fun fromId(raw: String?): UiStyle =
            entries.firstOrNull { it.id == raw } ?: SALT
    }
}
