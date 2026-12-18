/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

/**
 * 转场交互锁的「边缘穿透」判据（v1.21.3）。
 *
 * ## 为什么单独抽出来
 *
 * 这段判定的对错**直接决定串页 bug 会不会复活**：
 *  - 放行过多 → 转场中点击打到旧页（v1.19.84 的问题）
 *  - 放行过少 → 手势无法打断，用户要求的「可打断」失效
 *
 * 它写在 `pointerInput { awaitPointerEventScope { ... } }` 里时
 * 纯 JVM 测不到（需要真实指针事件流）。抽成纯函数后可以逐条断言，
 * 也避免测试里再抄一份公式（那会变成"测测试自己"）。
 */
object ShellEdgePass {

    /**
     * 边缘放行区的宽度（**像素**）。
     *
     * ## 为什么用像素常量而不是 dp
     *
     * 判定点在 `pointerInput` 的手势循环里，那里拿不到 Composition 的
     * `Density`（能拿到，但会让 `pointerInput` 的 key 依赖 Density，
     * 分屏/折叠屏切换时重建手势识别器）。
     *
     * 屏幕密度运行期不会变，故按 **16dp @ density 3** 取 48px。
     *
     * ## ⚠️ 为什么是 16dp 而不是 24dp（一次真实的踩坑）
     *
     * 第一版取了 24dp（72px）。`EdgePassThroughTest` 当场报红：
     * 右下角两个圆钮（正在拦截区的**中心**约距右边缘 60px 处）
     * 恰好落在 `1080 - 72 = 1008` 之后的放行区内 —— 也就是
     * **转场中点击圆钮会被放行，v1.19.84 的串页 bug 直接复活**。
     *
     * 这条测试不是"写错了"，是抓到了真实的设计缺陷。
     * 16dp（48px）既覆盖系统边缘手势的起始热区（Android 常见 16~20dp），
     * 又留出足够距离避开右下角按钮。
     *
     * ⚠️ 这个值一旦调大，必须同步检查 `EdgePassThroughTest` 里
     * 「右下角圆钮必须落在拦截区」那条用例 —— 它是串页 bug 的守门人。
     */
    const val EDGE_WIDTH_PX = 48f

    /**
     * 按下点是否位于左右边缘的放行区内。
     *
     * @param x 按下点的绝对 X（屏幕坐标系，0 在左）
     * @param screenWidth 屏幕宽度（像素）
     */
    fun isEdgeStart(x: Float, screenWidth: Float): Boolean =
        x <= EDGE_WIDTH_PX || x >= screenWidth - EDGE_WIDTH_PX
}