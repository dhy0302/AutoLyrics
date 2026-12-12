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

import kotlinx.coroutines.launch

import org.eu.dinghongyu.autolyrics.i18n.tr
import org.eu.dinghongyu.autolyrics.R
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.CompositionLocalProvider
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import org.eu.dinghongyu.autolyrics.data.AppLanguage
import org.eu.dinghongyu.autolyrics.data.UiStyle
import org.eu.dinghongyu.autolyrics.i18n.I18n
import org.eu.dinghongyu.autolyrics.i18n.LocalLanguageTick
import org.eu.dinghongyu.autolyrics.ui.theme.LocalEffectiveDark
import org.eu.dinghongyu.autolyrics.ui.theme.LocalUiStyle
import org.eu.dinghongyu.autolyrics.ui.theme.StyleTokens
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.eu.dinghongyu.autolyrics.lyric.LyricEngine
import org.eu.dinghongyu.autolyrics.media.MediaNotificationListener
import org.eu.dinghongyu.autolyrics.media.MediaSessionWatcher
import org.eu.dinghongyu.autolyrics.media.PlaybackMonitor
import org.eu.dinghongyu.autolyrics.ui.notify.NotifyLyrics
import org.eu.dinghongyu.autolyrics.ui.overlay.OverlayController
import org.eu.dinghongyu.autolyrics.ui.screen.DebugScreen
import org.eu.dinghongyu.autolyrics.ui.screen.HomeScreen
import org.eu.dinghongyu.autolyrics.ui.screen.SettingsPage
import org.eu.dinghongyu.autolyrics.ui.screen.SettingsScreen
import org.eu.dinghongyu.autolyrics.ui.screen.SettingsSubPageContent
import org.eu.dinghongyu.autolyrics.util.Permissions
import org.eu.dinghongyu.autolyrics.util.SettingsStore

class MainActivity : ComponentActivity() {

    /** 每次 onResume 自增，用来强制 UI 重新判定权限状态。 */
    private var permTick by mutableIntStateOf(0)

    /**
     * v1.18.3：点通知栏跳转歌词页的请求序号。
     *
     * 自增而非布尔量，是因为同一份通知可以被反复点击：
     * 布尔量第二次点击时值没变化，[androidx.compose.runtime.LaunchedEffect]
     * 不会重跑，页面就停在设置页不动了。用计数每次都是新值，必然触发。
     */
    private var gotoLyricsTick by mutableIntStateOf(0)

