/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.data

/**
 * v1.19.54：App 显示语言。
 *
 * [AUTO] 跟随系统语言（默认）：系统是中文则显示中文，其他一律英文。
 * 用户也可在外观页强制指定中文 / 英文。
 *
 * ## 为什么不用 Android 原生的 values-zh/values-en 资源机制
 *
 * 原生机制要求把**每一处**界面文案抽成 `strings.xml` 里的 key，
 * 再在代码里 `stringResource(R.string.xxx)`。本项目现有约四百条中文字面量
 * 分散在 20 多个文件里（大量在 Composable 的参数位置），全部抽 key 是
 * 一次大规模重构，且 key 命名与「哪条文案改了要同步几处」会成为长期负担。
 *
 * 采用 [org.eu.dinghongyu.autolyrics.i18n.tr] 的「就地双语」方案：
 * 调用点长这样 `tr("清理缓存", "Clear cache", "清理快取")`，两种语言紧挨着写，
 * 不会出现「改了中文忘了英文」或 key 错位；切换语言只需换一个
 * CompositionLocal 的值，无需重启 Activity。
 */
enum class AppLanguage(
    val id: String,
    val labelZh: String,
    val labelEn: String,
) {
    AUTO("auto", "跟随系统", "System"),
    ZH("zh", "简体中文", "简体中文"),
    /** v1.19.62：台湾惯用繁体，排在简体之后（用户指定顺序）。 */
    ZH_TW("zh-tw", "繁體中文", "Traditional Chinese"),
    EN("en", "English", "English"),
    ;

    companion object {
        fun fromId(raw: String?): AppLanguage =
            entries.firstOrNull { it.id == raw } ?: AUTO
    }
}