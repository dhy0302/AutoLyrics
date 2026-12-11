/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.screen

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.eu.dinghongyu.autolyrics.R
import org.eu.dinghongyu.autolyrics.data.AppLanguage
import org.eu.dinghongyu.autolyrics.data.UiStyle
import org.eu.dinghongyu.autolyrics.i18n.I18n
import org.eu.dinghongyu.autolyrics.i18n.tr
import org.eu.dinghongyu.autolyrics.util.CustomFont
import org.eu.dinghongyu.autolyrics.util.SettingsStore

/**
 * 「外观」页 —— 所有「长什么样」的设置收在一处。
 *
 * 用户 2026-12-11 指定收纳清单：界面风格 / 强调色（Monet 动态取色）/
 * 预测性返回手势 / 显示方式（悬浮窗总开关）/ 歌词页 / 桌面悬浮窗；
 * v1.19.53 补了明暗切换与 OLED 纯黑；
 * v1.19.54 补了跟随系统明暗、自定义字体、语言选择。
 *
 * 结构是「快调 + 导航」两层：
 *  - 明暗、界面风格、强调色、字体、语言、预测性返回、悬浮窗总开关直接放本页；
 *  - 歌词页与桌面悬浮窗的详细设置仍是独立二级页，本页只放导航行——
 *    那两页各有十几个设置项，摊平进来会让本页变成三屏长。
 */
