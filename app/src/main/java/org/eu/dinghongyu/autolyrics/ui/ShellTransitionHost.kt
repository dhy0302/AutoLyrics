/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import org.eu.dinghongyu.autolyrics.ui.theme.StyleTokens

/**
 * 覆盖层转场外壳 —— **带转场期间的交互锁**（v1.19.84 导航串页专项）。
 *
 * ## 为什么单独抽成文件
 *
 * 原本这段逻辑内联在 `MainActivity` 里。但"转场期间旧页面不能再接收点击"
 * 这件事**只能靠真实 Compose 交互测试证明**，而 `MainActivity` 依赖
 * MediaSession / 通知监听权限 / 前台服务，instrumented 测试里很难干净启动。
 *
 * 抽出来后：生产代码与测试跑**同一个** [ShellTransitionHost]，
 * 测试只需喂两个假页面进去，就能验证"转场时点击是否被拦"。
 * 这符合任务书第五节"测试必须直接验证生产代码"。
 *
 * ## 修复的核心问题
 *
 * `AnimatedContent` 在转场期间**同时组合新旧两个 content**，两者都是活的
 * composable 树 —— `clickable` / `pointerInput` 全都正常工作。
 * 旧页面只滑出 1/3 屏宽时，仍有大半留在原位置接收点击。
 * 用户点右下角按钮，实际点到的是**旧页面那一行**。
 *
 * 详见 `docs/NAV_TRANSITION_AUDIT.md` 的完整推导。
 *
 * ## 交互锁的三个要点
 *
 * 1. **判据是 Compose 动画系统的事实状态**（[updateTransition] 的 `isRunning`），
 *    不是自维护布尔量 —— 后者在"中断/反向/连续切换"时会失准
 * 2. **屏蔽层放在 AnimatedContent 之后**：Box 中后声明者绘制在上、命中优先
 * 3. **消费 DOWN/MOVE/UP 全序列**：只 `clickable {}` 只拦 tap，拖动会漏
 *
 * 屏蔽层**只消费、不缓存、不回放** —— 转场期间那次点击作废，
 * 不会在动画结束后突然生效。
 *
 * @param target 当前目标态（调用方用 sealed class / data object 均可）
 * @param transitionKey 把 target 映射为"内容身份"字符串。
 *   用于 `AnimatedContent` 的 `contentKey`：防止同类型不同参数的目标
 *   （如 `Sub(ABOUT) → Sub(LAB)`）复用同一槽位导致页面参数读到旧值。
 *   ⚠️ 它**不负责**输入隔离，那是本组件外层屏蔽层的职责。
 * @param content 渲染某个 target 的内容
 */
@Composable
internal fun <T> ShellTransitionHost(
    target: T,
    modifier: Modifier = Modifier,
    transitionKey: (T) -> String,
    /** 测试用：屏蔽层的语义标记，便于断言"动画结束后它不存在"。 */
    blockerTestTag: String = "transition_blocker",
    content: @Composable (T) -> Unit,
) {
    // 转场是否进行中。由独立的一条 Transition 跟踪 target 变化得出。
    //
    // ## 为什么不自己维护布尔量
    //
    // 自维护需要在"动画开始/结束"两个时机各写一次。而：
    //  · 转场被中断（目标中途又变）→ 旧动画的"结束"回调不会来
    //  · 反向返回 → 结束时机与预期不同
    //  · 连续切换 → 多次开始只有一次结束
    // 于是必然出现"动画结束屏蔽层还残留"或"未结束就撤"。
    //
    // ## 为什么用 updateTransition 而不是 AnimatedContent 的 transitionSpec
    //
    // `transitionSpec` 不是 @Composable 作用域，在里面写外部 state
    // 等于在动画规格计算里做副作用（每帧可能执行，且非原子提交）。
    val running = rememberTransitionRunning(target)

    Box(modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = target,
            contentKey = transitionKey,
            transitionSpec = {
                // 全宽滑出（原为 it / 3）。
                //
                // ⚠️ 这**只是视觉配合**，不是串页的修复本身 ——
                // 修复是下面那层屏蔽。但全宽滑出有独立价值：
                // 屏蔽层撤销那一帧旧页已不在可视区，不存在"刚撤就露出半截可点旧页"。
                (slideInHorizontally(StyleTokens.m3eSpringOffset()) { it / 4 } +
                    fadeIn(StyleTokens.m3eSpring())) togetherWith
                    (slideOutHorizontally(StyleTokens.m3eSpringOffset()) { it } +
                        fadeOut(StyleTokens.m3eSpring()))
            },
            label = "shellTransition",
        ) { t ->
            content(t)
        }

        // 全屏交互屏蔽层。必须在 AnimatedContent **之后**声明。
        if (running) {
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag(blockerTestTag)
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                // 消费每一个变化点（DOWN / MOVE / UP / CANCEL 全吃）
                                awaitPointerEvent().changes.forEach { it.consume() }
                            }
                        }
                    },
            )
        }
    }
}

/**
 * 返回 [target] 是否正在转场。
 *
 * ## 为什么必须挂一个**有实际时长**的动画
 *
 * `updateTransition` 只有在内部**有子动画在跑**时 `isRunning` 才为 true。
 * 若只 `updateTransition(target)` 而不 `animate*`，没有任何子动画，
 * `isRunning` 会在目标变化那一帧就回 false —— 屏蔽层等于不存在。
 *
 * 所以这里给一个占位的 `animateFloat`，唯一目的是让 transition 有真实时长。
 *
 * ## 时长与 AnimatedContent 的关系
 *
 * 两条 transition 由同一个 `target` 驱动 → **同时开始**。
 * 结束时机取决于各自 spec，这里用同款 `m3eSpring`，基本吻合。
 *
 * 即使本函数稍早返回 false，那时旧内容也已基本移出；稍晚只是多重屏蔽几十毫秒。
 * **宁可晚撤，不可早撤。**
 */
@Composable
internal fun rememberTransitionRunning(target: Any?): Boolean {
    val transition = updateTransition(targetState = target, label = "shellRunning")
    transition.animateFloat(
        transitionSpec = { StyleTokens.m3eSpring() },
        label = "shellRunningTick",
    ) { if (it == null) 0f else 1f }
    return transition.isRunning
}