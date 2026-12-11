/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.screen

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.eu.dinghongyu.autolyrics.R
import org.eu.dinghongyu.autolyrics.data.UiStyle
import org.eu.dinghongyu.autolyrics.util.SettingsStore

/**
 * v1.19.52：「外观」页 —— 把所有「长什么样」的设置收进一处。
 *
 * 用户 2026-12-11 指定收纳清单：界面风格 / 强调色（Monet 动态取色）/
 * 预测性返回手势 / 显示方式（悬浮窗总开关）/ 歌词页 / 桌面悬浮窗；
 * v1.19.53 又补了明暗切换与 OLED 纯黑（一级页标题行的太阳/月亮按钮
 * 保留原位，两处写同一个设置）。
 *
 * 结构是「快调 + 导航」两层：
 *  - 界面风格、强调色、预测性返回、悬浮窗总开关直接放在本页（都是一步到位的项）；
 *  - 歌词页与桌面悬浮窗的详细设置仍是独立二级页，本页只放导航行——
 *    那两页各有十几个设置项，摊平进来会让本页变成三屏长，反而找不到。
 *
 * 原「显示方式」页（DisplayPage）只有悬浮窗总开关一个条目，已整体并入
 * 本页的「显示方式」分组，独立页面删除。
 */
@Composable
fun AppearancePage(onOpenPage: (SettingsPage) -> Unit) {
    val s by SettingsStore.settings.collectAsState()

    Column {
        // ---- 明暗 ----
        // v1.19.53：外观页内补一个白天/黑夜切换（用户要求）。
        // 一级页标题行的太阳/月亮按钮保留原位，两处写同一个设置；
        // 切换走 SettingsStore.toggleDarkMode()，与那个按钮共用同一条
        // 「darkModeTouched」标记链路，语义完全一致。
        GroupHeader("明暗")
        SettingCard {
            SwitchRow(
                label = "夜间模式",
                subtitle = "墨黑底 + 象牙白字；也可用一级页右上角的太阳/月亮切换",
                checked = s.darkMode,
                onCheckedChange = { SettingsStore.toggleDarkMode() },
            )
            // OLED 纯黑只在夜间有意义，白天模式下隐藏而不是禁用——
            // 显示一个「拨了没反应」的开关只会让人困惑。
            if (s.darkMode) {
                SettingDivider()
                SwitchRow(
                    label = "OLED 纯黑",
                    subtitle = "夜间背景用纯黑替代深灰；OLED 屏幕上黑色像素不发光，更省电",
                    checked = s.oledBlack,
                    onCheckedChange = { v -> SettingsStore.update { st -> st.copy(oledBlack = v) } },
                )
            }
        }

        // ---- 界面风格 ----
        GroupHeader("界面风格")
        SettingCard {
            OptionGroup(
                options = UiStyle.entries.map { it.label to it.id },
                selected = s.uiStyle.id,
                onSelect = { id ->
                    SettingsStore.update { st -> st.copy(uiStyle = UiStyle.fromId(id)) }
                },
            )
        }

        // ---- 强调色 ----
        GroupHeader("强调色")
        SettingCard {
            // v1.19.51：Monet 动态取色。Android 12+ 才有此 API，
            // 低版本设备不渲染这个开关（而不是显示一个拨了没反应的开关）。
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SwitchRow(
                    label = "动态取色（Material You）",
                    subtitle = "强调色与表面色跟随系统壁纸自动生成",
                    checked = s.dynamicColor,
                ) { v -> SettingsStore.update { it.copy(dynamicColor = v) } }
                SettingDivider()
            }
            // 强调色圆点：动态取色关闭（或系统低于 Android 12）时可自选。
            // 开启动态取色时圆点仍然可见但变暗——预告关掉开关后有这些东西可点。
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text(
                    text = when {
                        s.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                            "正在跟随壁纸取色；关闭上面的开关后可自选强调色"
                        s.accentColor == 0 -> "当前使用内置强调色（钢蓝）"
                        else -> "当前强调色 #${"%06X".format(s.accentColor and 0xFFFFFF)}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                )
                Spacer(Modifier.height(10.dp))
                AccentColorRow(
                    current = s.accentColor,
                    enabled = !(s.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S),
                )
            }
        }

        // ---- 系统 ----
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            GroupHeader("系统")
            SettingCard {
                SwitchRow(
                    label = "预测性返回手势",
                    subtitle = "在应用根层级返回时预览回到桌面",
                    checked = s.predictiveBack,
                ) { v -> SettingsStore.update { it.copy(predictiveBack = v) } }
            }
        }

        // ---- 显示方式（原独立页面，v1.19.52 并入） ----
        GroupHeader("显示方式")
        SettingCard {
            SwitchRow(
                "桌面悬浮窗歌词",
                s.overlayEnabled,
                subtitle = "在所有 App 上方浮一层歌词，可拖动",
            ) { v -> SettingsStore.update { it.copy(overlayEnabled = v) } }
        }
        HintText(
            "关闭后桌面不再浮动歌词；通知栏仍会显示当前歌曲名（不含歌词）。"
        )

        // ---- 详细设置导航 ----
        GroupHeader("详细设置")
        SettingCard {
            // v1.19.53：歌词居中显示——放这里而不是歌词页里，是因为它属于
            // 「一眼可见的排版偏好」，用户在外观页就能改完看到效果。
            // 若以后排版类开关变多，可整组搬进歌词页。
            SwitchRow(
                label = "歌词居中显示",
                subtitle = "每行歌词水平居中；默认居左（与 Salt / Apple Music 一致）",
                checked = s.lyricCentered,
            ) { v -> SettingsStore.update { st -> st.copy(lyricCentered = v) } }
            SettingDivider()
            NavigationRow(
                title = "歌词页",
                subtitle = "主题、字色、字号、译文、背景",
                icon = R.drawable.ic_cat_lyric,
                onClick = { onOpenPage(SettingsPage.LYRIC_PAGE) },
            )
            SettingDivider()
            NavigationRow(
                title = "桌面悬浮窗",
                subtitle = "字号、行数、颜色、锁定与隐藏",
                icon = R.drawable.ic_cat_overlay,
                onClick = { onOpenPage(SettingsPage.OVERLAY) },
            )
        }
    }
}

/**
 * 强调色预设圆点。第一颗是「内置钢蓝」（对应 accentColor = 0，即不覆盖主题），
 * 其余是从 M3 常用基准色里挑的六档——不提供色轮：强调色要的是「跟着主题走」，
 * 全色域自由度在这里只会选出和表面色打架的颜色。
 *
 * [enabled] = false（正在跟随壁纸）时圆点整体变暗且不可点。
 */
@Composable
private fun AccentColorRow(
    current: Int,
    enabled: Boolean,
) {
    // (显示色, 写入值)。第一项写入 0 表示「回到内置」，显示色用内置钢蓝。
    val presets = listOf(
        0xFF1478C8.toInt() to 0,
        0xFF0B57D0.toInt() to 0xFF0B57D0.toInt(),
        0xFF7C4DFF.toInt() to 0xFF7C4DFF.toInt(),
        0xFF00897B.toInt() to 0xFF00897B.toInt(),
        0xFFEF6C00.toInt() to 0xFFEF6C00.toInt(),
        0xFFC2185B.toInt() to 0xFFC2185B.toInt(),
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        presets.forEach { (display, value) ->
            ColorDot(
                argb = display,
                selected = current == value,
                enabled = enabled,
                onClick = { SettingsStore.updateNow { it.copy(accentColor = value) } },
            )
            Spacer(Modifier.width(10.dp))
        }
    }
}
