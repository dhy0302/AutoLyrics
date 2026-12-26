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

package org.eu.dinghongyu.autolyrics.ui.overlay

import org.eu.dinghongyu.autolyrics.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.eu.dinghongyu.autolyrics.data.LyricLine
import org.eu.dinghongyu.autolyrics.lyric.LyricEngine
import org.eu.dinghongyu.autolyrics.lyric.LyricRepository
import org.eu.dinghongyu.autolyrics.media.PlaybackMonitor
import org.eu.dinghongyu.autolyrics.ui.components.ColorWheel
import org.eu.dinghongyu.autolyrics.ui.components.LyricText
import org.eu.dinghongyu.autolyrics.ui.components.rememberKaraokeClock
import org.eu.dinghongyu.autolyrics.ui.theme.activeLineAlphaMatchingSungWords
import org.eu.dinghongyu.autolyrics.util.CustomFont
import org.eu.dinghongyu.autolyrics.util.SettingsStore

/**
 * 悬浮窗内容：显示「上一行 / 当前行 / 下一行」三行。
 *
 * 行为：
 *  - 透明背景（[SettingsStore.Settings.overlayTransparentBg]）下，隐藏标题行与来源标签，只显示歌词；
 *  - 未锁定（[SettingsStore.Settings.overlayLocked] 为 false）时，底部显示控制条：
 *    字号 / 逐字 / 颜色 / 透明 / 锁定；锁定后**只剩歌词**，窗口转为点击穿透。
 *  - 拖动由 [onDrag] 交给 [OverlayWindow] 处理窗口参数。
 *
 * ## v1.18.7/8：「透明」与「锁定」两个开关放在**工具栏**
 *
 * 它们原先在通知栏里，v1.18.7 按用户要求搬进悬浮窗。
 *
 * 最初放在**标题行**，v1.18.8 又挪到工具栏 ——
 * 因为标题行被 `if (!transparent)` 包着：
 *
 * ```
 * 开启 → 标题行显示 → 点「透明」→ 标题行整个消失
 *      → 两个开关一起没了，窗口在透明模式下彻底失控
 * ```
 *
 * 用户报的正是这个：**「点透明后，锁定那两个字看不见也点不了」**。
 *
 * 工具栏不受 `transparent` 影响（只是没有底色块），
 * 所以透明/不透明两种状态下都在 ⇒ 开关永远可达。
 *
 * **教训**：把开关放进一个「可能整体不渲染」的容器里，
 * 等于给这个开关判了死刑。开关类控件要放在**永远渲染**的那一层。
 *
 * 两个开关读写的仍是 [SettingsStore] 里的同一份数据，与设置页共享，
 * 两边状态永远一致，不存在两套开关打架。
 *
 * ## v1.18.8：锁定时**只显示歌词**
 *
 * 锁定后标题行、工具栏、来源标签、关闭叉**全部隐藏**，
 * 且主窗整窗点击穿透。于是屏幕上只剩歌词本身。
 * 解锁回设置页「显示 → 锁定位置」。
 */
