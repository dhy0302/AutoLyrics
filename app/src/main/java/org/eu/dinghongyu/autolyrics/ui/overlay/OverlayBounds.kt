/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.overlay

/**
 * 悬浮窗的边界计算（**纯函数**，v1.20.3 第八轮 E-2）。
 *
 * ## 为什么抽出来
 *
 * `OverlayWindow.clampWithinScreen()` 混了三件事：取 WindowManager 度量、
 * 算边界、提交布局。而边界计算本身是**纯数学**，却因为和 WindowManager
 * 绑在一起而**零测试覆盖** —— 悬浮窗"拖不上去"这个 bug 就落在这个洞里，
 * 用户截图替我们做了真机测试。
 *
 * 现在边界部分独立成纯函数，可以用参数化单测覆盖挖孔/横屏/分屏/
 * 不同 density/API 回退等场景。
 *
 * ## 修复的核心：纵向与横向必须用**同一套**语义
 *
 * 修复前（v1.19.72 那轮引入）：
 *
 * ```kotlin
 * // 纵向：要求整窗落在安全区，下限是状态栏下沿
 * val maxY = (visible.bottom - viewHeight).coerceAtLeast(visible.top)
 * val clampedY = params.y.coerceIn(visible.top, maxY)
 *
 * // 横向：只要求留 48dp 可点
 * val minX = visible.left - (screenWidth - minVisible)
 * val maxX = visible.right - minVisible
 * ```
 *
 * **同一个函数里，x 按"最小可见量"建模，y 按"完整落在安全区"建模。**
 * 后果是用户看到上方明明有空白（`insets.top` 那一段），却拖不上去。
 *
 * 更关键的是：这个窗口本来就带
 * `FLAG_LAYOUT_NO_LIMITS` + `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES`，
 * **这两个 flag 的用途正是允许画进系统栏与挖孔区**。
 * 把它们当"物理禁区"是把「系统建议避让」误读成了「禁止进入」。
 *
 * 修复后：纵向也用"最小可见量" ——
 * - 下限：`bounds.top - (viewHeight - minVisible)`，即窗口可以往上跑，
 *   但至少留 `minVisible` 还看得见（和横向完全对称）
 * - 上限：`bounds.bottom - minVisible`，同理
 *
 * 于是窗口可以贴着屏幕顶（甚至被拖到顶部只露一部分），
 * 但永远不会"整个跑到屏幕外找不回来"。
 *
 * ## 为什么用 `bounds` 而不是 `visibleRect`
 *
 * `bounds` 是**物理可绘制范围**（窗口能画到哪），`insets` 是**建议避让量**。
 * 前者才是硬约束；后者只该用来保证"别把内容全放进去结果一个按钮都点不到"。
 *
 * `currentWindowMetrics.bounds` 在 API 30+ 恒为 `(0, 0, w, h)`
 *（与 `getRealSize` 的区别：后者在多窗口下会偏移）。本函数仍然接收
 * `boundsLeft/Top` 是为了：
 * 1. 单测能覆盖"非零原点"（未来若改成多窗口/画中画）
 * 2. 让"我们从原点算"这个假设**显式化**，而不是藏在 `Rect(0,0,w,h)` 里
 */
internal object OverlayBounds {

    /**
     * 计算结果。
     *
     * @param x 允许的横向偏移（已 clamp）
     * @param y 允许的纵向偏移（已 clamp）
     */
    data class Result(val x: Int, val y: Int)

