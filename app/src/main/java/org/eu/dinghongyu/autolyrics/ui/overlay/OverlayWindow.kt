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
        composeView.post { clampWithinScreen() }
        composeView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            clampWithinScreen()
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
    private fun clampWithinScreen() {
        val v = view ?: return
        val viewHeight = v.height
        if (viewHeight <= 0) return
        val maxY = (screenHeightPx() - viewHeight).coerceAtLeast(0)
        val clampedY = params.y.coerceIn(0, maxY)
        val screenW = screenWidthPx()
        val clampedX = params.x.coerceIn(-(screenW - MIN_VISIBLE_PX), screenW - MIN_VISIBLE_PX)
        if (clampedY != params.y || clampedX != params.x) {
            params.y = clampedY
            params.x = clampedX
            updateLayout()
        }
    }

    /** 横向拖动时窗口至少留在屏幕内的像素数。 */
    private val MIN_VISIBLE_PX = 200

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
