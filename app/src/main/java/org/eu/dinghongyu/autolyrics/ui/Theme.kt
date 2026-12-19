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

package org.eu.dinghongyu.autolyrics.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.os.Build
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.darkSaltColors
import com.moriafly.salt.ui.lightSaltColors
import com.moriafly.salt.ui.saltConfigs
import com.moriafly.salt.ui.saltDimens
import com.moriafly.salt.ui.saltTextStyles
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import org.eu.dinghongyu.autolyrics.util.CustomFont
import org.eu.dinghongyu.autolyrics.util.SettingsStore

/* ------------------------------------------------------------------ *
 *  v1.9.0 主题重做：接入 SaltUI（椒盐音乐的组件库）
 *
 *  v1.8.x 的配色方向是对的（UI 层少用彩色，把颜色预算留给歌词页的封面
 *  流体背景），但**形状语言是错的**——这也是"一眼 AI 生成"的主要来源。
 *  三处症结：
 *
 *  1) **圆角过大**。v1.8.0 铺的是 8/12/16/22/28dp，还专门注释说"圆角统一
 *     偏大，与流体背景的柔和曲线呼应"。但 M3 这套 16/22/28 的大圆角本身
 *     就是 AI 生成 UI 的典型指纹——Material You 胶囊化、Web 化的产物。
 *     SaltUI 官方规范（从 `saltDimens` 的字节码默认值反查得到）：
 *        corner                 = 12dp  ← 卡片/按钮
 *        dialogCorner           = 20dp  ← 弹窗
 *        outerHorizontalPadding = 16dp
 *        innerHorizontalPadding =  8dp
 *     口径是「12dp 为主、20dp 只给弹窗」，比 v1.8.0 小一圈。
 *
 *  2) **层级靠明度堆叠**。v1.8.0 连铺 Ink / InkElevated / InkHigher /
 *     surfaceContainerHigh 四档灰，靠"越来越亮"造深度。SaltUI 是
 *     background / subBackground / popup 三档 + 一条 stroke，
 *     层级差更小、靠描边界定——这是"克制"，不是"浮雕"。
 *
 *  3) **强调色被去成了无彩色**。v1.8.0 主色设象牙白（刻意去色），
 *     结果除歌词页外整个界面一点颜色都没有，寡淡得像没做完。
 *     SaltUI 官方深色 highlight = #1478C8（克制的钢蓝），
 *     浅色 = #0470E6。这点蓝只用在选中态/开关/进度条，
 *     面积小，但足以让界面"活"过来。
 *
 *  接入方式：外层 [SaltTheme] 提供官方配色与间距 token，
 *  内层 [MaterialTheme] 保留（大量组件依赖 M3 的 token），
 *  并把 M3 的色/形/字向 SaltUI 官方值对齐。
 * ------------------------------------------------------------------ */

/* ------------------------- SaltUI 官方 token ------------------------- */

/**
 * 官方深色配色。
 * 这些常量不是从文档抄的，是从 `darkSaltColors` 的字节码里反查出来的默认值：
 * highlight=#1478C8 / text=#EBEEF1 / subText=#E1E6EB /
 * background=#0C0C0C / popup=#191919，stroke = subText.copy(alpha=0.10f)。
 */
private val SaltNightColors = darkSaltColors()

/** 官方浅色配色：highlight=#0470E6 / text=#1E1715 / subText=#8C8C8C / background=#F7F9FA。 */
private val SaltDayColors = lightSaltColors()

/* ----------------------------- 夜间（默认） ----------------------------- */

/**
 * 底色取 SaltUI 的 background（#0C0C0C）。它比 v1.8.0 的 #0D0E10 略暖一点，
 * 但差别不大——真正的改善来自下面这组色的**间距**被拉近了。
 */
private val Ink = Color(0xFF0C0C0C)

/** 分组底 = SaltUI 的 subBackground，深度用 6% 白叠在 background 上。 */
private val InkElevated = Color(0xFF191919)

/** 需要"浮起来"的元素（选中项、滑块轨道）用 popup 再亮一点。 */
private val InkHigher = Color(0xFF242424)

