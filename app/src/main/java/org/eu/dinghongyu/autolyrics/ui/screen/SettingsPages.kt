/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 *
 * 部分歌词格式的解析流程参考了以下开源项目（详见 BUILD.md 的调研记录）：
 *   - lyswhut/lx-music-desktop (Apache-2.0)
 *   - Robotxm/ESLyric-LyricsSource (GPL-3.0)
 *   - jsososo/QQMusicApi (GPL-3.0)
 */

package org.eu.dinghongyu.autolyrics.ui.screen

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.eu.dinghongyu.autolyrics.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.eu.dinghongyu.autolyrics.data.PlayerThemeMode
import org.eu.dinghongyu.autolyrics.data.PrecisionMode
import org.eu.dinghongyu.autolyrics.lyric.LyricRepository
import org.eu.dinghongyu.autolyrics.media.MediaSessionWatcher
import org.eu.dinghongyu.autolyrics.ui.components.ColorWheel
import org.eu.dinghongyu.autolyrics.util.AlbumTextColor
import org.eu.dinghongyu.autolyrics.util.SettingsStore

/**
 * 各设置二级页的正文实现。
 *
 * 单独一个文件，因为 [SettingsScreen] 只负责「目录 → 二级页」的路由，
 * 而具体设置项有 30 多条，混在一起会让目录部分被淹没。
 *
 * 共同约定：
 *  - 每页开头是 [GroupHeader]，下方跟 [SettingCard]
 *  - 行间用 [SettingDivider]，不给每行套卡片
 *  - 页面级操作（清缓存等）单独一个整宽按钮，放在末尾
 */

/* ==================================================================== *
 *  显示方式 —— v1.19.52 已并入「外观」页（AppearancePage），独立页面删除
 * ==================================================================== */

/* ==================================================================== *
 *  歌词页
 * ==================================================================== */

/**
 * 歌词页的全部设置。也被 [org.eu.dinghongyu.autolyrics.ui.screen.HomeScreen]
 * 右上角的滑块按钮直接调用（所以它必须是 public 且不依赖任何导航）。
 */
