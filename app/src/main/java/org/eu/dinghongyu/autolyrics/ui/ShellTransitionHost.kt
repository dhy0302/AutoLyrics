/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.zIndex
import org.eu.dinghongyu.autolyrics.ui.theme.StyleTokens

/**
 * 覆盖层转场外壳（v1.22.0 **完全重写**，不再使用 `AnimatedContent`）。
 *
 * # 为什么放弃 `AnimatedContent`
 *
 * 前几轮都在它内部调参数，始终拿不到稳定观感。原因是它有三个
 * **无法从外部控制的黑盒行为**：
 *
 * | 黑盒 | 后果 |
 * | --- | --- |
 * | `SizeTransform`（默认 spring + 容器裁剪） | 容器变尺寸时会额外裁剪，与位移叠加 |
 * | z 序只能指定 **target 一侧**（`targetContentZIndex`） | 无法精确表达「旧页在上」这个必要关系 |
 * | 内容默认 TopStart 对齐 + 容器裁剪 | 两层坐标系不是简单的「各占一整屏」 |
 *
 * 更根本的是：它把「谁在动、动多少」交给一条隐式 transition，
 * 我们只能间接影响。要做「旧页整屏滑走、新页从整屏外进来、
 * 两层都不透明」这种明确结构，**手写更简单也更可控**。
 *
 * # 现在的模型
 *
 * 只有一个进度 `p`（0→1），两层各自按公式定位：
 *
 * ```
 * 旧页: x = p·W          (从 0 滑到 +W，整屏右移离开)
 * 新页: x = -W + p·W     (从 -W 滑到 0，从左侧整屏进入)
 * ```
 *
 * ## 为什么这样不可能露底
 *
 * 旧页占 `[p·W, p·W + W]`，新页占 `[-W + p·W, p·W]`。
 * 新页的右边缘**恰好等于**旧页的左边缘 `p·W` ——
 * 两者无缝相接，并集恒覆盖整屏。
 *
 * 数学上不存在任何缝隙，所以不可能露出底下的歌词页。
 *
 * 另外两层**都不做 alpha 动画**。这是前几轮反复踩的坑：
 * 两边同时半透明时合成遮盖率只有 `1-(1-0.5)² = 0.75`，
 * 底下常驻的歌词页会透出 25%。
 *
 * ## z 序（这是「跳」的真正来源）
 *
 * 旧页 `zIndex = 1f`，新页 `zIndex = 0f` —— **旧页永远在上**。
 *
 * 返回时看到的是「一级页在下面被露出来、二级页像纸一样被推走」。
 * `AnimatedContent` 的默认行为正好相反（入场内容在最上层），
 * 那会让新页从旧页底下钻出来 —— 这是之前怎么调都不对的根因。
 *
 * # 交互锁
 *
 * 转场期间必须屏蔽点击，否则会点到旧页那一行（v1.19.84 的串页 bug）。
 * 判据不再依赖 `transition.isRunning`（已经没有 transition），
 * 改为自己维护的 `isAnimating`。
 *
 * 但放行「从屏幕边缘起始的滑动」，让用户能在动画中途重新抓住手势
 * （可打断）。判据见 [ShellEdgePass]。
 */