/**
 * 文字主色：SaltUI 官方 text #EBEEF1。
 * 换掉象牙白 #E8E4DC —— 象牙白偏暖，和钢蓝强调色放一起会显脏；
 * SaltUI 这套是纯中性灰白，和它的蓝更配。
 */
private val SaltText = Color(0xFFEBEEF1)

/**
 * 强调色：SaltUI 官方钢蓝 #1478C8。
 * v1.8.0 这里是象牙白，等于整个界面没有强调色。
 * 这点蓝只出现在开关、选中项、滑块已填充段、进度条——面积小但有指向性。
 */
private val SaltHighlight = Color(0xFF1478C8)

private val NightColors = darkColorScheme(
    primary = SaltHighlight,
    onPrimary = Color.White,
    primaryContainer = InkHigher,
    onPrimaryContainer = SaltText,

    secondary = SaltText,
    onSecondary = Ink,
    secondaryContainer = InkHigher,
    onSecondaryContainer = SaltText,

    tertiary = Color(0xFF3E7CC4),
    onTertiary = Color.White,
    tertiaryContainer = InkHigher,
    onTertiaryContainer = SaltText,

    background = Ink,
    onBackground = SaltText,

    surface = Ink,
    onSurface = SaltText,
    surfaceVariant = InkElevated,
    onSurfaceVariant = Color(0xFF9AA0A6),

    // SaltUI 口径：三档（background/subBackground/popup）+ 一条 stroke，不铺五档灰。
    // 这里保留 M3 的 container 槽位，但相邻两档的明度差刻意做到很小。
    surfaceContainerLowest = Color(0xFF070707),
    surfaceContainerLow = Ink,
    surfaceContainer = InkElevated,
    surfaceContainerHigh = Color(0xFF1F1F1F),
    surfaceContainerHighest = InkHigher,

    outline = Color(0xFF3A3A3A),
    outlineVariant = Color(0xFF2A2A2A),

    error = Color(0xFFD9695F),
    onError = Color(0xFF2A0F0D),
    errorContainer = Color(0xFF33191A),
    onErrorContainer = Color(0xFFF0B4B0),

    inverseSurface = SaltText,
    inverseOnSurface = Ink,
    scrim = Color(0xFF000000),
)

/* ------------------------------- 白天 ------------------------------- */

/** 纸色：SaltUI 官方浅色 background #F7F9FA（不是纯白，纯白在屏幕上刺眼且廉价）。 */
private val Paper = Color(0xFFF7F9FA)

/** 分组底 = SaltUI 的 subBackground。 */
private val PaperElevated = Color(0xFFEFF2F5)

private val PaperHigher = Color(0xFFE7EBEF)

private val DayColors = lightColorScheme(
    primary = Color(0xFF0470E6),
    onPrimary = Color.White,
    primaryContainer = PaperHigher,
    onPrimaryContainer = Color(0xFF1E1715),

    secondary = Color(0xFF1E1715),
    onSecondary = Color.White,
    secondaryContainer = PaperHigher,
    onSecondaryContainer = Color(0xFF1E1715),

    tertiary = Color(0xFF0F6CBD),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFDCEAF8),
    onTertiaryContainer = Color(0xFF0B3E70),

    background = Paper,
    onBackground = Color(0xFF1E1715),

    surface = Paper,
    onSurface = Color(0xFF1E1715),
    surfaceVariant = PaperElevated,
    onSurfaceVariant = Color(0xFF7A8087),

    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Paper,
    surfaceContainer = PaperElevated,
    surfaceContainerHigh = Color(0xFFEAEEF2),
    surfaceContainerHighest = PaperHigher,

    outline = Color(0xFFD3D8DE),
    outlineVariant = Color(0xFFE3E7EC),

    error = Color(0xFFB3463C),
    onError = Color.White,
    errorContainer = Color(0xFFF7DEDB),
    onErrorContainer = Color(0xFF6B2620),

    inverseSurface = Color(0xFF1E1715),
    inverseOnSurface = Color(0xFFF7F9FA),
    scrim = Color(0xFF000000),
)