@Composable
fun LyricPageSettings() {
    val s by SettingsStore.settings.collectAsState()
    // 实际生效的歌词页主题（跟随全局时由 darkMode 决定）。
    // ⭐ v1.19.72 第四轮（2.1）：同 HomeScreen，必须传有效明暗。
    val activeTheme = s.playerThemeMode.resolve(
        org.eu.dinghongyu.autolyrics.ui.theme.LocalEffectiveDark.current
    )
    // v1.19.39：自动取色的**参考色**。
    //
    // 设置页本身没有流光背景可采样，所以这里用「主题倾向 + 中性背景」
    // 估算一个参考值，供色轮初值与预览使用。
    // 真正的取色发生在歌词页（那里有实时背景色）。
    val autoColor = remember(activeTheme) {
        AlbumTextColor.textColorFor(
            background = if (activeTheme.isDarkTheme) 0xFF141210.toInt() else 0xFFF2EFEA.toInt(),
        )
    }
    Column {
        // v1.19.52：原叫「外观」——与一级页新增的「外观」重名，改为「主题与颜色」。
        GroupHeader(tr("主题与颜色", "Theme & colors", "主題與顏色"))
        SettingCard {
            // v1.19.34：歌词页主题改成三档。
            // 默认「跟随全局」：设置页右上角那个太阳/月亮切到白天，歌词页就是
            // 浅色流光；切到夜间就是深色流光。也可用下面两档强制。
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text(
                    tr("歌词页主题", "Lyrics page theme", "歌詞頁主題"),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    tr("默认跟随全局白天/夜间切换；歌词颜色按背景自动求解（半透明字色）", "Follows the global light/dark switch; lyric color is solved from the background (translucent text)", "預設跟隨全域白天／夜間切換；歌詞顏色依背景自動求解（半透明字色）"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                )
            }
            OptionGroup(
                options = PlayerThemeMode.entries.map { it.label to it.name },
                selected = s.playerThemeMode.name,
                // 注意：这里**不能**写 `?: return@OptionGroup` —— 标签指向的是
                // OptionGroup(...) 调用表达式，而 lambda 实际传给 onSelect 参数，
                // 编译期会报「标签不指向函数」。用 let 表达「取不到就什么都不做」。
                onSelect = { name ->
                    PlayerThemeMode.entries.firstOrNull { it.name == name }?.let { mode ->
                        SettingsStore.update { st -> st.copy(playerThemeMode = mode) }
                    }
                },
            )
            SettingDivider()
            SliderRow(
                label = tr("歌词字号", "Lyric text size", "歌詞字級"),
                valueLabel = "${s.inAppFontSizeSp.toInt()} sp",
                value = s.inAppFontSizeSp,
                valueRange = 12f..40f,
            ) { v -> SettingsStore.update { st -> st.copy(inAppFontSizeSp = v) } }
            SettingDivider()
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text(
                    tr("歌词颜色", "Lyric color", "歌詞顏色"),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    if (s.inAppTextColor == 0) {
                        tr("默认按背景自动取色（半透明字色，每首歌随封面变化）。在这里改色会固定成你选的颜色。", "Auto-picked from the background (translucent text, varies per cover). Picking a color fixes it.", "預設依背景自動取色（半透明字色，每首歌隨封面變化）。在此改色會固定為你選擇的顏色。")
                    } else {
                        "已固定为 ${colorLabel(Color(s.inAppTextColor), s.inAppTextColor)}，不再随背景自动取色；未唱部分自动降低亮度。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                )
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ColorWheel(
                        // v1.19.37：初值用**当前实际生效的字色**。
                        // 自动取色时它随背景变化，不再是主题的固定基准色 ——
                        // 用固定色当初值会让色轮显示的颜色与实际不符。
                        initial = if (s.inAppTextColor != 0) s.inAppTextColor else autoColor,
                        // ⭐ v1.20.1：**确认初值 ≠ 选择颜色**。
                        //
                        // 色轮面板打开时显示的是 `initial`（自动模式下就是
                        // `autoColor`）。用户点开看一眼、不动、点「确定」，
                        // 回来的就是 `autoColor` 本身 —— 旧实现把它当作用户
                        // 自选色存进 `inAppTextColor`，从此字色被永久固定。
                        //
                        // 用户实测症状：每首歌歌词颜色一样，设置里写着
                        // 「已固定为 #605F5D」，而 #605F5D 恰好是浅色主题的
                        // autoColor；用户坚称没改过颜色 —— 确实没改，只是点了确定。
                        //
                        // 现在把"确定了一个与自动取色相同的颜色"解释为
                        // **恢复自动取色**（写 0）。真想固定成那个色也做得到：
                        // 稍微动一下色轮再调回去即可（那时是明确表达）。
                        onConfirm = { argb ->
                            val target = if (AlbumTextColor.isSameAsAutoColor(argb, autoColor)) {
                                0
                            } else {
                                argb
                            }
                            SettingsStore.updateNow { st -> st.copy(inAppTextColor = target) }
                        },
                        onCancel = {},
                        size = 150.dp,
                    )
                    Spacer(Modifier.width(16.dp))
                    QuickColorRow(
                        current = if (s.inAppTextColor != 0) s.inAppTextColor else autoColor,
                        // 快速色是明确点某个色块，语义清楚 —— 不做"等于自动色就清空"
                        // 的处理，否则用户点白色想固定白色会失效。
                        onPick = { argb -> SettingsStore.updateNow { st -> st.copy(inAppTextColor = argb) } },
                    )
                }
                // 「恢复主题自带色」：把自定义清掉，回到主题的配套字色。
                if (s.inAppTextColor != 0) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        tr("恢复自动取色", "Restore auto color", "還原自動取色"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable {
                            SettingsStore.updateNow { st -> st.copy(inAppTextColor = 0) }
                        },
                    )
                }
            }
            SettingDivider()
            SwitchRow(
                tr("保持屏幕常亮", "Keep screen on", "保持螢幕常亮"),
                s.keepScreenOn,
                subtitle = tr("停留在歌词页时不自动熄屏；离开歌词页自动恢复系统设置", "Keep the screen awake on the lyrics page; restored when leaving", "停留在歌詞頁時不自動熄螢；離開歌詞頁自動還原系統設定"),
            ) { v -> SettingsStore.update { it.copy(keepScreenOn = v) } }
            SettingDivider()
            SwitchRow(
                tr("精简模式", "Minimal mode", "精簡模式"),
                s.inAppMinimal,
                subtitle = tr("隐藏封面、歌名与进度条，只留歌词（也可直接点封面切换）", "Hide cover, title and progress; lyrics only (tap the cover to toggle)", "隱藏封面、歌名與進度條，只留歌詞（也可直接點封面切換）"),
            ) { v -> SettingsStore.update { it.copy(inAppMinimal = v) } }
        }

        GroupHeader(tr("歌词内容", "Lyric content", "歌詞內容"))
        SettingCard {
            SwitchRow(
                tr("逐字染色", "Word-by-word coloring", "逐字染色"),
                s.wordByWordEnabled,
                subtitle = tr("拿到逐字歌词时按字擦亮；关闭则整行高亮", "Light up word by word when available; off highlights whole lines", "取得逐字歌詞時逐字擦亮；關閉則整行Highlight"),
            ) { v -> SettingsStore.update { it.copy(wordByWordEnabled = v) } }
            SettingDivider()
            SwitchRow(
                tr("显示译文", "Show translation", "顯示譯文"),
                s.showTranslation,
                subtitle = tr("在原文下方以小字显示翻译行", "Show the translation in small text under each line", "在原文下方以小字顯示翻譯行"),
            ) { v -> SettingsStore.update { it.copy(showTranslation = v) } }
            SettingDivider()
            // v1.19.57：从「外观 → 详细设置」移到此处（用户要求）。
            // 它管的是歌词正文的排版，和「逐字染色 / 显示译文」是同一类偏好，
            // 放在歌词页设置里比放在外观页更符合「改歌词长什么样就去歌词页找」。
            SwitchRow(
                tr("歌词居中显示", "Center lyrics", "歌詞置中顯示"),
                s.lyricCentered,
                subtitle = tr(
                    "每行歌词水平居中；默认居左",
                    "Center each line; off means left-aligned", "每行歌詞水平置中；預設靠左",
                ),
            ) { v -> SettingsStore.update { it.copy(lyricCentered = v) } }
        }

        GroupHeader(tr("桌面悬浮窗", "Desktop overlay", "桌面懸浮視窗"))
        SettingCard {
            // v1.8.3。归在这一组而不是「歌词内容」里，是因为它描述的是
            // 歌词页**对悬浮窗的影响**，用户找的时候是冲着"悬浮窗"去的。
            SwitchRow(
                tr("在歌词页时隐藏悬浮窗", "Hide overlay on the lyrics page", "在歌詞頁時隱藏懸浮視窗"),
                s.hideOverlayInLyricsPage,
                subtitle = tr("普通与精简模式都算：看歌词时桌面不再飘同一份内容，离开后自动回来", "Both normal and minimal modes; the overlay returns when you leave", "一般與精簡模式皆適用：看歌詞時桌面不再飄同一份內容，離開後自動回來"),
            ) { v -> SettingsStore.update { it.copy(hideOverlayInLyricsPage = v) } }
        }

        GroupHeader(tr("背景", "Background", "背景"))
        SettingCard {
            SwitchRow(
                tr("流动背景", "Flowing background", "流動背景"),
                s.fluidBackground,
                subtitle = tr("以封面驱动的流光背景（三层旋转 + 模糊合成）；关闭则为静态磨砂封面", "Cover-driven flowing light background (three rotating layers, blurred); off uses a static blurred cover", "以封面驅動的流光背景（三層旋轉 + 模糊合成）；關閉則為靜態磨砂封面"),
            ) { v -> SettingsStore.update { it.copy(fluidBackground = v) } }
            SettingDivider()
            SwitchRow(
                tr("暂停时冻结背景动画", "Freeze background while paused", "暫停時凍結背景動畫"),
                s.freezeBackdropOnPause,
                subtitle = tr("暂停约 2 秒后停止背景运算以省电；切歌间隙不会误冻", "Stops rendering about 2s after pausing to save power; song gaps are not frozen", "暫停約 2 秒後停止背景運算以省電；切歌間隙不會誤凍"),
            ) { v -> SettingsStore.update { it.copy(freezeBackdropOnPause = v) } }
        }

        GroupHeader(tr("当前生效", "Currently effective", "目前生效"))
        SettingCard {
            val activeColor = if (s.inAppTextColor != 0) s.inAppTextColor else activeTheme.lyricColor
            InfoRow(tr("歌词页主题", "Lyrics page theme", "歌詞頁主題"), activeTheme.label)
            SettingDivider()
            InfoRow(tr("已唱 / 逐字擦亮色", "Sung / word-by-word color", "已唱／逐字擦亮色"), colorLabel(Color(activeColor), activeColor))
            SettingDivider()
            InfoRow(tr("未唱部分", "Unsung part", "未唱部分"), colorLabel(Color(activeColor).copy(alpha = 0.45f), activeColor))
        }
    }
}

