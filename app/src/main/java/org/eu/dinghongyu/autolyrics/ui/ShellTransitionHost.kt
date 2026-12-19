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
     * ⚠️ **不参与方向判断**（v1.22.4 起方向由 [forward] 显式给出）。
     * 只用于"离开栈的页要不要清状态"这一件事 —— push 时父页仍在栈里，
     * 清掉的话返回它时滚动位置/展开状态就没了。
     */
    depth: (T) -> Int = { 0 },
    /**
     * 本次切换是**前进**（true）还是**返回**（false）。v1.22.4。
     *
     * ## 两条轨迹
     *
     * | | 旧页（被覆盖） | 新页（进来） |
     * | --- | --- | --- |
     * | 前进 | **不动** | 从**右**进来、向左覆盖 |
     * | 返回 | 往**右**退出屏外 | 从**左**浮现 |
     *
     * ## 为什么前进时旧页不能动
     *
     * 这不是审美选择，是硬约束。给旧页加左移视差的话：
     *
     * | 左移量 | sep=0.5 时旧页左边 | 结果 |
     * | --- | --- | --- |
     * | 8%（86px） | `x = -43` | 屏幕最左 43px 露出**歌词页底板** |
     * | 30%（324px） | `x = -162` | 露出 162px |
     *
     * 而新页这时占 `[540, 1620]`，盖不到左侧那片区域 —— 直接露底
     *（旧页是覆盖层、新页还没盖过来，底下就是常驻的歌词页）。
     *
     * ## 为什么不用 [depth] 推方向
     *
     * 层级只有 0/1/2 三档，而实际存在大量**同层级前进**：
     * 「外观 → 显示与交互」「显示与交互 → 歌词页」都是 2→2。
     * 用 depth 会把它们判成返回，播出反方向。
     * 用户定义很直接：跳到另一个页面就是前进，回到上一个页面就是返回。
     *
     * ## 转场开始时会锁定
     *
     * 见内部的 `dirThisRun`。
     */
    forward: Boolean = false,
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

    /**
     * 本次转场的方向，**在启动那一刻锁定**（v1.22.4）。
     *
     * ## 为什么必须锁定而不是直接读 [forward]
     *
     * 转场要持续 300ms，而 [forward] 是可变的 —— 它由 `NavState` 在
     * 每次导航时改写。如果渲染时直接读它：
     *
     * ```
     * t0  点行前进，push 动画开始跑
     * t1  （中途）用户按了返回 → back() 把 forward 置 false
     * t2  渲染读到 false → 正在跑的前进动画【突然换成返回轨迹】
     * ```
     *
     * 那会让页面在动画中途反向弹出去。所以方向必须像 `sep` 一样，
     * 在启动时定死，之后不再变。
     *
     * ## ⚠️ v1.22.5：空闲时必须跟随 [forward]，不能留着上次的值
     *
     * 这是「返回全程没有动画」的根因。
     *
     * 手势返回**不会改变 `target`**（`displayed` 原地不动，只是拖开），
     * 所以 `LaunchedEffect(currentKey)` 在这条路径上**根本不跑**，
     * 没有任何地方会重置 [dirThisRun]。
     *
     * 于是一旦上次是前进（`true`），之后的每次手势返回都会沿用前进公式：
     *
     * | 层 | 前进公式 | 结果 |
     * | --- | --- | --- |
     * | 被覆盖的当前页 | 恒 0 | **完全不动** |
     * | 移动的预览页 | `+W·sep` | 被压在下面、且在屏幕外 |
     *
     * 屏幕上什么都没发生 —— 手势拖了半天看不到任何变化，
     * 松手后才硬切到上一页。
     *
     * 修法：**静止态（没有转场在跑）时持续跟随 [forward]**。
     * 手势返回前 `NavState` 还没置 false（back() 要等松手才调），
     * 所以光靠跟随还不够 —— 手势开始时还要显式置 false，
     * 见 [ShellTransitionController.beginGesture] 的 `onGestureBegin` 回调。
     */
    var dirThisRun by remember { mutableStateOf(forward) }

    // 静止态跟随外部方向，保证下一次启动用的是最新值。
    // `SideEffect` 每帧重组都跑，但只在非转场期写入，代价可忽略。
    SideEffect {
        if (!controller.isBusy) dirThisRun = forward
    }

    val stateHolder = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()

    val currentKey = transitionKey(target)

    // 关键：key 只用页面身份，不带角色前缀（见类注释「状态保存」）。
    LaunchedEffect(currentKey) {
        if (isFirst) {
            isFirst = false
            displayed = target
            // 首次组合不播动画，方向也无所谓；设成当前值只是保持一致。
            dirThisRun = forward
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
            // ⚠️ **手势分支必须复位 sep=1**（v1.22.7）。
            //
            // 两个分支对静止态的 `sep` 要求**相反**，因为主槽身份不同：
            //
            // | 分支 | 主槽装 | 公式 | 静止要求 |
            // | --- | --- | --- | --- |
            // | 点击 | 进入页 | `-W·sep` | sep=**0** |
            // | 手势 | 离开页 | `+W·(1-sep)` | sep=**1** |
            //
            // 手势提交后 `displayed` 换成上一级，主槽公式变成
            // `x = +W·(1-sep)`；此刻 sep 还是 0，会给 `+W`
            // —— 刚切过来的页面被推到屏幕右侧外，整屏空白。
            //
            // 点击分支不动 sep 的原因见 `playEnter` 收尾处的说明：
            // 那里不动才是对的，动了反而闪旧页。
            controller.snapToRest()
            latchedPreview = null
            // 手势一定代表"往回走"。这里显式写 false，而不是沿用
            // `forward` —— 因为调用方可能在 commit 之后、这个 effect
            // 跑之前又改了什么，显式声明最稳。
            dirThisRun = false
            releaseIfPopped(leaving, target, depth, stateHolder) { transitionKey(it) }
            return@LaunchedEffect
        }

        // ---- 路径二：点击导航（要播动画）----
        //
        // ⭐ 方向在这里锁定，之后整段动画都用它。
        // 不能在渲染时直接读 `forward`：转场 300ms 内用户可能又按返回，
        // 那会让正在跑的前进动画突然反向（见 `dirThisRun` 的说明）。
        dirThisRun = forward

        val from = displayed
        outgoing = from
        displayed = target

        controller.playEnter(scope) {
            // ⚠️ **只清 outgoing，不要动 `sep`**（v1.22.7）。
            //
            // 改前这里还调了 `snapToRest()`（把 sep 复位成 1）。
            // 那会造成一帧"旧页闪回"：
            //
            // ```
            // 收尾帧：composition 仍是 main=新页 / overlay=旧页
            //        但 sep 已被同步改成 1
            //        返回公式下 overlay 的 x = W·(1-1) = 0
            //        ⇒ 旧页跳回屏幕正中、盖满全屏，闪一下
            // 下一帧：composition 清空 overlay，才恢复
            // ```
            //
            // 这就是用户报的「已经完整显示了，又闪一下」。
            //
            // 现在 sep 留在 0，静止态的公式本来就正确：
            //   main(新页) x = -W·0 = 0      在 0 位 ✓
            //   overlay 已为空               不渲染 ✓
            // 于是收尾帧与动画末帧**像素完全一致**，清理不可见。
            //
            // 下一次转场开始时 `playEnter` 会 `_sep = 1f` 重置起点，
            // 不需要在这里提前复位。
            outgoing = null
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

        // ---- 两层的身份 ----
        //
        // | 状态 | 上层 | 底层 |
        // | --- | --- | --- |
        // | 转场中（outgoing != null） | outgoing（被覆盖的旧页） | displayed（进来的新页） |
        // | 手势中（outgoing == null） | displayed（当前页） | latchedPreview（将出现的层） |
        //
        // ⚠️ 方向不同，**z 序必须跟着换**：
        //
        // | 方向 | 谁盖谁 | 原因 |
        // | --- | --- | --- |
        // | 返回 | 旧页在上 | 旧页往右滑走，露出下面的新页 |
        // | 前进 | **新页在上** | 新页从右盖上来，压住不动的旧页 |
        //
        // 前进时若仍让旧页在上：sep=0.5 时新页占 [540,1620]、
        // 旧页占 [0,1080]，重叠区 [540,1080] 里 zIndex 高的旧页赢
        // ⇒ 新页可见部分只剩 [1080,1620]，**全在屏幕外**，屏幕一片空。
        /**
         * 实际用于渲染的方向（v1.22.5）。
         *
         * ## 为什么不直接用 [dirThisRun]
         *
         * `dirThisRun` 靠 `SideEffect` / `LaunchedEffect` 更新，都在**组合
         * 完成之后**才跑；而手势第一帧拖动就要用正确方向，依赖 effect
         * 时序会留一帧用错值的窗口。
         *
         * ## 为什么"手势 = 返回"这一条不够
         *
         * 手势返回**不改 `target`**，`LaunchedEffect(currentKey)` 不跑，
         * `dirThisRun` 会一直留着上次的值。上次若是前进（true），
         * 就会套用前进公式：被覆盖的页面恒不动、移动页压在下面 ——
         * **屏幕上完全看不到动画**。这是「返回没有动画」的根因。
         *
         * ## 判定必须看 `outgoing`
         *
         * 手势拖动期间 `outgoing` 为 null，方向必须是返回；
         * 一旦目标切换、转场开始跑，方向用本次锁定的 [dirThisRun]。
         */
        val gestureLive = controller.isGestureDriven && outgoing == null
        val effectiveForward = if (gestureLive) false else dirThisRun

        // 有没有第二层在跑（决定要不要平移）
        val transitionLive = outgoing != null || latchedPreview != null

        // ---- 结构：页面**永不换槽**（v1.22.6）----
        //
        // ## 为什么必须这样（"字刷新 + 白屏一闪"的根因）
        //
        // v1.22.3~v1.22.5 把页面按 `outgoing != null` 在两个固定 Box
        // 之间来回搬：
        //
        // ```
        // 静止     A 空       B 一级页
        // 返回中   A 一级页   B 二级页      <- 一级页搬到 A
        // 结束后   A 空       B 一级页      <- 又搬回 B
        // ```
        //
        // Compose 对这两个位置是**两棵独立子树**，而一帧内的顺序是
        // **先 compose 新位置、后 dispose 旧位置**。于是：
        //
        // 1. 新位置的 `SaveableStateProvider` 去 holder 里读
        //    → 旧位置还没 dispose、状态还没写回 → **读不到**
        // 2. `rememberSaveable` 回到初值 → 错峰入场从头播（**字刷新**）
        // 3. 新子树此刻还没有内容 → **白屏闪一下**，下一帧才画出来
        //
        // 这解释了"加了 rememberSaveable 还是刷新"：状态没丢，
        // 是**读的时机早于写**。唯一解法是让页面别搬家。
        //
        // ## 现在的做法
        //
        // | 槽位 | 永远装 |
        // | --- | --- |
        // | 主槽（先声明，底层） | `displayed` |
        // | 副槽（后声明，覆盖层） | `outgoing` / `latchedPreview` |
        //
        // `displayed` 换值时只是**换内容**，位置不变、子树不重建。
        // 于是"留下的那页"零次销毁 —— 字不刷新、不闪白。
        //
        // z 序用各自的 `zIndex` 表达 —— **只改绘制顺序，不动组合结构**，
        // 所以不会触发重建。

        // 主槽在上？前进时新页（主槽）盖住旧页；其余情况副槽在上。
        val mainOnTop = effectiveForward && outgoing != null

        // 副槽的内容：点击转场时是离开的页，手势时是预览的页
        val overlayContent: T? = outgoing ?: latchedPreview
        // 同一页面不能同时占两个存档 key（SaveableStateHolder 会抛异常）
        val showOverlay = overlayContent != null && overlayContent != displayed

        // ---- 位移 ----
        //
        // ⚠️ 必须先想清"这个槽装的是进入页还是离开页"，
        // 因为**手势路径与点击路径的身份是对调的**：
        //
        // | 路径 | 主槽(displayed) | 副槽(overlay) |
        // | --- | --- | --- |
        // | 点击前进 | 进入页（从右盖入） | 离开页（被覆盖，不动） |
        // | 点击返回 | 进入页（从左浮现） | 离开页（往右退出） |
        // | 手势返回 | **离开页（往右退出）** | **进入页（从左浮现）** |
        //
        // 手势时 `displayed` 是被拖动的当前页（离开方），
        // `latchedPreview` 是它下面的上一级（进入方）—— 身份正好反过来。
        //
        // 公式（`W` = 屏宽，`sep` 1→0）：
        //
        // | 角色 | 公式 | sep=1 | sep=0 |
        // | --- | --- | --- | --- |
        // | 进入页·前进 | `+W·sep` | +W（右外） | 0（就位） |
        // | 进入页·返回 | `-W·sep` | -W（左外） | 0（就位） |
        // | 离开页·前进 | `0` | 0 | 0（不动） |
        // | 离开页·返回 | `+W·(1-sep)` | 0（就位） | +W（右外） |
        //
        // 静止态（`!transitionLive`）一律 0。
        //
        // 前进的进入页公式在 `sep=1` 会给 `+W`（屏幕外），而静止态
        // 必须落在 0 —— 所以静止时不能走公式，只能强制归零。
        //
        // 这一条同时挡住了"收尾帧 sep 被改坏"的整类问题：
        // 只要 overlay 已清空，静态判定就不再相信 sep。

        // ---- 副槽：overlay ----
        Box(
            Modifier
                .fillMaxSize()
                .zIndex(if (mainOnTop) 0f else 1f)
                .graphicsLayer {
                    translationX = when {
                        !transitionLive -> 0f
                        // 手势：副槽 = 进入页，从左侧浮现
                        gestureLive -> -size.width * controller.sep
                        // 点击前进：副槽 = 离开页，不动
                        effectiveForward -> 0f
                        // 点击返回：副槽 = 离开页，往右退出
                        else -> size.width * (1f - controller.sep)
                    }
                },
        ) {
            val over = overlayContent
            if (showOverlay && over != null) {
                stateHolder.SaveableStateProvider(transitionKey(over)) {
                    content(over)
                }
            }
        }

        // ---- 主槽：displayed（位置固定，永不搬动）----
        Box(
            Modifier
                .fillMaxSize()
                .zIndex(if (mainOnTop) 1f else 0f)
                .graphicsLayer {
                    translationX = when {
                        !transitionLive -> 0f
                        // 手势：主槽 = 离开页，往右退出
                        gestureLive -> size.width * (1f - controller.sep)
                        // 点击前进：主槽 = 进入页，从右侧进来
                        effectiveForward -> size.width * controller.sep
                        // 点击返回：主槽 = 进入页，从左侧浮现
                        else -> -size.width * controller.sep
                    }
                },
        ) {
            stateHolder.SaveableStateProvider(transitionKey(displayed)) {
                content(displayed)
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