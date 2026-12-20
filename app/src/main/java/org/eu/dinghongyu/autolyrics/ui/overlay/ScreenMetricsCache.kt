/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.overlay

/**
 * 屏幕度量的**短时缓存**（v1.19.201，悬浮窗"不跟手"修复之二）。
 *
 * ## 修的是什么
 *
 * `OverlayWindow.clampWithinScreen()` 每帧都要知道「屏幕多大、导航栏多高」，
 * 而修复前这三个值来自**三次独立的** `WindowManager.currentWindowMetrics` 访问：
 *
 * ```kotlin
 * val width  = windowManager.currentWindowMetrics.bounds.width()    // Binder ①
 * val height = windowManager.currentWindowMetrics.bounds.height()   // Binder ②
 * val nav    = windowManager.currentWindowMetrics.windowInsets
 *                  .getInsets(navigationBars())                      // Binder ③
 * ```
 *
 * `currentWindowMetrics` 不是一个本地字段 —— 它要去 `WindowManagerService`
 * 查当前窗口的度量。而 `clampWithinScreen()` 在**拖动的每一帧**都被调用
 *（`moveBy` 的最后一行无条件 `updateLayout()`，而 `moveBy` 是
 * `detectDragGestures` 的逐帧回调）。60~120 fps 下就是
 * **每秒 180~360 次 Binder 往返**，全部发生在主线程 —— 这正是
 * 「拖得动，但不跟手」的第二个来源：手势事件被自己的度量查询堵在同一条线程上。
 *
 * ## 为什么可以缓存
 *
 * 屏幕尺寸与导航栏高度在一"帧"内绝不可能变化。真正会变的时机只有：
 * 旋转、分屏/自由窗口尺寸调整、导航栏模式切换 —— 这些都不是逐帧事件。
 *
 * ## 为什么还要 TTL
 *
 * 出于两个"光靠失效信号会漏"的场景：
 *
 * 1. **导航栏自动隐藏**（手势导航下从底部上划）：insets 会变，但**不产生**
 *    布局变化、也不一定产生配置变更。缓存永不失效的话，导航栏收起后
 *    我们仍按"有导航栏"避让，窗口上限偏保守（不致命，但不对）。
 * 2. 某些 ROM 的 `currentWindowMetrics` 在窗口 attach 完成前返回旧值，
 *    我们在那个时机读过一次就会把错值锁死。
 *
 * TTL 让"最坏情况"从"永久错"变成"最多错 [ttlMs] 毫秒"。取 500ms：
 * 一次典型拖动（0.5~2 秒）只需 1~4 次查询而不是上百次，
 * 而 500ms 的陈旧度在"屏幕尺寸"这个量级上不可能被用户察觉。
 *
 * ## 为什么单独成类
 *
 * 缓存逻辑的价值全在"什么时候**不该**重新查" —— 这类判断最容易在
 * 重构时被写成"每次都查"（看起来更安全），而那样就把本类要解决的问题
 * 整个还原了。独立成纯类后用 JVM 单测锁住：给 N 次查询，provider
 * 只能被调用预期次数。**没有这个测试，这次修复等于没有保护。**
 *
 * @param ttlMs 缓存有效期（毫秒）。见上面第 2 点。
 */
internal class ScreenMetricsCache(private val ttlMs: Long) {

    /**
     * 度量快照。
     *
     * 字段与 `OverlayBounds.compute` 的入参一一对应，
     * 免得在调用点做二次映射（那会是又一次"改一处漏一处"的机会）。
     */
    data class Metrics(
        val width: Int,
        val height: Int,
        val navBarLeft: Int,
        val navBarRight: Int,
        val navBarBottom: Int,
    )

    private var cached: Metrics? = null
    private var cachedAtMs: Long = 0

    /**
     * 取度量，必要时才真正查询。
     *
     * @param nowMs 当前时刻（调用方传 `SystemClock.uptimeMillis()`）。
     *   显式传入而不是内部读时钟，是为了让单测完全确定 —— 否则测试要么
     *   `sleep`（慢且不稳），要么无法覆盖"刚好过期"的边界。
     * @param load 真正去查 WindowManager 的委托。**返回 null 表示度量尚未就绪**
     *   （窗口还没 attach，部分 ROM 会抛异常或被我们兜成 null）。此时不缓存，
     *   下次调用会重试 —— 否则一个"就绪前的空值"会被缓存 500ms。
     * @return 缓存值或新查询值；`load` 返回 null 且无缓存时返回 null。
     */
    fun get(nowMs: Long, load: () -> Metrics?): Metrics? {
        val hit = cached
        if (hit != null && nowMs - cachedAtMs < ttlMs) return hit

        val fresh = load() ?: return hit   // 查询失败 → 退回旧值（可空），不污染缓存
        cached = fresh
        cachedAtMs = nowMs
        return fresh
    }

    /**
     * 显式失效。
     *
     * 在 [OverlayWindow.show] 时调用一次：新窗口刚 attach，度量可能已经变了
     *（上一个窗口被移除期间转了屏），不能让上一轮的缓存跨窗口生效。
     */
    fun invalidate() {
        cached = null
    }
}