/** 把 ARGB 显示成 #AARRGGBB 文本。 */
private fun colorLabel(c: Color, argb: Int): String =
    "#%06X".format(argb and 0xFFFFFF)

/* ==================================================================== *
 *  悬浮窗
 * ==================================================================== */

@Composable
fun OverlaySettings() {
    val s by SettingsStore.settings.collectAsState()
    Column {
        GroupHeader(tr("文字", "Text", "文字"))
        SettingCard {
            SliderRow(
                label = tr("字号", "Text size", "字級"),
                valueLabel = "${s.fontSizeSp.toInt()} sp",
                value = s.fontSizeSp,
                valueRange = 12f..30f,
            ) { v -> SettingsStore.update { it.copy(fontSizeSp = v) } }
            SettingDivider()
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text(
                    tr("字体颜色", "Text color", "字型顏色"),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ColorWheel(
                        initial = s.overlayTextColor,
                        onConfirm = { argb -> SettingsStore.updateNow { it.copy(overlayTextColor = argb) } },
                        onCancel = {},
                        size = 150.dp,
                    )
                    Spacer(Modifier.width(16.dp))
                    QuickColorRow(
                        current = s.overlayTextColor,
                        onPick = { argb -> SettingsStore.updateNow { it.copy(overlayTextColor = argb) } },
                    )
                }
            }
        }

        GroupHeader(tr("显示内容", "Content", "顯示內容"))
        SettingCard {
            OptionGroup(
                options = listOf(
                    tr("仅当前句", "Current line only", "僅目前句") to "current",
                    tr("当前句 + 下一句", "Current + next line", "目前句 + 下一句") to "current_next",
                ),
                selected = s.overlayLineMode,
                onSelect = { v -> SettingsStore.update { it.copy(overlayLineMode = v) } },
            )
            SettingDivider()
            SwitchRow(
                tr("显示译文", "Show translation", "顯示譯文"),
                s.overlayTranslation,
                subtitle = tr("悬浮窗空间小，默认关闭（与歌词页独立）", "Off by default since the overlay is small (independent of the lyrics page)", "懸浮視窗空間小，預設關閉（與歌詞頁獨立）"),
            ) { v -> SettingsStore.update { it.copy(overlayTranslation = v) } }
            SettingDivider()
            SwitchRow(
                tr("逐字染色", "Word-by-word coloring", "逐字染色"),
                s.overlayWordByWord,
                subtitle = tr("开启后按字擦亮；关闭则整行高亮（与歌词页独立）", "Light up word by word when on; whole lines when off (independent of the lyrics page)", "開啟後逐字擦亮；關閉則整行Highlight（與歌詞頁獨立）"),
            ) { v -> SettingsStore.update { it.copy(overlayWordByWord = v) } }
        }

        GroupHeader(tr("行为", "Behavior", "行為"))
        SettingCard {
            SwitchRow(
                tr("锁定位置", "Lock position", "鎖定位置"),
                s.overlayLocked,
                // v1.18.8：解锁入口只剩这里。
                // v1.19.46：通知栏「解锁桌面歌词」按钮回归——文案随之更新，
                // 不再说「只能回设置页解」。
                subtitle = tr("锁定后只显示歌词、不可拖动、点击穿透；可在通知栏或此处解锁", "Lyrics only, no dragging, taps pass through; unlock from the notification or here", "鎖定後只顯示歌詞、不可拖曳、點擊穿透；可從通知欄或此處解鎖"),
            ) { v -> SettingsStore.update { it.copy(overlayLocked = v) } }
            SettingDivider()
            SwitchRow(
                tr("透明背景", "Transparent background", "透明背景"),
                s.overlayTransparentBg,
                subtitle = tr("不渲染底框，纯文字叠加在任意画面上；悬浮窗标题行也能切", "No background panel; text only over any app (also toggleable in the overlay title bar)", "不繪製底框，純文字疊加在任意畫面上；懸浮視窗標題列也能切換"),
            ) { v -> SettingsStore.update { it.copy(overlayTransparentBg = v) } }
            SettingDivider()
            SwitchRow(
                tr("暂停时自动隐藏", "Auto-hide when paused", "暫停時自動隱藏"),
                s.autoHideOnPause,
                subtitle = tr("歌曲暂停或停止时收起悬浮窗", "Collapse the overlay when playback pauses or stops", "歌曲暫停或停止時收起懸浮視窗"),
            ) { v -> SettingsStore.update { it.copy(autoHideOnPause = v) } }
        }
    }
}

