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
        params.x += dx.toInt()
        params.y += dy.toInt()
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
        val height = screenHeightPx()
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

        val width = screenWidthPx()
        val height = screenHeightPx()
        if (width <= 0 || height <= 0) return

        // 物理可绘制范围。API 30+ 的 currentWindowMetrics.bounds 恒为 (0,0,w,h)；
        // 低版本退回 (0,0,realSize)。把原点显式传进纯函数，
        // 而不是在内部写死 0 —— 将来若改成多窗口/画中画只需改这里。
        // 只取导航栏（底部 + 横屏侧边）。状态栏与挖孔**不参与** —— 见 navBarInsets 的 KDoc。
        val nav = navBarInsets()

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
            navBarBottomPx = nav[2],
            navBarLeftPx = nav[0],
            navBarRightPx = nav[1],
        )

        if (result.y != params.y || result.x != params.x) {
            params.y = result.y
            params.x = result.x
            updateLayout()
        }
    }


    /**
     * 横向拖动时窗口至少留在**可见区域**内的 dp 数。
     *
     * ## 为什么从 200px 改成 48dp
     *
     * 修复前是 `MIN_VISIBLE_PX = 200`（像素）。
     * 在 1080p（xxhdpi，density≈3）上 ≈ 66dp，勉强能露出一个按钮；
     * 在 1440p/2K 屏（density≈4）上只剩 50dp —— 而悬浮窗的"锁定"按钮
     * 本身就 28dp 宽 + padding，几乎摸不到。
     *
     * 48dp 是 Material 的最小触摸目标（无障碍下限）。以它为"必须可见"的
     * 下限，保证任何一个按钮都不会完全跑到屏幕外。
     *
     * 用 dp 而不是 px：这是**物理尺寸**需求（手指能点到），
     * 与屏幕像素密度无关。
     */
    /**
     * 只取**系统导航栏**占用的空间（v1.20.7，第十轮任务二）。
     *
     * ## 与已删除的 [旧 realInsets] 的区别
     *
     * 旧实现取 `systemBars() or displayCutout()` 的**四边**，然后把整个"缩过的矩形"
     * 当成物理禁区 —— 于是状态栏与挖孔区都不许进入（v1.19.72~v1.20.2 的 bug）。
     *
     * 这里**只取导航栏**，而且只在本函数返回给 [OverlayBounds.compute] 之后
     * 用于「底部上限」与「横向侧边上限」。**状态栏与挖孔一律不参与。**
     *
     * ## 为什么分开取四边而不是一个 Rect
     *
     * 横屏时导航栏在**左右两侧**（bottom 为 0），竖屏时在**底部**（left/right 为 0）。
     * 若只取 `getInsets(navigationBars).bottom`，横屏就永远是 0，侧边栏完全被忽略 ——
     * 那会让横屏下窗口能拖到侧边手势条底下，右侧按钮点不到。
     *
     * 所以四边都要取，各自交给纯函数处理。
     *
     * ## API < 30
     *
     * 无 `WindowMetrics`，返回全 0（沿用 v1.20.3 的行为：这些设备上
     * 不做导航栏避让，但也不会错误地禁止拖动）。**明确记录为已知限制。**
     */
    private fun navBarInsets(): IntArray {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return intArrayOf(0, 0, 0)
        }
        val v = view ?: return intArrayOf(0, 0, 0)
        return runCatching {
            val i = windowManager.currentWindowMetrics.windowInsets
                .getInsets(WindowInsets.Type.navigationBars())
            intArrayOf(i.left, i.right, i.bottom)
        }.getOrElse {
            // 某些 ROM 在窗口未 attach 时抛异常 —— 退化为"不避让"，
            // 而不是让整个 clamp 失效（那会连顶部拖动都一起坏掉）。
            intArrayOf(0, 0, 0)
        }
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

    // v1.20.3：`realInsets()` 与 `visibleRect()` 已删除。
    //
    // 它们的职责（算"真实可触达矩形"）现在归 [OverlayBounds.compute]，
    // 但**语义已改变**：
    //
    // 旧实现把 insets 当作"物理禁区"——窗口不许进入状态栏/挖孔区。
    // 而本窗口带 FLAG_LAYOUT_NO_LIMITS + LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES，
    // 这两个 flag 的用途恰恰是允许画进那些区域。把她们当禁区，
    // 等于声明了 flag 又不许它生效。
    //
    // 现在 insets 不参与边界计算，边界只由**物理可绘制范围**（bounds）
    // 与"至少留 48dp 可见"决定。这样用户能把歌词放到状态栏那片空白里，
    // 同时窗口永远不会整个跑出屏幕。

    private fun screenHeightPx(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.height()
        } else {
            val point = Point()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealSize(point)
            point.y
        }

    private fun screenWidthPx(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.width()
        } else {
            val point = Point()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealSize(point)
            point.x
        }

    private fun updateLayout() {
        view?.let { runCatching { windowManager.updateViewLayout(it, params) } }
    }
}
