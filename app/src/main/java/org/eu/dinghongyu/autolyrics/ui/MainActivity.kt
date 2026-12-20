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
import androidx.compose.ui.platform.testTag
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
        //
        // ⭐ v1.19.191：**上面这条理由只在"手上没有歌词"时成立**。
        //
        // 改前这里是无条件 `refresh(force = true)`，于是每点一次通知
        // 就绕过缓存重新联网一次 —— 哪怕这首歌的歌词早就取到了。
        // 用户的原话：「明明有的时候这首歌的歌词已经获取成功了」。
        //
        // 现在的判据交给 LyricEngine：它看当前 state 里有没有歌词 ——
        // 有就照常走缓存（命中时零联网），没有才强制绕过去。
        // 见 `LyricEngine.refreshForNotificationTap()` 的 KDoc。
        LyricEngine.refreshForNotificationTap()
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
internal class NavState {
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

    /**
     * v1.22.4：本次目标变化是**前进**（点进另一个页面）还是**返回**。
     *
     * ## 为什么不能用 `ShellTarget.depth` 判断
     *
     * 层级只有 0/1/2 三档，而实际存在大量**同层级的前进**：
     *
     * | 跳转 | 深度 | `depth` 判断 | 实际 |
     * | --- | --- | --- | --- |
     * | 设置 → 主题 | 1→2 | 前进 ✓ | 前进 |
     * | 外观 → 显示与交互 | 2→2 | **返回 ✗** | 前进 |
     * | 显示与交互 → 歌词页 | 2→2 | **返回 ✗** | 前进 |
     * | 歌词源 → 设置 | 1→1 | **返回 ✗** | 前进 |
     *
     * 用户的定义很直接：**只要跳到另一个页面就是前进，回到上一个页面就是返回**。
     * 这与层级完全无关，所以只能由导航层显式记录，不能在渲染层猜。
     *
     * 所有"往前走"的入口置 true，唯一的"往回走"入口 [back] 置 false。
     */
    var lastNavWasForward by mutableStateOf(false)

    /** 是否有任何覆盖层（决定返回键是否拦截）。 */
    val hasOverlay: Boolean get() = subPage != null || overlay != null

    /**
     * 一次退回歌词页根层：清空**全部**覆盖状态（v1.19.190）。
     *
     * ## 为什么需要统一入口
     *
     * 修复前"回到歌词页"是散落的手工赋值。唯一的调用点是这样写的：
     *
     * ```kotlin
     * nav.overlay = null
     * nav.subPage = null          // ← subPageOrigin 漏了
     * ```
     *
     * 漏掉的后果很具体：用户停在「设置 → 外观 → 歌词页」这条二级页链上
     * 点了通知。`subPageOrigin` 仍留着 `APPEARANCE`，于是下一次从设置
     * 一级页点进某个二级页时，那个**陈旧的来源**会被当成"从外观进来的"
     * → 返回时跳到外观页而不是设置一级页。层级跳了一格。
     *
     * 这不是"再加一行就好"的问题：`NavState` 会继续长出新的子页状态
     *（最近一次是 `subPageOrigin`），每一个都要求调用方记得清理 ——
     * 漏一个就是一个只在特定路径下出现的层级错乱。所以清理动作
     * 必须收进这个类，由它负责"什么算覆盖状态的完整集合"。
     *
     * ## 不清什么
     *
     * 只清**导航栈**。以下一律不动：
     *
     * | 不该清 | 为什么 |
     * | --- | --- |
     * | `SettingsStore` 里的设置 | 用户的持久化选择，与当前在哪个页面无关 |
     * | 歌词缓存（`LyricRepository`） | 清一次要重新联网，代价与导航无关 |
     * | 播放状态（`PlaybackMonitor`） | 正在播的歌不会因为点通知就变 |
     * | `lastNavWasForward` | 由下一次导航显式赋值；这里清掉会让转场方向失去依据 |
     *
     * 最后一条特别说明：`lastNavWasForward` 看着像"导航状态"，但它
     * **不是**栈的一部分 —— 它描述的是"上一次目标变化的方向"，
     * 必须在真正发生下一次跳转时由那个跳转自己设置。在这里重置
     * 会让紧随其后的返回动画选错方向。
     */
    fun resetToLyricsRoot() {
        overlay = null
        subPage = null
        subPageOrigin = null
    }

    fun openSettingsDirectory() {
        overlay = Overlay.SETTINGS
        subPage = null
        subPageOrigin = null
        lastNavWasForward = true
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
        // 不管层级是否变深，点行进去就是前进。
        lastNavWasForward = true
    }