/* ==================================================================== *
 *  歌词源
 * ==================================================================== */

@Composable
fun SourceSettings() {
    val s by SettingsStore.settings.collectAsState()
    Column {
        GroupHeader(tr("启用与顺序", "Enabled & order", "啟用與順序"))
        HintText("从上到下依次尝试，前一个拿不到就自动回退到下一个。")
        SettingCard {
            s.sourceOrder.forEachIndexed { i, sourceId ->
                if (i > 0) SettingDivider()
                SourceRow(
                    sourceId = sourceId,
                    enabled = sourceId in s.enabledSources,
                    canMoveUp = i > 0,
                    canMoveDown = i < s.sourceOrder.lastIndex,
                    onToggle = { on ->
                        SettingsStore.update { st ->
                            st.copy(
                                enabledSources = if (on) {
                                    st.enabledSources + sourceId
                                } else {
                                    st.enabledSources - sourceId
                                },
                            )
                        }
                    },
                    onMove = { delta ->
                        SettingsStore.update { st ->
                            st.copy(sourceOrder = st.sourceOrder.move(i, i + delta))
                        }
                    },
                )
            }
        }
        HintText(tr("至少保留一个源，全部禁用将拿不到任何歌词。", "Keep at least one source enabled; disabling all means no lyrics at all.", "至少保留一個來源，全部停用將無法取得任何歌詞。"))
    }
}

