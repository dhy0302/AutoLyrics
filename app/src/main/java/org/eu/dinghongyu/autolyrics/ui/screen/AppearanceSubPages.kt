/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.screen

import android.os.Build
import android.widget.Toast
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.eu.dinghongyu.autolyrics.R
import org.eu.dinghongyu.autolyrics.data.AppLanguage
import org.eu.dinghongyu.autolyrics.data.UiStyle
import org.eu.dinghongyu.autolyrics.i18n.I18n
import org.eu.dinghongyu.autolyrics.i18n.tr
import org.eu.dinghongyu.autolyrics.ui.theme.LocalEffectiveDark
import org.eu.dinghongyu.autolyrics.util.CustomFont
import org.eu.dinghongyu.autolyrics.util.SettingsStore
import org.eu.dinghongyu.autolyrics.util.ThemeResolution

/**
 * 「外观」的三个分类子页（v1.20.0 信息架构重构）。
 *
 * ## 为什么单独成文件
 *
 * 重构前所有外观相关设置摊在 `AppearancePage.kt` 一个文件里，页面本身
 * 也有六七屏长。用户要改个字体，得先滚过明暗、风格、语言才找得到。
 *
 * 现在 [AppearancePage] 只做目录（三个 `NavigationRow`），内容按
 * 「用户想改什么」拆成三页：
 *
 * | 页面 | 回答的问题 |
 * | --- | --- |
 * | [ThemeAppearanceSettings] | 界面长什么样？（风格、明暗、配色） |
 * | [TypeLanguageSettings] | 文字怎么显示？（字体、语言） |
 * | [DisplayAppearanceSettings] | 显示与交互？（悬浮窗、返回手势、详细设置） |
 *
 * ## 迁移原则：**只搬家，不改行为**
 *
 * 每个设置项的写入方式、判据、副作用顺序都逐字保留。有几处是历史 bug 的
 * 修复点（夜间模式的 `checked`、OLED 的显示条件、语言切换的 `I18n.tick++`），
 * 迁移时保留了原有注释并额外标注，防止后来者"顺手简化"。
 *
 * ## 为什么都用 `Column` 而不是 `LazyColumn`
 *
 * 外层 [SettingsSubPageContent] 已经是 `LazyColumn`，并把它当**单个 item**
 * 包住 `PageBody`。这里再嵌一层懒加载会得到"懒列表套懒列表"，
 * 在测量阶段拿不到有界高度，滚动会失效（项目里踩过）。
 */

// ============================ 主题与配色 ============================

/**
 * 主题与配色：界面风格 / 明暗 / 强调色。
 *
 * 分组顺序按用户理解成本排列：先选"什么风格"，再定"亮还是暗"，
 * 最后才是"用哪个颜色"。
 *
 * 反过来（先配色后明暗）会让用户在深色下选好的强调色，切到浅色后
 * 观感突变，容易以为是坏掉了。
 */
