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

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import org.eu.dinghongyu.autolyrics.util.CustomFont

/**
 * 悬浮窗用的极简生命周期宿主。
 * ComposeView 脱离 Activity 时必须自己提供 LifecycleOwner 与 SavedStateRegistryOwner，
 * 否则重组不工作。这里只实现必要的 ON_CREATE → ON_RESUME 与 ON_PAUSE → ON_DESTROY。
 */
class OverlayLifecycleOwner : androidx.lifecycle.LifecycleOwner, SavedStateRegistryOwner {

    private val registry = LifecycleRegistry(this)
    private val controller = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry

    fun onCreate() {
        controller.performRestore(null)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    fun onDestroy() {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }
}

/**
 * 真正的悬浮窗载体：一个挂在 WindowManager 上的 ComposeView。
 *
 * 窗口参数要点：
 *  - TYPE_APPLICATION_OVERLAY：Android 8+ 唯一可用的悬浮窗类型
 *  - FLAG_NOT_FOCUSABLE / NOT_TOUCH_MODAL：不抢焦点，不拦截背后App 的操作
 *  - 宽度 MATCH_PARENT、高度 WRAP_CONTENT：只占住顶部一条，不挡整屏
 *
 * v1.18.8：这个类曾额外维护一个「解锁小窗」，现已删除——
 * 用户要求锁定时屏幕上除歌词外什么都不出现。解锁回设置页。
 */
class OverlayWindow(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val lifecycleOwner = OverlayLifecycleOwner()
    private var view: ComposeView? = null
    private var showing = false

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    fun show(startY: Int) {
        if (showing) return
        params.y = startY
        // 记下基线，避免 show 之后第一次 moveBy 就误报一次"变化"
        lastPersistedY = startY
        // v1.19.201：新窗口刚 attach，度量可能已经与上一轮不同（期间转过屏 /
        // 改过分屏比例）。不能让上一轮的缓存跨窗口生效 —— 那会让
        // 「关掉再打开」后的边界按旧屏幕算。残差同理归零。
        dragAccumulator.reset()
        metricsCache.invalidate()

        val composeView = ComposeView(context)
        // 必须先绑定生命周期宿主，再 setContent，否则 Compose 拿不到状态保存机制
        composeView.setViewTreeLifecycleOwner(lifecycleOwner)
        composeView.setViewTreeSavedStateRegistryOwner(lifecycleOwner)
        lifecycleOwner.onCreate()
        composeView.setContent {
            // v1.19.54：悬浮窗不在 AutoLyricsTheme 之内（它是独立 Window），
            // 所以要在这里单独把自定义字体注入 LocalTextStyle ——
            // 否则用户选了字体，App 内换了、悬浮窗却还是系统字体。
            CompositionLocalProvider(
                LocalTextStyle provides LocalTextStyle.current.copy(
                    fontFamily = CustomFont.family ?: androidx.compose.ui.text.font.FontFamily.Default,
                ),
            ) {
                OverlayContent(onDrag = ::moveBy)
            }
        }

        view = composeView
        if (runCatching { windowManager.addView(composeView, params) }.isFailure) {
            view = null
            lifecycleOwner.onDestroy()
            return
        }
        showing = true
        // 竖屏保存的 y 在横屏可能已经超出屏幕底部；布局完成后立刻夹回来。
        // 首次显示：竖屏保存的 y 在横屏可能已经超出屏幕底部，夹一次。
        composeView.post { clampWithinScreen() }

        // ⭐ v1.20.3：布局变化时**不无条件重夹**。
        //
        // ## 修复前
        //
        // ```kotlin
        // addOnLayoutChangeListener { ... -> clampWithinScreen() }
        // ```
        //
        // 工具栏展开 / 字号 A+ → `viewHeight` 变大 → 上限变小 → 窗口被**向下推**。
        // 用户刚拖到合适位置，点一下「颜色」按钮它就自己跑下去了 ——
        // 手感上像"位置存不住"。
        //
        // ## 现在
        //
        // 只有窗口**完全跑出可绘制范围**（一个像素都不剩）时才拉回。
        // 用户摆好的位置不会因为内容变高而变化；只有当新高度让它彻底看不见时
        // 才做必要修正。
        //
        // 注意仍然调 clamp（而不是什么都不做）：窗口高度变大后，
        // 原来的 y 可能让整窗跑到屏幕下方之外，那种情况必须救回来。
        composeView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            rescueIfCompletelyOffscreen()
        }
    }