/**
 * v1.19.54：Typography 工厂 —— 接受字体家族参数。
 *
 * 之前是 `private val AutoLyricsTypography = Typography(...)`，字体写死
 * `FontFamily.Default`。用户装了自定义字体后需要**整棵树的文字**都换掉
 * （包括歌词、悬浮窗、对话框、Toast 之外的每一处），所以改成函数：
 * 传入 CustomFont.family（null 时用 FontFamily.Default）。
 *
 * 为什么不逐个组件传 FontFamily：项目里有上百个 Text，逐个改既不现实
 * 也容易漏；Typography 是所有 Text 的默认字体来源，改这一处即全覆盖。
 *
 * ⚠️ v1.19.172：改为 `internal`（原 `private`）—— 悬浮窗是一个**独立的
 * ComposeView**，它内部自带一个 `MaterialTheme`（见 `OverlayContent`）。
 * `MaterialTheme` 会用 `typography.bodyLarge` 重置 `LocalTextStyle`，
 * 把外层 `OverlayWindow` 注入的自定义字体**覆盖回系统字体**。
 * 所以那里必须也传一份带自定义字体的 Typography，不能再依赖外层的
 * `CompositionLocalProvider` —— 这就是"换了字体但悬浮窗不变"的根因。
 *
 * 同时去掉 `@Composable`：它只是构造一个数据对象，不含任何组合读取。
 */
internal fun autoLyricsTypography(
    fontFamily: FontFamily,
    /**
     * v1.19.180：字重档位（100..900，步长 100）。400 = 不平移。
     *
     * ## 为什么是「整体平移」而不是「统一设为该值」
     *
     * 若把所有档位都设成 400，标题就不再比正文粗 —— 视觉层级全塌。
     * 用户调的是"整体观感偏粗/偏细"，不是"把所有文字压平成同一粗细"。
     *
     * 所以这里把每档原有的字重（SemiBold/Medium/Normal）当作**相对关系**，
     * 整体加一个偏移量：偏移 = weight - 400。这样
     *
     * ```
     * 400（默认）: 标题 600、正文 400            ← 与改前完全一致
     * 600（偏粗）: 标题 800、正文 600            ← 都变粗，层级保留
     * 200（偏细）: 标题 400、正文 200            ← 都变细，层级保留
     * ```
     *
     * ## 为什么夹到 100..900
     *
     * `FontWeight` 的合法区间是 1..1000。偏移后可能超出（如 600+400=1000
     * 仍在范围内，但 900+400 就出界）。夹一下即可 —— 顶到边界后不再变化，
     * 比抛异常或静默取模都合理。
     */
    weight: Int = 400,
): Typography = Typography(
    titleLarge = TextStyle(
        fontFamily = fontFamily,
        fontWeight = shiftWeight(FontWeight.SemiBold, weight),
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = 0.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = fontFamily,
        fontWeight = shiftWeight(FontWeight.SemiBold, weight),
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.1.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = fontFamily,
        fontWeight = shiftWeight(FontWeight.Medium, weight),
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = fontFamily,
        fontWeight = shiftWeight(FontWeight.Normal, weight),
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.15.sp,
        lineHeightStyle = LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.None,
        ),
    ),
    bodyMedium = TextStyle(
        fontFamily = fontFamily,
        fontWeight = shiftWeight(FontWeight.Normal, weight),
        fontSize = 13.sp,
        lineHeight = 19.sp,
        letterSpacing = 0.2.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = fontFamily,
        fontWeight = shiftWeight(FontWeight.Normal, weight),
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = fontFamily,
        fontWeight = shiftWeight(FontWeight.Medium, weight),
        fontSize = 14.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = fontFamily,
        fontWeight = shiftWeight(FontWeight.Medium, weight),
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = fontFamily,
        fontWeight = shiftWeight(FontWeight.Medium, weight),
        fontSize = 10.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.5.sp,
    ),
)

/**
 * v1.19.180：把 [base] 字重按用户档位 [weight] 整体平移。
 *
 * 偏移量 = weight - 400。400 是"不平移"，与改前的硬编码值完全一致，
 * 所以默认设置下观感与此前逐像素相同。
 *
 * 结果夹到 100..900：`FontWeight` 的合法区间虽是 1..1000，但合成/匹配
 * 都按 100 粒度做，越界值只会落到意外的一档。顶到边界后不再变化，
 * 比抛异常或静默取模都合理。
 */