@Composable
fun ThemeAppearanceSettings() {
    val s by SettingsStore.settings.collectAsState()

    // ⭐ **全局唯一来源**，与 App 其余部分完全一致（v1.19.72 第四轮 2.1）。
    //
    // 修复前这里写的是 `if (s.darkModeFollowSystem) false else s.darkMode`
    // —— 跟随系统时硬编码为浅色，系统夜间 + 跟随开时会判"不是深色"，
    // 于是 OLED 选项不显示、夜间模式开关显示错误状态。
    //
    // ⚠️ 必须在第一个使用者之前声明（Kotlin 局部变量有顺序要求）。
    val effectiveDark = LocalEffectiveDark.current

    // ---- 风格 ----
    GroupHeader(tr("界面风格", "Interface style", "介面風格"))
    SettingCard {
        OptionGroup(
            options = UiStyle.entries.map { styleLabel(it) to it.id },
            selected = s.uiStyle.id,
            onSelect = { id ->
                SettingsStore.update { st -> st.copy(uiStyle = UiStyle.fromId(id)) }
            },
        )
    }

    // ---- 明暗 ----
    GroupHeader(tr("明暗", "Appearance mode", "外觀模式"))
    SettingCard {
        // 跟随系统开关。打开后手动值被系统深色开关覆盖，
        // 下面的夜间模式开关显示"当前跟随系统"（而不是隐藏 ——
        // 让用户看到它被接管了）。
        SwitchRow(
            label = tr("跟随系统", "Follow system", "跟隨系統"),
            subtitle = tr(
                "由系统的深色模式开关决定；关闭后可手动选择白天或夜间",
                "Driven by the system dark mode; turn off to pick light or dark manually",
                "由系統的深色模式開關決定；關閉後可手動選擇白天或夜間",
            ),
            checked = s.darkModeFollowSystem,
        ) { v -> SettingsStore.update { st -> st.copy(darkModeFollowSystem = v) } }

        SettingDivider()

        SwitchRow(
            label = tr("夜间模式", "Dark mode", "夜間模式"),
            subtitle = if (s.darkModeFollowSystem) {
                tr(
                    "当前跟随系统，手动切换会自动关闭跟随",
                    "Following system; toggling will turn follow off",
                    "目前跟隨系統，手動切換會自動關閉跟隨",
                )
            } else {
                tr("墨黑底 + 象牙白字", "Ink-black background with ivory text", "墨黑底 + 象牙白字")
            },
            // ⭐★ **不要改成 `s.darkMode`**（v1.19.72 第四轮 2.2）。
            //
            // 修复前 `checked = s.darkMode`。跟随系统时：
            // 系统夜间 → effectiveDark=true（界面确实是深色），
            // 但 s.darkMode 可能仍是 false → 开关显示"关"
            // → **开关与实际主题相反**，用户会以为开关坏了。
            checked = effectiveDark,
            onCheckedChange = { target ->
                // ⭐★ **必须是一次写入，不要拆成两步**。
                //
                // 修复前是：
                //     SettingsStore.update { it.copy(darkModeFollowSystem = false) }
                //     SettingsStore.toggleDarkMode()
                // 三个问题：
                //   1. 两次赋值之间有中间帧（跟随已关、darkMode 未变）→ 界面闪
                //   2. toggleDarkMode() 内部又关一次跟随（冗余）
                //   3. toggleDarkMode() 翻的是"当前手动值"，不是用户点的目标值
                //      —— 若手动值恰好等于目标，点了等于没点
                //
                // setDarkTheme 的语义就是"用户明确指定了这个明暗"，
                // 一次写入 目标值 + 关跟随，与复选框行为完全一致。
                SettingsStore.setDarkTheme(target)
            },
        )

        // OLED 纯黑只在夜间有意义，白天模式下**隐藏**而不是禁用。
        //
        // 判据用生产函数（v1.19.73）：语义 = 实际是深色。
        // 修复前是 `if (s.darkModeFollowSystem || effectiveDark)` ——
        // 跟随系统时**无条件显示**，哪怕实际是浅色。
        //
        // 第 2 个实参传 `true` 是"只为询问是否深色"，黑开关本身不影响判定
        //（见 ThemeResolution.oledActive 的实现：effectiveDark && oledBlack）。
        if (ThemeResolution.oledActive(effectiveDark = effectiveDark, oledBlack = true)) {
            SettingDivider()
            SwitchRow(
                label = tr("OLED 纯黑", "OLED true black", "OLED 純黑"),
                subtitle = tr(
                    "夜间背景用纯黑替代深灰；OLED 屏幕上黑色像素不发光，更省电",
                    "Pure black instead of dark grey; unlit pixels save power on OLED",
                    "夜間背景以純黑取代深灰；OLED 螢幕上黑色像素不發光，更省電",
                ),
                checked = s.oledBlack,
            ) { v -> SettingsStore.update { st -> st.copy(oledBlack = v) } }
        }
    }

    // ---- 配色 ----
    GroupHeader(tr("配色", "Color", "配色"))
    SettingCard {
        // 动态取色（Material You）紧跟强调色之前 —— 它决定强调色是否可手动选。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SwitchRow(
                label = tr(
                    "动态取色（Material You）",
                    "Dynamic color (Material You)",
                    "動態取色（Material You）",
                ),
                subtitle = tr(
                    "强调色与表面色跟随系统壁纸自动生成",
                    "Accent and surface colors derive from your wallpaper",
                    "強調色與表面色跟隨系統桌布自動產生",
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
                            "正在跟随壁纸取色；关闭上面的开关后可自选强调色",
                            "Following your wallpaper; turn the switch off to pick an accent",
                            "正在跟隨桌布取色；關閉上方開關後可自訂強調色",
                        )
                    s.accentColor == 0 -> tr(
                        "当前使用内置强调色（钢蓝）",
                        "Using the built-in accent (steel blue)",
                        "目前使用內建強調色（鋼藍）",
                    )
                    else -> tr(
                        "当前强调色 #${"%06X".format(s.accentColor and 0xFFFFFF)}",
                        "Accent #${"%06X".format(s.accentColor and 0xFFFFFF)}",
                        "目前強調色 #${"%06X".format(s.accentColor and 0xFFFFFF)}",
                    )
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            )
            Spacer(Modifier.height(10.dp))
            AccentColorRow(
                current = s.accentColor,
                // 动态取色开启时禁用（API 31+ 才有这个开关）。
                enabled = !(s.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S),
            )
        }
    }
}