    /**
     * v1.13.10：hide() 里补上 [ComposeView.disposeComposition]。
     *
     * `windowManager.removeView` 只是把视图摘下，
     * **Composition 仍然持有全部 Composable 状态**，要等 GC 才回收。
     * 而 [org.eu.dinghongyu.autolyrics.ui.overlay.OverlayController] 的
     * `autoHideOnPause`（默认开启）会让悬浮窗频繁 hide/show ——
     * 每次暂停/无播放都 abandon + rebuild 一遍 Composition，
     * 在这种高频路径上留着它就是持续的无谓占用。
     *
     * ## 顺序很关键
     *
     * 先 dispose 再 removeView。反过来的话 removeView 之后这一帧还在绘制，
     * 可能撞上 "Cannot access a disposed compose view"。
     *
     * 之后 [show] 会新建一个 ComposeView 并重新 setContent，
     * 所以这里丢掉 Composition 不会丢状态 ——
     * 悬浮窗本来就不承诺跨hide/show 保留滚动位置。
     */
    fun hide() {
        if (!showing) return
        view?.let { v ->
            // 放在 runCatching 外层：dispose 失败不应该阻止窗口被移除，
            // 否则窗口会永远留在屏幕上（比泄漏严重得多）。
            runCatching { v.disposeComposition() }
            runCatching { windowManager.removeView(v) }
        }
        view = null
        showing = false
        lifecycleOwner.onDestroy()
    }