private fun shiftWeight(base: FontWeight, weight: Int): FontWeight {
    // 偏移上限受"本项目最粗的基准字重"约束。
    //
    // 最粗基准是 SemiBold(600)（titleLarge/titleMedium）。若偏移 400/500，
    // 600+500=1100 越界被夹到 900，而正文 400+500=900 也被夹到 900 ——
    // **标题与正文同粗细，视觉层级塌掉**。这是实测到的真实现象。
    //
    // 要求「最粗基准 + 偏移 ≤ 900」⇒ 偏移 ≤ 300。这与
    // `CustomFont.WEIGHT_STEPS` 把上限收在 700 是同一个约束的两面，
    // 两处必须一起改 —— 只改一处就会出现死档或层级塌陷。
    val delta = (weight.coerceIn(100, 900) - 400).coerceAtMost(900 - MAX_BASE_WEIGHT)
    return FontWeight((base.weight + delta).coerceIn(100, 900))
}

/**
 * 本项目中最粗的**基准**字重（SemiBold）。
 *
 * 见 [shiftWeight]：字重整体平移时，它决定了偏移上限。
 * 若将来把标题改成 Bold(700)，这里必须同步 —— 否则 700 档会顶到天花板、
 * 层级再次塌陷。`CustomFontWeightTest.hierarchy_isPreservedAtEveryStep`
 * 会当场抓到这种不一致。
 */
private const val MAX_BASE_WEIGHT = 600

/**
 * v1.9.0：**向 SaltUI 官方规范收敛**。
 *
 * 对照表（左=旧 v1.8.0 / 右=SaltUI 官方口径）：
 *   extraSmall   8dp  →  4dp    标签、色块这类"贴边"的小元素
 *   small       12dp  →  8dp    输入框、小按钮
 *   medium      16dp  → 12dp    卡片  ← SaltUI 的 corner 基准值
 *   large       22dp  → 16dp    弹窗内容块
 *   extraLarge  28dp  → 20dp    弹窗   ← SaltUI 的 dialogCorner
 *
 * 全线收 4dp 不是随手取的数：22→16、28→20 正好各自等于 SaltUI
 * 声明的 outerHorizontalPadding(16) 与 dialogCorner(20)。
 */
private val AutoLyricsShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp),
)

/**
 * 应用主题。
 *
 * v1.8.1 起支持白天/夜间切换，[dark] 来自 [org.eu.dinghongyu.autolyrics.util.Settings.darkMode]
 * （设置页右上角那个太阳/月亮按钮切换的就是它）。
 *
 * v1.11.5 起**默认白天**：设置 / 关于 / 歌词源这些都是信息型页面，浅底更耐看；
 * 真正需要深色的是歌词页，而它的背景由封面流体渐变决定，与这个开关无关。
 *
 * v1.9.0 外层套上 SaltUI 的 [SaltTheme]：
 *  - `configs = saltConfigs(isDark = dark)`：告诉 SaltUI 当前明暗，
 *    它内部的组件（Button/Switch/Dialog 等）会据此选自己的配色；
 *  - `colors` 传官方色板，保持和上游一致；
 *  - `dimens` 用官方间距（corner=12dp / dialogCorner=20dp / 内外边距 16/8dp）；
 *  - `textStyles` 用官方 main/sub/paragraph 三档。
 *
 * 留[MaterialTheme] 在内层是因为本项目大量组件（Switch / Slider /
 * AlertDialog / Card）直接吃 M3 的 token，砍掉会全线崩。
 * 两层共存不冲突——M3 的 ColorScheme/ Shapes 已经向 SaltUI 对齐过了。
 *
 * 歌词页的背景是**封面驱动的彩色流体渐变**，不随全局主题变化。
 * 但歌词页有**自己的主题**（深色流光 / 浅色流光，见 [PlayerTheme]），
 * 由它决定背景蒙层与歌词字色 —— 与全局白天/夜间开关**无关**。
 */