@Composable
fun AppearancePage(onOpenPage: (SettingsPage) -> Unit) {
    val s by SettingsStore.settings.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    // 字体选择器：SAF 打开系统文件选择器，限定 ttf/otf。
    // 选中后复制到 App 私有目录（见 CustomFont 的说明：防止用户删源文件）。
    var installing by remember { mutableStateOf(false) }
    val fontPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        installing = true
        scope.launch {
            val name = withContext(Dispatchers.IO) { CustomFont.install(ctx, uri) }
            installing = false
            Toast.makeText(
                ctx,
                if (name != null) {
                    tr("已应用字体：$name", "Font applied: $name")
                } else {
                    tr("字体文件无法识别，请选择 ttf 或 otf", "Unrecognized font file, choose a ttf or otf")
                },
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    Column {
        // ---- 明暗 ----
        GroupHeader(tr("明暗", "Appearance mode"))
        SettingCard {
            // v1.19.54：跟随系统开关。打开后手动值被系统深色开关覆盖，
            // 下面的白天/夜间开关置灰（而不是隐藏——让用户看到它被接管了）。
            SwitchRow(
                label = tr("跟随系统", "Follow system"),
                subtitle = tr(
                    tr("由系统的深色模式开关决定；关闭后可手动选择白天或夜间", "Driven by the system dark mode; turn off to pick light or dark manually"),
                    "Decide by the system dark mode; turn off to pick light or dark manually",
                ),
                checked = s.darkModeFollowSystem,
            ) { v -> SettingsStore.update { st -> st.copy(darkModeFollowSystem = v) } }
            SettingDivider()
            SwitchRow(
                label = tr("夜间模式", "Dark mode"),
                subtitle = if (s.darkModeFollowSystem) {
                    tr("当前跟随系统，手动切换会自动关闭跟随", "Following system; toggling will turn follow off")
                } else {
                    tr("墨黑底 + 象牙白字", "Ink-black background with ivory text")
                },
                checked = s.darkMode,
                onCheckedChange = {
                    // 手动切换 = 明确表达偏好 → 自动关掉「跟随系统」。
                    SettingsStore.update { st -> st.copy(darkModeFollowSystem = false) }
                    SettingsStore.toggleDarkMode()
                },
            )
            // OLED 纯黑只在夜间有意义，白天模式下隐藏而不是禁用。
            val effectiveDark = if (s.darkModeFollowSystem) false else s.darkMode
            if (s.darkModeFollowSystem || effectiveDark) {
                SettingDivider()
                SwitchRow(
                    label = tr("OLED 纯黑", "OLED true black"),
                    subtitle = tr(
                        tr("夜间背景用纯黑替代深灰；OLED 屏幕上黑色像素不发光，更省电", "Pure black instead of dark grey; unlit pixels save power on OLED"),
                        "Use pure black instead of dark grey; unlit pixels save power on OLED",
                    ),
                    checked = s.oledBlack,
                ) { v -> SettingsStore.update { st -> st.copy(oledBlack = v) } }
            }
        }

        // ---- 界面风格 ----
        GroupHeader(tr("界面风格", "Interface style"))
        SettingCard {
            OptionGroup(
                options = UiStyle.entries.map { styleLabel(it) to it.id },
                selected = s.uiStyle.id,
                onSelect = { id ->
                    SettingsStore.update { st -> st.copy(uiStyle = UiStyle.fromId(id)) }
                },
            )
        }

        // ---- 字体 ----
        GroupHeader(tr("字体", "Font"))
        SettingCard {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text(
                    text = tr("自定义字体", "Custom font"),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = when {
                        installing -> tr("正在应用…", "Applying…")
                        CustomFont.displayName != null -> tr(
                            "当前：${CustomFont.displayName}（已复制到应用私有目录，原文件删除也不影响）",
                            "Current: ${CustomFont.displayName} (copied into app storage; safe if the original is deleted)",
                        )
                        else -> tr(
                            tr("选择本地的 ttf / otf 字体文件，替换应用内全部文字（含歌词与桌面悬浮窗）", "Pick a local ttf / otf file to replace all text (lyrics and overlay included)"),
                            "Pick a local ttf / otf file to replace all text (including lyrics and the overlay)",
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                )
                Spacer(Modifier.height(12.dp))
                SecondaryButton(
                    if (installing) tr("正在应用…", "Applying…")
                    else if (CustomFont.displayName != null) tr("更换字体", "Change font")
                    else tr("选择字体文件", "Choose font file")
                ) {
                    if (installing) return@SecondaryButton
                    // mime 写成 */* 而不是 font/ttf：不少文件管理器给 ttf 报
                    // application/octet-stream，严格过滤会让文件选不中。
                    fontPicker.launch(arrayOf("*/*"))
                }
            }
        }

        // ---- 语言 ----
        GroupHeader(tr("语言", "Language"))
        SettingCard {
            OptionGroup(
                options = AppLanguage.entries.map {
                    when (it) {
                        AppLanguage.AUTO -> tr("跟随系统", "System")
                        AppLanguage.ZH -> "简体中文"
                        AppLanguage.EN -> "English"
                    } to it.id
                },
                selected = s.language.id,
                onSelect = { id ->
                    val lang = AppLanguage.fromId(id)
                    // 立即写全局状态，让同一帧内的 Toast 等非 Composable
                    // 调用点也拿到新语言；tick 自增触发整树重组。
                    I18n.english = when (lang) {
                        AppLanguage.ZH -> false
                        AppLanguage.EN -> true
                        AppLanguage.AUTO -> !I18n.systemIsChinese()
                    }
                    I18n.tick++
                    SettingsStore.update { st -> st.copy(language = lang) }
                },
            )
        }

        // ---- 强调色 ----
        GroupHeader(tr("强调色", "Accent color"))
        SettingCard {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SwitchRow(
                    label = tr("动态取色（Material You）", "Dynamic color (Material You)"),
                    subtitle = tr(
                        tr("强调色与表面色跟随系统壁纸自动生成", "Accent and surface colors derive from your wallpaper"),
                        "Accent and surface colors derive from your wallpaper",
                    ),
                    checked = s.dynamicColor,
                ) { v -> SettingsStore.update { it.copy(dynamicColor = v) } }
                SettingDivider()
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text(
                    text = when {
                        s.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                            tr(
                                tr("正在跟随壁纸取色；关闭上面的开关后可自选强调色", "Following your wallpaper; turn the switch off to pick an accent"),
                                "Following your wallpaper; turn the switch off to pick an accent",
                            )
                        s.accentColor == 0 -> tr("当前使用内置强调色（钢蓝）", "Using the built-in accent (steel blue)")
                        else -> tr(
                            "当前强调色 #${"%06X".format(s.accentColor and 0xFFFFFF)}",
                            "Accent #${"%06X".format(s.accentColor and 0xFFFFFF)}",
                        )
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
            GroupHeader(tr("系统", "System"))
            SettingCard {
                SwitchRow(
                    label = tr("预测性返回手势", "Predictive back gesture"),
                    subtitle = tr(
                        tr("返回时预览目标页面并跟随手指；关闭则立即返回", "Preview the destination while swiping back; turn off to return instantly"),
                        "Preview the destination while swiping back; turn off to return instantly",
                    ),
                    checked = s.predictiveBack,
                ) { v -> SettingsStore.update { it.copy(predictiveBack = v) } }
            }
        }

        // ---- 显示方式 ----
        GroupHeader(tr("显示方式", "Display"))
        SettingCard {
            SwitchRow(
                tr("桌面悬浮窗歌词", "Desktop overlay lyrics"),
                s.overlayEnabled,
                subtitle = tr(
                    tr("在所有应用上方浮一层歌词，可拖动", "Float lyrics above any app; draggable"),
                    "Float lyrics above any app; draggable",
                ),
            ) { v -> SettingsStore.update { it.copy(overlayEnabled = v) } }
        }
        HintText(
            tr(
                tr("关闭后桌面不再浮动歌词；通知栏仍会显示当前歌曲名（不含歌词）。", "When off, no floating lyrics; the notification still shows the track name."),
                "When off, no floating lyrics; the notification still shows the current track name.",
            )
        )

        // ---- 详细设置导航 ----
        GroupHeader(tr("详细设置", "Details"))
        SettingCard {
            SwitchRow(
                label = tr("歌词居中显示", "Center lyrics"),
                subtitle = tr(
                    tr("每行歌词水平居中；默认居左（与 Salt / Apple Music 一致）", "Center each line; off means left-aligned like Salt / Apple Music"),
                    "Center each line; off means left-aligned like Salt / Apple Music",
                ),
                checked = s.lyricCentered,
            ) { v -> SettingsStore.update { st -> st.copy(lyricCentered = v) } }
            SettingDivider()
            // v1.19.54：带上来源页，返回时回到外观页而不是设置一级页。
            NavigationRow(
                title = tr("歌词页", "Lyrics page"),
                subtitle = tr("主题、字色、字号、译文、背景", "Theme, color, size, translation, background"),
                icon = R.drawable.ic_cat_lyric,
                onClick = { onOpenPage(SettingsPage.LYRIC_PAGE) },
            )
            SettingDivider()
            NavigationRow(
                title = tr("桌面悬浮窗", "Desktop overlay"),
                subtitle = tr("字号、行数、颜色、锁定与隐藏", "Size, lines, color, lock and hide"),
                icon = R.drawable.ic_cat_overlay,
                onClick = { onOpenPage(SettingsPage.OVERLAY) },
            )
        }
    }
}

/** 界面风格的显示名（沿用枚举里写死的中文，英文在此处翻译）。 */
private fun styleLabel(style: UiStyle): String = when (style) {
    UiStyle.M3E -> "Material 3 Expressive"
    UiStyle.MIUIX -> tr("Miuix 风格", "Miuix style")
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