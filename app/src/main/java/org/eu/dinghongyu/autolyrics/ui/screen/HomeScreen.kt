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

import org.eu.dinghongyu.autolyrics.i18n.tr
import org.eu.dinghongyu.autolyrics.R
import android.os.SystemClock
import android.view.WindowManager
import androidx.compose.animation.core.animate
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import kotlin.math.roundToInt
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.eu.dinghongyu.autolyrics.data.LyricLine
import org.eu.dinghongyu.autolyrics.lyric.LyricEngine
import org.eu.dinghongyu.autolyrics.lyric.LyricRepository
import org.eu.dinghongyu.autolyrics.media.MediaSessionWatcher
import org.eu.dinghongyu.autolyrics.media.PlaybackMonitor
import org.eu.dinghongyu.autolyrics.ui.components.AlbumArtCard
import org.eu.dinghongyu.autolyrics.ui.components.AlbumBackdrop
import org.eu.dinghongyu.autolyrics.ui.components.CornerIcon
import org.eu.dinghongyu.autolyrics.ui.components.FluidBackdrop
import org.eu.dinghongyu.autolyrics.ui.components.LyricText
import org.eu.dinghongyu.autolyrics.ui.components.rememberKaraokeClock
import org.eu.dinghongyu.autolyrics.ui.components.PlayerBar
import org.eu.dinghongyu.autolyrics.ui.components.rememberAlbumAccent
import org.eu.dinghongyu.autolyrics.ui.components.rememberAlbumColors
import org.eu.dinghongyu.autolyrics.ui.components.rememberAlbumCover
import org.eu.dinghongyu.autolyrics.util.Permissions
import org.eu.dinghongyu.autolyrics.ui.theme.LYRIC_DIM_ALPHA
import org.eu.dinghongyu.autolyrics.ui.theme.activeLineAlphaMatchingSungWords
import org.eu.dinghongyu.autolyrics.ui.theme.resolveGlassColor
import org.eu.dinghongyu.autolyrics.ui.theme.resolveSolidLyricColor
import org.eu.dinghongyu.autolyrics.ui.theme.resolveTranslucentLyricColor
import org.eu.dinghongyu.autolyrics.util.SettingsStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 手动拖动歌词并松手后，暂停自动跟随、**不**跳回正在播放行的时长（v1.20.10）。
 *
 * 用户明确要求 1.5 秒：拖完刚放手时常常恰好进入下一句，旧版（以及更早的
 * 松手回位）会立刻把列表拽回当前行，没有点击其它行的机会。现在松手后
 * 1.5s 内完全停在用户拖到的位置，时间到立即跳回正在播放行。
 * 点击某行走点击分支（见 [AppleLyricList] 的 onSeek），不受这 1.5s 约束。
 */
private const val DRAG_HOLD_MS = 1_500L

/**
 * v1.19.42：「暂停时冻结背景动画」的确认时长。
 *
 * `!playing` 持续这么久才真正冻结 —— 外部播放器（Spotify 等）的
 * MediaSession 在切歌间隙会短暂不报 STATE_PLAYING，直接冻结会让
 * 背景在正常播放中反复卡住；真暂停 2 秒后画面停下，间隙不受影响。
 */
private const val PAUSE_FREEZE_DELAY_MS = 2_000L

/** 当前行相对普通行的字号放大倍数，与 AppleLyricLine 里的 1.18f 必须一致。 */
private const val ACTIVE_FONT_SCALE = 1.18f

/** 行高 / 字号 的比值，与 AppleLyricLine 里 lineHeight 的算法必须一致。 */
private const val LINE_HEIGHT_RATIO = 1.30f

/** AppleLyricLine 里 Column 的上下 padding 合计（top 10dp + bottom 10dp）。 */
private const val LINE_PADDING_TOTAL_DP = 20f

/**
 * 非当前行的**整行**不透明度（v1.20.2）。
 *
 * ## 为什么需要它：界面有两层 alpha，职责不同
 *
 * | 层 | 位置 | 管什么 |
 * | --- | --- | --- |
 * | 整行（本常量） | `AppleLyricLine` 的 `graphicsLayer { alpha }` | 当前行 vs 其余行 |
 * | 字色 | `highlightColor` / `dimColor` | **行内**已唱 vs 未唱（逐字） |
 *
 * 两层会**相乘**，所以这个值不能太低。
 *
 * ## 为什么是 0.70（v1.20.1 曾造成回归）
 *
 * v1.20.1 把字色的未唱值从"覆盖成 0.45"改成"原 alpha × 0.45"来修落差，
 * 却没注意到整行这层已经应用过一次 0.45 —— 非当前行被压了两次：
 *
 * ```
 * 亮黄：0.627（字色）× 0.45（行内未唱）× 0.45（整行） = 0.127  ← 几乎看不见
 * ```
 *
 * 而 v1.20.1 之前是 `0.45 × 0.45 = 0.203`。
 *
 * 取 0.70 后：`0.627 × 0.45 × 0.70 = 0.197`，与 v1.20.0 基本一致。
 *
 * 取 1.0（即去掉这层）则非当前行只剩 0.28，与当前行的 0.62 差距太小，
 * 「正在唱哪一行」会看不清 —— 所以这层必须保留，只是不能太低。
 */
private const val INACTIVE_ROW_ALPHA = 0.70f

/**
 * v1.12.9：当前高亮行中心在**整个窗口**（手机屏幕）里的垂直位置，按比例给。
 *
 * `7f / 16f = 0.4375`，即屏幕从上往下约 43.75% 处。
 *
 * ## 为什么从 1/2 改成 7/16
 *
 * 原来对齐的是屏幕正中（1/2）。实测偏下：屏幕上方要放状态栏、
 * 歌曲信息、以及tr("上一句", "Previous line", "上一句")的回顾区，下方只有tr("下一句", "Next line", "下一句")，
 * 视觉重量天然偏上，正中反而显得高亮行被压在下半屏。
 *
 * 上移到 7/16 后，上方留 7 份、下方留 9 份 —— 上方的歌曲信息占掉一块，
 * 两边看起来才是均衡的。两个模式（普通 / 精简）共用这一处常量。
 */
private const val ANCHOR_FRACTION = 7f / 16f

/**
 * 歌词页（Apple Music 风格）：
 *
 * 布局自上而下：居中小字「正在播放」→ 居中封面大卡 → 居中歌名/歌手 →
 * 歌词列表（占据剩余空间）→ 播放控制条。背景为流体渐变（或静态磨砂），
 * 铺满整个屏幕含状态栏/导航栏（沉浸式由 MainActivity 的 enableEdgeToEdge 提供）。
 */