@Composable
fun AutoLyricsTheme(
    dark: Boolean = false,
    // v1.19.51：Monet 动态取色（Material You）。Android 12+ 且开关打开时，
    // M3 配色改由系统壁纸派生（强调色/表面色全部跟随用户的桌面主题）。
    dynamic: Boolean = false,
    // v1.19.52：自定义强调色（ARGB，0 = 内置钢蓝）。仅在未启用动态取色时生效。
    accent: Int = 0,
    // v1.19.53：OLED 纯黑模式。仅夜间生效：背景组全部压到纯黑，
    // 分组卡片微抬升一档以保持层级可辨。
    oled: Boolean = false,
    content: @Composable () -> Unit,
) {
    // v1.19.180：字重档位来自设置（外观页的滑条写它）。
    // 只在这里读一次，向下同时喂给 typography 与 LocalTextStyle ——
    // 后者管那些直接写 fontSize 的 Text（歌词页、悬浮窗），它们不读 Typography。
    val weight = SettingsStore.settings.collectAsState().value.customFontWeight

    SaltTheme(
        // `saltConfigs(isDark = dark)` 的形参在 2.0.10 里不叫 isDark
        // （反编译只看到裸 boolean），所以走位置参数。
        configs = saltConfigs(dark),
        colors = if (dark) SaltNightColors else SaltDayColors,
        textStyles = saltTextStyles(),
        dimens = saltDimens(),
    ) {
        // Monet 只替换 M3 的 colorScheme：dynamicLight/DarkColorScheme 内部
        // 在 API < 31 的设备上会返回默认蓝（不是崩溃），但为语义清晰仍显式判版本。
        // SaltUI 层的 SaltDayColors/NightColors 保持不变——歌词页的 Salt 组件
        // 是核心对标场景，不参与 Monet。
        val baseScheme = if (dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val ctx = LocalContext.current
            if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        } else {
            if (dark) NightColors else DayColors
        }
        // v1.19.52：自定义强调色 → 覆盖 primary（开关选中态、标题、色轮描边等）。
        // 只染 primary 一处：secondary/tertiary 继续跟随主题，避免整版配色失控。
        val accentScheme = if (accent != 0 && !(dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)) {
            baseScheme.copy(primary = Color(accent))
        } else {
            baseScheme
        }
        // v1.19.53：OLED 纯黑。最后一步套上去，动态取色/自定义强调色的
        // primary 不受影响，只压暗背景组。层级关系保持与常规夜间一致：
        // background < surfaceContainer < High < Highest（相邻一档微抬升）。
        val m3Scheme = if (dark && oled) {
            accentScheme.copy(
                background = Color.Black,
                surface = Color.Black,
                surfaceContainerLowest = Color.Black,
                surfaceContainerLow = Color.Black,
                surfaceContainer = Color(0xFF0A0A0A),
                surfaceContainerHigh = Color(0xFF131313),
                surfaceContainerHighest = Color(0xFF1C1C1C),
                surfaceVariant = Color(0xFF111111),
            )
        } else {
            accentScheme
        }
        MaterialTheme(
            colorScheme = m3Scheme,
            // v1.19.54：自定义字体接管全 App 文字。CustomFont.family 是
            // Compose 状态，装/删字体会自动触发整树重组换字体。
            typography = autoLyricsTypography(CustomFont.family ?: FontFamily.Default, weight),
            shapes = AutoLyricsShapes,
        ) {
            // v1.19.54：**双保险接管字体**。
            //
            // Typography 只覆盖「用 MaterialTheme.typography.* 样式」的 Text；
            // 而本项目大量 Text 是直接写 `fontSize = 21.sp` 的（歌词页、悬浮窗、
            // 调试页），那类 Text 不读 Typography，字体仍会是系统默认。
            // LocalTextStyle 是 Text 的**默认 TextStyle**，未显式指定 fontFamily
            // 的 Text 全部继承它 —— 在这里覆盖一次，两类 Text 都吃到自定义字体。
            CompositionLocalProvider(
                LocalTextStyle provides LocalTextStyle.current.copy(
                    fontFamily = CustomFont.family ?: FontFamily.Default,
                    // 字重档位也要落到这里，否则"直接写 fontSize"的 Text
                    // （歌词页、悬浮窗、调试页）不会跟随滑条变化。
                    fontWeight = shiftWeight(FontWeight.Normal, weight),
                ),
            ) {
                content()
            }
        }
    }
}