    private val requestPostNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { permTick++ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleGotoLyrics(intent)
        // 沉浸式：状态栏/导航栏全透明，内容绘制到系统栏后面。
        setContent {
            // v1.8.1：白天/夜间切换。整个 App 的配色由这一处决定，
            // 所有页面都只读 MaterialTheme.colorScheme，所以自动全覆盖。
            val settings by SettingsStore.settings.collectAsState()

            // v1.19.54：语言。写进 I18n 的全局状态（tr() 在非 Composable
            // 上下文也要读），再用 LocalLanguageTick 作为重组触发器。
            // 三者顺序不能反：先定语言，才能求下面的「有效明暗」等文案相关量。
            val systemDark = isSystemInDarkTheme()
            val english = when (settings.language) {
                AppLanguage.ZH -> false
                AppLanguage.ZH_TW -> false
                AppLanguage.EN -> true
                AppLanguage.AUTO -> !I18n.systemIsChinese()
            }
            // v1.19.62：台湾繁体。与英文互斥；跟随系统时永远简体。
            val traditional = settings.language == AppLanguage.ZH_TW
            // 组合期同步写（不是副作用）：tr() 可能在本帧更早的地方被求值，
            // 用 SideEffect 会慢一帧，首帧可能闪一下中文。
            I18n.english = english
            I18n.traditional = traditional

            // v1.19.54：夜间模式跟随系统。darkMode 仍是「手动值」，
            // 跟随系统时用系统深色开关覆盖它——下游所有代码继续读同一个布尔，
            // 不必改动（主题、状态栏、miuix 配色全部自动跟随）。
            // v1.19.73 第五轮（R5-15）：逻辑抽到 ThemeResolution，测试与生产共用。
            // 之前这里内联 `if (follow) systemDark else darkMode`，
            // 而测试只能复制一份同样的 if —— 测的是测试自己。
            val effectiveDark = org.eu.dinghongyu.autolyrics.util.ThemeResolution.effectiveDark(
                followSystem = settings.darkModeFollowSystem,
                systemDark = systemDark,
                manualDark = settings.darkMode,
            )

            // 系统栏图标要随主题反色：夜间是浅图标压在深底上，白天是深图标压在米白底上。
            // enableEdgeToEdge 可以重复调用，用 LaunchedEffect 跟随设置变化即可。
            LaunchedEffect(effectiveDark) {
                val style = if (effectiveDark) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }

            AutoLyricsTheme(
                dark = effectiveDark,
                dynamic = settings.dynamicColor,
                accent = settings.accentColor,
                oled = settings.oledBlack,
            ) {
                // v1.19.48：界面风格贯穿全树。组件深处直接读 LocalUiStyle，
                // 不必层层传参；风格切换即改设置，下一帧整树重组生效。
                // v1.19.54：LocalLanguageTick 顺带提供——语言一换，整树重组，
                // 所有 tr() 重新求值。
                CompositionLocalProvider(
                    LocalUiStyle provides settings.uiStyle,
                    LocalLanguageTick provides I18n.tick,
                    // ⭐ v1.19.72 第四轮（2.1）：提供**唯一**的有效明暗来源。
                    //
                    // 修复前 effectiveDark 被独立实现了三遍：
                    //   MainActivity ✅ / SettingsScreen ✅（重复）/ AppearancePage ❌
                    // AppearancePage 那处写的是 `if (followSystem) false else darkMode`
                    // —— 跟随系统时永远判浅色。
                    //
                    // 现在下游一律读 LocalEffectiveDark.current，不允许各自再算。
                    LocalEffectiveDark provides effectiveDark,
                ) {
                    // 跟随系统模式下系统主题一变就要重组（effectiveDark 变化
                    // 已通过 settings 的重组覆盖；这里显式读一次 systemDark
                    // 保证配置变更时本作用域一定重算）。
                    @Suppress("UNUSED_EXPRESSION") systemDark
                    MainScaffold(
                        gotoLyricsTick = gotoLyricsTick,
                        permTick = permTick,
                        onGrantNotifications = {
                            requestPostNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                        },
                        onOpenListenerSettings = {
                            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        },
                        onOpenOverlaySettings = {
                            startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:$packageName")
                                )
                            )
                        },
                        // v1.19.51：预测性返回关闭时的根层级返回 = 直接退出
                        onFinishActivity = { finish() },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        permTick++
        // 权限一旦授予就主动建立/刷新抓取链路，不依赖通知服务是否回调过 onListenerConnected
        if (Permissions.notificationListenerGranted(this)) {
            MediaSessionWatcher.ensureStarted(this)
        }
        // 用户可能刚在系统设置里打开权限，这里重新评估悬浮窗与通知栏歌词
        OverlayController.attach(this)
        NotifyLyrics.attach(this)
        // 若服务确实还没连上（仅影响通知兜底），再请求一次重绑
        if (Permissions.notificationListenerGranted(this) && !PlaybackMonitor.listenerConnected) {
            MediaNotificationListener.requestRebind(this)
        }
        // v1.12.6：熄屏期间切歌时，App 在后台取词常被系统网络限制打断，
        // 那一次会留下 NOT_FOUND/ERROR 状态。回到前台时补一次重试，
        // 否则用户会一直看着「没找到歌词」，非得手动点重取才行。
        // force=false —— 此时网络已恢复，且真正「没歌词」的歌会命中负缓存。
        LyricEngine.retryIfUnresolved()

        // ⭐ v1.19.72 第三轮（第 9 项）：`PlaybackMonitor.update()` **不能在主线程调**。
        //
        // ## 为什么
        //
        // update() → best() → snapshots() → `MediaController.metadata`
        // 是**跨进程 Binder 调用**。本文件的 MediaSessionWatcher 注释
        // （第 60~75 行）早就记录过这个坑：原来的 Callback 用主线程 Handler，
        // 导致"播放器每次改播放态、回调在主线程走 Binder，点暂停偶尔顿一下"——
        // 已把 Callback 派发挪到 HandlerThread。
        //
        // 但 `onResume` 这里**漏了**：它仍在主线程同步调 update()。
        // onResume 是用户感知最强的时刻（点图标回来、从后台切回），
        // 若播放器进程正处于 GC 或已被系统降权，这次 Binder 会卡住主线程，
        // 轻则首帧延迟、重则 ANR。
        //
        // ## 处置
        //
        // 挪到 AppScope.io。update() 的产物是 StateFlow（线程安全），
        // UI 会在下一个组合帧自动收到，不需要它同步完成。
        //
        // 注意：`retryIfUnresolved()` 留在主线程 —— 它只读内存状态并
        // 派发一个协程，不碰 Binder（见其实现）。
        // v1.19.73 第五轮（R5-07）：改走统一入口。
        // 原来这里自己 `AppScope.io.launch { update() }` —— 虽然已不在主线程，
        // 但绕过了 requestRefresh 的合并与代号管理，与通知回调/会话变更
        // 形成多条互不协调的刷新路径。
        PlaybackMonitor.requestRefresh("on-resume")
    }

    // v1.18.10：onPause / onStop 原本只有一行探针埋点，
    // 探针删除后这两个重载已无任何内容 ⇒ 一并移除。
    // Activity 的默认实现就是调 super，不需要空壳重写。

    /**
     * v1.18.3：通知栏点通知 → **跳到歌词页**，而不是仅把 App 拉到前台。
     *
     * ## 为什么必须处理 onNewIntent
     *
     * Manifest 里 `launchMode="singleTop"`，所以 App 已在后台时
     * 启动 Activity 走的是 [onNewIntent] 而不是 [onCreate]。
     * 只在 [onCreate] 里读 intent 的话，**第二次及以后点通知全都无效** ——
     * 这正是最容易被漏掉的坑。
     *
     * 两种入口都要覆盖：冷启动（onCreate）与复用已有实例（onNewIntent）。
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // 必须 setIntent：否则后续 getIntent() 拿到的仍是旧的启动 intent，
        // Activity 重建时（比如系统回收后恢复）又会读回旧值。
        setIntent(intent)
        handleGotoLyrics(intent)
    }

    private fun handleGotoLyrics(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_GOTO_LYRICS, false) != true) return
        gotoLyricsTick++
        // v1.18.3：既然用户是从通知栏主动点进来的，就**强制**重取一次。
        // onResume 里那个 retryIfUnresolved 用的是 force=false（走负缓存），
        // 那里对「熄屏切歌自动补取」是对的，但对「用户主动点进来」不对 ——
        // 他要的就是立刻看到歌词，命中负缓存只会让他盯着一个空的歌词页。
        LyricEngine.refresh(force = true)
    }

    companion object {
        /** 通知栏点击通知时带的标记：目标不是「打开 App」，而是「定位到歌词页」。 */
        const val EXTRA_GOTO_LYRICS = "gotoLyrics"
    }
}

/**
 * 覆盖式页面栈。
 *
 * ## v1.8.2 架构变更
 * v1.8.0~1.8.1 用的是底部三Tab（播放 / 歌词源 / 设置）+ 二级页。
 * 用户反馈"底部三栏太丑"，v1.8.2 把它**整个删掉**，改为：
 *
 *  - **歌词页是唯一常驻页**，铺满全屏（含状态栏与导航栏区域）
 *  - 「歌词源」和「设置」降级成歌词页右下角两个半透明小图标
 *  - 点图标 → 对应页面**从右侧滑入覆盖**在歌词页之上，底部不再有任何栏
 *
 * 覆盖而非并排的理由：歌词页的滑动歌词 + 流动背景是这套App 的主体验，
 * 平分屏幕会把它压到只剩一半；而且播放状态是全局的，
 * 任何时候都能用返回键立刻回到歌词页。
 */
@Stable
private class NavState {
    /** 当前覆盖在最上层的页面；null = 只显示歌词页。 */
    var overlay by mutableStateOf<Overlay?>(null)
    /** 设置二级页；非空时覆盖在设置一级页之上。 */
    var subPage by mutableStateOf<SettingsPage?>(null)