@Composable
fun HomeScreen(
    permTick: Int,
    /** v1.8.2：是否处于前台（无覆盖页）。隐藏时可暂停背景动画与歌词滚动动画。 */
    visible: Boolean = true,
    onGrantNotifications: () -> Unit,
    onOpenListenerSettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    /** v1.8.2：右下角「歌词源」图标 */
    onOpenSources: () -> Unit,
    /** v1.8.2：右下角「设置」图标 */
    onOpenSettings: () -> Unit,
    /**
     * v1.21.1：外部施加的变换（预测性返回的底页视差）。
     *
     * 加这个参数而不是让 HomeScreen 自己读手势状态：歌词页不该知道
     * 「返回手势」这件事，它只负责把自己画出来。变换由 MainActivity
     * 用 `graphicsLayer` 拼在 modifier 上。
     *
     * ⚠️ 必须是**最后一个**参数且带默认值：现有调用点（MainActivity）
     * 与任何测试都不必改。
     */
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // permTick 变化即重新判定：用户从系统设置返回时要立刻刷新
    val listenerOk = remember(permTick) { Permissions.notificationListenerGranted(context) }
    val overlayOk = remember(permTick) { Permissions.overlayGranted(context) }
    val notifyOk = remember(permTick) { Permissions.notificationPostGranted(context) }
    // 抓取链路是否就绪 —— **订阅 MediaSessionWatcher 的状态流**（v1.20.1）。
    //
    // ## 修复前（这一行是 P0 回归的第二个成因）
    //
    // ```kotlin
    // var linked by remember { mutableStateOf(false) }
    // LaunchedEffect(permTick, listenerOk) {
    //     MediaSessionWatcher.ensureStarted(context)      // 异步，只是提交任务
    //     linked = MediaSessionWatcher.isLinked           // ← 立刻读，必然读到旧值
    // }
    // ```
    //
    // v1.19.92 把 `ensureStarted` 改成异步之后，这两行就必然拿到 `false`：
    // 任务还在队列里，`linked` 当然是 false。而且之后再没有任何东西更新它 ——
    // 后台初始化成功了，UI 也不知道。**重试按钮是同一个问题**：
    // 点一下提交任务、立刻读 false、界面毫无变化，所以"点重试无效"。
    //
    // ## 现在
    //
    // 由 watcher 自己发布状态，UI 只负责订阅。初始化成功的那一刻
    // StateFlow 发射 Ready，这一行自动重建、提示自动消失。
    //
    // ⚠️ 不看 `track == null`：「没有播放器」不等于「链路没就绪」——
    // 那两件事分开维护（任务书 3.3）。
    val watcherState by MediaSessionWatcher.state.collectAsState()

    LaunchedEffect(permTick, listenerOk) {
        // 权限有 → 请 watcher 建链（幂等，多入口重复调用安全）
        // 权限无 → watcher 状态会由 start() 的 SecurityException 分支置为
        //          PermissionDenied，这里不需要手动改状态。
        if (listenerOk) {
            MediaSessionWatcher.ensureStarted(context)
        } else {
            MediaSessionWatcher.stop()
        }
    }

    val state by LyricEngine.state.collectAsState()
    val index by LyricEngine.index.collectAsState()
    // v1.12.1：歌词位置**不再 collectAsState**。
    //
    // 它每秒变 10~20 次，而唯一消费者 rememberKaraokeClock 只把它当**基准值用一次**
    // （逐帧推进由 withFrameNanos 负责）。订阅它等于让整个 HomeScreen
    // 每秒重组 10~20 次 —— 而 HomeScreen 里含流体渐变背景、专辑封面、播放条。
    //
    // 改为按需读取。remember 固定住引用 —— 否则每次重组新建 lambda，
    // 下游 AppleLyricList / AppleLyricLine 的参数照样全变，优化等于白做。
    val lyricPosition = remember { { LyricEngine.lyricPositionSample() } }

    // v1.13.10：`positionMs` / `durationMs` 的订阅已下沉到 PlayerBar 内部。
    //
    // 位置每 50~200ms 变一次，订阅在 HomeScreen 会让**整个 1366 行的页面**
    // 每秒重组 5~20 次（含流体渐变背景、专辑封面卡、逐字歌词列表）。
    // 而 grep 确认这两个值在本文件里只用于转发给 PlayerBar ——
    // 属于「订阅了一个只有叶子节点需要的高频状态」，
    // 现在由 PlayerBar 自己订阅，重组范围缩到进度条这一个子树。
    //
    // 下面这些则是页面自己真正要用的，保留在顶层。
    val playing by PlaybackMonitor.isPlaying.collectAsState()
    val capabilities by PlaybackMonitor.capabilities.collectAsState()
    val settings by SettingsStore.settings.collectAsState()
    // v1.19.35：封面带归属曲目（TrackCover），用于识别切歌时的旧封面。
    val trackCover by PlaybackMonitor.albumArtOf.collectAsState()
    // 当前歌曲（封面数据的同一个来源）。必须 collectAsState —— 直接读
    // .value 不会触发重组，切歌时 UI 就不更新了。
    val currentTrack by PlaybackMonitor.track.collectAsState()
    // 当前歌曲的 key —— 封面归属要与它一致才生效。
    //
    // ⚠️ 必须用 **PlaybackMonitor.track**（封面数据的同一个来源），
    // 不能用 state.track（那是 LyricEngine 的，要等歌词匹配才更新，
    // 会比封面慢一拍）。用错的话：切歌时 key 还是旧的 → 归属校验通过 →
    // 既显示旧封面，又因为 key 没变而不重新取图 —— 正是要修的问题。
    val cover = rememberAlbumCover(trackCover, currentTrack?.key())
    val accent = rememberAlbumAccent(cover, MaterialTheme.colorScheme.primary)
    val albumColors = rememberAlbumColors(cover, MaterialTheme.colorScheme.primary)
    // 点击歌词行要反算回播放器的时间轴：加上全局偏移与歌词自带偏移
    val timeOffset = settings.globalOffsetMs + (state.lyric?.offsetMs ?: 0L)

    // 歌词页主题（深色流光 / 浅色流光）。
    // v1.19.34：默认跟随全局白天/夜间（设置页右上角的太阳/月亮），
    // 也可在设置里强制深色/浅色。主题决定背景蒙层方向。
    // ⭐ v1.19.72 第四轮（2.1）：resolve 的实参必须是**有效**明暗，不是手动值。
    // FOLLOW_GLOBAL 的语义是"跟随全局实际主题"，传 settings.darkMode
    // 会导致"跟随系统 + 系统夜间 + 手动值 false"时解析成浅色歌词主题。
    val playerTheme = settings.playerThemeMode.resolve(
        org.eu.dinghongyu.autolyrics.ui.theme.LocalEffectiveDark.current
    )

    // 歌词高亮色 —— v1.19.34 改成**按背景取色**。
    //
    // 反编译 Salt 12.9.0 发现：PlayerTheme.playerActivityMainColor（固定的
    // #282828）在该版本里零调用，Salt 播放页改用「按当前背景明暗动态取色」：
    // 二分找最小 alpha，使前景与背景的 WCAG 对比度 ≥ 5.5（见 ContrastColor）。
    //
    // 用户自选的字色优先；没自选就按背景算：
    //   背景亮 → 深色字；背景暗 → 浅色字。
    // 背景色来自 FlowingLightFrames 每帧算出的平均色（含主题蒙层）。
    // 注意：悬浮窗歌词色是独立的 overlayTextColor，不受这里影响。
    // 背景色由 FluidBackdrop 每帧上报（叠蒙层后的实际明暗）。
    var backdropColor by remember { mutableStateOf(0) }

    // v1.19.41：歌词字色 = **半透明白/黑直接画在流光上**（Salt 同构实现）。
    //
    // 反编译 SaltPlayer 12.9.0 的最终结论（util/AlbumTextColor.kt 头注释有
    // 完整证据链）：Salt 的字色是「纯白（白不行换黑）基准 + 按背景二分求
    // 最小 alpha」的**半透明色**，且不做任何预合成 —— 直接画在流光上，
    // 每个像素透出它正下方那块背景的颜色。这就是「字有颜色、每首歌不同、
    // 字面跟着流光起伏」的根源。
    //
    // v1.19.40 及之前我们把 alpha 预先合成进颜色返回不透明值 —— 字色成了
    // 一块固定平色，永远「不像素 Salt」。本版起歌词直接用半透明色。
    //
    // 求解用的背景色跟随实时上报（backdropColor，2 次/秒）：
    // 它已是「叠加主题蒙层之后」的真实可见色，保证对比度判据作用在
    // 用户真正看到的那层背景上。
    val themeLyricColor = remember(
        backdropColor, playerTheme, settings.inAppTextColor,
    ) {
        // v1.19.71：逻辑已提到 ui/theme/LyricTheme.kt（纯函数，可单测）。
        // 行为完全不变——原来这里的兜底背景选择在两个 remember 块里
        // 各写了一遍，现在共用 resolveBackdropForContrast。
        resolveTranslucentLyricColor(backdropColor, playerTheme.isDarkTheme)
    }
    // v1.19.41：实心 UI（播放条按钮等）专用 —— 半透明色再叠控件自身的
    // 透明度会淡到看不清（v1.19.36 的教训），这里用预合成的不透明版，
    // 观感等价于把字画在平均背景色上。
    val themeLyricColorSolid = remember(
        backdropColor, playerTheme, settings.inAppTextColor,
    ) {
        resolveSolidLyricColor(backdropColor, playerTheme.isDarkTheme)
    }
    // 封面主色是异步算出来的（Palette 要遍历像素），
    // 直接切会闪一下 —— 平滑过渡 350ms。
    val lyricColor = if (settings.inAppTextColor != 0) {
        Color(settings.inAppTextColor)
    } else {
        animateColorAsState(
            Color(themeLyricColor),
            tween(350),
            label = "lyricColorFromArtwork",
        ).value
    }

    // v1.19.32：歌词页上的玻璃片底色（按钮、权限卡片等半透明块）。
    // 跟随主题：深色主题压黑、浅色主题提白，否则浅底上会留下突兀黑斑。
    val glassColor = Color(resolveGlassColor(playerTheme.isDarkTheme))
    val lyricFontSize = settings.inAppFontSizeSp.sp

    // 精简模式：点封面也能切进来（与设置项互为入口）。
    // v1.8.2 提到 Box 之前——权限卡片要读它来决定是否渲染。
    var minimal by remember(settings.inAppMinimal) { mutableStateOf(settings.inAppMinimal) }
    val minimalRaw = minimal

    // v1.17.0：歌词页常亮。
    //
    // 用 `FLAG_KEEP_SCREEN_ON` 而不是 `Settings.System.SCREEN_BRIGHTNESS_MODE`
    // 之类：它只对**本App 的窗口**生效，不碰系统级的屏幕超时设置，
    // 离开歌词页（这个 Composable 离开组合）自动失效，无需手动恢复。
    //
    // 放在 Box 之外、顶层用 `DisposableEffect`：
    // 开关一改立刻生效，页面销毁时 onDispose 把标志摘掉，
    // 不会残留到别的页面（比如设置页）上。
    //
    // `visible` 也要参与：歌词页被覆盖页盖住时同样不该亮屏。
    val keepOn = settings.keepScreenOn && visible
    val activity = remember(context) { context.findActivity() }
    DisposableEffect(activity, keepOn) {
        val win = activity?.window
        if (win != null) {
            if (keepOn) {
                win.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                win.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        onDispose {
            win?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // v1.21.1：接上外部 modifier（预测性返回的底页视差）。
    // 放在最外层 Box 上，于是整页（含流体背景、歌词、播放条）一起变换。
    Box(Modifier.fillMaxSize().then(modifier)) {
        if (settings.fluidBackground) {
        // v1.19.42：修复「暂停时冻结背景动画」开关失效。
        //
        // v1.8.2 起冻结条件写成了
        // `freezeBackdropOnPause && !playing && state.track == null` ——
        // 暂停时曲目明明还在（track != null，界面还显示着歌名），这个条件
        // 永远不成立，开关形同虚设（用户实测：开着开关暂停，背景照常动）。
        //
        // 但也不能直接改成 `!playing` 就冻结：外部播放器的 MediaSession 在
        // 切歌间隙会短暂不报 STATE_PLAYING，直接冻结会让背景在正常播放中
        // 反复卡住。折中：`!playing` 持续 PAUSE_FREEZE_DELAY_MS 才真正冻结。
        var pausedLongEnough by remember { mutableStateOf(false) }
        LaunchedEffect(playing, settings.freezeBackdropOnPause) {
            if (!settings.freezeBackdropOnPause || playing) {
                pausedLongEnough = false
            } else {
                delay(PAUSE_FREEZE_DELAY_MS)
                pausedLongEnough = true
            }
        }
        //  1. 覆盖页盖住歌词页 → 看不见就别跑 GPU
        //  2. 暂停持续 2 秒且用户开了省电开关 → 冻住
        //  3. 正常播放 → 全速
        val animScale = when {
            !visible -> 0f
            pausedLongEnough -> 0f
            else -> 1f
        }
        FluidBackdrop(
            cover = cover,
            colors = albumColors,
            theme = playerTheme,
            animationScale = animScale,
            onBackgroundColor = { backdropColor = it },
        )
    } else {
        AlbumBackdrop(
            cover = cover,
            theme = playerTheme,
            onBackgroundColor = { backdropColor = it },
        )
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 20.dp)
    ) {
        // v1.13.7：顶部留一口呼吸。
        //
        // v1.12.9 把 38dp 顶栏整条撤掉时，歌曲信息块跟着上移到了约 39dp，
        // 而它上方只剩 statusBarsPadding() —— 也就是**紧贴状态栏下沿**，
        // 截图上看着像被状态栏压住。补 12dp 让两者脱开。
        //
        // 为什么加在 Column 开头而不是歌曲信息块自身：
        // 权限卡片 / 重取提示出现时排在更上面，加在 Column 开头才能一并让位；
        // 只给歌曲信息块加的话，那两种情况下又会顶回状态栏。
        //
        // 为什么是 12dp：旧顶栏 38dp，撤掉后一版走得太急；
        // 12dp 约等于状态栏高度的 1/3，够脱开又不至于把歌词区压得太多。
        //
        // 不动 ANCHOR_FRACTION：高亮行的绝对位置 = viewportTop + centerTopPadding，
        // 而 centerTopPadding = windowH * ANCHOR_FRACTION - viewportTop，
        // 两项相消 —— 视口整体下移多少，高亮行在屏幕上的位置就正好上移多少，
        // **高亮行原地不动**，只是歌词区上边界往下挪了。
        Spacer(Modifier.height(12.dp))

        // v1.8.2：精简模式下**只留右上角那个展开按钮**，
        // 权限卡片与重试提示全部隐藏——它们也是"按钮"，会破坏极简。
        if (!minimalRaw && (!listenerOk || !overlayOk || !notifyOk)) {
            PermissionCard(
                listenerOk, overlayOk, notifyOk, lyricColor, glassColor,
                onGrantNotifications, onOpenListenerSettings, onOpenOverlaySettings,
            )
            Spacer(Modifier.height(8.dp))
        }

        // 权限已授予但抓取链路仍未建立：给出可操作的重试入口
        // 「播放检测未就绪」只在**链路真的没就绪**时显示（v1.20.1）。
        //
        // 判据是 watcher 的状态机，不是 `track == null`：
        // - Ready 且没有播放器 → 正常，不该提示（用户只是还没放歌）
        // - Initializing → 显示"正在恢复中"，不给用户"重试"的错觉
        // - Failed / PermissionDenied → 显示真实原因
        val notReady = watcherState != MediaSessionWatcher.State.Ready
        if (!minimalRaw && listenerOk && notReady) {
            RebindHint(
                state = watcherState,
                lyricColor = lyricColor,
                glassColor = glassColor,
                theme = playerTheme,
                onRetry = {
                    // 真实重试：请求建链一次。状态由 watcher 发布，
                    // UI 随 [watcherState] 自动更新 —— 不需要手动读 isLinked，
                    // 也就不存在"点两次才生效"。
                    //
                    // 失败后重试仍能再点：Failed 状态没有把任何东西锁死。
                    MediaSessionWatcher.ensureStarted(context)
                },
                onOpenListenerSettings = onOpenListenerSettings,
            )
            Spacer(Modifier.height(8.dp))
        }

        // v1.12.9：原来的 38dp 顶栏（居中「正在播放」小字 + 右侧「重取」与滑块设置入口）
        // 已整条移除。两条理由：
        //
        //  1. 「正在播放」是纯装饰文案，占着一整行高度却不提供任何操作；
        //  2. 右上角那个滑块入口与右下角 CornerActions 里的「设置」按钮功能重叠。
        //
        // 「重取」没有删，而是**留在右上角原处**（它本就在顶栏右端，
        // 顶栏一撤，这一行顶上来，它的屏幕位置几乎没变 —— 约 43dp → 40dp）。
        // 真正上移的是歌曲信息块：标题从约 99dp 提到约 51dp，
        // 于是歌名与「重取」落在同一水平线上。
        //
        // （v1.13.7 起是 51dp 而非 39dp：顶部补了 12dp 呼吸间距，
        //   免得整块贴着状态栏下沿。详见上面那个 Spacer 的注释。）
        //
        // 省下的 38+8dp 高度归歌词区。
        if (!minimal) {
            // 顶部横向条：小封面 + 歌名/歌手，参考图那种「专辑图只占一小部分」的布局
            //
            // v1.12.9：改 **Top 对齐**（原本是 CenterVertically）。
            //
            // 为什么：右侧竖列（重取 + 精简切换，共 64dp）比左列高，
            // 在居中对齐下左列会被垂直居中 —— 一旦「歌词源」那行不显示
            // （还没取到词时正好没有），左列变矮、居中后歌名就往下掉约 6dp，
            // 与「重取」错开。而没取到词恰恰是最需要点「重取」的时候。
            //
            // 顶对齐后，左列首行（歌名）永远贴着行顶，
            // 与「重取」的顶部对齐关系不再受左列行数影响。
            Row(
                verticalAlignment = Alignment.Top,
                modifier = Modifier.fillMaxWidth(),
            ) {
                val smallCover = 56.dp
                AlbumArtCard(
                    cover = cover,
                    modifier = Modifier
                        .size(smallCover)
                        // ⚠️ v1.19.188：这里原先有一层 `.clip(RoundedCornerShape(8.dp))`，已删 ——
                        // 它是**多余且无效**的。
                        //
                        // 圆角只写在这外层，看起来"设了 8dp"。但 `AlbumArtCard` 内部那个
                        // `Surface` 又用自己的 `cornerRadius = 20.dp` 建了一次 shape。
                        // Surface 会先按**自己的** shape 裁剪内容再绘制，外层的 8dp 于是
                        // 只作用在"已经画完的方块"上 —— 那时四角早是 20dp 圆弧，
                        // 8dp 的裁剪落在圆角之外的空白处，什么都不切。
                        //
                        // 实测印证：按截图比例（封面 224px ≈ 56dp，即 4x）拟合深色方块的
                        // 左上角圆弧，半径稳定落在 19.4–19.7dp，即 20dp。也就是说
                        // "小图圆角应该比大图小"这个设计意图从未生效过。
                        //
                        // 现在圆角只走组件自己的 `cornerRadius` 参数（唯一出口），
                        // 不存在两层 shape 打架的可能。
                        .clickable { minimal = true },
                    cornerRadius = 8.dp,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = state.track?.title ?: tr("未在播放", "Not playing", "未在播放"),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = lyricColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    val subtitle = buildString {
                        append(state.track?.artist.orEmpty().ifBlank { "—" })
                        val pkg = state.track?.pkg
                        if (!pkg.isNullOrBlank()) append("  ·  ").append(appLabel(pkg))
                    }
                    Text(
                        text = subtitle,
                        fontSize = 13.sp,
                        color = lyricColor.copy(alpha = 0.65f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sourceCaption = state.fromSourceId?.let {
                        LyricRepository.sourceName(it) +
                            if (state.lyric?.wordLevel == true) tr(" · 逐字", " · word", " · 逐字") else tr(" · 整行", " · line", " · 整行")
                    }
                    if (sourceCaption != null) {
                        Text(
                            text = sourceCaption,
                            fontSize = 10.sp,
                            color = lyricColor.copy(alpha = 0.4f),
                            maxLines = 1,
                        )
                    }
                }
                // v1.12.9：右侧原来是「⋮ 精简切换」一个按钮，
                // 现在改成上下两枚：上面是「重取」（接替原设置入口的右上角位置），
                // 下面仍是精简切换。
                //
                // 为什么竖排而不是横排：原布局里设置入口与 ⋮ 就是**同一列**的上下两枚
                // （截图里 x 一致、y 不同）。横排会让两个按钮挤在一起，
                // 而且「重取」就没法落在歌名那一行的右端了。
                //
                // 这一列比左边的歌曲信息略高，Row 因此取它的高度。
                // 它自己贴着行顶，左列也贴着行顶（Row 用 Top 对齐），
                // 于是首枚「重取」与左列首行「歌名」稳定落在同一水平线上。
                Column(horizontalAlignment = Alignment.End) {
                    RightTopAction(
                        listenerOk = listenerOk,
                        hasTrack = state.track != null,
                        color = lyricColor,
                        onRefresh = { LyricEngine.refresh(force = true) },
                        onOpenListenerSettings = onOpenListenerSettings,
                    )
                    // 与精简模式里的「显示全部」互为镜像的入口
                    MinimalToggle(expand = false, color = lyricColor, glassColor = glassColor) { minimal = true }
                }
            }

            Spacer(Modifier.height(6.dp))
        } else {
            // 精简模式：右上角给个「显示全部」出口
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth(),
            ) {
                MinimalToggle(expand = true, color = lyricColor, glassColor = glassColor) { minimal = false }
            }
        }

        Spacer(Modifier.height(10.dp))

        Box(Modifier.weight(1f).fillMaxWidth()) {
            val lines = state.lyric?.lines.orEmpty()
            // ⭐ v1.19.208（方案 B）：重新取词期间把歌词**淡化**，而不是清空。
            //
            // ## 解决什么
            //
            // v1.19.191 保留了旧歌词（消除闪空），代价是用户点「重取」后
            // 界面完全没有反应 —— 看不出有没有在跑。而 `EmptyHint` 里那句
            // 「正在获取歌词…」只在 `lines.isEmpty()` 时显示，有歌词时永远看不到。
            //
            // ## 三个方案的取舍
            //
            // | 做法 | 重取期间 | 问题 |
            // | --- | --- | --- |
            // | 清空 + 加载提示 | 空白 | 正是 v1.19.191 修掉的闪空 |
            // | 加进度条 | 旧歌词 + 条 | 额外占布局，窄屏挤 |
            // | **淡化** | 旧歌词变淡 | 无 |
            //
            // 淡化不改布局、不动内容，只叠一个 alpha ——
            // 既有"正在处理"的信号，又不会有新旧歌词硬切。
            //
            // 判据在 LyricEngine.shouldDimLyricDuringLoad（纯函数，有单测）：
            // 必须同时「status == LOADING」且「已有歌词」。
            // 没有歌词时不淡化 —— 那时 EmptyHint 已经在显示加载提示了。
            val dimming = LyricEngine.shouldDimLyricDuringLoad(
                status = state.status,
                hasLyric = lines.isNotEmpty(),
            )
            // 用 animateFloatAsState 而不是直接跳变：
            // 200ms 的渐变让"变淡/恢复"看起来是状态变化，不是闪烁。
            val lyricAlpha by animateFloatAsState(
                targetValue = if (dimming) 0.4f else 1f,
                animationSpec = tween(durationMillis = 200),
                label = "lyricDimAlpha",
            )
            if (lines.isNotEmpty()) {
                AppleLyricList(
                    lines = lines,
                    index = index,
                    // v1.12.1：传 lambda 而非值 —— 见上方 :169 的说明。
                    positionMs = lyricPosition,
                    playing = playing,
                    wordByWord = settings.wordByWordEnabled,
                    showTranslation = settings.showTranslation,
                    centered = settings.lyricCentered,
                    highlight = lyricColor,
                    // 渐隐遮罩挖的是**背景实际颜色**（v1.19.34）：浅色主题遇到深封面时，
                    // 挖白会露出一条白带；按背景实际明暗决定挖黑还是挖白才对。
                    fadeColor = if (backdropColor != 0) {
                        Color(backdropColor)
                    } else if (playerTheme.isDarkTheme) {
                        Color.Black
                    } else {
                        Color.White
                    },
                    fontSize = lyricFontSize,
                    onSeekTo = { timeMs -> PlaybackMonitor.seek(timeMs + timeOffset) },
                    // v1.8.2：底栏已删，只需给右下角那两枚小图标留出高度，
                    // 否则最后一句歌词会被压在图标下面。
                    bottomContentPadding = if (minimal) 24.dp else 72.dp,
                    // v1.19.208：淡化只作用于整块歌词（alpha 放在最外层），
                    // 不改 AppleLyricList 内部任何绘制参数 ——
                    // 内部的逐字擦亮、渐隐遮罩都保持原样。
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { this.alpha = lyricAlpha },
                )
            } else {
                EmptyHint(
                    listenerOk = listenerOk,
                    status = state.status,
                    plainText = state.lyric?.plainText,
                    instrumental = state.lyric?.instrumental == true,
                    color = lyricColor,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // ⭐ v1.19.208：淡化时在顶部补一行小提示。
            //
            // 为什么放顶部而不是居中：居中会盖住当前正在唱的那一句，
            // 而用户此刻很可能正盯着那一句看。顶部是歌词滚动区之外、
            // 又不与歌名/歌手信息重叠的位置。
            //
            // 用 AnimatedVisibility 而不是 if：让提示的出现/消失与
            // 上面那个 alpha 渐变同步淡入淡出，避免"字还没淡、提示先跳出来"。
            //
            // ⚠️ 这里必须写 `androidx.compose.animation.AnimatedVisibility`
            // 的**全限定名**，不能用短名。
            //
            // 原因：本文件外层是 `Column`，隐式接收者是 `ColumnScope`，
            // 而 `ColumnScope` 有一个同名扩展 `AnimatedVisibility`。
            // 短名会优先解析到它，于是 CI 报：
            //   「'fun ColumnScope.AnimatedVisibility(...)' cannot be called
            //     in this context with an implicit receiver.」
            // 全限定名跳过扩展解析，直接命中顶层的那个重载。
            androidx.compose.animation.AnimatedVisibility(
                visible = dimming,
                enter = fadeIn(animationSpec = tween(200)),
                exit = fadeOut(animationSpec = tween(200)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 4.dp),
            ) {
                Text(
                    text = tr("正在重新获取…", "Refetching…", "正在重新取得…"),
                    fontSize = 11.sp,
                    color = lyricColor.copy(alpha = 0.6f),
                )
            }
        }

        if (!minimal) {
            /**
             * v1.9.1：**这里原来是各自贴屏幕底边**，于是右下角那两枚圆形图标
             * 压到了 PlayerBar 的进度条上——用户圈出来的就是这个问题。
             *
             * 根因不是"图标放错了地方"，是**两个独立定位的兄弟**：
             * PlayerBar 用 `align(BottomStart)` 类的贴底 + navigationBarsPadding，
             * CornerActions 用 `align(Alignment.BottomEnd)` + 自己的 bottom padding，
             * 谁也不知道对方有多高。竖排两枚 44dp 图标（44+10+44 = 98dp）
             * 从 bottom=14dp 往上占 98~112dp，而 PlayerBar 的进度条行
             * 恰好就在这个高度带里——于是「3:32」被圆形按钮压掉了半边。
             *
             * 修法：**让它们变成同一个 Column 里的上下两行**。
             * Column 会按子项实际高度依次排布，两者物理上不可能重叠，
             * 也不用再靠手算 padding 去猜对方的高度（换个字号/加个按钮就又错位了）。
             */
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.End,
            ) {
                // 上层：两枚入口圆钮，右对齐
                CornerActions(
                    lyricColor = lyricColor,
                    glassColor = glassColor,
                    onOpenSources = onOpenSources,
                    onOpenSettings = onOpenSettings,
                    modifier = Modifier.padding(end = 14.dp, bottom = 10.dp),
                )
                // 下层：播放条。只让开系统导航栏
                PlayerBar(
                    isPlaying = playing,
                    capabilities = capabilities,
                    accent = accent,
                    // v1.19.34：跟随歌词页主题 + 按背景取色（与歌词同一套逻辑，
                    // 否则浅色主题遇到深封面时播放条会看不清）。
                    onTextColor = if (settings.inAppTextColor != 0) {
                        Color(settings.inAppTextColor)
                    } else {
                        // v1.19.41：播放条是实心 UI，用预合成的不透明版 ——
                        // 歌词正文继续用半透明的 themeLyricColor。
                        Color(themeLyricColorSolid)
                    },
                    onSeek = { PlaybackMonitor.seek(it) },
                    onPrevious = { PlaybackMonitor.skipToPrevious() },
                    onNext = { PlaybackMonitor.skipToNext() },
                    onPlayPause = { PlaybackMonitor.playOrPause() },
                    // v1.8.2：底栏已删，播放条回到屏幕底部，只让开系统导航栏。
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(bottom = 4.dp),
                )
            }
        }
        // v1.8.1：精简模式下**什么都不留**——不要迷你播放条。
        // 之前那个「⏮ ▶ ⏭ + 时间」的存在理由是「否则暂停了没法恢复」，
        // 但用户明确要求「只保留歌词」。播放控制在底部 TabBar 上方的
        // 完整 PlayerBar、以及通知栏里都有，够用。
    }

    /**
     * v1.8.2：右下角两枚半透明小图标 —— 歌词源 / 设置，竖向排列。
     *
     * v1.9.1 已挪进上面的 Column（与 PlayerBar 同列、排在它上方），
     * 解决这两个图标压住进度条的问题。这里原来还有一份 `align(BottomEnd)`
     * 的独立定位，是重叠的直接来源，已删除。
     *
     * 保留这条注释是因为它记录了「为什么它们在歌词页内部而不是全局浮层」：
     * 精简模式下连它们一起隐藏，这样tr("极简", "Minimal", "極簡")才是真的极简。
     */
}
}

/**
 * 右下角的两枚半透明圆形图标（竖排）。
 *
 * ## 为什么是半透明而不是实心
 * 它们压在流动背景上，实心块会把背景切断，像贴了两张纸。
 * 用 22% 的黑底 + 高亮色图标，能读清又不抢戏。
 *
 * ## 为什么不用 Material3 的 IconButton
 * IconButton 自带 48dp 最小触摸区与水波纹，但它的容器在深色背景下
 * 是一块明显的方形区域；这里只需要一个"轻触点"，用 Box + clip 更干净。
 * 触摸区保留 44dp，正好是Material 无障碍下限。
 */
@Composable
private fun CornerActions(
lyricColor: Color,
    /** v1.19.32：玻璃片底色，跟随歌词页主题（深色压黑 / 浅色提白）。 */
    glassColor: Color,
    onOpenSources: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier,
    ) {
    CornerIcon(
        icon = R.drawable.ic_corner_sources,
        description = tr("歌词源", "Lyric sources", "歌詞來源"),
        tint = lyricColor,
            glassColor = glassColor,
        onClick = onOpenSources,
        testTag = "corner_sources",
    )
    CornerIcon(
        icon = R.drawable.ic_corner_settings,
        description = tr("设置", "Settings", "設定"),
        tint = lyricColor,
            glassColor = glassColor,
        onClick = onOpenSettings,
        testTag = "corner_settings",
    )
}
}


/* ------------------------------ 歌词列表 ------------------------------ */

/**
 * Apple Music 风格歌词列表：左对齐大字号，当前行用 spring 弹簧放大 + alpha 渐亮。
 *
 * 淡出边缘用离屏合成 + [BlendMode.DstIn] 实现（真 alpha 淡出，露出流体背景），
 * 而不是叠一层黑色渐变——黑渐变在彩色背景上会呈现为一个突兀的深色矩形。
 *
 * 跟随策略：默认平滑跟随、手动拖动即停、松手后 [DRAG_HOLD_MS]（1.5s）内不跟随，
 * 到点立即跳回正在播放行；点击某行则立即跳过去（不受 1.5s 约束）。
 */
@Composable
private fun AppleLyricList(
    lines: List<LyricLine>,
    index: Int,
    /**
     * v1.12.1：歌词位置的**按需读取器**，不是值。
     *
     * 以前传 `Long`，顶层用 `collectAsState()` 订阅，每秒 10~20 次
     * 触发整个 HomeScreen 重组；而这个值只被 [rememberKaraokeClock]
     * 当基准值用一次，逐帧推进走 `withFrameNanos`，根本不依赖它。
     *
     * 改成 lambda 后值不进重组树 —— 只有真正需要时才读。
     */
    positionMs: () -> Long,
    playing: Boolean,
wordByWord: Boolean,
showTranslation: Boolean,
    /**
     * v1.19.70：是否居中对齐。
     *
     * 此前这里写的是 `SettingsStore.settings.collectAsState().value.lyricCentered`，
     * 与 HomeScreen 顶层第 213 行的订阅**重复**——同一个 StateFlow 被订阅两次，
     * 每次设置变化产生两份通知，且第二份会让整个歌词列表重组。
     *
     * 改为由父层已有的订阅下发：通知只有一份，重组范围由父层决定。
     * 这是本次重构里**唯一改动生产行为**的地方，但改动的是订阅数量
     * （2 → 1），不是视觉或交互。
     */
    centered: Boolean,
    /** 已唱/当前行的高亮色（用户可自定义） */
    highlight: Color,

    /**
     * v1.19.32：两端渐隐用的遮罩色。
     *
     * 它是 DstIn 遮罩（把两端挖掉），所以填**背景色**才对：深色主题挖黑、
     * 浅色主题挖白。原先固定黑色，浅色主题下会在浅底上挖出两条黑带。
     */
    fadeColor: Color,
fontSize: androidx.compose.ui.unit.TextUnit,
onSeekTo: (Long) -> Unit,
    /** 列表底部内边距。精简模式下底部只剩 TabBar，需要多留一些。 */
    bottomContentPadding: androidx.compose.ui.unit.Dp = 56.dp,
    modifier: Modifier = Modifier,
) {
val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // v1.19.53 的原始设计：不在每个 item 里订阅（否则每行各建一个
    // snapshot 观察者、几十份冗余订阅）；v1.19.70 进一步把它提到
    // 父层参数，彻底去掉这里的重复订阅。
    val lyricTextAlign = if (centered) TextAlign.Center else TextAlign.Start
    val dragging by listState.interactionSource.collectIsDraggedAsState()
    var holdUntil by remember { mutableLongStateOf(0L) }
    var wasDragging by remember { mutableStateOf(false) }

    /**
     * v1.12.1：当前行实测高度（像素），随 item 真实布局更新。
     *
     * 为什么不能继续用公式估算：
     * `activeHalfLinePx` 按「20dp padding + 行高」算，但 item 的真实高度
     * 会因为以下任一项变大：
     *   · 当前行带译文（showTranslation 开启时多一行 13sp + 4dp 间隔）
     *   · 长句折行（lineHeight × 行数）
     * 估算偏小 → scrollToItem 的 offset 偏小 → **当前行落在中线以下**。
     *
     * 之前一直"看着差不多"是因为大多数歌词既无译文也不折行，
     * 公式恰好成立；一旦翻译歌词出现就暴露。
     *
     * 初值 -1 表示"还没量到"，此时退回公式估算（见下方 activeHalfLinePx），
     * 避免首帧跳动。
     */
    var activeLineHeightPx by remember { mutableIntStateOf(-1) }

    /**
     * v1.12.1：当前行中心在**视口内**应该落到的 y（像素）。
     *
     * 由 onGloballyPositioned 实测算出，公式见下面 centerTopPadding 的推导。
     * 初值 -1 = 还没量到，此时退回原来的「视口中线」行为，不跳。
     *
     * 实测而不是让父级把inset 传进来：上方有多少留白（状态栏 / 展开按钮 /
     * 权限卡）、下方有没有 TabBar，会随权限状态、折叠状态、字号而变，
     * 让调用方手算这些数字迟早会错，而错的表现恰好是「看起来偏上/偏下几像素」
     * 这种很难自查的问题。
     */
    var targetTopPaddingPx by remember { mutableIntStateOf(-1) }

    /**
     * v1.12.1：视口自身高度（像素），供渐变遮罩换算当前行所在的相对位置。
     * 与 [targetTopPaddingPx] 同在 onGloballyPositioned 里量，两者一起更新。
     */
    var viewportHeightPx by remember { mutableIntStateOf(0) }

    /**
     * v1.12.1：窗口（Activity 根View）的高度，像素。
     *
     * 为什么不用 BoxWithConstraints 的 maxHeight：那是**视口**高。
     * 视口上下留白不对称（上方有状态栏与展开按钮，下方贴屏幕底），
     * 视口中线 ≠ 屏幕中线，这正是本次要修的 bug。
     *
     * 取 `LocalView.current.rootView.height` 而不是记成 state：
     * rootView 尺寸变化时 rootViewHeight 会同步更新，
     * 而 onGloballyPositioned 每次布局都会重跑并重算目标值，无需再存一份。
     */
    val rootViewHeight = LocalView.current.rootView.height

    // v1.20.10：松手信号。松手时 +1，作为「回位/跟随 effect」的 key。
    //
    // 为什么不用 dragging 本身当 key：dragging 在**整个拖动过程中**都是 true，
    // 用它当 key 时 effect 只在拖动开始/结束各跑一次。
    // 为什么**不**把 holdUntil 放进 key：点击某行会把 holdUntil 清 0，
    // 若它是 key，effect 会立刻重启并先滚回旧 index；releaseSignal
    // 只在松手这一帧变化，语义干净。
    // 为什么不用 wasDragging 直接当条件：那样正确性就依赖两个 effect
    // 「谁先执行」，拆成信号量后 key 完全解耦。
    var releaseSignal by remember { mutableIntStateOf(0) }

    LaunchedEffect(dragging) {
        if (wasDragging && !dragging) {
            holdUntil = SystemClock.elapsedRealtime() + DRAG_HOLD_MS
            releaseSignal++
        }
        wasDragging = dragging
    }

// v1.10.0：当前行滚到**屏幕垂直居中**。
//
// ## v1.9.0 的公式为什么把歌词顶到了屏幕顶端
//
// LazyColumn 里 item 的实际落点只有一个方程：
//
//     item 顶部 y = contentPadding.top - scrollOffset
//     item 中心 y = contentPadding.top - scrollOffset + itemHeight/2
//
// 注意 `contentPadding.top` 和 `scrollOffset` 是**同一个方程里的两项**。
// 而 v1.9.0 写成 `scrollOffset = 视口高/2 - halfLine`，
// 等于把 `contentPadding.top` 已经抵掉的那半个视口**又减了一遍**：
//
//     center = (视口高/2) - (视口高/2 - halfLine) + halfLine = itemHeight
//
// 也就是当前行中心只落在视口高 1/2 处再往下 halfLine 的位置 ≈ 顶部 12%。
// 用户录屏实测约 12%，与公式预测的 12.7% 吻合，确认就是这个错。
//
// ## v1.10.0 的做法
//
// 目标 center = 视口高/2，代入同一方程解得：
//
//     scrollOffset = contentPadding.top + halfLine - 视口高/2
//                  = (视口高/2) + halfLine - (视口高/2)
//                  = halfLine
//
// 也就是说**当 contentPadding.top 取半个视口时，scrollOffset 就等于半个行高**，
// 两个量各管一件事、不再互相抵消。视口高度变化时这个关系自动成立。
//
// 代价是列表首尾多出一段空白 —— 但这正是经典歌词布局该有的样子：
// 上一句在上半屏、下一句在下半屏。
BoxWithConstraints(
    modifier
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        // v1.12.1：实测「基准线」（窗口高的 ANCHOR_FRACTION 处）在视口内的 y 坐标。
        //
        // 为什么不能直接用 BoxWithConstraints 的 maxHeight：
        // 它给的是**视口**高，而对齐目标是**窗口**中线 ——
        // 视口上下留白不对称，两者不是一回事（详见 centerTopPadding 的注释）。
        //
        // 推导：视口顶在窗口里的 y = coords.positionInWindow().y，
        // 窗口高取 LocalView.current.rootView.height（真正的窗口高度），
        // 于是**对齐基准线**距视口顶 = windowH * ANCHOR_FRACTION - viewportTop
        //（v1.12.9 起基准线是窗口高度的 7/16，不再是 1/2，见 ANCHOR_FRACTION）。
        //
        // 注意 onGloballyPositioned 的 lambda 收到的是 **LayoutCoordinates**，
        // 它没有 `root` 属性（那是 Density 的），窗口高必须另外取。
        // `positionInWindow()` / `size` 都是 LayoutCoordinates 的成员/扩展。
        //
        // 只在值真正变化时写 state，不产生每帧重组。
        .onGloballyPositioned { coords ->
            val windowH = rootViewHeight
            val viewH = coords.size.height
            val want = if (windowH > 0) {
                (windowH * ANCHOR_FRACTION - coords.positionInWindow().y).roundToInt()
            } else {
                -1
            }
            if (want != targetTopPaddingPx) targetTopPaddingPx = want
            if (viewH != viewportHeightPx) viewportHeightPx = viewH
        }
        .drawWithContent {
            drawContent()
            // DstIn：目标 alpha × 源 alpha → 两端渐隐到透明。
            //上下各留了半屏空白，渐隐区间必须跟着外推，
            // 否则渐隐带正好压在当前行上，把居中那行给淡化了。
            //
            // v1.12.1：当前行不再落在视口中线，而是**窗口上的固定比例线**
            //（v1.12.9 起为 7/16），
            // 所以「不透明区间」的中心要跟着挪，不再是 0.5。
            // centerFrac 由下面算出（当前行中心 / 视口高），
            // 半带宽0.20 保持不变 —— 只挪中心，不改宽度。
            val centerFrac = if (viewportHeightPx > 0) {
                (targetTopPaddingPx.toFloat() / viewportHeightPx).coerceIn(0.15f, 0.85f)
            } else {
                ANCHOR_FRACTION
            }
            val fade = 0.20f
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color.Transparent,
                    (centerFrac - fade).coerceAtLeast(0f) to fadeColor,
                    (centerFrac + fade).coerceAtMost(1f) to fadeColor,
                    1f to Color.Transparent,
                ),
                blendMode = BlendMode.DstIn,
            )
        }
) {
    val halfViewport = maxHeight / 2

    /**
     * v1.12.1：当前行中心的目标位置 —— **屏幕上的固定比例线**（[ANCHOR_FRACTION]），
     * 而不是视口中心。
     *
     * ## 为什么原来的 `halfViewport` 是错的
     *
     * `contentPadding.top = halfViewport` + `offset = 半行高` 这套推导本身没错，
     * 它确实能让当前行落在**视口**中线。但视口 ≠ 屏幕：
     *
     * ```
     * ┌─────────────────────────┐ ← 屏幕顶
     * │ 状态栏                   │
     * │ ┌─ 展开按钮 28dp ─┐│
     * │ └──────┐           │
     * │        ↓ 视口顶                │
     * │ （歌词列表视口）               │
     * │        ↓ 视口底 = 屏幕底        │ ← Column 没加 navigationBarsPadding
     * └─────────────────────────┘ ← 屏幕底
     * ```
     *
     * 视口顶比屏幕顶低「状态栏 + 28dp + 10dp」，视口底却等于屏幕底，
     * 于是**视口中心比屏幕中心低了 (状态栏 + 38dp) / 2**，用户看到的就是「当前行偏下」。
     *
     * 实测（1440×3136 截图，density 3）：当前行中心在屏幕中心下方 158px，
     * 与上面算出的偏移量吻合。
     *
     * ## 修法
     *
     * 目标 top padding =「基准线到视口顶的距离」= `windowH * ANCHOR_FRACTION - viewportTop`，
     * 由 [targetTopPaddingPx] 实测得到（见 BoxWithConstraints 上的
     * onGloballyPositioned）。不去猜「上方到底有多少留白」——
     * 那个值会随权限卡是否显示、字号、折叠状态而变，手算必错。
     *
     * 首帧（还没量到）退回 halfViewport，与原行为一致，不跳。
     */
    val density = LocalDensity.current
    val centerTopPadding = with(density) {
        if (targetTopPaddingPx >= 0) {
            targetTopPaddingPx.toDp().coerceAtLeast(0.dp)
        } else {
            // 首帧还没量到：按视口高的同一比例近似（视口顶只比窗口顶低一点点），
            // 与原行为一致——只是一帧的过渡值，量到后立刻被真实值取代。
            maxHeight * ANCHOR_FRACTION
        }
    }

    // 当前行 item 高度之半。
    //
    // 优先用**实测值**：item 里多一行译文、或长句折行时真实高度会大于公式估算，
    // 估算偏小会让当前行落在中线以下（v1.12.1 修的第二个问题）。
    // 还没量到时（首帧）退回公式估算，避免跳动。
    val activeHalfLinePx = if (activeLineHeightPx > 0) {
        activeLineHeightPx / 2f
    } else {
        // 公式估算：(上下 padding 合计 20dp + 行高) / 2
        //
        // 必须做 sp → dp → px 两级换算：行高按 sp 定义（随系统字号缩放），
        // 而 scrollToItem 的 offset 要物理像素。直接把 sp 当 dp 用，
        // 在 3x 屏上会差出好几倍。toDp/toPx 是 Density 的接口成员，
        // 只能在 Density 作用域内调用（没有对应的顶层扩展可 import）。
        with(density) {
            val padPx = LINE_PADDING_TOTAL_DP.dp.toPx()
            val linePx = (fontSize.value * ACTIVE_FONT_SCALE * LINE_HEIGHT_RATIO).sp.toPx()
            (padPx + linePx) / 2f
        }
    }

    // 见上方推导：contentPadding.top = 目标位置时，offset 就等于半行高。
    val alignOffsetPx = activeHalfLinePx.roundToInt()

    /**
     * v1.10.0 重写跟随逻辑。
     *
     * ## v1.9.0 的第二个 bug：拖动后永不归位
     *
     * 旧版：
     * ```kotlin
     * LaunchedEffect(index, ..., dragging, ...) {
     *     if (dragging) return@LaunchedEffect   // ← dragging 一变 true 就整个跳过
     * }
     * ```
     * `dragging` 是 key 之一，拖动开始时 effect 重启并立刻 return，
     * 于是**松手那一刻没有任何东西去重新对齐**——歌词就永远停在用户拖到的位置。
     * 表现是"手动翻几句之后就再也回不到当前行了"。
     *
     * ## v1.20.10 的做法
     *
     * 合并成一个 effect，规则按用户明确要求：
     * 1. **松手（未点击）后 1.5s（[DRAG_HOLD_MS]）内不跳回正在播放行**：
     *    期间即使歌曲自然进入下一句，也停在用户拖到的位置；
     * 2. **1.5s 到立刻跳回**当时正在播放的那一行（[latestIndex]）；
     * 3. **点击某行立即跳过去**，不受 1.5s 约束 —— 点击把 holdUntil 清 0，
     *    并在 onSeek 里直接滚到被点行（见下方 itemsIndexed）。
     *
     * `releaseSignal` 让松手这一帧必然重启 effect；`holdUntil` 不进 key，
     * 避免点击清 0 时先滚回旧 index。拖动中直接让位（latestDragging），
     * 等松手后由新的 releaseSignal 重新接管。
     * centerTopPadding 进 key 的原因（v1.12.1）：它会因为权限卡显隐 /
     * 精简模式切换 / 窗口尺寸变化而改变，而这些变化**不改变 index**，
     * 若不在 key 里，contentPadding 已经偏移了、滚动位置却还停在旧目标上。
     */
    val latestIndex by rememberUpdatedState(index)
    val latestDragging by rememberUpdatedState(dragging)
    LaunchedEffect(index, lines.size, releaseSignal, alignOffsetPx, centerTopPadding) {
        if (lines.isEmpty() || index < 0) return@LaunchedEffect
        // 拖动中直接让位。判据用 latestDragging 而不是启动瞬间的 dragging，
        // 因为 effect 启动到真正执行 scroll 之间可能隔着等待时间。
        if (latestDragging) return@LaunchedEffect
        val deadline = holdUntil
        val wait = deadline - SystemClock.elapsedRealtime()
        if (wait > 0) delay(wait)
        // delay 完再查一次：等待期间用户可能又开始拖了。
        if (latestDragging) return@LaunchedEffect
        // 点击某行（holdUntil 被清 0）或再次拖动松手（releaseSignal 换新）：
        // 前者由 onSeek 立即滚到被点行，后者由新 effect 负责，本次作废。
        if (holdUntil != deadline) return@LaunchedEffect
        runCatching {
            // 用框架自带的 fling+snap 动画（Compose 1.7.5 的
            // animateScrollToItem 内部就是它），切歌跨多行时初速度连续，
            // 观感上像"被磁铁吸过去"。
            listState.animateScrollToItem(
                index = latestIndex.coerceAtLeast(0),
                scrollOffset = alignOffsetPx,
            )
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            // v1.12.1：用centerTopPadding 而非 halfViewport ——
            // 目标从「视口中线」改成「屏幕上的固定比例线」（v1.12.9 起为 7/16），
            // 推导见上面 centerTopPadding 的注释。
            top = centerTopPadding,
            // 底部照旧留半屏，保证「下一句在下半屏」的传统布局。
            bottom = halfViewport + bottomContentPadding,
        ),
    ) {
        itemsIndexed(
            lines,
            // v1.13.10：key 从「index」改成「行内容」。
            //
            // 用 index 做 key 时，Compose 假定「第 i 项还是第 i 项」。
            // 切歌时 lines 整体替换，若新旧列表长度不同，
            // 后面那些项会被认为「没变」而**复用旧节点的 remember 状态** ——
            // 表现为逐字高亮位置错乱、滚动对齐到别的行上。
            //
            // LyricLine 是 data class 且字段全为不可变基本类型与 String，
            // hashCode() 天然唯一（timeMs 在一首歌里不重复），
            // 直接用它当 key 即可，不需要额外构造稳定标识。
            //
            // 代价是切歌时整个列表重建（而不是"能复用就复用"），
            // 但换来的是正确性 —— 歌词本来就该整首换掉。
            key = { _, line -> line.hashCode() },
        ) { i, line ->
            val active = i == index
            AppleLyricLine(
                isActive = active,
                line = line,
                // v1.8.2 性能：只有当前行才需要知道播放位置。
                //
                // 旧版把 positionMs 无条件传给每一行。positionMs 每 100ms 变一次，
                // 意味着**整屏所有可见行**的参数都变 → 全部重组 → 逐行重跑
                // buildAnnotatedString + 文本测量。而其中只有 1 行真有逐字动画，
                // 其余行的渲染结果本来就完全相同。
                //
                // v1.12.1：positionMs 变成 lambda 后，这里的 `if (active)` 已无必要 ——
                // lambda 本身是**稳定引用**（不捕获变化的值），
                // 所有行的参数都不再随时间变化，Compose 全部跳过重组。
                // 「非当前行不读位置」这个语义下沉到 AppleLyricLine 内部：
                // 那里 karaoke=false，rememberKaraokeClock 直接返回常量 0，
                // 根本不会调用这个 lambda。
                positionMs = positionMs,
                playing = playing,
                wordByWord = wordByWord,
                showTranslation = showTranslation,
                highlightColor = highlight,

                fontSize = fontSize,
                // v1.19.53：歌词居中开关（设置 → 外观 → 歌词居中显示）
                textAlign = lyricTextAlign,
                onSeek = {
                    // v1.20.10：点击某行**立即**跳过去，不受拖动松手后 1.5s 保持期约束。
                    // 1) 清掉保持期，让随歌跟随（seek 后 index 变化）不再等待；
                    // 2) 立刻滚到被点的那一行，不等 seek→index 更新（点当前行 тоже 生效）。
                    holdUntil = 0L
                    scope.launch {
                        runCatching {
                            listState.animateScrollToItem(
                                index = i.coerceAtLeast(0),
                                scrollOffset = alignOffsetPx,
                            )
                        }
                    }
                    onSeekTo(line.timeMs)
                },
                // v1.12.1：把当前行的真实高度报上去，供滚动对齐用。
                // 只有当前行需要测量——非当前行永远不是对齐目标。
                onHeightChange = if (active) {
                    { h -> if (h != activeLineHeightPx) activeLineHeightPx = h }
                } else {
                    null
                },
            )
        }
    }
}
}

/**
 * 单行歌词。
 *
 * ## v1.8.3 的两处改动
 *
 * **1. 放大当前行：从 `graphicsLayer.scale` 改成真实字号。**
 * 旧版用 scale(1.0 → 1.1) + transformOrigin(0, 0.5) 做那套"文字从左基线长出来"的
 * Apple Music 手感。但**缩放不改变布局尺寸**——放大后的行仍按原高度占位，
 * 相邻行的间距不会跟着变，视觉上像"字变大了但行距没变"，比例失衡。
 * 改字号后 LazyColumn 会真实地重新测量这一项，间距自然跟上。
 * spring 弹跳与 transformOrigin 一并去掉：缩放的抖动在"当前行恒定居中"的
 * 布局里反而显得晃。
 *
 * **2. 逐字动画改用独立时钟**（[rememberKaraokeClock]）。
 * 进度源不再是 100~200ms 一跳的 `lyricPositionMs`，
 * 而是由 FrameClock 逐帧推进的连续值——这才是"1秒的字分 10 份亮"
 * 能成立的前提（详见 [rememberKaraokeClock] 的说明）。
 *
 * 其余：alpha 仍按当前/非当前在 1.0 / 0.45 之间过渡。
 */
@Composable
private fun AppleLyricLine(
    isActive: Boolean,
    line: LyricLine,
    /**
     * v1.12.1：歌词位置的**按需读取器**。
     *
     * 非当前行不会被调用 —— `karaoke=false` 时 [rememberKaraokeClock]
     * 直接返回常量 0，压根不读。所以这里传同一个 lambda 给所有行是安全的，
     * 且所有行的参数都保持稳定引用，Compose 全部跳过重组。
     */
    positionMs: () -> Long,
    playing: Boolean,
    wordByWord: Boolean,
    showTranslation: Boolean,
    highlightColor: Color,
    fontSize: TextUnit,
    /**
     * v1.19.53：歌词行对齐。默认居左（`TextAlign.Start`，Salt 与 Apple Music
     * 的歌词都是左对齐的阅读型排版）；打开「歌词居中显示」后传 Center。
     * 参数放末尾且带默认值，不影响既有调用点。
     */
    textAlign: TextAlign = TextAlign.Start,
    onSeek: () -> Unit,
    /**
     * v1.12.1：把本行的真实高度（像素）报给父级。
     * 仅当前行会传非null —— 对齐目标永远是当前行，量其他行没有意义。
     */
    onHeightChange: ((Int) -> Unit)? = null,
) {
// v1.8.3：当前行字号更大。
//
// 原来用的是 graphicsLayer 的 scale 缩放（1.0 → 1.1）。那有个隐患：
// **缩放不改变布局尺寸**，所以放大后的行仍然按原高度占位，
// 相邻行的间距不会跟着变，看起来像"字变大了但行距没变"，比例失衡。
// 改字号则会让 LazyColumn 真实地重新测量这一行，间距自然跟着走。
//
// 1.18倍是个取舍：再大（1.25+）长句容易折行，反而破坏歌词的整行感。
val isLarge = isActive
val lineFontSize = if (isLarge) fontSize * 1.18f else fontSize

// ---- 两层 alpha 的分工（v1.20.2 梳理清楚）----
//
// 界面上有**两层**透明度在起作用，它们管的是两件不同的事：
//
// | 层 | 位置 | 管什么 |
// | --- | --- | --- |
// | ① 整行 alpha | 本变量 + 下面的 `graphicsLayer` | **当前行 vs 非当前行** |
// | ② 字色 alpha | `highlightColor` / `dimColor` | **行内已唱 vs 未唱**（逐字） |
//
// ## v1.20.1 造成的回归
//
// 那一版把字色的未唱值从"覆盖成 0.45"改成"原 alpha × 0.45"（本意是修
// 落差），但**没意识到整行 alpha 已经把 0.45 应用过一次**。于是非当前行
// 的未唱字被压了两次：
//
// ```
// 亮黄主题：0.627（algorithm） × 0.45（字色） × 0.45（整行） = 0.127
// ```
//
// 而 v1.20.0 之前是 `0.45 × 0.45 = 0.203`。用户实测「未唱行几乎看不见」。
//
// 两个乘数各自保留，整行这个取 [INACTIVE_ROW_ALPHA]（0.70）。
// 完整的推导与"为什么不是 0.45 / 1.0"见那个常量的 KDoc。
var alpha by remember {
    mutableFloatStateOf(if (isActive) 1f else INACTIVE_ROW_ALPHA)
}

LaunchedEffect(isActive) {
    animate(
        initialValue = alpha,
        targetValue = if (isActive) 1f else INACTIVE_ROW_ALPHA,
        animationSpec = tween(durationMillis = 500),
    ) { v, _ -> alpha = v }
}

// v1.20.4：**未唱行重新用 `dimColor`，且与整行 alpha 相乘**。
//
// ## 为什么撤回 v1.20.2 的「非当前行不再用 dimColor」
//
// v1.20.2/1.20.3 把非当前行字色统一成 `highlightColor`，只靠整行
// alpha（0.70）区分，有效不透明度落差从 4.94× 掉到 1.43× ——
// 用户反馈「唱的和没唱的看上去一个颜色」。恢复 dimColor 后是 3.17×：
//
// ```
// 当前行   = auto
// 非当前行 = auto × LYRIC_DIM_ALPHA(0.45) × INACTIVE_ROW_ALPHA(0.70)
// ```
//
// 字色用 `copy(alpha = 原alpha × LYRIC_DIM_ALPHA)` **相乘不覆盖**：
// auto 的 alpha 是算法按背景对比度求出的（深色约 0.51 / 浅色约 0.60），
// 直接设 0.45 会丢掉它，已/未唱的落差被抹掉。
//
// 逐字路径不经过这里：它自己在 [LyricText] 里用 `highlightColor` 与
// `dimColor` 区分行内已唱/未唱（见下方 karaoke 分支）。
// v1.20.9：整行当前行对齐「逐字已擦过的字」。
// 逐字路径在 dimColor 底层上再叠一层 highlightColor，等效 alpha 见
// activeLineAlphaMatchingSungWords；非当前行仍走原来的 dim × 整行 alpha。
val baseColor = if (isActive) {
    highlightColor.copy(alpha = activeLineAlphaMatchingSungWords(highlightColor.alpha))
} else {
    highlightColor.copy(alpha = highlightColor.alpha * LYRIC_DIM_ALPHA)
}
val lineHeight = (lineFontSize.value * 1.30f).sp
val karaoke = wordByWord && isActive && line.words.isNotEmpty()

// v1.20.1：诊断开关。订阅一个 Boolean 的开销可忽略，
// 且它只在用户手动切换时变化（不像播放位置那样高频）。
val diagEnabled by org.eu.dinghongyu.autolyrics.lyric.KaraokeDiagnostics.enabled.collectAsState()

// v1.8.3：逐字动画的独立时钟。
//
// 只有当前行会启动它（active 条件），暂停时协程整体挂起、不空转帧回调。
// 逐帧的推进值只被 [LyricText] 在绘制阶段读取。
//
// v1.12.1：这里传的是**读取器本身**（下面形参 positionMs 是 () -> Long），
// 不是调用结果 —— 时钟要能在协程里现读真实位置做周期性校准，
// 而且它绝不能进 produceState 的 key（每秒变 10~20 次，进 key 就等于
// 每秒重启时钟 10~20 次，逐字动画会直接卡住）。
val smoothPosition by rememberKaraokeClock(
    active = karaoke,
    positionMs = positionMs,
    playing = playing,
    // v1.12.1：换行/换歌时重置进度基准。
    //
    // 为什么必须显式给：时钟的 key 里刻意不含 positionMs（它每秒变 10~20 次，
    // 放进去会让时钟每秒重启 10~20 次，逐字动画直接卡住）。
    // 但换歌确实要把进度归零 —— 用 timeMs 当"这首歌的这一行"的标识即可，
    // 它只在真的换到另一行时才变。
    resetKey = line.timeMs,
    // v1.20.1（第十一轮第二阶段）：诊断上报。
    //
    // 只在用户于 DebugScreen 打开开关时才传非 null ——
    // 关闭时时钟内那个 `diagnostics != null` 判断直接短路，
    // **不构造快照、不读 StateFlow、不分配对象**。
    //
    // probe 用 remember 固定实例：若每次重组新建，
    // publish 回调里持有的引用会不断变化（虽然不影响正确性，但没必要）。
    diagnostics = if (diagEnabled) remember { org.eu.dinghongyu.autolyrics.lyric.DefaultKaraokeProbe() } else null,
)

Column(
    modifier = Modifier
        .fillMaxWidth()
        .clickable { onSeek() }
        .graphicsLayer { this.alpha = alpha }
        .padding(start = 4.dp, top = 10.dp, end = 20.dp, bottom = 10.dp)
        // v1.12.1：测量真实高度。
        //
        // 必须放在 padding **之后**才能量到含上下 padding 的整行高度 ——
        // padding 之前的 Modifier 链量到的是内容高度，会少掉 20dp。
        // onSizeChanged 只在高度**变化**时回调，不会每帧触发。
        .then(
            if (onHeightChange != null) {
                Modifier.onSizeChanged { onHeightChange(it.height) }
            } else {
                Modifier
            }
        ),
) {
    if (karaoke) {
        LyricText(
            words = line.words,
            plainText = line.text,
            // v1.12.1：这里传的是**平滑后的时钟值**（State<Long>），不是那个
            // 每秒变 10~20 次的原始位置流。传值即命中 LyricText 的 `Long` 重载，
            // 它会包成 `{ smoothPosition }` 交给 lambda 版。
            //
            // 顺带说明：这一行的重组是**有意保留**的 —— 逐字染色本来就是
            // 「当前行每帧重算一次」，而且只有当前行会走到这里，
            // 其余行走下面的 Text 分支，参数恒定、Compose 直接跳过。
            positionMs = smoothPosition,
            wordByWord = true,
            highlightColor = highlightColor,
            // v1.20.1：**相乘，不是覆盖**。
            //
            // 改前是 `highlightColor.copy(alpha = 0.45f)`，把自动取色算出的
            // alpha（深色约 0.51）直接压成 0.45，逐字未唱部分几乎不淡。
            // 现在 0.51×0.45 = 0.23，落差恒为 55%。
            //
            // 注：这里的 `highlightColor` 是**当前行**的高亮色，与上文的
            // `lyricColor` 是同一个值（都来自 `lyricColor`），所以两处的
            // 未唱色现在数值一致 —— 逐字行与非逐字行的观感不会再出现跳变。
            dimColor = highlightColor.copy(alpha = highlightColor.alpha * LYRIC_DIM_ALPHA),
            fontSize = lineFontSize,
            fontWeight = FontWeight.Bold,
            lineHeight = lineHeight,
            textAlign = textAlign,
        )
    } else {
        Text(
            text = line.text,
            fontSize = lineFontSize,
            fontWeight = FontWeight.Bold,
            // ⭐ v1.20.1：**不要再用 `copy(alpha=...)` 覆盖颜色自带的 alpha**。
            //
            // 改前是：
            //
            // ```kotlin
            // color = baseColor.copy(alpha = if (isActive) 1f else 0.45f)
            // ```
            //
            // `baseColor` 已经按 `isActive` 选好了（见上面的赋值）：
            // - 当前行 = `highlightColor`，它自带"按背景对比度二分求出的 alpha"
            // - 未唱行 = `dimColor`，它在构造时已经乘过 0.45
            //
            // 所以这行 `copy` 做的是**覆盖**，而且覆盖两次都是错的：
            //
            // 1. 当前行把算法求出的 alpha（浅色主题约 0.61）强行改成 1.0
            //    ⇒ 字变成不透明硬色，丢掉"透出流光"的观感（v1.19.41 的
            //    全部设计意图就是这一点）。用户实测："当前行像纯黑"。
            // 2. 未唱行把 dimColor 的 0.45×alpha 又改成 0.45
            //    ⇒ 深色主题下未唱行**变亮**了（0.45 > 0.45×0.51），
            //    已唱/未唱的反差反而被削弱。
            //
            // 现在直接传 `baseColor`，两边各自的 alpha 都保留。
            color = baseColor,
            lineHeight = lineHeight,
            textAlign = textAlign,
            modifier = Modifier.fillMaxWidth(),
        )
    }

    // ⭐ v1.19.79 第六轮（P2-L）：**消除 `!!`**。
    //
    // `line` 是 data class 的 val 属性，但 `line.translation` 的类型是 `String?`，
    // 而 Kotlin **不会对属性访问做智能转换**（即使刚判过 isNullOrBlank）——
    // 所以原来非 `!!` 不可。
    //
    // 改成先取到局部变量再判空：局部 `val` 可以智能转换，
    // 既没有 `!!`，也没有改变任何显示行为（空/空白时仍然不渲染）。
    val translationText = line.translation
    if (isActive && showTranslation && !translationText.isNullOrBlank()) {
        Spacer(Modifier.height(4.dp))
        Text(
            text = translationText,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            color = baseColor.copy(alpha = 0.72f),
            textAlign = textAlign,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
}

@Composable
private fun EmptyHint(
listenerOk: Boolean,
status: LyricEngine.Status,
plainText: String?,
instrumental: Boolean,
color: Color,
modifier: Modifier = Modifier,
) {
val text = when {
    !listenerOk -> tr("先授予「通知读取」权限，才能抓取播放信息", "Grant notification access first to read playback info", "先授予「通知讀取」權限，才能抓取播放資訊")
    status == LyricEngine.Status.LOADING -> tr("正在获取歌词…", "Fetching lyrics…", "正在取得歌詞…")
    status == LyricEngine.Status.NOT_FOUND -> tr("没找到歌词，去「歌词源」页可手动排查", "No lyrics found; check the Lyric sources page", "找不到歌詞，可至「歌詞來源」頁手動排查")
    status == LyricEngine.Status.ERROR -> tr("取词出错，去「歌词源」页看回退日志", "Fetch failed; see the fallback log on the Lyric sources page", "取詞失敗，可至「歌詞來源」頁查看回退紀錄")
    instrumental -> tr("纯音乐，请欣赏", "Instrumental", "純音樂，請欣賞")
    !plainText.isNullOrBlank() -> plainText
    else -> "打开播放器放一首歌试试"
}
Box(modifier, contentAlignment = Alignment.Center) {
    Text(
        text = text,
        textAlign = TextAlign.Center,
        color = color.copy(alpha = 0.65f),
        fontSize = 15.sp,
        lineHeight = 24.sp,
        modifier = Modifier.padding(horizontal = 24.dp),
    )
}
}

/* ------------------------------ 顶部信息 ------------------------------ */