@Composable
private fun SourceRow(
    sourceId: String,
    enabled: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onToggle: (Boolean) -> Unit,
    onMove: (Int) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle(!enabled) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = LyricRepository.sourceName(sourceId),
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            )
            Text(
                text = if (enabled) tr("已启用", "On", "已啟用") else tr("已禁用", "Off", "已停用"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        }
        // 排序箭头：两个 28dp 触控目标，但视觉上只有细线
        OrderArrow(up = true, enabled = canMoveUp) { onMove(-1) }
        Spacer(Modifier.width(4.dp))
        OrderArrow(up = false, enabled = canMoveDown) { onMove(1) }
        Spacer(Modifier.width(8.dp))
        androidx.compose.material3.Switch(
            checked = enabled,
            onCheckedChange = onToggle,
            colors = ivorySwitchColors(),
        )
    }
}

@Composable
private fun OrderArrow(up: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val tint = if (enabled) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
    Box(
        Modifier
            // 28dp —— **故意低于 48dp 无障碍下限**，不要"顺手"补热区。
            //
            // 这是密集列表行的内联控件（同一行还有源名称与 Switch）。
            // 补到 48dp 的后果是**行高被撑高**（行高由最高子元素决定），
            // 5 个源多占约 40dp；更糟的是上下两个箭头会紧挨在一起、
            // 热区几乎零间距，误触率反而上升。
            //
            // 这种"密集控件"在 Material 里是允许的，前提是可达性由别处保证：
            // 这里是 Switch（标准尺寸）+ 整行本身。
            //
            // 与它相对的是 `CornerIcon` / `ThemeToggleButton` —— 那两个是
            // 独立按钮、周围没有竞争，所以补了 `minimumInteractiveComponentSize`。
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (up) "↑" else "↓",
            fontSize = 14.sp,
            color = tint,
        )
    }
}

/* ==================================================================== *
 *  监听范围
 * ==================================================================== */