    /**
     * v1.19.54：二级页的**来源页**——返回时回到这里，而不是无脑回设置一级页。
     *
     * 用户报的场景：设置 → 外观 → 歌词页，按返回应该回到「外观」，
     * 旧实现直接 `subPage = null` 就跳回了设置一级页，层级被跳过一层。
     *
     * null 表示来源就是设置一级页（一级目录点进来的），此时返回即回一级页。
     * 只有「外观 → 歌词页 / 桌面悬浮窗」这条链会填非 null。
     */
    var subPageOrigin by mutableStateOf<SettingsPage?>(null)

    /** 是否有任何覆盖层（决定返回键是否拦截）。 */
    val hasOverlay: Boolean get() = subPage != null || overlay != null

    fun openSettingsDirectory() {
        overlay = Overlay.SETTINGS
        subPage = null
        subPageOrigin = null
    }

    /**
     * 进入某个设置的二级页。
     *
     * v1.12.9 之前，歌词页右上角还有一个直达「歌词页」设置的角标也走这里；
     * 那个角标已移除（与右下角「设置」入口功能重复），现在只剩设置一级页在用。
     *
     * v1.19.54：新增 [from] —— 从「外观」页点进歌词页/悬浮窗时传
     * [SettingsPage.APPEARANCE]，返回时回到外观页而不是一级页。
     */
    fun openSettings(page: SettingsPage, from: SettingsPage? = subPage) {
        overlay = Overlay.SETTINGS
        subPage = page
        subPageOrigin = from
    }

