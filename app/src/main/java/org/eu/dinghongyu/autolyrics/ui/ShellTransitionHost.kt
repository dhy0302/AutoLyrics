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
import androidx.compose.runtime.SideEffect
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
 * 覆盖层转场外壳（v1.22.3）。
 *
 * # 布局模型
 *
 * 只有一个进度 `controller.sep`，两层按它摆放：
 *
 * ```
 * 上层（滑走的那张）: x = +W · (1-sep)     sep=1 → 0（静止）   sep=0 → +W（离场）
 * 底层（进来的那张）: x = -W · sep         sep=1 → -W（未进）  sep=0 → 0（就位）
 * ```
 *
 * 上层右边缘与底层左边缘恒相接 → 并集恒覆盖整屏 → **数学上不可能露底**。
 * 两层都不做 alpha 动画（双边半透明会让底板透出，前几轮踩过）。
 *
 * z 序：上层 `zIndex = 1f`，底层 `0f`。看到的是「当前页像纸一样被推走、
 * 下面的页被露出来」。`AnimatedContent` 默认相反，那是早期"跳"的根因。
 *
 * # 两条切换路径，只有一条播动画
 *
 * | 来源 | 谁播 | 本组件做什么 |
 * | --- | --- | --- |
 * | 点击导航 | [ShellTransitionController.playEnter] | 先换 `displayed`，再让控制器播 300ms |
 * | 手势提交 | [ShellTransitionController.commit] | **一帧都不播**，只换 `displayed` |
 *
 * 第二条是 v1.22.3 修的核心 bug（用户：「已经回到歌词页了，动画又重复一遍」）。
 *
 * ## 为什么会重播
 *
 * 改前 `commit()` 的收尾是：
 *
 * ```
 * animateTo(0) → onSettled(){ nav.back() } → _sep = 1f → isSettling = false
 * ```
 *
 * 而 `nav.back()` 引起的重组要到**下一帧**才跑。于是：
 *
 * 1. `_sep = 1f` 让**旧页**（此刻它仍是 `displayed`）从 +W 跳回 0 —— 满屏闪回。
 * 2. 下一帧读到的 `isSettling` 已经是 false，被判成"普通点击"，**又播一遍 300ms**。
 *
 * 两步叠加，就是用户看到的现象。
 *
 * ## 现在怎么修
 *
 * - `commit()` 里**不再**复位 `sep`，把它留给本组件在与"换页"同一帧执行。
 * - 用 [ShellTransitionController.consumeHandoff] 这个**一次性标记**告诉本组件
 *   「这次切换的动画已经播完了」。不能用 `isSettling`：它在 `onSettled()`
 *   之后必须立刻翻 false（否则交互锁一直挂着），与本组件读到它的时间
 *   差了一帧，那一帧正好是 bug 的藏身处。
 *
 * # 状态保存（v1.22.3 修的第二个 bug：设置页文字"重新刷新"）
 *
 * ## 改前的错误
 *
 * 存档 key 带了**角色前缀**（`cur:` / `out:`）。同一个设置页在 push 时
 * 是底层（`cur:settings`）、在 pop 时是上层（`out:settings`）——
 * key 一变，`rememberSaveable` 全部作废，页面相当于重建。
 *
 * 叠加 `staggerIn` 用的是 `remember`（不跨重建保留），于是**目录行的错峰入场
 * 从头再播一遍**：字从淡到实、从下往上浮，一行一行来。用户看到的就是
 * 「设置页面的字重新刷新」。
 *
 * ## 现在
 *
 * key = [transitionKey] 本身，只跟页面走、不跟槽位走。页面在哪一层
 * 都不影响它的存档身份，所以移动槽位也能取回状态。
 */