@Composable
fun OverlayContent(onDrag: (Float, Float) -> Unit) {
    val state by LyricEngine.state.collectAsState()
    val index by LyricEngine.index.collectAsState()
    // v1.12.1：歌词位置**不再 collectAsState**。
    //
    // 它每秒变 10~20 次。悬浮窗里真正需要这个值的只有 OverlayLine 内部的逐字染色，
    // 而悬浮窗外层（背景、边框、来源标签、点击区）不需要 ——
    // 订阅它会让整个悬浮窗每秒重组 10~20 次。
    //
    // 改成 lambda：这个读取器交给 rememberKaraokeClock 做**周期性校准**，
    // 逐帧推进由 withFrameNanos 负责，与这个低频值解耦。
    //
    // remember 固定住这个 lambda 引用 —— 它不捕获任何变化的值，
    // 但每次重组新建一个 lambda 会让时钟每次重组都重新包一层。
    val positionMs = remember { { LyricEngine.lyricPositionSample() } }
    val settings by SettingsStore.settings.collectAsState()
    var showWheel by remember { mutableStateOf(false) }

    // 真正的「暂停时隐藏」由 [OverlayController] 负责（它监听 PlaybackMonitor 并 hide 窗口）。
    // 这里只处理「从未播放过」的空状态：此时不该显示一个空窗口。
    // 注意不要写成 `!playing && state.track == null` —— 暂停时 track 依然存在，
    // 加上它会让暂停状态永远走不到隐藏（这正是 v1.6.0 的 bug）。
    if (state.track == null) return

    val lines = state.lyric?.lines.orEmpty()
    val currentIndex = index.coerceAtLeast(0)

    // v1.14.1：接上与App 内页同一个逐字时钟，修复悬浮窗逐字动画「卡卡的」。
    //
    //## 病因
    //
    // 原先这里直接把 `positionMs` 读取器透传给 LyricText，而那个读取器读的是
    // `LyricEngine.lyricPositionSample()` —— 它的刷新频率受精度档位限制
    // （省电 200ms / 标准 100ms / 精准 50ms，见 PlaybackMonitor.pollMs）。
    // 于是一个 1 秒的字在标准档下只前进 **10 级台阶**，省电档只有 5 级，
    // 而且台阶**不等距**（轮询周期与字的时间轴不相位）——
    // 表现为「某个字亮到 30% 忽然停住 100ms」，也就是用户说的卡。
    //
    // App 内页没这个问题，因为它接了[rememberKaraokeClock]：
    // 用 `withFrameNanos` 逐帧推进（60~120fps），低频位置值只用来周期性校准。
    // 悬浮窗当初为了省掉 `collectAsState` 而跳过时钟，结果把逐帧推进也一起跳过了。
    //
    // ## 为什么订阅 playing 是安全的
    //
    // 这里确实新增了一个 `collectAsState`，但播放状态**只在播放/暂停切换时变**，
    // 不是高频值。真正的逐帧推进在时钟内部，不经过这里。
    val playing by PlaybackMonitor.isPlaying.collectAsState()
    val currentLine = lines.getOrNull(currentIndex)
    val karaoke = settings.overlayWordByWord &&
        currentLine != null &&
        currentLine.words.isNotEmpty()

    // 时钟只在「当前行 + 逐字开启 + 该行有逐字数据」时启动，
    // 其余情况返回常量 0 且不产生任何帧回调（见 rememberKaraokeClock 的说明）。
    //
    // resetKey 用行的 timeMs —— 与 App 内页同策略：
    // 不能用 positionMs（它每秒变10~20 次，进 key 会让时钟每秒重启那么多次，
    // 逐字动画会直接卡死），但换行确实需要把进度基准归零。
    // v1.20.1：与 App 内页共用同一个诊断开关。
    //
    // 悬浮窗与主界面可能同时存在（用户开着桌面歌词），两处都上报会互相覆盖。
    // 这是**有意的**：诊断关心的是"某一个时钟实际怎么走"，
    // 后采样的覆盖前者，且快照里 age 会立刻显示数据已刷新。
    // 若将来需要区分来源，在 KaraokeSnapshot 里加一个 origin 字段即可。
    val diagEnabled by org.eu.dinghongyu.autolyrics.lyric.KaraokeDiagnostics.enabled.collectAsState()
    val smoothPosition by rememberKaraokeClock(
        active = karaoke,
        positionMs = positionMs,
        playing = playing,
        resetKey = currentLine?.timeMs,
        diagnostics = if (diagEnabled) {
            remember { org.eu.dinghongyu.autolyrics.lyric.DefaultKaraokeProbe() }
        } else {
            null
        },
    )

    val fontSize = settings.fontSizeSp.sp
    // ⭐ v1.19.72 第四轮（3.1）：不再按"横竖屏"猜数值，改为**按实际可用高度**算。
    //
    // ## 修复前的问题
    //
    // 原代码：`if (landscape) 110.dp else 180.dp`。
    // 注释自己写着"横屏会把窗口撑出屏幕，底部取消/确定点不到"——
    // 说明作者已经观察到溢出，但用"猜一个更小的数"来对付。
    //
    // 三个具体缺陷：
    //  1. `wheelSize` 只控制**圆盘**，不代表整个取色面板高度。
    //     面板总高 = 圆盘(wheelSize) + 明度滑条(24dp) + 透明度滑条(24dp)
    //              + 按钮/读数行(28dp) + 若干间距 ≈ **wheelSize + 110dp**
    //  2. 判据是"横竖屏"，不是可用高度。分屏、自由窗口、21:9
    //     都可能"竖屏但很矮"或"横屏但够高"，这些情况全判错。
    //  3. 完全没有滚动兜底 —— 高度不够就直接溢出，没有第二次机会。
    //
    // ## 现在的做法
    //
    // 用 BoxWithConstraints 读窗口的**实际**最大高度（悬浮窗是 MATCH_PARENT，
    // 所以这就是真实可用空间），然后：
    //   圆盘尺寸 = 可用高 - 面板固定开销(约 110dp) - 工具栏高度 - 余量
    //   并 clamp 到 [MIN_WHEEL_DP, MAX_WHEEL_DP]
    // 高度实在不够时（小于 MIN_WHEEL_DP + 固定开销），面板内容改为
    // **可垂直滚动**，保证"取消/确定"始终能达到。
    //
    // ⚠️ 具体数值（110dp 固定开销、24dp 滑条、28dp 按钮行）是从
    // ColorWheel 的实际结构读出来的，不是猜的。若将来改了 ColorWheel
    // 内部布局，WHEEL_FIXED_OVERHEAD_DP 必须同步 —— 已在两处都写注释指向对方。
    // 下面这里保留一个"基础尺寸"，真正的值在 BoxWithConstraints 里算。
    val compactionBase = 180.dp
    val transparent = settings.overlayTransparentBg
    val locked = settings.overlayLocked

    val textColor = Color(settings.overlayTextColor)
    val titleColor = textColor.copy(alpha = 0.6f)
    val sourceColor = textColor.copy(alpha = 0.4f)
    val dimColor = textColor.copy(alpha = 0.5f)
    val transColor = textColor.copy(alpha = 0.7f)
    val bg = if (transparent) Color.Transparent else Color(0xBF0D0E10)

    // v1.8.0：跟随新主题的象牙白。原来这里是硬编码的浅蓝 #7DD3FC，
    // 与 App 内页面的墨黑+象牙白是另一套配色，悬浮窗浮在桌面上会显得来自别的 App。
    //
    // ⭐⭐ v1.19.172：**必须把自定义字体也传给 typography**。
    //
    // ## 修的是什么（用户反馈：「更换字体后，悬浮窗的字体还是换不了」）
    //
    // `OverlayWindow` 在 `setContent` 里用
    // `CompositionLocalProvider(LocalTextStyle provides ... fontFamily = 自定义)`
    // 注入过字体，看起来够了 —— 但**这个 MaterialTheme 在它内层**。
    //
    // `MaterialTheme` 的实现里会调 `ProvideTextStyle(typography.bodyLarge)`，
    // 那一步**重新设置 `LocalTextStyle`**，把外层注入的值覆盖掉。
    // 而这里原本没传 `typography`，于是用 Material3 默认 Typography
    //（`fontFamily` = 系统默认）⇒ 悬浮窗里所有 Text 又回到系统字体。
    //
    // App 内没这个问题，因为那个 `MaterialTheme` 传了
    // `typography = autoLyricsTypography(CustomFont.family)`（见 Theme.kt）。
    //
    // 所以这里补上同一个 Typography。两层保障：
    //  · typography 管「用 MaterialTheme.typography.* 的 Text」
    //  · 外层 LocalTextStyle 管「直接写 fontSize 的 Text」
    // 两者都在，才是真的全覆盖。
    // v1.19.184：字重档位。提到外面读一次，typography 与 LocalTextStyle 共用，
    // 避免在 lambda 里重复 collectAsState（也会让两处取到不同快照的风险归零）。
    val overlayWeight = CustomFont.clampWeight(
        SettingsStore.settings.collectAsState().value.customFontWeight,
        CustomFont.weightRange,
    )

    MaterialTheme(
        colorScheme = darkColorScheme(primary = Color(0xFFE8E4DC)),
        typography = org.eu.dinghongyu.autolyrics.ui.autoLyricsTypography(
            CustomFont.family ?: androidx.compose.ui.text.font.FontFamily.Default,
            // v1.19.180：字重档位与 App 内保持一致 —— 悬浮窗是独立窗口，
            // 不读 App 那个 MaterialTheme，漏传就会"App 里变粗、悬浮窗没变"。
            overlayWeight,
        ),
    ) {
        // ⭐ v1.19.184：`MaterialTheme` 会**重置 LocalTextStyle**
        //（它内部调 ProvideTextStyle(typography.bodyLarge)）。
        // 悬浮窗里也有"直接写 fontSize"的 Text，它们不读 Typography，
        // 只继承 LocalTextStyle —— 不在这里再提供一次，那类 Text 就没有档位出口。
        //
        // 这正是 v1.19.172 修过的同一个坑（当时是字体族被重置），
        // 现在是字重被重置。同一个机制，两种症状。
        CompositionLocalProvider(
            LocalTextStyle provides LocalTextStyle.current.copy(
                fontFamily = CustomFont.family
                    ?: androidx.compose.ui.text.font.FontFamily.Default,
                fontWeight = FontWeight(overlayWeight),
            ),
        ) {
            // ⭐ v1.19.72 第四轮（3.1）：用 BoxWithConstraints 拿**实际可用尺寸**。
            //
            // 悬浮窗的 root 是 MATCH_PARENT，所以 maxHeight 就是窗口真实可用高度
            // （已扣掉系统栏 —— 见 OverlayWindow.clampWithinScreen 里对
            //  FLAG_LAYOUT_NO_LIMITS 的处理说明）。
            //
            // 在这个约束下算 wheelSize，而不是按"横竖屏"猜。
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
            ) {
                // ---- 取色盘尺寸计算（3.1 核心）----
                //
                // 面板总高 ≈ wheelSize + WHEEL_FIXED_OVERHEAD_DP
                // 可用高 = maxHeight - 工具栏高 - 上下 padding - 余量
                //
                // 解出 wheelSize = 可用高 - 固定开销，再 clamp 到合理区间：
                //   · 不小于 MIN：太小了拖不准（手指比色块粗）
                //   · 不大于 MAX：再大也没意义（色域不需要那么大）
                //
                // 若可用高连 MIN + 固定开销都不够（极端窄窗/分屏），
                // 下面会给面板套一层 verticalScroll 作为兜底 ——
                // 那才是"取消/确定始终可达"的真正保证，
                // 而不是靠把圆盘压到 80dp 去凑。
                val availableForWheel = maxHeight -
                    OVERLAY_TOOLBAR_ALLOWANCE_DP.dp -
                    WHEEL_FIXED_OVERHEAD_DP.dp
                val wheelSize = availableForWheel
                    .coerceIn(MIN_WHEEL_DP.dp, minOf(MAX_WHEEL_DP.dp, compactionBase))

                // ⭐ v1.19.79 第六轮（P1-G）：滚动兜底改为**始终可用**，不再靠阈值猜。
                //
                // ## 修复前的判据与它的问题
                //
                // ```
                // val needScroll = maxHeight < (MIN_WHEEL + FIXED_OVERHEAD + TOOLBAR).dp
                // ```
                // 两个毛病：
                //  1. 三个常量里有一个（`WHEEL_FIXED_OVERHEAD_DP`）是错的（110 vs 实际 166）
                //     → 阈值 310dp 而实际需 366dp → **310~366dp 全被误判为不需要滚动**
                //  2. 它只对比"面板最小高"，**没算工具栏可能变成两行**（+≈38dp）
                //     也没算歌词预览/标题行占掉的高度
                //
                // 任务书 G-2 明确要求「不能只根据宽度判断是否需要滚动」、
                // 以及「当内容高度超过可用空间时，必须有可靠滚动方案」。
                //
                // ## 现在的做法
                //
                // 滚动容器**始终存在**，是否真的能滚交给内容自身高度决定：
                // 内容比可用空间短 → `verticalScroll` 无副作用（不能滚就是不能滚）；
                // 内容更长 → 一定能滚到「取消/确定」。
                //
                // 于是"阈值算错"这类问题从结构上消失了 —— 不再有"该滚却没滚"的窗口。
                //
                // 这层节点的开销可忽略（Compose 的 scroll modifier 在不可滚时
                // 不做额外测量）。

                // ⭐ v1.19.79 第六轮（P1-G）：**把"拖窗口"与"滚动"拆到两个节点**。
                //
                // ## 修复前的结构（同一节点，必然竞争）
                //
                // ```
                // Column(
                //     Modifier
                //         .verticalScroll(...)                      ← 消费纵向拖动
                //         .pointerInput { detectDragGestures {...} } ← 消费全方向拖动
                // )
                // ```
                // 两个手势识别器挂在**同一个 Modifier 链**上，抢同一次
                // ACTION_DOWN 之后的事件。我在注释里断言"子节点优先所以没问题"——
                // 那是推理，不是测试；而且这里根本**没有父子之分**，是同一个节点。
                // 实际表现：纵向拖动可能既滚动了列表又移动了窗口，或者两者都不动。
                //
                // ## 现在的结构
                //
                // ```
                // Box(Modifier.pointerInput { detectDragGestures })  ← 只负责拖窗口
                //   └ Column(Modifier.verticalScroll)                ← 只负责滚动内容
                // ```
                // 父子关系明确：**子节点（滚动）先拿到事件**，只有它不消费时
                // 才轮到父节点（拖窗口）。这正是 Compose 的手势分派语义，
                // 不再依赖"我以为的优先级"。
                //
                // 副作用（有意为之）：在可滚动区域上纵向拖动会滚动而**不会**移动窗口。
                // 想移动窗口改用横向拖动，或先收起取色盘 —— 这比"两者都不响应"好得多。
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(bg, RoundedCornerShape(18.dp))
                        .pointerInput(Unit) {
                            detectDragGestures { _, drag -> onDrag(drag.x, drag.y) }
                        },
                ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        // 滚动**始终**存在（不再用算错的阈值判断）：
                        // 内容短则不可滚（无副作用），内容长则一定能滚到
                        // 「取消 / 确定」，从结构上消除"该滚却没滚"的窗口。
                        .verticalScroll(rememberScrollState())
                        // v1.18.8：锁定时上下留白归零。
                        //
                        // 那8dp 原本是给标题行与工具栏腾的位置。
                        // 锁定后两者都不渲染，留白就变成了一截空隙，
                        // 让歌词显得比窗口中心略低一点—— 看着像没对齐。
                        .padding(horizontal = 14.dp, vertical = if (locked) 0.dp else 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // 标题行：仅「不透明 且 未锁定」时显示。
                    //
                    // v1.18.8：锁定时**什么都不显示，只留歌词**（用户要求）。
                    // 「透明」与「锁定」两个开关已移进工具栏——
                    // 它们原先在这里，而整个标题行被 `if (!transparent)` 包着，
                    // 于是切到透明后两个按钮一起消失，用户再也点不回来。
                    // 工具栏不受 transparent 影响（只是没有底色），才是它们的正确位置。
                    if (!transparent && !locked) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "≡ ${state.track?.title.orEmpty()}",
                                fontSize = 10.sp,
                                color = titleColor,
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                            )
                            CloseButton(titleColor)
                        }
                    }

                    when {
                        state.status == LyricEngine.Status.LOADING -> Tip(tr("正在获取歌词…", "Fetching lyrics…", "正在取得歌詞…"), fontSize, textColor)

                        lines.isEmpty() -> {
                            val lyric = state.lyric
                            when {
                                lyric?.plainText != null -> Tip(lyric.plainText ?: "", fontSize, textColor)
                                lyric?.instrumental == true -> Tip(tr("纯音乐，请欣赏", "Instrumental", "純音樂，請欣賞"), fontSize, textColor)
                                state.track != null -> Tip(tr("未找到歌词", "No lyrics", "找不到歌詞"), fontSize, textColor)
                                else -> Tip(tr("等待播放…", "Waiting for playback…", "等待播放…"), fontSize, textColor)
                            }
                        }

                        else -> {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                OverlayLine(
                                    line = currentLine,
                                    isCurrent = true,
                                    // v1.14.1：传时钟的平滑值（Long），不再传原始读取器。
                                    // 命中 LyricText 的 Long 重载，由它包成 lambda。
                                    positionMs = smoothPosition,
                                    wordByWord = settings.overlayWordByWord,
                                    fontSize = fontSize,
                                    highlightColor = textColor,
                                    dimColor = dimColor,
                                    showTranslation = settings.overlayTranslation,
                                    transColor = transColor,
                                )
                                if (settings.overlayLineMode == "current_next") {
                                    OverlayLine(
                                        line = lines.getOrNull(currentIndex + 1),
                                        isCurrent = false,
                                        // 非当前行永远是纯色（wordByWord=false），
                                        // LyricText 会直接走PlainLine 快路径，
                                        // 这个值不会被读。传 0L 而不是 smoothPosition
                                        // 是为了表达「这里没有进度概念」。
                                        positionMs = 0L,
                                        wordByWord = false,
                                        fontSize = fontSize,
                                        highlightColor = dimColor,
                                        dimColor = dimColor,
                                    )
                                }
                            }
                            // 来源标签：仅「不透明 且 未锁定」时显示。
                            // v1.18.8：锁定后只要歌词。
                            if (!transparent && !locked) {
                                state.fromSourceId?.let { id ->
                                    val kind = if (state.lyric?.wordLevel == true) tr("逐字", "Word", "逐字") else tr("整行", "Line", "整行")
                                    Text(
                                        text = "$kind · ${LyricRepository.sourceName(id)}",
                                        fontSize = 9.sp,
                                        color = sourceColor,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                            }
                        }
                    }

                    // 控制条：未锁定时显示。
                    //
                    // 透明背景下也显示（只是没有底色块），这正是把两个开关
                    // 放在这里的原因—— 标题行在透明时不渲染，放在那里就点不到了。
                    if (!locked) {
                        OverlayToolbar(
                            fontSizeSp = settings.fontSizeSp,
                            transparent = transparent,
                            wordByWord = settings.overlayWordByWord,
                            onToggleWordByWord = {
                                SettingsStore.update { s -> s.copy(overlayWordByWord = !s.overlayWordByWord) }
                            },
                            onToggleTransparent = {
                                SettingsStore.update { s ->
                                    s.copy(overlayTransparentBg = !s.overlayTransparentBg)
                                }
                            },
                            onToggleLock = {
                                SettingsStore.update { s -> s.copy(overlayLocked = !s.overlayLocked) }
                            },
                            onFontDelta = { d ->
                                SettingsStore.update { s ->
                                    s.copy(fontSizeSp = (s.fontSizeSp + d).coerceIn(12f, 30f))
                                }
                            },
                            onToggleWheel = { showWheel = !showWheel },
                            onColor = { SettingsStore.updateNow { s -> s.copy(overlayTextColor = it) } },
                            onCloseWheel = { showWheel = false },
                            showWheel = showWheel,
                            textColor = textColor,
                            wheelSize = wheelSize,
                        )
                    }
                }
                // ↑ Column 到此闭合

                // 透明背景没有标题行：关闭叉绝对定位在右上角（仅未锁定时）
                //
                // ⚠️ v1.19.79：这段移到 **Box 层级**（原在 Column 内）。
                // 原因：`.align(Alignment.TopEnd)` 是 `BoxScope` 的 API，
                // 放在 Column 里需要 `Modifier.align(Alignment.TopEnd)` 的
                // `ColumnScope` 重载（那是水平对齐，语义不同且会让 ✕ 挤在行内）。
                // 包进 Box 后放在 Box 层级反而**更符合原意**：
                // 关闭叉本就该相对整个悬浮窗右上角定位，而不是相对内容列。
                if (transparent && !locked) {
                    Text(
                        text = "✕",
                        fontSize = 13.sp,
                        color = textColor.copy(alpha = 0.75f),
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .clickable {
                                SettingsStore.update { s -> s.copy(overlayEnabled = false) }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
                }   // ← Box 闭合
            }
        }   // ← v1.19.184 CompositionLocalProvider 闭合
    }
}