    /**
     * 计算悬浮窗允许的位置。
     *
     * @param boundsLeft 物理绘制区的左边界（通常 0）
     * @param boundsTop 物理绘制区的上边界（通常 0）
     * @param boundsRight 物理绘制区的右边界（通常 = 屏宽）
     * @param boundsBottom 物理绘制区的下边界（通常 = 屏高）
     * @param minVisiblePx 至少要有多少像素留在屏幕内（48dp 换算成 px）
     * @param viewWidth 窗口宽度（当前恒为屏宽 MATCH_PARENT）
     * @param viewHeight 窗口高度（WRAP_CONTENT，随字号/行数变化）
     * @param currentX 当前 x
     * @param currentY 当前 y
     */
    fun compute(
        boundsLeft: Int,
        boundsTop: Int,
        boundsRight: Int,
        boundsBottom: Int,
        minVisiblePx: Int,
        viewWidth: Int,
        viewHeight: Int,
        currentX: Int,
        currentY: Int,
        /**
         * 底部系统导航栏高度（v1.20.7，第十轮任务二）。
         *
         * ## 为什么需要它
         *
         * v1.20.3 把边界抽成纯函数时**把 insets 全部丢掉了** —— 于是
         * 工具栏展开后窗口底部可以压到手势导航条上，最下面一排按钮被覆盖。
         * 那是从"把 insets 当物理禁区"（旧错误）摆动到"完全不用 insets"
         * （新错误）。
         *
         * ## 为什么**只**用它，不用 top
         *
         * | Insets | 是否参与 | 理由 |
         * | --- | --- | --- |
         * | `displayCutout`（挖孔） | ❌ 不参与 | 窗口带 `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES`，本就允许画进去 |
         * | `statusBar`（top） | ❌ 不参与 | 用户要能把歌词放上去。把它当下限就是 v1.19.72~v1.20.2 的 bug |
         * | `navigationBar`（bottom） | ✅ **参与** | 手势条/三键导航会**拦截触摸**，压在下面的按钮点不到 |
         * | `navigationBar`（横屏 left/right） | ✅ **参与横向** | 同上，横屏时导航栏在侧边 |
         *
         * 注意这是"**可交互性**"约束，不是"可绘制性"约束 ——
         * 窗口照样能画到导航栏下面，只是不让**必须可点**的部分沉到那里。
         */
        navBarBottomPx: Int = 0,
        /** 横向系统导航栏宽度（横屏侧边栏；竖屏通常为 0）。 */
        navBarLeftPx: Int = 0,
        navBarRightPx: Int = 0,
    ): Result {
        // 退化输入：度量还没就绪时原样返回，不要凭空把窗口挪走。
        if (boundsRight <= boundsLeft || boundsBottom <= boundsTop) {
            return Result(currentX, currentY)
        }
        val minVisible = minVisiblePx.coerceAtLeast(1)

        // ---- 纵向 ----
        //
        // 与横向对称：允许窗口向上/向下越界，但必须留 minVisible 可见。
        //
        // `minY = boundsTop - (viewHeight - minVisible)`：
        //   窗口顶边最多跑到 `-(viewHeight - minVisible)`，
        //   此时窗口底部还差 minVisible 就到 boundsTop —— 即露出 minVisible。
        //
        // `maxY = boundsBottom - minVisible`：
        //   窗口顶边最多到 `boundsBottom - minVisible`，露出 minVisible。
        //
        // 上限再补一个 `coerceAtMost(boundsBottom - viewHeight)` 吗？**不要**。
        // 若窗口比屏幕还高（极端字号），按 `boundsBottom - minVisible` 会把
        // 顶边推到屏幕下方，看起来像"消失了"。所以上限取两者较小值：
        //   - 正常情况：`boundsBottom - viewHeight`（整窗可见，最优）
        //   - 窗口超高时：退化为 `boundsBottom - minVisible`（至少露一点）
        // 底部可交互下沿：扣掉系统导航栏。
        //
        // ⚠️ 只影响**上限**，绝不影响下限 —— 下限仍然允许窗口跑到屏幕顶
        //（含状态栏、挖孔那片区域）。这是本轮修复的核心：两个方向不能又变成两套语义。
        val safeBottom = boundsBottom - navBarBottomPx.coerceAtLeast(0)

        val naturalMaxY = safeBottom - viewHeight
        val maxY = if (viewHeight <= safeBottom - boundsTop) {
            // 窗口装得下 → 整窗落在**可交互区**内是最优上限
            naturalMaxY
        } else {
            // 窗口比可用高度还高 → 只能保证露出 minVisible
            (safeBottom - minVisible).coerceAtLeast(boundsTop)
        }
        val minY = (boundsTop - (viewHeight - minVisible))
            .coerceAtMost(maxY)   // 防止窗口超高时 minY > maxY
        val y = currentY.coerceIn(minY, maxY)

        // ---- 横向 ----
        //
        // 窗口宽度通常 = 屏宽（MATCH_PARENT），任何非零 x 都会让它横移。
        // 允许左右拖，但至少留 minVisible 可见 —— 与纵向同一套语义。
        // 横向同理：右侧扣 navBarRight，左侧从 boundsLeft+navBarLeft 起算。
        //
        // 横屏时手势导航条在侧边 —— 旧实现只扣 bottom，于是横屏下窗口可以
        // 拖到侧边导航栏底下，右侧的「锁定」按钮点不到。
        val safeLeft = boundsLeft + navBarLeftPx.coerceAtLeast(0)
        val safeRight = boundsRight - navBarRightPx.coerceAtLeast(0)

        // 左侧仍然允许大幅越界（只要留 minVisible 可见），与纵向对称
        val minX = safeLeft - (viewWidth - minVisible)
        val maxX = (safeRight - minVisible).coerceAtLeast(minX)
        val x = currentX.coerceIn(minX, maxX)

        return Result(x, y)
    }
}