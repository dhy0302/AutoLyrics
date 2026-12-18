/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.zIndex

/**
 * 覆盖层转场外壳（v1.22.1 **完全重写**）。
 *
 * # 这次重写和上次的区别
 *
 * 上一次我换掉了 `AnimatedContent`，但**没有统一进度来源** ——
 * 手势仍由 `MainActivity` 里的 `predictiveBackLayer` 驱动，
 * 转场由本组件内部的 `Animatable` 驱动，两套各推一次：
 *
 * ```
 * 手势：content 内部被推 d·W
 * 转场：外层又被推 (1-p)·W
 * ⇒ 位移翻倍、相位不同，怎么调都不对
 * ```
 *
 * 现在**只有一个 [ShellTransitionController.sep]**，手势和动画都写它。
 * 本组件只负责「按 sep 摆放两层」，不再自己算任何动画。
 *
 * # 布局模型
 *
 * ```
 * 当前页: x = +W · (1-sep)     sep=1 → 0（静止）    sep=0 → +W（离场）
 * 新页  : x = -W · sep         sep=1 → -W（未进）   sep=0 → 0（就位）
 * ```
 *
 * 新页右边缘 `-W·sep + W` 恒等于当前页左边缘 `W·(1-sep)` → **无缝相接**，
 * 并集恒覆盖整屏 → 数学上不可能露出底下的歌词页。
 *
 * 两层都不做 alpha 动画（双边半透明会让底板透出，前几轮踩过）。
 *
 * # z 序
 *
 * 当前页（正在离开的那张）`zIndex = 1f` 在上，新页 `0f` 在下。
 * 看到的是「当前页像纸一样被推走、新页在下面被露出来」。
 * `AnimatedContent` 默认相反，那是之前"跳"的根因。
 */
@Composable
internal fun <T> ShellTransitionHost(
    target: T,
    controller: ShellTransitionController,
    modifier: Modifier = Modifier,
    transitionKey: (T) -> String,
    /** 层级深度（保留给将来按方向区分缓动；当前两方向共用一套）。 */
    depth: (T) -> Int = { 0 },
    /**
     * v1.22.1：**手势期间的预览层**。
     *
     * 手指拖动时还没提交，`target` 没变，所以 `displayed` 仍是当前页。
     * 但用户拖开当前页时，底下应该露出「返回后将要到的那一层」——
     * 从二级页拖动应看到设置一级页，而不是歌词页。
     *
     * 调用方在手势开始时传入 `nav.peekBack()`，松手后清空。
     * 为 null 时不做预览（底下就是常驻的歌词页底板）。
     */
    previewTarget: T? = null,
    /** 测试用：屏蔽层的语义标记。 */
    blockerTestTag: String = "transition_blocker",
    content: @Composable (T) -> Unit,
) {
    /** 当前正在显示的那一层。 */
    var displayed by remember { mutableStateOf(target) }
    /** 正在离开的那一层；null = 静止。 */
    var outgoing by remember { mutableStateOf<T?>(null) }
    /** 首次组合不播动画。 */
    var isFirst by remember { mutableStateOf(true) }

    val stateHolder = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()

    val currentKey = transitionKey(target)

    LaunchedEffect(currentKey) {
        if (isFirst) {
            isFirst = false
            displayed = target
            controller.finishImmediately()
            return@LaunchedEffect
        }

        // 手势提交路径：画面已由手势拖到位，直接切（controller 已在 commit 里处理）
        if (controller.isSettling) {
            outgoing = null
            displayed = target
            return@LaunchedEffect
        }

        val from = displayed
        val fromKey = transitionKey(from)
        outgoing = from
        displayed = target

        // 交给控制器播 300ms；结束后清理旧层
        controller.playEnter(scope) {
            outgoing = null
            stateHolder.removeState(OUT_PREFIX + fromKey)
        }
    }

    Box(modifier.fillMaxSize().clipToBounds()) {

        // ---- 底层：正在进入的那一页 ----
        //
        // 两种来源：
        // ⚠️ 两种状态下「谁在底层」是不同的：
        //
        // | 状态 | 上层（滑走） | 底层（进来） |
        // | --- | --- | --- |
        // | 转场中（outgoing != null） | outgoing（旧页） | **displayed（新页）** |
        // | 手势中（outgoing == null） | displayed（当前页） | **previewTarget** |
        //
        // 第一版写成 `under = outgoing ?: previewTarget` —— 转场时底层
        // 取了 outgoing（旧页），于是 displayed（新页）**从未被渲染**，
        // 5 项测试报"找不到 page_B-button"。
        val under: T? = if (outgoing != null) displayed else previewTarget
        val underKey = under?.let { transitionKey(it) }

        Box(
            Modifier
                .fillMaxSize()
                .zIndex(0f)
                .graphicsLayer {
                    // 底层：sep=1 时在 -W（未进），sep=0 时到 0（就位）
                    translationX = -size.width * controller.sep
                },
        ) {
            if (under != null && underKey != null) {
                stateHolder.SaveableStateProvider(CUR_PREFIX + underKey) {
                    content(under)
                }
            }
        }

        // ---- 上层：当前页（zIndex 更高，永远在上） ----
        val top: T = outgoing ?: displayed
        val topKey = if (outgoing != null) transitionKey(top) else currentKey
        Box(
            Modifier
                .fillMaxSize()
                .zIndex(1f)
                .graphicsLayer {
                    // 当前页：sep=1 时在 0（静止），sep=0 时滑到 +W（离场）
                    translationX = size.width * (1f - controller.sep)
                },
        ) {
            stateHolder.SaveableStateProvider(OUT_PREFIX + topKey) {
                content(top)
            }
        }


        // ---- 交互屏蔽层 ----
        if (controller.isBusy) {
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag(blockerTestTag)
                    .clearAndSetSemantics { }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            var passThrough = false
                            var sampled = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: continue

                                // 手势结束必须复位，否则第二次手势沿用旧结论 → 串页
                                if (event.changes.all { !it.pressed }) {
                                    sampled = false
                                    passThrough = false
                                    continue
                                }
                                if (!sampled) {
                                    sampled = true
                                    passThrough = ShellEdgePass.isEdgeStart(
                                        x = change.position.x,
                                        screenWidth = size.width.toFloat(),
                                    )
                                }
                                if (passThrough) continue
                                event.changes.forEach { it.consume() }
                            }
                        }
                    },
            )
        }
    }

    @Suppress("UNUSED_EXPRESSION")
    depth
}

private const val CUR_PREFIX = "cur:"
private const val OUT_PREFIX = "out:"