    fun moveBy(dx: Float, dy: Float) {
        // ⭐⭐ v1.19.201：位移零头必须**跨帧累积**，不能每帧向零截断丢弃。
        //
        // ## 修复前（用户反馈：「很难被拖动，但可以被拖动，就是不太跟手」）
        //
        // ```kotlin
        // params.x += dx.toInt()   // Float.toInt() = 向零截断
        // params.y += dy.toInt()
        // ```
        //
        // `dx` 是 Compose 逐帧给出的 Float 位移，而 `LayoutParams.x/y` 是 Int。
        // 截断后每帧丢掉的零头**直接消失**，不会带到下一帧：
        //
        // | 手指每帧位移 | 修复前窗口移动 | 后果 |
        // | --- | --- | --- |
        // | 0.8 px | **0** | 慢速拖完全不动 |
        // | 2.6 px | 2 px | 每帧丢 0.6 px，60 帧少走 36 px |
        // | −0.6 px | **0** | 反向同样卡住 |
        //
        // 所以症状是"**越慢拖越不灵**"：手指快速滑反而正常，
        // 想微调位置时窗口纹丝不动 —— 这正是"不跟手"的观感来源。
        //
        // ## 为什么不是四舍五入
        //
        // `roundToInt()` 会把 0.5 变成 1，是**凭空多走**，误差方向恒定
        // ⇒ 拖动距离越长漂移越多。累积残差才是守恒的。
        //
        // 具体算术在 [OverlayDragAccumulator]（纯类，有单测锁住守恒性）。
        val step = dragAccumulator.consume(dx, dy)
        params.x += step.x
        params.y += step.y
        // 本帧累积不足 1 px ⇒ 位置**根本没变** ⇒ 不必走 clamp + updateLayout。
        //
        // 这一步不只是省开销：`clampWithinScreen()` 要查屏幕度量、
        // `updateLayout()` 是跨进程调用。慢速拖动时绝大多数帧都是
        // `step` 为零 —— 早期返回能让这些帧直接归零成本，
        // 而不是"位置没变但还是跑了一整套窗口刷新"。
        if (step.isZero) return

        clampWithinScreen()
        // ⭐⭐ v1.20.5（第十一轮 P0）：**拖动时必须记录位置**。
        //
        // ## 修复前的问题（真机确认）
        //
        // `overlayY` 只在 `hide()` 里存过一次，拖动过程中从不落盘。
        // 于是"锁定 → 重开 APP → 退出"这条路径上：
        //
        // ```
        // 用户把歌词拖到屏幕中部（只改 params.y）
        //   → 锁定（只改 flags）
        //   → 进程被系统杀掉（Android 后台回收）
        //   → 重开：show(settings.overlayY) 用的是**旧值或默认 120**
        //   → 窗口出现在上面，不是用户摆的位置
        // ```
        //
        // 用户描述"贴到上面了"正是这个 —— 120px 在竖屏上确实靠上。
        //
        // ## 为什么在这里存而不是在拖动结束时
        //
        // Compose 的 `detectDragGestures` 会把一次拖动拆成多帧回调，
        // 这里拿不到"抬起"事件。而每次 moveBy 都写 `SettingsStore`
        //（走 DataStore 的内存态 + 异步落盘）开销可接受 ——
        // 它只是改一个 Int 字段并触发一次 flow 发射，
        // 真正的磁盘写入由 SettingsStore 自己合并。
        //
        // 只在 y **真的变化**时才写，避免纯横向拖动也触发一次保存。
        // ⚠️ 拖动会**每帧**调用 moveBy（Compose 的 drag 回调是逐帧的）。
        // 若每次都写 SettingsStore，会每帧触发一次全量 combine
        //（settings 是整对象参与 combine）—— 那是没必要的开销。
        //
        // 所以加**距离节流**：累计变化超过 [PERSIST_STEP_PX] 才落盘一次。
        // 拖动结束时最多差 8px，而位置的用途是"下次从这里开始"，
        // 8px 的误差肉眼不可辨。
        val newY = params.y
        if (kotlin.math.abs(newY - lastPersistedY) >= PERSIST_STEP_PX) {
            lastPersistedY = newY
            onYChanged?.invoke(newY)
        }
        // v1.19.43：必须**无条件**提交布局。
        //
        // v1.19.10 曾把这里的 updateLayout() 换成 clampWithinScreen()，
        // 而后者只在 y 越界被夹时才提交 —— 于是正常拖动（y 不越界）时
        // params 改了却从不 updateViewLayout，窗口纹丝不动（用户报
        // 「很难拖动」）；横向位移一直暗中累积，直到某次布局变化
        // （如 A+/A− 改字号 → 窗口高度变 → onLayoutChange）才一次性
        // 应用累积的 x，全宽窗口整体横移 —— 表现为「点放大缩小后
        // 悬浮窗突然靠到屏幕左侧边框」。
        updateLayout()
    }

    fun currentY(): Int = params.y

    /** 上次已持久化的 y（避免每次 moveBy 都重复写设置）。 */
    private var lastPersistedY: Int = Int.MIN_VALUE

    /**
     * 拖动位移的小数残差（v1.19.201）。
     *
     * 见 [moveBy] 里的说明与 [OverlayDragAccumulator] 本身。
     * 生命周期跟随本窗口对象：`hide()` → `show()` 会重建，天然清空。
     */
    private val dragAccumulator = OverlayDragAccumulator()

    /**
     * 屏幕度量的短时缓存（v1.19.201）。
     *
     * 修复前每帧三次 `currentWindowMetrics` 查询（两次 bounds + 一次 insets），
     * 拖动 60fps 就是每秒 180 次主线程 Binder 往返。见 [ScreenMetricsCache]。
     *
     * 500ms 的依据也写在那个类的 KDoc 里 —— 简述：屏幕尺寸/导航栏
     * 不可能在一帧内变，但**导航栏自动隐藏**不会触发配置变更，
     * 所以不能只靠事件失效，必须有个兜底的陈旧上限。
     */
    private val metricsCache = ScreenMetricsCache(ttlMs = 500L)

