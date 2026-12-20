/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

/**
 * 转场位移公式（v1.19.194 抽出）。
 *
 * ## 它守的是哪个 bug
 *
 * 用户报：「从设置子页面返回上一级时，动画总是回到歌词页再跳回上一级」。
 *
 * 根因不是动画曲线，而是**两个方向共用了同一套位移**：
 *
 * ```
 * 新页 slideInHorizontally { it }               // 从右侧整屏外进来
 * 旧页 slideOutHorizontally { -(it * 3) / 10 }  // 只往左退 30%
 * ```
 *
 * 这套参数只适合"进入"。用在返回上，p=0.5 时旧页占 `[-150, 850]`、
 * 新页占 `[500, 1500]`，屏幕中段是空的，露出的那截是**歌词页**
 *（`AnimatedContent` 之外的常驻底板）—— 于是"先看见歌词页 → 一级页才滑进来"。
 *
 * ## 为什么只有一个公式
 *
 * 关键洞察：两个方向**不需要**两套公式，只需要一个能表达对称性的参数化。
 *
 * ```
 * 离开页： forward ? 0                      : +W·(1-sep)
 * 进入页： forward ? +W·sep                 : -W·sep
 * ```
 *
 * | 场景 | forward | sep | 离开页 x | 进入页 x |
 * | --- | --- | --- | --- | --- |
 * | 前进中段 | true | 0.5 | 0 | +500（右半屏外） |
 * | 返回中段 | false | 0.5 | +500（右移） | -500（左半屏外） |
 *
 * 两种情况下两页的并集都覆盖 `[0, W]`，不存在缝隙 —— 这就是
 * "任意进度下屏幕每像素都被覆盖"这条不变量的来源。
 *
 * ## 为什么抽成独立对象
 *
 * 公式原先内联在 `ShellTransitionHost` 的 `graphicsLayer {}` lambda 里。
 * 而测试 `ShellTransitionDirectionTest` 自己定义了**四个**函数
 *（`popOldLeft` / `popNewLeft` / `pushOldLeft` / `pushNewLeft`）来复刻 ——
 * 那四个函数与生产的关系是"我以为生产是这样算的"，不是"生产就是这样算的"。
 *
 * 典型的镜像测试：生产把 30% 改成 40%，四个镜像函数一字不改，测试照绿。
 *
 * 现在唯一实现是 [offsetOf]，生产与测试共用。
 */
internal object TransitionGeometry {

    /**
     * 某一页在转场中的水平位移。
     *
     * @param isLeaving 这一页是否是**离开页**（`fromPage`）
     * @param forward 目标变化是否为"前进"（点进另一个页面）
     * @param width 屏宽（px）
     * @param sep 转场进度（**1 = 静止，0 = 完成**；见 `ShellTransitionController` 的长注释）
     * @return 该页的 `translationX`
     *
     * ## sep 的方向为什么是"静止=1"
     *
     * 直觉上"0 表示没有进度"更自然，但这里 1 是静止。v1.22.1 曾把它设成 0，
     * 结果是**没有转场时当前页停在 +W（屏幕外）**，整个界面看不见也点不到 ——
     * 9 项 instrumented 测试当场全红。
     *
     * ## 不变量
     *
     * ```
     * 任意 sep ∈ [0,1]，两页矩形 [x, x+W] 的并集覆盖 [0, W]
     * ```
     *
     * 这条一旦成立，"露出底板"就不可能发生。它比截图比对更可靠。
     */
    fun offsetOf(
        isLeaving: Boolean,
        forward: Boolean,
        width: Float,
        sep: Float,
    ): Float = when {
        // 静止态：两页都归位（sep=1 时下面两式也确实给出 0，这里只是短路）
        isLeaving -> if (forward) 0f else width * (1f - sep)
        else -> if (forward) width * sep else -width * sep
    }