    fun openSources() {
        overlay = Overlay.SOURCES
        subPage = null
        subPageOrigin = null
    }

    /**
     * 层级返回：二级页 → 其来源页（无来源则一级页）→ 一级页 → 歌词页 → 交给系统。
     *
     * v1.19.54：返回二级页时先看 [subPageOrigin]，「从哪来的回哪去」。
     */
    fun back(): Boolean {
        val sub = subPage
        if (sub != null) {
            val origin = subPageOrigin
            if (origin != null && origin != sub) {
                subPage = origin
                subPageOrigin = null
            } else {
                subPage = null
                subPageOrigin = null
            }
            return true
        }
        if (overlay != null) {
            overlay = null
            return true
        }
        return false
    }
}

/** 可从歌词页进入的覆盖页。 */
private enum class Overlay { SOURCES, SETTINGS }

/**
 * 应用主体。
 *
 * 结构上是「歌词页（全屏底板）」+ 可选的「覆盖页」，
 * 底部不再有任何导航栏。
 */
@Composable
private fun MainScaffold(
    gotoLyricsTick: Int,
    permTick: Int,
    onGrantNotifications: () -> Unit,
    onOpenListenerSettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onFinishActivity: () -> Unit,
) {
    val nav = remember { NavState() }

    /**
     * v1.18.3：点通知 → 强制退回歌词页。
     *
     * 把 [NavState] 的两层覆盖（设置二级页、覆盖页）一次清空 ——
     * 只清 `overlay` 的话，用户正停在「设置 → 歌词页」时点通知，
     * 会看到歌词页闪一下又被二级页盖住，等于没跳。
     */
    LaunchedEffect(gotoLyricsTick) {
        if (gotoLyricsTick > 0) {
            nav.overlay = null
            nav.subPage = null
        }
    }

    /**
     * 系统返回键：先退二级页 → 再退覆盖页 → 最后才交给系统（退出 App）。
     * 没有这一层的话，用户在设置二级页按返回会被直接踢出应用。
     */
    // v1.19.51：预测性返回手势开关（Android 13+）。
    //
    // 开（predictiveBack=true）：本回调禁用。覆盖页打开时由下面的预测回调
    //   接住（跟手动画 + 关闭页面）；覆盖页全关时没有任何回调接住返回 ——
    //   系统侧的 enableOnBackInvokedCallback 生效，播放「预览回桌面」的预测动画。
    //
    // 关（predictiveBack=false）：本回调启用。OnBackPressedDispatcher 的规则是
    //   **后注册者优先生效**，所以它必须注册在覆盖页预测回调 **之前**：
    //   覆盖页开着时仍由覆盖页先接住（关闭页面），只有到达根层级才轮到它
    //   finish——有回调接住返回事件，系统就不播放预测动画，观感即旧版的
    //   「按返回立即退出」。
    val predictiveBack = SettingsStore.settings.collectAsState().value.predictiveBack
    BackHandler(enabled = !predictiveBack) { onFinishActivity() }

    // ---- v1.19.53：覆盖页的「App 内预测性返回」（官方文档对齐）----
    //
    // 官方文档（developer.android.google.cn/guide/navigation/custom-back/
    // predictive-back-gesture）：App 内的预测性返回 = 用 OnBackPressedCallback 的
    // handleOnBackStarted / handleOnBackProgressed / handleOnBackCancelled
    // 三段回调拿到**手势进度**，让页面内容跟着手指走——
    // v1.19.51 只做了 manifest opt-in，页面在返回时仍是瞬间关闭，
    // 这不是官方定义的预测性返回。
    //
    // 进度驱动的变换用官方示例的公式：页面按手势起始边缘的方向平移
    // translationX = ±width × progress（从左边缘滑入 → 页面向左退，
    // 从右边缘 → 向右退）。用 graphicsLayer 的 lambda 读进度状态：
    // 只重绘图层不重组，跟手不卡。
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    var backProgress by remember { mutableFloatStateOf(0f) }
    var backEdgeSign by remember { mutableFloatStateOf(-1f) }
    DisposableEffect(backDispatcher, nav.hasOverlay, predictiveBack) {
        val callback = object : OnBackPressedCallback(nav.hasOverlay) {
            override fun handleOnBackStarted(backEvent: BackEventCompat) {
                // 开关关闭 = 彻底旧版行为：不跟踪进度，返回瞬间完成。
                if (!predictiveBack) return
                // ⚠️ 属性名是 swipeEdge（不是 touchEdge），且是 Int 而非枚举。
                // 官方文档的示例代码用的是 BackEvent.touchEdge 的 object 形式，
                // 而 androidx 的兼容层 BackEventCompat 把两者拆开：
                // 边缘叫 swipeEdge，值仍是 BackEventCompat.EDGE_LEFT / EDGE_RIGHT。
                backEdgeSign = if (backEvent.swipeEdge == BackEventCompat.EDGE_RIGHT) 1f else -1f
                backProgress = 0f
            }

            override fun handleOnBackProgressed(backEvent: BackEventCompat) {
                if (!predictiveBack) return
                backProgress = backEvent.progress
            }

            override fun handleOnBackCancelled() {
                // 手势取消（没滑过阈值）：页面弹回原位。
                backProgress = 0f
            }

            override fun handleOnBackPressed() {
                // 手势提交：复位进度，交给 AnimatedContent 的弹簧退出动画。
                backProgress = 0f
                nav.back()
            }
        }
        backDispatcher?.addCallback(callback)
        onDispose { callback.remove() }
    }

    /** 预测性返回进度驱动的变换层（挂在覆盖页内容上，见上面的说明）。 */
    val predictiveBackLayer = Modifier.graphicsLayer {
        if (backProgress > 0f) {
            translationX = backEdgeSign * size.width * backProgress
            alpha = 1f - 0.25f * backProgress
        }
    }

    // ---- v1.8.3：把「歌词页是否在前台」同步给悬浮窗控制器 ----
    //
    // 判定要同时满足两件事，缺一不可：
    //  1) Activity 处于前台（不是压在别的 App 下面）；
    //  2) 当前没有覆盖页（用户正看到的是歌词页本身，不是设置页）。
    //
    // 两者分别用不同机制驱动：Activity 前后台靠生命周期回调，
    // 覆盖页切换靠 Compose 重组 —— 合成一个布尔值后用 SideEffect 写出去。
    // 用 SideEffect 而不是 LaunchedEffect(key)：后者在 key 不变时**不会重跑**，
    // 而 nav.overlay 变化本身就会引起重组，用 SideEffect 每次都同步最直接。
    val lifecycleOwner = LocalLifecycleOwner.current
    var activityVisible by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            activityVisible = when (event) {
                Lifecycle.Event.ON_START -> true
                Lifecycle.Event.ON_STOP -> false
                else -> activityVisible
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            // Activity 真正销毁时必须复位，否则下次 attach 读到残留的 true，
            // 悬浮窗刚创建就会被立刻收掉，且再没人写回 false。
            OverlayController.setLyricsPageForeground(false)
        }
    }
    val lyricsPageForeground = activityVisible && nav.overlay == null
    SideEffect {
        OverlayController.setLyricsPageForeground(lyricsPageForeground)
    }

