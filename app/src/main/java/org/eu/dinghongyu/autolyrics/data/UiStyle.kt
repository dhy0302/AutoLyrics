/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.data

/**
 * v1.19.48：App 内界面风格，三选一。
 *
 * **作用范围**：设置页 / 歌词源页 / 关于页等 App 内界面。
 * **不碰**歌词页——流光背景、半透明字色、Salt 主题求解是 App 的核心对标
 * 场景（v1.19.41 用整整一版对齐 Salt 白天模式字色），任何风格都不覆盖它；
 * 桌面悬浮窗也始终是深底浅字，与风格无关。
 *
 *  - [SALT]  现状默认：SaltPlayer 的界面语言，无花哨动效。
 *  - [EMIL]  Emil Kowalski（emilkowalski/skills）的动效工程原则：
 *            EASE_OUT 曲线、按压缩放、进出不对称的页面转场、列表错峰入场。
 *            外观不变，只换「动」的方式。
 *  - [GLASS] NEORUAA/Glasmio：iOS 27 液态玻璃的 Compose 复刻——
 *            玻璃材质卡片 + iOS 弹簧动效。需要 Android 12（API 31+），
 *            低版本设备上此选项不可选。
 *  - [MIUIX] compose-miuix-ui/miuix：MIUI/HyperOS 的 Compose 复刻——
 *            MIUI 大圆角卡片、带触感反馈的开关、弹性按压。
 *            无系统版本门槛，全设备可选。
 *
 * 持久化用 [id] 字符串而非 ordinal：将来重排枚举或插入中间项，
 * 老配置的字符串照样能读回来（与 SettingsStore 处理 overlayLineMode 的做法一致）。
 */
enum class UiStyle(
    val id: String,
    val label: String,
    val description: String,
) {
    SALT("salt", "Salt 经典", "默认样式，克制、无花哨动效"),
    EMIL("emil", "Emil 动效", "按压缩放、进出不对称转场、列表错峰入场"),
    GLASS("glass", "Glasmio 玻璃", "液态玻璃材质 + iOS 弹簧动效（需 Android 12+）"),
    MIUIX("miuix", "Miuix 风格", "MIUI/HyperOS 卡片与开关观感 + 弹性按压反馈"),
    ;

    companion object {
        /** 从持久化字符串还原；未知值回退默认（SALT），不让脏数据炸掉 App。 */
        fun fromId(raw: String?): UiStyle =
            entries.firstOrNull { it.id == raw } ?: SALT
    }
}