@Composable
fun BlockedAppsPage(permTick: Int) {
    val s by SettingsStore.settings.collectAsState()
    var refreshKey by remember { mutableIntStateOf(0) }
    val detected = remember(permTick, refreshKey) {
        MediaSessionWatcher.snapshots().map { it.pkg }.distinct()
    }

    Column {
        GroupHeader(tr("不监听的应用", "Apps excluded", "不監聽的應用程式"))
        HintText(
            tr(
                "关掉某个应用后，它播放时不会再抓取信息，也不会出歌词。",
                "When an app is turned off, its playback is no longer read and no lyrics are fetched.",
                "關掉某個應用程式後，它播放時不會再抓取資訊，也不會出現歌詞。",
            ),
        )

        if (detected.isEmpty()) {
            SettingCard {
                Text(
                    tr("暂未检测到任何播放中的应用", "No apps currently playing detected", "暫未偵測到任何播放中的應用程式"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            SettingCard {
                detected.forEachIndexed { i, pkg ->
                    if (i > 0) SettingDivider()
                    val blocked = pkg in s.blockedPackages
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                SettingsStore.update { st ->
                                    st.copy(
                                        blockedPackages = if (blocked) {
                                            st.blockedPackages - pkg
                                        } else {
                                            st.blockedPackages + pkg
                                        },
                                    )
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = friendlyAppName(pkg),
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (blocked) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = pkg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            )
                        }
                        androidx.compose.material3.Switch(
                            checked = !blocked,
                            onCheckedChange = { on ->
                                SettingsStore.update { st ->
                                    st.copy(
                                        blockedPackages = if (on) {
                                            st.blockedPackages - pkg
                                        } else {
                                            st.blockedPackages + pkg
                                        },
                                    )
                                }
                            },
                            colors = ivorySwitchColors(),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        SecondaryButton(tr("重新检测播放中的应用", "Rescan for playing apps", "重新偵測播放中的應用程式")) { refreshKey++ }
    }
}

private fun friendlyAppName(pkg: String): String = when (pkg) {
    "com.spotify.music" -> "Spotify"
    "com.apple.android.music" -> "Apple Music"
    "com.google.android.apps.youtube.music" -> "YouTube Music"
    "com.netease.cloudmusic" -> tr("网易云音乐", "NetEase Music", "網易雲音樂")
    "com.tencent.qqmusic" -> tr("QQ 音乐", "QQ Music", "QQ 音樂")
    "com.kugou.android", "com.kugou.android.lite" -> tr("酷狗音乐", "Kugou Music", "酷狗音樂")
    "cn.kuwo.player" -> tr("酷我音乐", "Kuwo Music", "酷我音樂")
    "com.tencent.qqmusiccar" -> tr("QQ 音乐（车机）", "QQ Music (car)", "QQ 音樂（車機）")
    "com.music.163.mobile" -> tr("网易云音乐（旧版）", "NetEase Music (legacy)", "網易雲音樂（舊版）")
    else -> pkg.substringAfterLast('.')
}

/* ==================================================================== *
 *  取词引擎
 * ==================================================================== */

@Composable
fun EngineSettings() {
    val s by SettingsStore.settings.collectAsState()
    Column {
        GroupHeader(tr("时间精度", "Time precision", "時間精度"))
        SettingCard {
            OptionGroup(
                options = PrecisionMode.entries.map { it.label to it.name },
                selected = s.precisionMode.name,
                onSelect = { name ->
                    PrecisionMode.entries.firstOrNull { it.name == name }?.let { mode ->
                        SettingsStore.update { it.copy(precisionMode = mode) }
                    }
                },
            )
        }
        HintText(s.precisionMode.desc)

        // ⭐⭐ v1.20.5（第十一轮）：平滑滞后的两个可选修复。
        //
        // ## 为什么需要开关而不是直接改掉
        //
        // 真机数据显示：时钟对播放位置的跟踪误差只有 1ms，但用户仍感觉
        // 逐字"比实际唱得慢"。定位到 PRECISE 档的一阶低通带来约 93ms
        // 稳态滞后（pollMs × (1-α)/α）。
        //
        // 但"关掉平滑"和"补偿滞后"都会改变时间轴行为 ——
        // 按项目纪律，这种改变必须由用户主动选择，不能静默生效。
        GroupHeader(tr("逐字同步修正", "Karaoke sync fix", "逐字同步修正"))
        SettingCard {
            SwitchRow(
                label = tr("关闭进度平滑", "Disable position smoothing", "關閉進度平滑"),
                subtitle = tr(
                    "去掉约 90ms 的平滑滞后。若逐字看起来偏慢，先试这个。",
                    "Removes the ~90 ms smoothing lag. Try this first if the wipe runs late.",
                    "去掉約 90ms 的平滑滯後。若逐字看起來偏慢，先試這個。",
                ),
                checked = s.lagFixNoSmoothing,
            ) { v -> SettingsStore.update { it.copy(lagFixNoSmoothing = v) } }

            SwitchRow(
                label = tr("补偿平滑滞后", "Compensate smoothing lag", "補償平滑滯後"),
                subtitle = tr(
                    "保留抖动过滤，用实测滞后量前移。每首歌每次播放单独测量。",
                    "Keeps jitter filtering; shifts ahead by the measured lag, re-measured each track and each play.",
                    "保留抖動過濾，用實測滯後量前移。每首歌每次播放單獨測量。",
                ),
                checked = s.lagFixCompensate,
            ) { v -> SettingsStore.update { it.copy(lagFixCompensate = v) } }
        }
        HintText(
            if (s.lagFixNoSmoothing) {
                tr(
                    "已关闭平滑：滞后消失，但播放器上报抖动可能让字轻微闪动。两个都开时以本项为准。",
                    "Smoothing off: the lag is gone, but jitter may make words flicker slightly. This takes precedence if both are on.",
                    "已關閉平滑：滯後消失，但播放器上報抖動可能讓字輕微閃動。兩個都開時以本項為準。",
                )
            } else if (s.lagFixCompensate) {
                tr(
                    "已开启补偿：补偿量由运行时实测（非固定值）。快进/快退后约 0.3 秒内可能略超前。",
                    "Compensation on: the amount is measured at runtime, not fixed. For about 0.3 s after a seek the wipe may run slightly ahead.",
                    "已開啟補償：補償量由執行時實測（非固定值）。快進／快退後約 0.3 秒內可能略超前。",
                )
            } else {
                tr(
                    "两项都关时保持原行为。若不确定，先只开「关闭进度平滑」—— 它没有过渡期副作用。",
                    "Both off keeps the original behaviour. If unsure, try only \"Disable position smoothing\" — it has no transient side effect.",
                    "兩項都關時保持原行為。若不確定，先只開「關閉進度平滑」—— 它沒有過渡期副作用。",
                )
            },
        )

        GroupHeader(tr("时间校准", "Time calibration", "時間校準"))
        SettingCard {
            SliderRow(
                label = tr("全局偏移", "Global offset", "全域偏移"),
                valueLabel = "${s.globalOffsetMs} ms",
                value = s.globalOffsetMs.toFloat(),
                valueRange = -3000f..3000f,
                steps = 59,
            ) { v -> SettingsStore.update { st -> st.copy(globalOffsetMs = v.toLong()) } }
        }
        HintText(tr("歌词比歌曲快/慢时用它微调。正数=歌词延后出现。", "Fine-tune if lyrics run ahead or behind. Positive delays the lyrics.", "歌詞比歌曲快／慢時用它微調。正數＝歌詞延後出現。"))

        // v1.19.54：「维护」整组已移到「关于」页（MaintenanceSection）——
        // 缓存与自定义字体属于应用级资产，不属于引擎参数。
        HintText(tr("清理缓存、删除自定义字体等维护操作已移到「关于」页。", "Cache clearing and font removal moved to the About page.", "清理快取、刪除自訂字型等維護操作已移至「關於」頁。"))
    }
}

/* ==================================================================== *
 *  小组件
 * ==================================================================== */

/**
 * 「标签 — 值」一行。
 *
 * internal 而非 private：关于页的「应用版本」行是同一套视觉，
 * 复制一份只会让两处样式日后分叉。
 *
 * v1.13.6：新增可选的 [trailing] 插槽（行内最右端）。
 * 默认空 —— 全项目若干处调用都只传两个参数，行为完全不变。
 * 关于页的「应用版本」用它挂「检测更新」入口。
 */
@Composable
internal fun InfoRow(
    label: String,
    value: String,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 13.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        trailing?.let {
            Spacer(Modifier.width(12.dp))
            it()
        }
    }
}

/**
 * 次要按钮：透明底+ 细描边，而不是 M3 默认那块实心彩色圆角矩形。
 * 这是把「AI 味」从按钮上去掉的关键——默认 Button 的容器色在深色主题下
 * 永远是一块突兀的色块。
 */
@Composable
fun SecondaryButton(
    text: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
            .padding(vertical = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** 把列表里的元素从 [from] 挪到 [to]，越界时原样返回。 */
internal fun <T> List<T>.move(from: Int, to: Int): List<T> {
    if (from !in indices || to !in indices) return this
    val mutable = toMutableList()
    val item = mutable.removeAt(from)
    mutable.add(to, item)
    return mutable
}