    /**
     * 落盘的最小位移（px）。
     *
     * 拖动是逐帧回调，每帧都写设置会让 `settings`（整对象参与 combine）
     * 每帧发射一次。8px 在 420dpi 上约 3dp —— 读者感知不到，
     * 但能把写入频率从 60Hz 降到"每移动 8px 一次"。
     */
    private val PERSIST_STEP_PX = 8

    /**
     * 位置变化回调（v1.20.5）。
     *
     * 由 [OverlayController] 注入，负责把 y 写进 `SettingsStore`。
     * 做成回调而不是让本类直接依赖 SettingsStore：
     * 窗口只管"我移动了"，持久化是控制器的事。
     */
    var onYChanged: ((Int) -> Unit)? = null

    /**
     * 锁定：加 FLAG_NOT_TOUCHABLE 让点击直接穿透到下层App。
     *
     * v1.18.8：锁定后**主窗里什么都不显示，只剩歌词**（用户要求），
     * 所以这里也不再挂任何解锁小窗 —— 屏幕右上角保持干净。
     * 解锁回设置页「显示 → 锁定位置」操作。
     *
     * 这个取舍是刻意的：一个常驻在屏幕角落的小方块本身也是干扰项，
     * 而锁定本来就是「我要专心看歌词」的状态。
     */
    fun setLocked(locked: Boolean) {
        params.flags = if (locked) {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        updateLayout()
    }

    /**
     * v1.18.7：显示解锁小窗（只在锁定时存在）。
     *
     * 用 try/catch 包住 addView —— 悬浮窗权限可能被用户在系统设置里撤掉，
     * 那时 addView 会抛异常。不捕获的话整个 [setLocked] 会连带失败，
     * 连带主窗的 NOT_TOUCHABLE 也加不上，状态就不一致了。
     */
    /**
     * 把窗口夹在屏幕内。横竖屏切换后视图高度会变，若沿用旧 y，
     * 窗口底部（工具栏/取色盘）就跑到屏幕外，用户看不到也点不到。
     *
     * v1.19.43：横向也夹 —— 窗口是 MATCH_PARENT 宽（= 屏宽），
     * 任意非零 x 都会让整条横移；不夹的话累积的 x 能把它完全推出屏幕
     * （FLAG_LAYOUT_NO_LIMITS 不阻止越界）。仍允许左右拖，但至少留
     * [MIN_VISIBLE_PX] 在屏内，防止整条跑没影。
     */
    /**
     * 只在窗口**完全**跑出可绘制范围时把它拉回来（v1.20.3）。
     *
     * ## 为什么不能直接用 [clampWithinScreen]
     *
     * 那个函数会把 y 夹到"整窗可见"的上限内。而布局变化（工具栏展开、
     * 字号变大）会让 `viewHeight` 变大 → 上限变小 → **用户刚摆好的位置被推走**。
     *
     * 用户的操作意图是"我把歌词放在这"，不该因为点开一个工具栏就失效。
     *
     * ## 什么时候真的需要救
     *
     * 窗口变高之后，原来的 y 可能让整窗落到屏幕下缘之外 —— 那时它既看不见
     * 也点不到，必须拉回。判据是"完全不可见"，不是"不完全可见"。
     */
    private fun rescueIfCompletelyOffscreen() {
        val v = view ?: return
        val viewHeight = v.height
        if (viewHeight <= 0) return
        // v1.19.201：改走缓存。这个函数由 onLayoutChange 触发（不是逐帧），
        // 本身开销不高，但共用同一条度量路径能保证"救援"与"夹边界"
        // 用的是**同一份**屏幕尺寸 —— 否则两者可能对"屏高"有不同理解，
        // 出现"clamp 认为没越界、rescue 认为越界"的循环抖动。
        val height = metricsCache.get(android.os.SystemClock.uptimeMillis(), ::readMetrics)?.height
            ?: return
        if (height <= 0) return

        // 窗口顶边 >= 屏高（整窗在下方之外）或 底边 <= 0（整窗在上方之外）
        val completelyBelow = params.y >= height
        val completelyAbove = params.y + viewHeight <= 0
        if (completelyBelow || completelyAbove) {
            clampWithinScreen()
        }
    }

    /**
     * 把窗口夹回允许范围（v1.20.3：**边界计算已抽成纯函数**）。
     *
     * ## 修复前的语义错误（用户截图报告）
     *
     * 纵向下限是 `visible.top`（状态栏 + 挖孔下沿），横向却只要求留 48dp
     * 可点 —— **同一函数里两个方向用了两套建模**。于是用户看到卡片上方
     * 明明还有一段空白，继续往上拖却毫无响应。
     *
     * 而本窗口的参数里带着：
     * - `FLAG_LAYOUT_NO_LIMITS` —— 允许画出屏幕边界
     * - `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES` —— 允许画进挖孔区
     *
     * 这两个 flag 的**用途**就是让窗口能进入那些区域。把它们当禁区，
     * 等于把 flag 关掉却不删声明。
     *
     * ## 现在
     *
     * 纵向与横向统一用"**至少留 [MIN_VISIBLE_DP] 可见**"这一条规则，
     * 具体数学在 [OverlayBounds.compute]（纯函数，有参数化单测）。
     * 本函数只负责：取度量 → 调纯函数 → 提交布局。
     */
    private fun clampWithinScreen() {
        val v = view ?: return
        val viewHeight = v.height
        if (viewHeight <= 0) return

        // ⭐⭐ v1.19.201：三个度量**一次取完并缓存**。
        //
        // ## 修复前
        //
        // ```kotlin
        // val width = screenWidthPx()    // currentWindowMetrics ①
        // val height = screenHeightPx()  // currentWindowMetrics ②
        // val nav = navBarInsets()       // currentWindowMetrics ③
        // ```
        //
        // 三次独立查询，而本函数在**拖动的每一帧**被调用（见 moveBy 末尾的
        // updateLayout）。60~120fps ⇒ 每秒 180~360 次主线程上的
        // `WindowManagerService` 往返 —— 手势事件排在自己触发的度量查询后面，
        // 表现就是"拖得动但跟不上手指"。
        //
        // ## 现在
        //
        // 一次 [metricsCache.get]，500ms 内复用。屏幕尺寸在一帧之内不可能变化，
        // 所以拖动期间实际查询次数从"每帧 3 次"降到"每次拖动 3~4 次"。
        //
        // ⚠️ 注意**不能**把度量提到 `moveBy` 外面算一次就存着：
        // 旋转 / 分屏 / 导航栏自动隐藏都会让它变，而那三个时机不一定经过
        // 本类的任何方法。TTL 是这里唯一可靠的兜底。
        val metrics = metricsCache.get(android.os.SystemClock.uptimeMillis(), ::readMetrics)
            ?: return
        val width = metrics.width
        val height = metrics.height
        if (width <= 0 || height <= 0) return

        // 物理可绘制范围。API 30+ 的 currentWindowMetrics.bounds 恒为 (0,0,w,h)；
        // 低版本退回 (0,0,realSize)。把原点显式传进纯函数，
        // 而不是在内部写死 0 —— 将来若改成多窗口/画中画只需改这里。
        // 只取导航栏（底部 + 横屏侧边）。状态栏与挖孔**不参与** —— 见 readMetrics。

        val result = OverlayBounds.compute(
            boundsLeft = 0,
            boundsTop = 0,
            boundsRight = width,
            boundsBottom = height,
            minVisiblePx = minVisiblePx(),
            viewWidth = width,
            viewHeight = viewHeight,
            currentX = params.x,
            currentY = params.y,
            navBarBottomPx = metrics.navBarBottom,
            navBarLeftPx = metrics.navBarLeft,
            navBarRightPx = metrics.navBarRight,
        )

        if (result.y != params.y || result.x != params.x) {
            params.y = result.y
            params.x = result.x
            updateLayout()
        }
    }

    /**
     * 真正去查一次 WindowManager（v1.19.201）。
     *
     * 这是**唯一**碰 `currentWindowMetrics` 的地方 —— 三个度量在同一次
     * 调用里取完，保证它们来自同一时刻的快照。
     *
     * 修复前它们分属三个私有函数（`screenWidthPx` / `screenHeightPx` /
     * `navBarInsets`），各自查一次。拆开还有个隐性风险：三次查询之间
     * 若发生导航栏显隐，会得到"宽度和高度来自两种布局"的**自相矛盾**度量，
     * 而 `OverlayBounds.compute` 无从分辨。合并后这个窗口关闭。
     *
     * @return 度量；未就绪时返回 null（交给 [ScreenMetricsCache] 不缓存并下次重试）。
     */
    private fun readMetrics(): ScreenMetricsCache.Metrics? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return runCatching {
                val wm = windowManager.currentWindowMetrics
                val bounds = wm.bounds
                // 只取导航栏。状态栏与挖孔**不参与** —— 这一条是 OverlayBounds.compute 的契约。
                val i = wm.windowInsets.getInsets(WindowInsets.Type.navigationBars())
                ScreenMetricsCache.Metrics(
                    width = bounds.width(),
                    height = bounds.height(),
                    navBarLeft = i.left,
                    navBarRight = i.right,
                    navBarBottom = i.bottom,
                )
            }.getOrNull()
        }
        // API < 30：无 WindowMetrics。退回 getRealSize，且**不做导航栏避让**
        //（沿用 v1.20.3 的行为：这些设备上不避让，但也不会错误地禁止拖动）。
        // 明确记录为已知限制。
        return runCatching {
            val point = Point()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealSize(point)
            if (point.x <= 0 || point.y <= 0) return@runCatching null
            ScreenMetricsCache.Metrics(
                width = point.x,
                height = point.y,
                navBarLeft = 0,
                navBarRight = 0,
                navBarBottom = 0,
            )
        }.getOrNull()
    }

    private fun minVisiblePx(): Int {
        val dm = view?.resources?.displayMetrics ?: return MIN_VISIBLE_DP_FALLBACK_PX
        return (MIN_VISIBLE_DP * dm.density).toInt()
    }

    /**
     * 横向拖动时窗口至少留在**可见区域**内的 dp 数。
     *
     * 48dp = Material 无障碍最小触摸目标。旧值是 `200`（像素）：
     * - xxhdpi（density≈3）上约 66dp，勉强能露出一个按钮
     * - 2K 屏（density≈4）上只剩 50dp，而"锁定"按钮本身 28dp+padding，
     *   几乎完全摸不到
     *
     * 用 dp 而不是 px：这是**物理尺寸**需求（手指能点到），
     * 与像素密度无关。
     */
    private val MIN_VISIBLE_DP = 48f

    /**
     * 拿不到 displayMetrics 时的兜底像素值（48dp × density 3 的近似）。
     *
     * 这个分支实际不会走到（view 非空才调用），但避免用魔法数字。
     */
    private val MIN_VISIBLE_DP_FALLBACK_PX = 144

    // v1.19.201：`screenWidthPx()` / `screenHeightPx()` / `navBarInsets()` 已删除。
    //
    // 三者各自访问一次 `windowManager.currentWindowMetrics`（那是 Binder 往返，
    // 不是本地字段），而调用它们的 `clampWithinScreen()` 在拖动时**逐帧**执行。
    // 合并成 [readMetrics] 单次查询 + [ScreenMetricsCache] 短时缓存后：
    //  - 每帧 3 次查询 → 每次拖动 3~4 次
    //  - 三个度量来自**同一时刻**的快照（不再有"宽高来自两种布局"的可能）
    //
    // 删除而不是保留给别的调用方：本文件内再无其他调用点，
    // 留着就是下一次"又有人绕过缓存"的入口。

    private fun updateLayout() {
        view?.let { runCatching { windowManager.updateViewLayout(it, params) } }
    }
}