    Box(Modifier.fillMaxSize()) {
        // 底板：歌词页。任何时候都在，只是被覆盖时不可见。
        // 保持它常驻（而不是条件渲染）是为了切回时背景动画不重新开始、
        // 歌词滚动位置不丢。
        HomeScreen(
            permTick = permTick,
            // v1.13.10：补上 `activityVisible`。
            //
            // 原来只判 `nav.overlay`，于是 App整体退到后台时
            // （activityVisible == false）HomeScreen 仍认为「可见」，
            // 流体渐变背景照旧满速跑 GPU。
            // 上面第 264 行已经把两者合成过（`lyricsPageForeground`），
            // 这里只是漏用了 —— 两者语义本来就该一致：
            // 「歌词页当前是否真的在前台可见」。
            visible = lyricsPageForeground,
            onGrantNotifications = onGrantNotifications,
            onOpenListenerSettings = onOpenListenerSettings,
            onOpenOverlaySettings = onOpenOverlaySettings,
            // v1.12.9：歌词页右上角的设置直达入口已移除（与右下角「设置」重复），
            // HomeScreen 不再需要这个回调。歌词页设置仍可从
            // 右下角「设置」→「歌词页」进入。
            onOpenSources = { nav.openSources() },
            onOpenSettings = { nav.openSettingsDirectory() },
        )

        val sub = nav.subPage
        val overlay = nav.overlay

        // v1.19.48：覆盖层切换从裸 if 硬切改为 AnimatedContent 风格化转场。
        //
        //  - M3E（默认）：官方 expressive 弹簧推入——新页从右 1/4 处弹入（视差），
        //    旧页向右 1/3 弹出；
        //  - MIUIX：同款弹簧推入（MIUI 动效语言同为弹簧）。
        //    （v1.19.50：EMIL/GLASS 分支随 Glasmio 移除；v1.19.53：SALT 移除。）
        //
        // 用 sealed target 而不是直接拿 (overlay, subPage) 当 state：
        // AnimatedContent 靠 equals 判断目标变化，sealed 单例最稳；
        // None 状态让「关闭覆盖层」也走同一条退出动画。
        val target: ShellTarget = when {
            sub != null -> ShellTarget.Sub(sub)
            overlay == Overlay.SETTINGS -> ShellTarget.SettingsHome
            overlay == Overlay.SOURCES -> ShellTarget.Sources
            else -> ShellTarget.None
        }
        val uiStyle = LocalUiStyle.current

        AnimatedContent(
            targetState = target,
            // ⭐ v1.19.71 修复（用户报「设置 → 关于」「歌词源 → 实验室」串页）：
            //
            // AnimatedContent 在过渡期间会**同时持有新旧两个 content**。
            // 若不告诉它「什么算同一个目标」，它用 targetState 的 equals 判等
            // ——而 `ShellTarget.Sub(page)` 是 data class，看起来能区分。
            //
            // 但 content lambda 的**槽位复用**是按 targetState 的类型与顺序来的：
            // Sub(ABOUT) → Sub(LAB) 时两者都是 ShellTarget.Sub，
            // 复用了同一个 composable 槽位，导致：
            //   · SettingsSubPageContent 的 page 参数读到**上一个**枚举值
            //   · 用户看到「点设置进了关于」「点歌词源进了实验室」
            //     （LAB 与 ABOUT 在枚举里相邻，正是错位一位的表现）
            //
            // contentKey 让每个页面拥有独立的槽位与独立的状态树，
            // 切换时不会互相复用。这是官方推荐的写法：
            // 「当 targetState 的变化需要重建 content 而非复用，必须提供 contentKey」。
            contentKey = { t ->
                when (t) {
                    is ShellTarget.Sub -> "sub:" + t.page.name
                    ShellTarget.SettingsHome -> "settings"
                    ShellTarget.Sources -> "sources"
                    ShellTarget.None -> "none"
                }
            },
            transitionSpec = {
                val tokens = StyleTokens
                when (uiStyle) {
                    // v1.19.53：M3 Expressive（默认）——官方 expressive 空间弹簧
                    //（0.8/380，ExpressiveMotionTokens 的精确数值）。
                    UiStyle.M3E -> (
                        slideInHorizontally(
                            tokens.m3eSpringOffset()
                        ) { it / 4 } +
                            fadeIn(tokens.m3eSpring())
                        ) togetherWith (
                        slideOutHorizontally(
                            tokens.m3eSpringOffset()
                        ) { it / 3 } +
                            fadeOut(tokens.m3eSpring())
                        )

                    // MIUIX 弹簧推入（视差 + 弹性）——MIUI 的动效语言是弹簧。
                    UiStyle.MIUIX -> (
                        slideInHorizontally(
                            tokens.styleSpringOffset()
                        ) { it / 4 } +
                            fadeIn(tokens.styleSpring())
                        ) togetherWith (
                        slideOutHorizontally(
                            tokens.styleSpringOffset()
                        ) { it / 3 } +
                            fadeOut(tokens.styleSpring())
                        )
                }
            },
            label = "shellTransition",
        ) { t ->
            when (t) {
                // v1.19.53：三个覆盖页内容都挂预测性返回进度层——
                // 返回手势进行中页面跟手平移，None（歌词页）不动。
                is ShellTarget.Sub -> Box(Modifier.fillMaxSize().then(predictiveBackLayer)) {
                    SettingsShell(
                        title = t.page.title,
                        onBack = { nav.back() },
                    ) { pad ->
                        SettingsSubPageContent(
                            page = t.page,
                            permTick = permTick,
                            modifier = pad,
                            // v1.19.54：外观页内导航到歌词页/悬浮窗需要一级页同款跳转。
                            // 这里显式传 from = APPEARANCE：返回时回到外观页而不是一级页
                            // （用户报的「从外观进歌词页，返回却跳到设置首页」就是缺这个）。
                            onOpenPage = { nav.openSettings(it, from = SettingsPage.APPEARANCE) },
                        )
                    }
                }

                ShellTarget.SettingsHome -> Box(Modifier.fillMaxSize().then(predictiveBackLayer)) {
                    SettingsShell(
                        title = null,
                        onBack = { nav.back() },
                    ) { pad ->
                        // ⭐ v1.19.71：显式传 from = null。
                        //
                        // 原来用默认参数 `from = subPage`——它在**调用瞬间**读
                        // nav.subPage。而设置一级页本应 subPage == null，
                        // 但在 AnimatedContent 双 content 过渡期间，
                        // 读到的是当前 nav 的值，可能已被另一条内容改掉。
                        // 从一级目录进去的页面，来源恒为「一级页」，显式写死更安全。
                        SettingsScreen(
                            permTick = permTick,
                            onOpenPage = { nav.openSettings(it, from = null) },
                            modifier = pad,
                        )
                    }
                }

                ShellTarget.Sources -> Box(Modifier.fillMaxSize().then(predictiveBackLayer)) {
                    SourcesShell(onBack = { nav.back() })
                }

                ShellTarget.None -> Box(Modifier.fillMaxSize())
            }
        }
    }
}