    /**
     * 完整版：带上 `running`（舞台里有没有离开页）短路。
     *
     * ## 为什么需要这个短路
     *
     * 静止时 `sep` 名义上是 `1`，于是：
     *
     * ```
     * 前进 新页 offsetOf(leaving=false, forward=true, sep=1) = +W   ← 屏幕外！
     * ```
     *
     * 也就是说**只要静止态 sep 残留 1，刚就位的新页就会被推出屏幕**，
     * 表现为整屏空白 —— 与 v1.22.1 那次事故完全一致。
     *
     * 生产靠 `if (!running) 0f` 抹平它：没有转场时无论参数如何都归位。
     *
     * ## 为什么单独一个函数
     *
     * `ShellTransitionDirectionMathTest` 守的正是"若这个判据被删掉会怎样"。
     * 它必须能**同时**看到"有短路"和"没短路"两种结果 —— 所以这里的
     * [offsetOf]（无短路）和这个方法（有短路）都要暴露给测试。
     *
     * 若只保留一个，那个测试就只能靠镜像公式来表达其中一个，
     * 又回到了镜像测试。
     *
     * @param running 舞台里是否有离开页（`fromPage != null`）
     */
    fun offsetOfRendered(
        isLeaving: Boolean,
        forward: Boolean,
        width: Float,
        sep: Float,
        running: Boolean,
    ): Float = if (!running) {
        0f
    } else {
        offsetOf(isLeaving, forward, width, sep)
    }

    /**
     * 某一页的 Z 轴层级（v1.19.194 从 `ShellTransitionHost` 抽出）。
     *
     * ## 为什么需要它
     *
     * 两页在转场中重叠，谁盖住谁决定了视觉是否正确：
     *
     * | 方向 | 上层 | 理由 |
     * | --- | --- | --- |
     * | 前进 | 进入页 | 新页从右侧滑入，应当盖住正在被覆盖的旧页 |
     * | 返回 | 离开页 | 旧页向右退出，应当盖住从左侧浮现的上一级 |
     *
     * 搞反的后果不是崩溃，而是**转场期间页面互相穿透**（旧页出现在
     * 新页上层），观感上像闪烁。
     *
     * ## 静止态恒为 0
     *
     * 没有转场时不需要层级概念。返回 0 而不是 1，是因为
     * `zIndex(0f)` 等于不设置 —— 不引入额外的绘制分组。
     */
    fun zOf(isLeaving: Boolean, forward: Boolean, running: Boolean): Float = when {
        !running -> 0f
        isLeaving -> if (forward) 0f else 1f
        else -> if (forward) 1f else 0f
    }

    /**
     * 槽里的这一页**这一帧是否该画**（v1.19.194 从 `ShellTransitionHost` 抽出）。
     *
     * ## 为什么"簿记留着"不等于"该画"
     *
     * 槽位簿记会刻意保留上一任住户（为了下次回来时零重建），但簿记留着
     * 不等于这一帧该渲染它 —— 否则刚离开的页面会一直盖在新页上面。
     *
     * 判据只有一条：**这一页是否属于当前舞台**（目标是它，或正离开它）。
     *
     * ## 碰撞时只让主槽画
     *
     * `SaveableStateHolder` 不允许同一个 key 被两个 Provider 占用，
     * 重复会直接抛异常（崩溃，不是闪）。分配规则本不该产生碰撞，
     * 但真发生时必须是"只画一个"而不是"两个都不画"—— 后者整屏空白。
     *
     * @param isOnStage 该页是否属于当前舞台（`p == toPage || p == fromPage`）
     * @param isPrimary 是否是主槽（碰撞时只有主槽让画）
     * @param slotCollision 两槽是否装了同一页
     */
    fun shows(isOnStage: Boolean, isPrimary: Boolean, slotCollision: Boolean): Boolean {
        if (!isOnStage) return false
        if (slotCollision && !isPrimary) return false
        return true
    }
}