@Composable
internal fun <T> ShellTransitionHost(
    target: T,
    controller: ShellTransitionController,
    modifier: Modifier = Modifier,
    transitionKey: (T) -> String,
    /**
     * 层级深度。
     *
     * ⚠️ 当前**不参与视觉**：两个方向共用同一套位移曲线，
     * 所以 push / pop 的观感一致。保留它是为了留下"方向"这个信息，
     * 将来若要做 iOS 式的方向差异（push 从右、pop 从左）可以直接用，
     * 不必再改调用方。
     */
    depth: (T) -> Int = { 0 },
    /**
     * **手势期间的预览层**。
     *
     * 手指拖动时 `target` 还没变，`displayed` 仍是当前页，
     * 但用户拖开当前页时底下应该露出「返回后将要到的那一层」——
     * 从二级页拖动应看到设置一级页，而不是歌词页。
     *
     * 调用方在手势开始时传 `nav.peekBack()`。
     *
     * ⚠️ 本组件会把它**锁存**到转场彻底结束（`isBusy` 变 false）。
     * 调用方在 `commit()` 之后立刻清空也没关系 —— 改前没有锁存，
     * 调用方一清空底层就空了，露出歌词页底板，用户看到
     * 「已经回到歌词页」然后再看第二遍动画。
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

    /**
     * 锁存的手势预览层。
     *
     * 用 `SideEffect` 写入而不是在组合期直接赋值：组合体应保持纯净，
     * 且它只决定"底层画什么"，晚一帧没有可见差别
     *（手势第一帧 `sep` 仍是 1，底层本来就在 -W 屏外）。
     */
    var latchedPreview by remember { mutableStateOf<T?>(null) }
    SideEffect {
        if (previewTarget != null) latchedPreview = previewTarget
    }

    val stateHolder = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()

    val currentKey = transitionKey(target)

    // 关键：key 只用页面身份，不带角色前缀（见类注释「状态保存」）。
    LaunchedEffect(currentKey) {
        if (isFirst) {
            isFirst = false
            displayed = target
            controller.finishImmediately()
            return@LaunchedEffect
        }

        // ---- 路径一：手势提交（画面已经拖到位，一帧都不播）----
        //
        // ⚠️ 三件事必须在**同一个 effect 体内**同步完成，才会在同一帧生效：
        //    换页 → 清旧层 → 复位 sep。
        //    漏掉任何一件都会闪一帧（旧页闪回 / 新页跑到屏外 / 空白）。
        if (controller.consumeHandoff()) {
            val leaving = outgoing
            outgoing = null
            displayed = target
            // sep 此刻还是 0。只有"当前页"已经变成新页之后再置 1，
            // 新页的 x = +W·(1-1) = 0 才落在原位。
            // 反过来（先置 1 再换页）就会让旧页闪回满屏。
            controller.snapToRest()
            latchedPreview = null
            releaseIfPopped(leaving, target, depth, stateHolder) { transitionKey(it) }
            return@LaunchedEffect
        }

        // ---- 路径二：点击导航（要播动画）----
        val from = displayed
        outgoing = from
        displayed = target

        controller.playEnter(scope) {
            // ⚠️ 这两个写入必须成对：动画结束时 sep = 0，
            // 一旦清掉 outgoing，上层就变成「新页」，此时 sep=0 会把它
            // 摆到 +W（屏外）→ 整屏空白。两者之间没有挂起点，
            // Compose 在同一帧合并应用，所以不存在中间态。
            outgoing = null
            controller.snapToRest()
            // 只有 pop 才清：此时 `from` 已离开栈。
            // push 时 `from` 是父页，仍在栈里，清掉的话返回时
            // 它的 rememberSaveable（滚动位置、展开状态）就没了。
            releaseIfPopped(from, target, depth, stateHolder) { transitionKey(it) }
        }
    }

    // 转场彻底结束后释放锁存的预览层，避免它长期占着一个页面实例。
    LaunchedEffect(controller.isBusy) {
        if (!controller.isBusy) latchedPreview = null
    }

    Box(modifier.fillMaxSize().clipToBounds()) {

        // ---- 底层：正在进入的那一页 ----
        //
        // | 状态 | 上层（滑走） | 底层（进来） |
        // | --- | --- | --- |
        // | 转场中（outgoing != null） | outgoing | **displayed** |
        // | 手势中（outgoing == null） | displayed | **latchedPreview** |
        val topPage: T = outgoing ?: displayed
        val underPage: T? = if (outgoing != null) displayed else latchedPreview

        // 同一个页面不能同时占两个存档 key（SaveableStateHolder 会抛异常），
        // 所以只在两者确实不同时才渲染底层。
        val showUnder = underPage != null && underPage != topPage

        Box(
            Modifier
                .fillMaxSize()
                .zIndex(0f)
                .graphicsLayer {
                    translationX = -size.width * controller.sep
                },
        ) {
            val under = underPage
            if (showUnder && under != null) {
                stateHolder.SaveableStateProvider(transitionKey(under)) {
                    content(under)
                }
            }
        }

        // ---- 上层：当前页（zIndex 更高，永远在上）----
        Box(
            Modifier
                .fillMaxSize()
                .zIndex(1f)
                .graphicsLayer {
                    translationX = size.width * (1f - controller.sep)
                },
        ) {
            stateHolder.SaveableStateProvider(transitionKey(topPage)) {
                content(topPage)
            }
        }

        // ---- 交互屏蔽层 ----
        //
        // 防 v1.19.84 的串页：转场中旧页仍在组合树里可点，用户点右下角
        // 圆钮会打到旧页那一行。判据是"是否忙"而不是固定时长，
        // 天然处理被中断 / 反向 / 连续切换。
        //
        // 只放行「从屏幕边缘起始的滑动」（那正是返回手势本身），其余全消费。
        // 手指按在屏幕边缘往外滑时物理上不可能同时点按钮，所以放行不引入串页。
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
}

/**
 * 判断「离开的页是否已不在栈里」，并据此清掉它的存档（v1.22.3）。
 *
 * 抽成独立函数只为一件事：**让栈语义写在一处**。
 * 手势提交路径与点击路径的清理条件必须完全一致，否则会出现
 * 「点击返回后状态还在、滑动返回后状态没了」这种自相矛盾的行为。
 *
 * ## 判定规则
 *
 * 只有**层级变浅**（pop）时，离开的那页才真正离开栈。
 * push 时它是父页，仍在栈里，清掉的话返回它时
 * `rememberSaveable`（滚动位置、展开状态）就没了 ——
 * 这正是 v1.22.3 之前"设置页文字重新刷新"的另一半成因。
 *
 * @param leaving 正在离开的那一页
 * @param arrived 到达的那一页
 * @param depthOf 层级深度（越小越浅）
 */
private fun <T> releaseIfPopped(
    leaving: T?,
    arrived: T,
    depthOf: (T) -> Int,
    holder: androidx.compose.runtime.saveable.SaveableStateHolder,
    keyOf: (T) -> String,
) {
    if (leaving == null || leaving == arrived) return
    if (depthOf(arrived) < depthOf(leaving)) {
        holder.removeState(keyOf(leaving))
    }
}