    fun openSources() {
        overlay = Overlay.SOURCES
        subPage = null
        subPageOrigin = null
        lastNavWasForward = true
    }

    /**
     * 层级返回：二级页 → 其来源页（无来源则一级页）→ 一级页 → 歌词页 → 交给系统。
     *
     * v1.19.54：返回二级页时先看 [subPageOrigin]，「从哪来的回哪去」。
     */
    /**
     * v1.22.1：**预览**返回后会落在哪一层，但不修改状态。
     *
     * ## 为什么需要它
     *
     * 返回手势拖动时，用户已经能看到「下面那一层」被拉出来。
     * 但我们还没提交，`back()` 不能调（那会立刻改状态）。
     *
     * 没有这个预览，手势期间底下只能是歌词页（常驻底板），
     * 从二级页拖动时就会看到"露出了歌词页"——层级是错的。
     *
     * ## 逻辑必须与 [back] 严格一致
     *
     * 这里是把 `back()` 的分支抄了一遍，只返回结果不改状态。
     * ⚠️ 两处若有分歧，手势预览的落点就会与实际返回不一致
     *（表现为松手后"跳"一下）。改动任一方法时必须同步另一个。
     */
    fun peekBack(): ShellTarget? {
        val sub = subPage
        if (sub != null) {
            val origin = subPageOrigin
            return if (origin != null && origin != sub) {
                ShellTarget.Sub(origin)
            } else if (overlay == Overlay.SETTINGS) {
                ShellTarget.SettingsHome
            } else if (overlay == Overlay.SOURCES) {
                ShellTarget.Sources
            } else {
                ShellTarget.None
            }
        }
        if (overlay != null) return ShellTarget.None
        return null
    }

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
            // 这里是全局**唯一**的"往回走"入口。返回键、返回手势、
            // 各页左上的返回箭头最终都走它，所以只需在这一处置 false。
            lastNavWasForward = false
            return true
        }
        if (overlay != null) {
            overlay = null
            lastNavWasForward = false
            return true
        }
        return false
    }
}

/** 可从歌词页进入的覆盖页。 */
/**
 * 覆盖在最上层的页面类型。
 *
 * v1.19.190：从 `private` 改为 `internal` —— `NavState` 也一并放开，
 * 让 `NavStateResetTest` 能直接驱动生产类而不是抄一份逻辑
 *（任务书 9.1）。两者都是模块内部类型，不扩大公开 API。
 */
internal enum class Overlay { SOURCES, SETTINGS }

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
            // v1.19.190：改为统一入口。先前是手写 `overlay = null` +
            // `subPage = null`，漏掉 `subPageOrigin` —— 详见 resetToLyricsRoot 的 KDoc。
            nav.resetToLyricsRoot()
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
    // v1.21.1：**改为单一 d 驱动的 iOS 式双层联动**。
    //
    // ## 改造前的三个硬伤（用户原话：「根本没有什么交互性跟手性」）
    //
    // ```kotlin
    // override fun handleOnBackPressed() {
    //     backProgress = 0f      // ① 手指在 40% 松手 → 瞬间弹回起点
    //     nav.back()             // ② 再播一套独立的弹簧 → 两套动画交接
    // }
    // ```
    // ③ 进度线性映射到 translationX，没过官方要求的减速插值（起步黏）。
    // ④ 底页（歌词页）在 AnimatedContent 之外、**完全不参与变换**，
    //    所以手势拖动时底下是一片静止 —— 没有「两层在动」的层次感。
    //
    // ## 现在：一个 d 驱动两层
    //
    //   顶页：translationX = edgeSign × width × d，圆角 20dp × d，投影 16dp × d
    //   底页：translationX = -edgeSign × width × 0.25 × (1-d)，压暗 0.10 × (1-d)
    //
    // d=1 时底页正好在 0 位、压暗正好 0 → 提交后切换页面在数学上不可见。
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    // v1.22.1：转场与手势的**唯一**进度来源（见 ShellTransitionController 的说明）。
    val transitionCtl = remember { ShellTransitionController() }
    val scope = rememberCoroutineScope()

    // v1.21.4：阈值触觉。
    //
    // `backHaptic` 是一个 `() -> Unit`，内部已判断用户开关；
    // 但这里还要单独取一个布尔值，因为回调对象是在 DisposableEffect 里
    // 捕获的 —— 若直接依赖 lambda，开关变化不会让回调重建，
    // 会出现"改了设置但手感不变"。
    val backHaptic = rememberUiHaptics()
    val uiHaptics = SettingsStore.settings.collectAsState().value.uiHapticsEnabled

    // 阈值触觉的边沿状态（只在"跨过 50%"那一刻震一次）
    var wasPastThreshold by remember { mutableStateOf(false) }

    // v1.22.1：手势期间"底下将露出的那一层"。
    // 拖动时用户已经能看到它，所以必须是真的下一层，不能是歌词页。
    var gesturePreview by remember { mutableStateOf<ShellTarget?>(null) }

    // 手势进度 → 状态。用 `progress` 读取器，**不在组合期读值**（见类注释）。
    // ⚠️ `uiHaptics` 必须在 key 里：回调对象捕获了它，