@Composable
private fun OverlayToolbar(
    fontSizeSp: Float,
    transparent: Boolean,
    wordByWord: Boolean,
    onToggleWordByWord: () -> Unit,
    onToggleTransparent: () -> Unit,
    onToggleLock: () -> Unit,
    onFontDelta: (Float) -> Unit,
    onToggleWheel: () -> Unit,
    onColor: (Int) -> Unit,
    onCloseWheel: () -> Unit,
    showWheel: Boolean,
    textColor: Color,
    wheelSize: Dp,
) {
    val barBg = if (transparent) Color.Transparent else Color(0x33000000)

    // ⭐ v1.19.72 第四轮（3.2）：按**可用宽度**决定单行还是两行。
    //
    // ## 修复前的问题
    //
    // 工具栏是单行 Row，含 7 个元素：
    //   A- / 字号 / A+ / 逐字 / 颜色 / 透明 / 锁定
    // 没有宽度判断，也没有换行。窄屏、分屏、自由窗口下必然溢出，
    // 溢出的正好是**右侧的"透明"和"锁定"** —— 最需要能点的两个。
    //
    // ## 为什么不用 horizontalScroll
    //
    // 一开始想加横向滚动，但那会让"锁定"直接滚出视野：
    // 用户要锁定窗口，得先横向滑 —— 而这个工具栏本身就在一个
    // FLAG_NOT_FOCUSABLE 的悬浮窗里，横向滚动与"拖动窗口"的手势会打架。
    // 任务书也明确写了「不要只加 horizontalScroll 就结束」。
    //
    // ## 现在的做法
    //
    // BoxWithConstraints 读实际最大宽度：
    //   够宽（≥ TOOLBAR_SINGLE_ROW_MIN_DP）→ 保持单行（原样）
    //   不够宽                            → 拆两行：
    //        第一行：字号调节（A- / 数值 / A+）+ 逐字
    //        第二行：颜色 / 透明 / 锁定
    // 两行都用 CenterHorizontally，视觉上与原来一致（仍是同一个圆角块）。
    BoxWithConstraints(
        modifier = Modifier
            .padding(top = 8.dp)
            .background(barBg, RoundedCornerShape(12.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        val singleRow = maxWidth >= TOOLBAR_SINGLE_ROW_MIN_DP.dp
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (singleRow) {
                ToolbarRow(
                    fontSizeSp = fontSizeSp,
                    textColor = textColor,
                    wordByWord = wordByWord,
                    onFontDelta = onFontDelta,
                    onToggleWordByWord = onToggleWordByWord,
                    onToggleWheel = onToggleWheel,
                    onToggleTransparent = onToggleTransparent,
                    onToggleLock = onToggleLock,
                    includeFontAndWord = true,
                    includeActions = true,
                )
            } else {
                // 第一行：字号 + 逐字（低频、需要精细操作）
                ToolbarRow(
                    fontSizeSp = fontSizeSp,
                    textColor = textColor,
                    wordByWord = wordByWord,
                    onFontDelta = onFontDelta,
                    onToggleWordByWord = onToggleWordByWord,
                    onToggleWheel = onToggleWheel,
                    onToggleTransparent = onToggleTransparent,
                    onToggleLock = onToggleLock,
                    includeFontAndWord = true,
                    includeActions = false,
                )
                Spacer(Modifier.height(2.dp))
                // 第二行：颜色 / 透明 / 锁定（重要操作，单独一行保证可达）
                ToolbarRow(
                    fontSizeSp = fontSizeSp,
                    textColor = textColor,
                    wordByWord = wordByWord,
                    onFontDelta = onFontDelta,
                    onToggleWordByWord = onToggleWordByWord,
                    onToggleWheel = onToggleWheel,
                    onToggleTransparent = onToggleTransparent,
                    onToggleLock = onToggleLock,
                    includeFontAndWord = false,
                    includeActions = true,
                )
            }
            if (showWheel) {
                ColorWheel(
                        initial = (textColor.value.toLong() and 0xFFFFFFFF).toInt(),
                    onConfirm = { argb ->
                        onColor(argb)
                        onCloseWheel()
                    },
                    onCancel = onCloseWheel,
                    size = wheelSize,
                    modifier = Modifier.padding(top = 8.dp),
                    // 悬浮窗带 FLAG_NOT_FOCUSABLE（不抢焦点、不拦截背后 App 的操作），
                    // 拿不到键盘输入，摆了输入框也点不出键盘 —— 这里只留 RGB 读数。
                    // 想手输数值请到「设置 → 悬浮窗 → 字体颜色」，那边是普通窗口。
                    allowRgbInput = false,
                    // v1.18.9：取色盘的「取消 / 确定 / 读数」必须跟随用户选的歌词色。
                    //
                    // 不传的话它会去取 MaterialTheme.colorScheme.onSurface / primary，
                    // 而悬浮窗自己包了一层 darkColorScheme(primary = 象牙白) ——
                    // 于是用户把歌词改成橙色后，取色盘里仍是一套米白，
                    // 与窗口里的橙色歌词完全不是一回事（用户报「颜色有其他的不同」）。
                    textMainOverride = textColor,
                )
            }
        }
    }
}

/**
 * 工具栏的一行（v1.19.72 新增，供单行/两行两种布局复用）。
 *
 * 用 [includeFontAndWord] / [includeActions] 两个开关控制显示哪些控件，
 * 避免把同一段 UI 写两遍（那会是下一次"改一处漏一处"的来源）。
 */
@Composable
private fun ToolbarRow(
    fontSizeSp: Float,
    textColor: Color,
    wordByWord: Boolean,
    onFontDelta: (Float) -> Unit,
    onToggleWordByWord: () -> Unit,
    onToggleWheel: () -> Unit,
    onToggleTransparent: () -> Unit,
    onToggleLock: () -> Unit,
    includeFontAndWord: Boolean,
    includeActions: Boolean,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (includeFontAndWord) {
            ToolButton("A-", textColor) { onFontDelta(-2f) }
            Text("${fontSizeSp.toInt()}sp", fontSize = 11.sp, color = textColor)
            ToolButton("A+", textColor) { onFontDelta(2f) }
            // v1.18.9：逐字/整行切换。
            //
            // 旧版开启态用**硬编码象牙白** `Color(0xFFE8E4DC)` 高亮，
            // 与旁边所有按钮（都走 textColor）不是一套色。
            // 用户把歌词色改成橙色后，「逐字」就变成米白配橙色 ——
            // 在深色底上几乎看不见（用户实图反馈）。
            //
            // **修法：颜色一律跟随 textColor，状态改用字重表达。**
            //
            // 为什么不用透明度表达状态：透明背景下字本来就该是全不透明的
            // （这是那个模式的意义），把「关」态压到 0.45 会导致
            // 某些浅色背景下彻底看不清。
            //
            // 状态改由**字重**承担：开启 Bold、关闭 Normal。
            // 字重在任意底色上都有足够对比度，且不依赖颜色。
            val hapticWord = org.eu.dinghongyu.autolyrics.ui.rememberUiHaptics()
            Text(
                text = tr("逐字", "Word", "逐字"),
                fontSize = 12.sp,
                fontWeight = if (wordByWord) FontWeight.Bold else FontWeight.Normal,
                color = if (wordByWord) textColor else textColor.copy(alpha = 0.5f),
                modifier = Modifier
                    .widthIn(min = 28.dp)
                    .clickable {
                        hapticWord()
                        onToggleWordByWord()
                    }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        if (includeActions) {
            ToolButton(tr("颜色", "Color", "顏色"), textColor) { onToggleWheel() }
            // v1.18.8：透明与锁定两个开关搬到这里（原先在标题行）。
            //
            // 放工具栏的唯一理由：**透明时标题行整个不渲染**，
            // 开关放那儿就永远点不到了。工具栏不受 transparent 影响。
            ToolButton(tr("透明", "Clear", "透明"), textColor) { onToggleTransparent() }
            ToolButton(tr("锁定", "Lock", "鎖定"), textColor) { onToggleLock() }
        }
    }
}

@Composable
private fun ToolButton(label: String, color: Color, onClick: () -> Unit) {
    // v1.21.0：悬浮窗是独立 Window，触觉在这里同样有效（走的是 View 的
    // performHapticFeedback，不需要 Activity 上下文）。
    val haptic = org.eu.dinghongyu.autolyrics.ui.rememberUiHaptics()
    Text(
        text = label,
        fontSize = 12.sp,
        color = color,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .widthIn(min = 28.dp)
            .clickable {
                haptic()
                onClick()
            }
            .padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

/** 标题行最右侧的关闭叉：点击关闭悬浮窗（写入 overlayEnabled=false，控制器会隐藏窗口）。 */
@Composable
private fun CloseButton(color: Color) {
    Text(
        text = "✕",
        fontSize = 12.sp,
        color = color,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .padding(start = 10.dp)
            .clickable { SettingsStore.update { s -> s.copy(overlayEnabled = false) } },
    )
}

@Composable
private fun OverlayLine(
    line: LyricLine?,
    isCurrent: Boolean,
    /**
     * v1.14.1：逐字进度（毫秒），由 [rememberKaraokeClock] 逐帧推进。
     *
     * 原先是 `() -> Long` 的按需读取器，直接读 `lyricPositionSample()`，
     * 而那个值只跟着轮询走（50~200ms 一跳），逐字动画只有 5~10 级台阶
     * 且不等距 —— 详见 [OverlayContent] 里接时钟那段注释。
     */
    positionMs: Long,
    wordByWord: Boolean,
    fontSize: androidx.compose.ui.unit.TextUnit,
    highlightColor: Color,
    dimColor: Color,
    showTranslation: Boolean = false,
    transColor: Color = dimColor,
) {
    if (line == null) return
    val scaled = if (isCurrent) fontSize else (fontSize.value * 0.8f).sp
    // v1.20.9：整行当前行对齐「逐字已擦过的字」的两层叠加亮度；
    // 逐字路径仍由 LyricText 自己叠 dimColor 底层，不能重复增强。
    val wordLevel = wordByWord && isCurrent
    val currentHighlight = if (isCurrent && !wordLevel) {
        highlightColor.copy(alpha = activeLineAlphaMatchingSungWords(highlightColor.alpha))
    } else {
        highlightColor
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        LyricText(
            words = line.words,
            plainText = line.text,
            positionMs = positionMs,
            wordByWord = wordLevel,
            highlightColor = if (isCurrent) currentHighlight else dimColor,
            dimColor = if (isCurrent) dimColor else dimColor,
            fontSize = scaled,
            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
            lineHeight = (scaled.value * 1.35f).sp,
        )
        // ⭐ v1.19.79 第六轮（P2-L）：消除 `!!` —— 先取局部 val 再判空。
        // Kotlin 不对属性访问做智能转换（即使刚判过 isNullOrBlank），
        // 所以原来必须 `!!`；局部 val 可以智能转换，且空/空白时行为完全不变。
        val translationText = line.translation
        if (isCurrent && showTranslation && !translationText.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = translationText,
                fontSize = (fontSize.value * 0.78f).sp,
                lineHeight = (fontSize.value * 1.0f).sp,
                color = transColor,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun Tip(text: String, fontSize: androidx.compose.ui.unit.TextUnit, color: Color) {
    Text(
        text = text,
        fontSize = fontSize,
        color = color,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
    )
}

/**
 * 工具栏能保持**单行**所需的最小宽度（dp）。
 *
 * ## 这个数字怎么来的
 *
 * 单行含 7 个元素，逐个量它们的实际占位：
 *   A-        ≈ 24dp（ToolButton 内容 + padding）
 *   字号文本   ≈ 26dp（如 "18sp"）
 *   A+        ≈ 24dp
 *   逐字       ≈ 40dp（min 28dp + padding）
 *   颜色       ≈ 44dp
 *   透明       ≈ 44dp
 *   锁定       ≈ 44dp
 *   6 个间隙   ≈ 60dp（spacedBy(10.dp) × 6）
 *   --------------------------------
 *   合计       ≈ 306dp
 *
 * 加上外面 padding(horizontal = 8.dp) × 2 = 16dp → **约 322dp**。
 *
 * ## v1.19.79 第六轮（P1-G）重算
 *
 * 按 `ToolButton` 的实际实现重算（`widthIn(min = 28.dp)` + `padding(horizontal = 4.dp)`，
 * 12sp Bold）：
 *
 * | 控件 | 中文 | 英文 |
 * | --- | --- | --- |
 * | `A-` / `A+` | 28 | 28 |
 * | 字号读数（11sp） | 24 | 28 |
 * | 逐字 / Word | 36 | 34 |
 * | 颜色 / Color | 36 | 41 |
 * | 透明 / Clear | 36 | 41 |
 * | 锁定 / Lock | 36 | 34 |
 * | 小计 | 196 | 226 |
 * | 6 个 10dp 间隙 | 60 | 60 |
 * | 容器 padding ×2 | 16 | 16 |
 * | **合计** | **272** | **302** |
 *
 * 旧值 340 偏高约 40~70dp → 在 300~340dp 的窗口上会**过早**切成两行
 * （虽然不影响可用性，但浪费了本来够用的单行空间）。
 *
 * 取 **310f**：比英文实测 302 多 8dp 余量，容纳字体行高/字宽差异。
 *
 * ⚠️ 仍是**估算**。真实宽度依赖系统字体的实际 advance width，
 * 需要 instrumented 测量确认（已列入报告待验收项，不声称已验证）。
 */
private const val TOOLBAR_SINGLE_ROW_MIN_DP = 310f

/**
 * ColorWheel 面板除圆盘之外的**固定高度开销**（dp）。
 *
 * ## v1.19.79 第六轮（P1-G）重新实测 —— 旧值 110f 严重低估
 *
 * 修复前写的是 110f，注释还自称"从 ColorWheel 的实际结构读出来的"。
 * 这次逐段量了 `ColorWheel.kt`，漏了**顶栏**和**预览区**两整块：
 *
 * | 部分 | 位置 | 高度 |
 * | --- | --- | --- |
 * | 顶栏「取消 / 确定」（14sp 文本，**无固定高度**） | 292-316 | ≈ 20dp |
 * | 预览：色块 + RGB 读数 | 320-400 | ≈ 40dp |
 * | 明度滑条 | 418 `.height(24.dp)` | 24dp |
 * | 透明度滑条 | 449 `.height(24.dp)` | 24dp |
 * | 取消/确定按钮行 | 514 `.height(28.dp)` | 28dp |
 * | 各段 Spacer / padding | 多处 | ≈ 30dp |
 * | **合计** | | **≈ 166dp** |
 *
 * 旧值 110f **低估约 56dp**。后果：`needScroll` 阈值算成 310dp
 * （120 + 110 + 80），而实际需要 366dp —— **310~366dp 的高度区间会被
 * 误判为"不用滚动"**，于是横屏/21:9 直接溢出、按钮点不到。
 *
 * ## 取 170f 而不是 166f
 *
 * 留 4dp 余量吸收字体行高差异（不同 ROM 的 14sp 行高可差 1~2dp）。
 * **这是估算值，仍需真机测量确认** —— 已在报告里列为待验收项，
 * 不能因为"看起来对了"就宣布修好。
 *
 * ⚠️ 若改了 ColorWheel 内部布局（加减控件、调滑条高度），必须同步改这里。
 */
private const val WHEEL_FIXED_OVERHEAD_DP = 170f

/**
 * 取色盘的最小边长（dp）。
 *
 * 再小就拖不准了：手指接触面积本身约 40~48dp，
 * 圆盘小于 120dp 时选色精度会明显变差（相邻色块的角距离太小）。
 */
private const val MIN_WHEEL_DP = 120f

/** 取色盘的最大边长（dp）。再大对选色没有实际收益，只会挤掉其他控件。 */
private const val MAX_WHEEL_DP = 220f

/**
 * 给工具栏预留的高度（dp）。
 *
 * 工具栏可能是一行（约 36dp）或两行（约 74dp），
 * 这里按两行留，宁可给取色盘少一点空间，也不能让工具栏被挤出可见区。
 */
private const val OVERLAY_TOOLBAR_ALLOWANCE_DP = 80f