/** 覆盖层的动画目标态（v1.19.48）。None 表示只显示歌词页。 */
private sealed interface ShellTarget {
    data class Sub(val page: SettingsPage) : ShellTarget
    data object SettingsHome : ShellTarget
    data object Sources : ShellTarget
    data object None : ShellTarget
}

/**
 * 覆盖页的通用外壳：半透明底 + 顶部返回栏。
 *
 * v1.19.50：MIUIX 风格下，整壳包进 MiuixTheme——提供 miuix Card/Switch
 * 的官方配色与底色；MiuixTheme 不包 MaterialTheme，壳内 M3 文字颜色
 * 仍跟随项目的白天/夜间主题。
 *
 * 底色用 `surface` 的 97% 不透明而不是纯色：底下流动背景隐约透出来一点，
 * 视觉上还是同一个世界，而不是硬切到另一个页面。
 */
@Composable
private fun SettingsShell(
    title: String?,
    onBack: () -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    when (LocalUiStyle.current) {
        // MIUIX：整壳包进 MiuixTheme——提供 miuix Card/Switch 的官方配色与底色。
        // MiuixTheme 不包 MaterialTheme，壳内 M3 文字颜色仍跟随项目的白天/夜间主题。
        // v1.19.53：OLED 纯黑——夜间 + oledBlack 时 miuix 的背景/表面换纯黑。
        UiStyle.MIUIX -> {
            val settings by SettingsStore.settings.collectAsState()
            // ⭐ v1.19.72（2.1）：从 CompositionLocal 读，不是自己算。
            // 这个 composable 里没有 MainActivity 局部的 effectiveDark，
            // 修复前它读的是 settings.darkMode（手动值）。
            val effectiveDark = LocalEffectiveDark.current
            MiuixTheme(
                // darkMode 是"手动值"，跟随系统时它可能仍是 false，
                // 而实际主题是深色 —— 那时这里会走 else 分支给出浅色壳，
                // 整个设置页与 App 其余部分割裂。
                colors = if (effectiveDark) {
                    if (settings.oledBlack) {
                        darkColorScheme(background = Color.Black, surface = Color.Black)
                    } else {
                        darkColorScheme()
                    }
                } else {
                    lightColorScheme()
                },
            ) {
                ShellBody(title = title, onBack = onBack, content = content)
            }
        }

        // M3E（默认）：不包额外主题——material3 1.4.0 stable 把
        // MaterialExpressiveTheme/MotionScheme 收回了 internal（alpha 里才公开，
        // CI 实测确认）。expressive 观感全部来自自实现的部分：
        // StyleTokens.m3eSpring（官方 0.8/380 弹簧）驱动的转场/按压缩放/
        // 错峰入场 + SettingCard 的 20dp 大圆角 + M3 组件默认动效。
        // OLED 纯黑由 AutoLyricsTheme 的 surface/background 直接给出。
        UiStyle.M3E -> ShellBody(title = title, onBack = onBack, content = content)
    }
}