// 若不在 key 里，用户改了开关后捕获的仍是旧值（改了设置手感不变）。
    DisposableEffect(backDispatcher, nav.hasOverlay, predictiveBack, uiHaptics) {
        val callback = object : OnBackPressedCallback(nav.hasOverlay) {
            override fun handleOnBackStarted(backEvent: BackEventCompat) {
                if (!predictiveBack) return
                // 可打断：若上一次 settle 还在收敛，这里会从当前值续拖。
                if (transitionCtl.beginGesture(backEvent.swipeEdge)) {
                    // 手势开始：把"返回后会到的那一层"作为预览层
                    gesturePreview = nav.peekBack()
                }
            }

            override fun handleOnBackProgressed(backEvent: BackEventCompat) {
                if (!predictiveBack) return
                // v1.22.1：只写 controller 这一个进度源。
                // 之前这里是 backState.update(...)，同时外面还有一层
                // predictiveBackLayer 也在推 —— 两套位移叠加，怎么调都不对。
                transitionCtl.onGestureProgress(backEvent.progress)

                // v1.21.4：跨过提交阈值时给一次轻震。
                //
                // 只在**跨越瞬间**触发（consumeThresholdCrossed 内部会翻转状态），
                // 否则手指在阈值附近抖动会让手机持续震动。
                //
                // ⚠️ 受用户开关控制：`uiHapticsEnabled` 默认关闭，
                // 与「界面点击触觉」共用同一个偏好 —— 因为对用户而言
                // "要不要震动"是一个整体偏好，拆成两个开关只会让人困惑。
                // 跨过一半时轻震一次（只在前半段触发）
                val nowPast = transitionCtl.currentSep() >= 0.5f
                if (uiHaptics && nowPast && !wasPastThreshold) {
                    wasPastThreshold = true
                    backHaptic()
                } else if (!nowPast) {
                    wasPastThreshold = false
                }
            }

            override fun handleOnBackCancelled() {
                // 手势取消：带惯性弹回，而不是瞬间清零。
                transitionCtl.cancel(scope)
                gesturePreview = null
            }

            override fun handleOnBackPressed() {
                // ⭐ 关键：先让 d 收敛到 1，**再**切换页面。
                //
                // 因为 d=1 时覆盖页已离屏、底页视差归零，所以 onSettled 里的
                // `nav.back()` 触发的转场与当前画面像素级一致 → 无跳变。
                //
                // 非手势来源（返回键 / EDGE_NONE）：不该播跟手动画，
                // 直接同步返回，保持原有「按一下就走」的行为。
                if (!predictiveBack || !transitionCtl.isGestureDriven) {
                    gesturePreview = null
                    nav.back()
                    return
                }

                // v1.21.2：速度预测。
                //
                // 改造前只看位置：快甩到 30% 松手会被判成"未过阈值"而弹回，
                // 用户明明甩了却被退回 —— 这就是「拖泥带水」。
                //
                // decideByVelocity() 返回：
                //   true  → 明确甩出去了，提交（即使位置不足）
                //   false → 明确甩回来了，取消（即使位置已过阈值）
                //   null  → 速度不够快，按位置判定
                //
                // ⚠️ 注意：系统自己的提交阈值我们拿不到（官方没暴露），
                // 所以 `null` 分支的实际行为仍由系统决定 —— 系统认为未提交时
                // 根本不会调用 handleOnBackPressed，而是走 handleOnBackCancelled。
                // 因此这里的 false 分支只覆盖"系统已判提交、但用户其实是往回甩"的
                // 补偿场景，属于增强而非替代。
                // v1.22.3：controller 负责"从当前 sep 收敛到 0，然后切页"。
                //
                // 切换时 ShellTransitionHost 从**舞台结构**得知这一遍已经播完了
                //（舞台里正装着「离开页 + 目标页」，且目标变成那个目标页），
                // 于是只收拢成一页、不再播 —— 收拢那一刻离开页在 +W 屏外、
                // 目标页在 0，像素不变，所以收拢早一帧晚一帧都看不见。
                //
                // ⚠️ `gesturePreview` 在这之后清空是安全的：那一次组合里
                // 舞台已经被锁成双页（`from = 当前页 / to = 预览页`），
                // 清空后 `liveStage` 走 `stage` 分支，画面不变。
                transitionCtl.commit(scope) { nav.back() }
                gesturePreview = null
            }
        }
        backDispatcher?.addCallback(callback)
        onDispose { callback.remove() }
    }

    // ⚠️ v1.22.1：**这里原本有两层位移，已全部删除**。
    //
    // 之前的结构是：
    //   1. `predictiveBackLayer` —— 手势驱动，加在每个 content 内部
    //   2. `lyricsParallaxLayer` —— 手势驱动，加在歌词页上
    //   3. 而 `ShellTransitionHost` 内部还有一层动画驱动的位移
    //
    // 三者叠加：同一个页面被推 2~3 次，位移翻倍、相位不同。
    // 这是「怎么调都不对」的真正根因，也是这次重写要解决的核心问题。
    //
    // 现在位移**只在** `ShellTransitionHost` 里做（按 controller.sep 摆放两层），
    // 这里不再有任何 graphicsLayer。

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
        // v1.19.90：`uiStyle` 不再在这里读 —— 转场动画的**风格分派**
        // 已移进 `ShellTransitionHost`（它内部读 LocalUiStyle）。
        // 原来这行在抽取组件后成了悬空变量（读了不用）。

        // ⭐ v1.19.84 导航串页专项：**统一的转场交互锁**。
        //
        // ## 修的是什么（用户报的现象）
        //
        // 「设置返回歌词页后，点右下角歌词源按钮，有时进了实验室」
        // 「点设置按钮，有时直接进了关于」
        //
        // ## 根因（不是按钮映射错，也不是 contentKey 能治的）
        //
        // `AnimatedContent` 在转场期间会**同时组合新旧两个 content**，两者都是
        // 活的 composable 树 —— 它们的 `clickable` / `pointerInput` 全都正常工作。
        //
        // 而退出动画原是 `slideOutHorizontally { it / 3 }`：旧设置页只移出
        // **1/3 屏宽**，仍有 2/3 留在原位。右下角两个 CornerIcon 的位置
        // 正好压在旧设置页列表**靠后的那几行**上（ABOUT / LAB 在枚举里相邻且靠后）
        // → 用户点"歌词源"，实际点到的是旧设置页的 `NavigationRow`
        // → 打开那一行对应的二级页。
        //
        // 这就是为什么"错开的正好是相邻一位"—— 不是状态串了，是**点错了目标**。
        //
        // `ShellTarget.None -> Box(Modifier.fillMaxSize())` 是个没有背景、
        // 没有 pointerInput 的空 Box，既拦不住穿透也无法阻止**兄弟节点**接收事件。
        //
        // `contentKey` 解决的是"槽位复用导致页面参数读到旧值"（那是 v1.19.71
        // 修的另一件事，真实有效），但**不负责输入隔离** —— 两者完全无关。
        //
        // ## 现在的做法
        //
        // 在 AnimatedContent **外层**套一个 Box，转场进行时在它**之后**叠加
        // 一层全屏透明拦截层。Compose 的 Box 里后声明者绘制在上、命中优先，
        // 所以这层能收到全部指针事件。
        //
        // 判据用 `transition.isRunning`（AnimatedContent 的 `transitionSpec`
        // 作用域里可直接拿到）—— 它由 Compose 动画系统维护，
        // 天然处理"被中断 / 反向 / 连续切换"，不需要我自己维护布尔量
        //（自己维护才是"转场结束还残留屏蔽层"这类 bug 的来源）。
        // ⭐ v1.19.84：转场外壳（含**交互锁**）已抽到 ShellTransitionHost.kt。
        // 抽出是为了可测：这里依赖 MediaSession/权限/前台服务，
        // instrumented 测试没法干净启动整个 MainActivity。
        ShellTransitionHost(
            target = target,
            // v1.22.1：转场与手势共用的**唯一**进度源。
            controller = transitionCtl,
            // v1.22.4：前进 / 返回决定两条不同的轨迹。
            // 前进：新页从右盖入、旧页不动；返回：旧页右退、上一级从左浮现。
            // ⚠️ 不能用 `target.depth` 推方向 —— 存在同层级前进
            // （外观 → 显示与交互、显示与交互 → 歌词页都是 2→2）。
            forward = nav.lastNavWasForward,
            // 手势期间底下要露出真正的下一层（不是歌词页）
            previewTarget = gesturePreview,
            // 层级深度：只用于"离开栈的页要不要清状态"，不参与方向。
            depth = { it.depth },
            transitionKey = { t ->
                when (t) {
                    is ShellTarget.Sub -> "sub:" + t.page.name
                    ShellTarget.SettingsHome -> "settings"
                    ShellTarget.Sources -> "sources"
                    ShellTarget.None -> "none"
                }
            },
        ) { t ->
            when (t) {
                // v1.19.53：三个覆盖页内容都挂预测性返回进度层——
                // 返回手势进行中页面跟手平移，None（歌词页）不动。
                is ShellTarget.Sub -> Box(
                    Modifier.fillMaxSize()
                        .testTag("shell_sub_" + t.page.name)
                ) {
                    SettingsShell(
                        title = t.page.title,
                        onBack = { nav.back() },
                    ) { pad ->
                        SettingsSubPageContent(
                            page = t.page,
                            permTick = permTick,
                            modifier = pad,
                            // ⭐ v1.21.0：`from` 改为**当前实际子页**，不再写死 APPEARANCE。
                            //
                            // ## 修复前的问题
                            //
                            // 原来传的是常量 `SettingsPage.APPEARANCE`，而
                            // `NavState.openSettings(page, from = subPage)` 的默认值
                            // 本来就是"当前子页" —— 硬编码反而破坏了这个语义。
                            //
                            // 走错的路径只有一条，但很常见：
                            //   设置 → 外观 → 显示与交互(DISPLAY) → 歌词页
                            //   期望返回「显示与交互」，实际返回「外观」（跳了一层）
                            //
                            // 而从「外观」直接进三个分类子页时，因为
                            // `t.page` 恰好就是 APPEARANCE，行为与改前完全一致
                            // —— 所以这条修正是**只修错的那条路径**，不改变已正确的行为。
                            //
                            // ⚠️ 不要图省事写成 `from = null`：那表示"来源是一级目录"，
                            // 会让所有二级页返回时直接跳回设置首页。
                            onOpenPage = { nav.openSettings(it, from = t.page) },
                        )
                    }
                }

                ShellTarget.SettingsHome -> Box(
                    Modifier.fillMaxSize()
                        .testTag("shell_settings_home")
                ) {
                    SettingsShell(title = null, onBack = { nav.back() }) { pad ->
                        SettingsScreen(
                            permTick = permTick,
                            onOpenPage = { nav.openSettings(it, from = null) },
                            modifier = pad,
                        )
                    }
                }

                ShellTarget.Sources -> Box(
                    Modifier.fillMaxSize()
                        .testTag("shell_sources")
                ) {
                    SourcesShell(onBack = { nav.back() })
                }

                // 刻意不加背景色：HomeScreen 是常驻底板，上底色会盖住歌词页。
                ShellTarget.None -> Box(
                    Modifier.fillMaxSize().testTag("shell_none")
                )
            }
        }
    }
}

