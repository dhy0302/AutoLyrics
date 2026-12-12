/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import org.eu.dinghongyu.autolyrics.R
import org.eu.dinghongyu.autolyrics.i18n.tr

/**
 * 「外观」页 —— **纯目录**（v1.20.0 信息架构重构）。
 *
 * ## 重构前后
 *
 * 重构前：这个页面是"所有长什么样的设置"的集散地 —— 明暗、风格、字体、
 * 语言、强调色、返回手势、悬浮窗总开关直接摊平，再加上两个详细设置入口。
 * 实测有六七屏长，用户改个字体要滚过三组开关才找得到。
 *
 * 重构后：**只做分类目录**，三个入口各自回答一个问题：
 *
 * | 入口 | 回答 |
 * --- | --- |
 * | 主题与配色 | 界面长什么样？ |
 * | 文字与语言 | 文字怎么显示？ |
 * | 显示与交互 | 显示与交互怎么设？ |
 *
 * 具体实现在 `AppearanceSubPages.kt` 的 `ThemeAppearanceSettings` /
 * `TypeLanguageSettings` / `DisplayAppearanceSettings`。
 *
 * ## 为什么这三组这么分
 *
 * 按用户**改设置的动机**分，而不是按代码字段分：
 * - 「界面风格 / 明暗 / 强调色」都是"整体观感"，改一个往往要顺手改另一个
 * - 「字体 / 语言」都是"文字层面"，换字体常在换语言时一起做
 * - 「悬浮窗 / 返回手势」都是"跟系统打交道"，与视觉无关
 *
 * 按字段分（例如"所有开关一组"）会让用户为了改外观去翻一堆无关开关。
 *
 * ## 导航：三个入口是**同级**，不是父子
 *
 * 它们都是 `SettingsPage` 的成员，`from` 由 `MainActivity` 统一传
 * `APPEARANCE`。所以从「显示与交互」再进「歌词页」，返回时回到
 * 本页而不是「显示与交互」—— 这是项目现有的两级导航约定，
 * 本次**没有改动**（任务书第三阶段明确要求保持）。
 *
 * @param onOpenPage 打开某个设置二级页。由 `SettingsScreen` 的
 *   `PageBody` 传入，最终走到 `NavState.openSettings`。
 *   ⚠️ 本文件**不直接操作 NavState** —— 那会把导航状态耦合进展示层。
 */
@Composable
fun AppearancePage(onOpenPage: (SettingsPage) -> Unit) {
    Column {
        HintText(
            tr(
                "外观设置已按类别分组，选择分类管理对应选项。",
                "Appearance settings are grouped by category; pick a category to manage its options.",
                "外觀設定已依類別分組，選擇分類管理對應選項。",
            ),
        )

        // 三个 NavigationRow 各占一行，组内不再有直接操作型控件。
        //
        // ⚠️ 不传 staggerIndex（默认 -1）：目录只有三行，
        // 错峰入场在这么短的列表上只会显得"卡了一下"。
        SettingCard {
            NavigationRow(
                title = tr("主题与配色", "Theme & color", "主題與配色"),
                subtitle = tr(
                    "风格、明暗、强调色",
                    "Style, appearance mode, accent color",
                    "風格、明暗、強調色",
                ),
                icon = R.drawable.ic_cat_theme,
                onClick = { onOpenPage(SettingsPage.THEME) },
            )
            SettingDivider()
            NavigationRow(
                title = tr("文字与语言", "Text & language", "文字與語言"),
                subtitle = tr(
                    "字体、界面语言",
                    "Font, interface language",
                    "字型、介面語言",
                ),
                icon = R.drawable.ic_cat_type_language,
                onClick = { onOpenPage(SettingsPage.TYPE_LANGUAGE) },
            )
            SettingDivider()
            NavigationRow(
                title = tr("显示与交互", "Display & interaction", "顯示與互動"),
                subtitle = tr(
                    "悬浮窗、返回手势、详细设置",
                    "Overlay, back gesture, detailed settings",
                    "懸浮視窗、返回手勢、詳細設定",
                ),
                icon = R.drawable.ic_cat_display_interact,
                onClick = { onOpenPage(SettingsPage.DISPLAY) },
            )
        }
    }
}