// ============================ 文字与语言 ============================

/**
 * 文字与语言：自定义字体 / 界面语言。
 *
 * ## 字体选择器为什么在这里而不在目录页
 *
 * `rememberLauncherForActivityResult` 必须在**使用它的 Composable 内部**
 * 注册，否则页面切走后 launcher 的生命周期会与预期不符。
 * 所以 `installing` 状态与 launcher 都完整地留在这个函数里 ——
 * 没有提升到任何全局对象（任务书第四阶段明确要求）。
 */
@Composable
fun TypeLanguageSettings() {
    val s by SettingsStore.settings.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    // 字体选择器：SAF 打开系统文件选择器。
    // 选中后复制到 App 私有目录（见 CustomFont 的说明：防止用户删源文件）。
    var installing by remember { mutableStateOf(false) }
    val fontPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        installing = true
        scope.launch {
            val name = withContext(Dispatchers.IO) { CustomFont.install(ctx, uri) }
            installing = false
            Toast.makeText(
                ctx,
                if (name != null) {
                    tr("已应用字体：$name", "Font applied: $name", "已套用字型：$name")
                } else {
                    tr(
                        "字体文件无法识别，请选择 ttf 或 otf",
                        "Unrecognized font file, choose a ttf or otf",
                        "無法辨識字型檔，請選擇 ttf 或 otf",
                    )
                },
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    // ---- 字体 ----
    GroupHeader(tr("字体", "Font", "字型"))
    SettingCard {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(
                text = tr("自定义字体", "Custom font", "自訂字型"),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = when {
                    installing -> tr("正在应用…", "Applying…", "正在套用…")
                    CustomFont.displayName != null -> tr(
                        "当前：${CustomFont.displayName}（已复制到应用私有目录，原文件删除也不影响）",
                        "Current: ${CustomFont.displayName} (copied into app storage; safe if the original is deleted)",
                        "目前：${CustomFont.displayName}（已複製到應用程式私有目錄，原檔刪除也不影響）",
                    )
                    else -> tr(
                        "选择本地的 ttf / otf 字体文件，替换应用内全部文字（含歌词与桌面悬浮窗）",
                        "Pick a local ttf / otf file to replace all text (lyrics and overlay included)",
                        "選擇本機的 ttf / otf 字型檔，取代應用程式內所有文字（含歌詞與桌面懸浮視窗）",
                    )
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            )
            Spacer(Modifier.height(12.dp))
            SecondaryButton(
                if (installing) {
                    tr("正在应用…", "Applying…", "正在套用…")
                } else if (CustomFont.displayName != null) {
                    tr("更换字体", "Change font", "更換字型")
                } else {
                    tr("选择字体文件", "Choose font file", "選擇字型檔")
                },
            ) {
                if (installing) return@SecondaryButton
                // mime 写成 */* 而不是 font/ttf：不少文件管理器给 ttf 报
                // application/octet-stream，严格过滤会让文件选不中。
                fontPicker.launch(arrayOf("*/*"))
            }
        }
    }

    // ---- 语言 ----
    GroupHeader(tr("语言", "Language", "語言"))
    SettingCard {
        OptionGroup(
            options = AppLanguage.entries.map {
                when (it) {
                    AppLanguage.AUTO -> tr("跟随系统", "System", "跟隨系統")
                    AppLanguage.ZH -> "简体中文"
                    // 语言名显示自身写法，**故意不走 tr()** ——
                    // 否则繁体模式下「简体中文」会被选项列表本身的简繁规则
                    // 影响，语义上也不该把一种语言的自称翻译掉。
                    AppLanguage.ZH_TW -> "繁體中文"
                    AppLanguage.EN -> "English"
                } to it.id
            },
            selected = s.language.id,
            onSelect = { id ->
                val lang = AppLanguage.fromId(id)
                // 立即写全局状态，让同一帧内的 Toast 等非 Composable
                // 调用点也拿到新语言。
                //
                // ⚠️ `I18n.tick++` **不能删**：它才是触发整树重组的东西。
                // 三条赋值只改标志位，不改任何 State，UI 不会自己刷新。
                when (lang) {
                    AppLanguage.ZH -> { I18n.english = false; I18n.traditional = false }
                    AppLanguage.ZH_TW -> { I18n.english = false; I18n.traditional = true }
                    AppLanguage.EN -> { I18n.english = true; I18n.traditional = false }
                    AppLanguage.AUTO -> {
                        I18n.english = !I18n.systemIsChinese()
                        I18n.traditional = false
                    }
                }
                I18n.tick++
                SettingsStore.update { st -> st.copy(language = lang) }
            },
        )
    }

    HintText(
        tr(
            "自定义字体将应用于应用内文字，包括歌词页面与桌面悬浮窗。",
            "Custom fonts apply to app text, including the lyrics page and desktop overlay.",
            "自訂字型將套用於應用程式內文字，包括歌詞頁面與桌面懸浮視窗。",
        ),
    )
}

// ============================ 显示与交互 ============================

/**
 * 显示与交互：桌面悬浮窗 / 预测性返回手势 / 详细设置入口。
 *
 * 这两个 `NavigationRow` 是**同类页面的兄弟**，不是本页的子页 ——
 * 返回时都回到「外观」而不是本页（见 [AppearancePage] 的说明）。
 */
@Composable
fun DisplayAppearanceSettings(onOpenPage: (SettingsPage) -> Unit) {
    val s by SettingsStore.settings.collectAsState()

    // ---- 显示 ----
    GroupHeader(tr("显示", "Display", "顯示"))
    SettingCard {
        SwitchRow(
            tr("桌面悬浮窗歌词", "Desktop overlay lyrics", "桌面懸浮視窗歌詞"),
            s.overlayEnabled,
            subtitle = tr(
                "在所有应用上方浮一层歌词，可拖动",
                "Float lyrics above any app; draggable",
                "在所有應用程式上方浮一層歌詞，可拖曳",
            ),
        ) { v -> SettingsStore.update { it.copy(overlayEnabled = v) } }
    }
    HintText(
        tr(
            "关闭后桌面不再浮动歌词；通知栏仍会显示当前歌曲名（不含歌词）。",
            "When off, no floating lyrics; the notification still shows the track name.",
            "關閉後桌面不再浮動歌詞；通知欄仍會顯示目前歌曲名稱（不含歌詞）。",
        ),
    )

    // ---- 系统交互 ----
    //
    // v1.21.0：「点击触觉反馈」放在这里，而不是「实验室」或「高级」。
    //
    // 理由：这一组回答的是"App 怎么跟系统/硬件打交道"（返回手势、
    // 震动），而触觉正好是硬件反馈；实验室里放的是「音乐触感」
    // ——那是跟音乐节奏走的另一套，语义上不该混在同一组。
    //
    // ⚠️ 这一组原本整体包在 `SDK >= TIRAMISU` 里（因为返回手势要 33+）。
    // 触觉 API 从 26 就有，**不能跟着那个条件**，否则低版本用户看不到。
    // 所以改成"卡片里逐项判断"：卡片的显隐由是否有可见项决定。
    GroupHeader(tr("系统交互", "System interaction", "系統互動"))
    SettingCard {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            SwitchRow(
                label = tr("预测性返回手势", "Predictive back gesture", "預測式返回手勢"),
                subtitle = tr(
                    "返回时预览目标页面并跟随手指；关闭则立即返回",
                    "Preview the destination while swiping back; turn off to return instantly",
                    "返回時預覽目標頁面並跟隨手指；關閉則立即返回",
                ),
                checked = s.predictiveBack,
            ) { v -> SettingsStore.update { it.copy(predictiveBack = v) } }
            // 分隔线只在两项都显示时才有意义（低版本没有返回手势那一行）
            SettingDivider()
        }
        SwitchRow(
            label = tr("点击触觉反馈", "Tap haptics", "點擊觸覺回饋"),
            subtitle = tr(
                "切换开关、选择选项、拖动滑块时轻微震动；默认关闭",
                "A light tap when toggling switches, picking options or crossing slider notches; off by default",
                "切換開關、選擇選項、拖曳滑桿時輕微震動；預設關閉",
            ),
            checked = s.uiHapticsEnabled,
        ) { v -> SettingsStore.update { it.copy(uiHapticsEnabled = v) } }
    }
    HintText(
        tr(
            "与「实验室 → 音乐触感」是两套独立功能：这里只响应界面操作，不跟随音乐节奏。",
            "Separate from Labs → Music haptics: this only responds to interface actions, not to music.",
            "與「實驗室 → 音樂觸感」是兩套獨立功能：這裡只回應介面操作，不跟隨音樂節奏。",
        ),
    )

    // ---- 详细设置 ----
    GroupHeader(tr("详细设置", "Details", "詳細設定"))
    SettingCard {
        // v1.19.57：「歌词居中显示」已移到「设置 → 歌词页 → 歌词内容」。
        // 这里只留两个导航入口。
        //
        // ⚠️ 不传 staggerIndex（默认 -1）：这两个入口本来就是同级跳转，
        // 错峰入场只会让它们比上面的开关慢一拍出现，观感不统一。
        NavigationRow(
            title = tr("歌词页", "Lyrics page", "歌詞頁"),
            subtitle = tr(
                "主题、字色、字号、译文、背景",
                "Theme, color, size, translation, background",
                "主題、字色、字級、譯文、背景",
            ),
            icon = R.drawable.ic_cat_lyric,
            onClick = { onOpenPage(SettingsPage.LYRIC_PAGE) },
        )
        SettingDivider()
        NavigationRow(
            title = tr("桌面悬浮窗", "Desktop overlay", "桌面懸浮視窗"),
            subtitle = tr(
                "字号、行数、颜色、锁定与隐藏",
                "Size, lines, color, lock and hide",
                "字級、行數、顏色、鎖定與隱藏",
            ),
            icon = R.drawable.ic_cat_overlay,
            onClick = { onOpenPage(SettingsPage.OVERLAY) },
        )
    }
}

// ============================ 共用小件 ============================

/**
 * 界面风格的显示名（沿用枚举里写死的中文，英文在此处翻译）。
 *
 * 从 `AppearancePage.kt` 搬来 —— 因为 `ThemeAppearanceSettings` 用它。
 * 原来是 `private`，这里改成 `internal` 以便同包内跨文件可见。
 */
internal fun styleLabel(style: UiStyle): String = when (style) {
    UiStyle.M3E -> "Material 3 Expressive"
    UiStyle.MIUIX -> tr("Miuix 风格", "Miuix style", "Miuix 風格")
}

/**
 * 强调色预设圆点（从 `AppearancePage.kt` 搬来）。
 *
 * 第一颗是「内置钢蓝」（对应 `accentColor = 0`，即不覆盖主题），
 * 其余是从 M3 常用基准色里挑的五档 —— **不提供色轮**：
 * 强调色要的是"跟着主题走"，全色域自由度只会选出和表面色打架的颜色。
 *
 * [enabled] = false（正在跟随壁纸）时圆点整体变暗且不可点。
 *
 * ⚠️ 写入用 `SettingsStore.updateNow` 而不是 `update`：
 * 强调色要立即生效，不能等 debounce。
 *
 * ⚠️ **不要复制第二份**。这个函数只应存在于本文件；
 * `AppearancePage.kt` 重构为纯目录后已不再需要它。
 */
@Composable
internal fun AccentColorRow(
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