/** 覆盖层的动画目标态（v1.19.48）。None 表示只显示歌词页。 */
/**
 * 转场目标（决定哪两个页面参与这一次转场）。
 *
 * v1.19.190：从 `private` 改为 `internal`，理由同 [Overlay] ——
 * `NavState.peekBack()` 返回它，测试要能断言"返回会落到哪一层"。
 */
internal sealed interface ShellTarget {
    data class Sub(val page: SettingsPage) : ShellTarget
    data object SettingsHome : ShellTarget
    data object Sources : ShellTarget
    data object None : ShellTarget

    /**
     * v1.21.5：层级深度，用于判断转场方向（见 `ShellTransitionHost` 的 `depth` 参数）。
     *
     * | 层 | 深度 | 说明 |
     * | --- | --- | --- |
     * | `None` | 0 | 歌词页（最底） |
     * | `SettingsHome` / `Sources` | 1 | 覆盖页（设置一级 / 歌词源） |
     * | `Sub` | 2 | 设置二级页 |
     *
     * ⚠️ 为什么不能只看"是不是 None"：从二级页返回一级页时
     * target 是 `SettingsHome`（不是 None），但语义上仍是「返回」。
     * 只有比较两个深度的大小才能正确区分方向。
     */
    val depth: Int
        get() = when (this) {
            None -> 0
            SettingsHome, Sources -> 1
            is Sub -> 2
        }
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