@Composable
internal fun <T> ShellTransitionHost(
    target: T,
    modifier: Modifier = Modifier,
    transitionKey: (T) -> String,
    /**
     * 层级深度：越大越"里面"。
     *
     * 当前两个方向的位移公式相同（都是整屏推拉），所以它暂未参与渲染。
     * 保留是因为 MainActivity 已在传，且将来若要给返回换一种缓动
     *（例如 iOS 那种「入页只走半屏」）时需要它来判定方向。
     */
    depth: (T) -> Int = { 0 },
    /** 测试用：屏蔽层的语义标记。 */
    blockerTestTag: String = "transition_blocker",
    /**
     * 瞬时切换：手势提交后用。
     *
     * 此时画面已经被手势拖到「新页完全就位」的位置，
     * 再播一遍 300ms 动画就是重复且卡顿。直接切过去，肉眼不可见。
     */
    instant: Boolean = false,
    content: @Composable (T) -> Unit,
) {
    // ============ 状态 ============

    /**
     * **当前正在显示的那一层**。
     *
     * 它不是 `target` 的别名 —— 正是这两者的差异让我们能知道
     * "谁该成为即将离开的旧页"。
     *
     * 时序：`target` 变了 → `displayed`（旧值）成为 outgoing →
     * `displayed` 更新为新 target → 播动画 → 清理 outgoing。
     */
    var displayed by remember { mutableStateOf(target) }

    /** 正在离开的那一层；null = 没有进行中的转场。 */
    var outgoing by remember { mutableStateOf<T?>(null) }

    /** 转场进度：0 = 旧页就位，1 = 新页就位。 */
    val progress = remember { Animatable(0f) }

    /** 交互锁判据（不再依赖 AnimatedContent 的 transition）。 */
    var isAnimating by remember { mutableStateOf(false) }

    /** 首次组合不需要动画。 */
    var isFirst by remember { mutableStateOf(true) }

    /**
     * 保存两层各自的状态（滚动位置、展开状态、输入框草稿）。
     *
     * ⚠️ 必须在 `LaunchedEffect` 之前声明 —— effect 里要调 `removeState`。
     * Kotlin 的局部变量有顺序要求，写在后面会编译失败。
     */
    val stateHolder = rememberSaveableStateHolder()

    // ⚠️ `instant` 必须用 rememberUpdatedState 包一层。
    //
    // 原因：`LaunchedEffect(currentKey)` 的 key 只有 currentKey，
    // 所以 `instant` 的值在 effect **启动那一刻**被捕获。
    // 而手势提交的真实时序是：
    //   1. 手势进度收敛到 1
    //   2. onSettled() 里调 nav.back() → target 变 → 本 effect 重启
    //   3. 同一帧里 isSettling 仍是 true
    // 如果 effect 重启时读到的 instant 是旧值（false），就会播一遍
    // 多余的 300ms 动画 —— 而画面早已被手势拖到位，看起来是"又动了一次"。
    //
    // rememberUpdatedState 保证 effect 内部读到的 always 是最新值。
    val instantNow by rememberUpdatedState(instant)

    val currentKey = transitionKey(target)

    // ============ 启动转场 ============
    //
    // 依赖 currentKey：只要目标的内容身份变了就触发。
    // 用 key 而不是 target 本身，是为了让「同类型不同参数」的切换
    //（如 Sub(ABOUT) → Sub(LAB)）也能被识别为一次转场。
    LaunchedEffect(currentKey) {
        // 首次组合：直接把新页放到位，不播动画
        if (isFirst) {
            isFirst = false
            displayed = target
            progress.snapTo(1f)
            return@LaunchedEffect
        }

        // 手势提交：画面已到位，直接切
        if (instantNow) {
            outgoing = null
            displayed = target
            progress.snapTo(1f)
            isAnimating = false
            return@LaunchedEffect
        }

        // 常规转场：旧页 → outgoing，新页 → displayed
        val from = displayed
        val fromKey = transitionKey(from)
        outgoing = from
        displayed = target
        isAnimating = true
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = StyleTokens.PAGE_TRANSITION_MS,
                easing = StyleTokens.PageEase,
            ),
        )
        outgoing = null
        isAnimating = false
        // ⚠️ 旧页已从树上移除，必须清掉它的 saveable state。
        // 不清的话每次转场都会在 holder 里留一份快照（长会话中持续增长）。
        stateHolder.removeState("out:$fromKey")
    }

    // ============ 渲染 ============

    Box(modifier.fillMaxSize().clipToBounds()) {

        // ---- 底层：新页（先画，zIndex 低） ----
        Box(
            Modifier
                .fillMaxSize()
                .zIndex(0f)
                .graphicsLayer {
                    // p=0 时在 -width（屏幕左外侧），p=1 时归位到 0
                    translationX = -size.width * (1f - progress.value)
                },
        ) {
            stateHolder.SaveableStateProvider("cur:$currentKey") {
                content(displayed)
            }
        }

        // ---- 上层：旧页（后画 + zIndex 高，永远在上） ----
        val leaving = outgoing
        if (leaving != null) {
            // 旧页的 key 用**它自己的** transitionKey，不是 currentKey ——
            // 否则两层的 state 会互相覆盖（都用同一个 key）。
            val leavingKey = transitionKey(leaving)
            Box(
                Modifier
                    .fillMaxSize()
                    .zIndex(1f)
                    .graphicsLayer {
                        // p=0 时在 0，p=1 时移到 +width（屏幕右外侧）
                        translationX = size.width * progress.value
                    },
            ) {
                stateHolder.SaveableStateProvider("out:$leavingKey") {
                    content(leaving)
                }
            }
        }

        // ---- 全屏交互屏蔽层 ----
        if (isAnimating) {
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

                                // ⚠️ 手势结束必须复位，否则第二次手势会沿用
                                // 第一次的结论（表现为之后所有点击都被放行 = 串页）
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

                                // 边缘滑动放行（可打断）；其余全消费（防串页）
                                if (passThrough) continue
                                event.changes.forEach { it.consume() }
                            }
                        }
                    },
            )
        }
    }

    // `depth` 目前不参与渲染（两个方向公式相同）。
    // 显式引用一次，避免"未使用参数"的误解 —— 它是给将来留的接口。
    @Suppress("UNUSED_EXPRESSION")
    depth
}