/**
 * 壳的骨架。MIUIX 下用 miuix background 做底色（卡片用 miuix Card 官方配色）。
 */
@Composable
private fun ShellBody(
    title: String?,
    onBack: () -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    val baseModifier = if (LocalUiStyle.current == UiStyle.MIUIX) {
        Modifier
            .fillMaxSize()
            .background(MiuixTheme.colorScheme.background)
            .statusBarsPadding()
    } else {
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.97f))
            // 顶部一段极淡的竖向渐变，暗示"从下面升起来"，纯装饰
            .background(
                Brush.verticalGradient(
                    0f to MaterialTheme.colorScheme.surface,
                    1f to Color.Transparent,
                )
            )
            .statusBarsPadding()
    }
    Column(baseModifier) {
        if (title != null) SettingsSubBar(title = title, onBack = onBack)
        content(Modifier.weight(1f))
    }
}

/** 歌词源页（旧的 DebugScreen）的外壳，同样带返回栏与状态栏让位。 */
@Composable
private fun SourcesShell(onBack: () -> Unit) {
    when (LocalUiStyle.current) {
        // v1.19.51：M3E（默认）——expressive 观感来自自实现的部分
        // （弹簧转场/按压/错峰 + 20dp 大圆角卡片），壳层与 SALT 同构。
        UiStyle.M3E -> Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.97f))
                .statusBarsPadding()
        ) {
            SettingsSubBar(title = tr("歌词源", "Lyric sources", "歌詞來源"), onBack = onBack)
            DebugScreen(Modifier.weight(1f))
        }

        UiStyle.MIUIX -> {
            val settings by SettingsStore.settings.collectAsState()
            // ⭐ v1.19.72（2.1）：从 CompositionLocal 读，不是自己算。
            // 这个 composable 里没有 MainActivity 局部的 effectiveDark，
            // 修复前它读的是 settings.darkMode（手动值）。
            val effectiveDark = LocalEffectiveDark.current
            MiuixTheme(
                // darkMode 是"手动值"，跟随系统时它可能仍是 false，
                // 而实际主题是深色 —— 那时这里会走 else 分支给出浅色壳，
                // 整个设置页与 App 其余部分割裂。
                colors = if (effectiveDark) {
                    if (settings.oledBlack) {
                        darkColorScheme(background = Color.Black, surface = Color.Black)
                    } else {
                        darkColorScheme()
                    }
                } else {
                    lightColorScheme()
                },
            ) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(MiuixTheme.colorScheme.background)
                        .statusBarsPadding()
                ) {
                    SettingsSubBar(title = tr("歌词源", "Lyric sources", "歌詞來源"), onBack = onBack)
                    DebugScreen(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * 二级页/覆盖页顶部栏：返回箭头 + 标题。
 *
 * 用 Material3 的 TopAppBar 会带一整条带色调的分隔线与标题栏背景，
 * 在这套克制的深色主题里显得过重，这里手写一个 52dp 的轻量版本。
 */
@Composable
private fun SettingsSubBar(title: String, onBack: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .height(52.dp),
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(18.dp))
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_back),
                contentDescription = tr("返回", "Back", "返回"),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(4.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}
