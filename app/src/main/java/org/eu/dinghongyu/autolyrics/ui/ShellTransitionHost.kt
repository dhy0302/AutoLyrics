/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import org.eu.dinghongyu.autolyrics.ui.theme.StyleTokens

/**
 * 覆盖层转场外壳 —— 带**转场期间的完整交互锁**。
 *
 * ## 背景：修复的核心问题
 *
 * `AnimatedContent` 转场期间**同时组合新旧两个 content**，两者都是活的
 * composable 树 —— `clickable` / `pointerInput` / 语义动作全都正常工作。
 * 旧页面只滑出 1/3 屏宽时，仍有大半留在原位置接收点击，
 * 用户点右下角按钮，实际点到的是**旧页面那一行**。
 *
 * 完整推导见 `docs/NAV_TRANSITION_AUDIT.md`。
 *
 * ## 交互锁的三个层面（缺一不可）
 *
 * | 层面 | 机制 | 拦住什么 |
 * | --- | --- | --- |
 * | 指针 | `pointerInput` 消费 DOWN/MOVE/UP 全序列 | 手指触摸、滑动 |
 * | **语义** | `clearAndSetSemantics {}`（v1.19.90 新增） | **TalkBack 的 OnClick** |
 * | **时序** | 跟随**真实动画状态**（v1.19.90 重做） | 动画实际运行的那段时间 |
 *
 * ### 语义层面为什么必须补
 *
 * 只做指针是不够的：`SemanticsActions.OnClick` 由无障碍服务直接派发，
 * **不经过指针命中测试**。项目自己的测试注释也写明过
 * 「`performClick()` 走语义动作，会绕过命中测试」——
 * 那意味着屏蔽层挡不住 TalkBack。
 *
 * `clearAndSetSemantics {}` 加在**屏蔽层自己**身上：清空它的语义树
 *（避免无障碍焦点落到一个没有功能的透明层上），
 * 同时它仍占据语义层最上层，于是下面的旧内容不可被语义命中。
 * 转场结束屏蔽层整个不渲染，内容语义**立即完整恢复** —— 不牺牲无障碍。
 *
 * ### 时序层面：v1.19.87 的固定 500ms 为什么不够
 *
 * v1.19.87 用 `LaunchedEffect(target)` + `withFrameNanos` 累计 500ms 近似。
 * 当时是无奈：`AnimatedContent` 内部的 transition 拿不到。
 *
 * 但它有两个后果：
 *
 * 1. **锁死了风格分派**。MIUIX 弹簧（0.75 / `StiffnessMediumLow`）比
 *    M3E（0.8 / 380）更软、更久，实测可超过 500ms。一旦恢复风格分派，
 *    500ms 就会在动画结束前撤掉屏蔽 —— **重新引入串页**。
 * 2. 只能猜。猜短了漏屏蔽，猜长了白锁界面。
 *
 * ## 现在：两条路径共用**同一条** Transition
 *
 * 关键 API 是 `Transition<T>.AnimatedContent(...)` —— `AnimatedContent`
 * 的**扩展函数**重载，接受调用方提供的 Transition，而不是自己内部新建。
 *
 * ```kotlin
 * val transition = updateTransition(target, label = "shell")
 * transition.AnimatedContent(transitionSpec = { ... }) { content(it) }
 * if (transition.isRunning) { 屏蔽层 }
 * ```
 *
 * 于是"动画结束"与"撤屏蔽层"是**同一个事实**，不存在时长对不齐的窗口，
 * 也不再有 `TRANSITION_BLOCK_MS` 这类需要维护的魔数。
 *
 * ### 为什么仍然保留一条占位子动画
 *
 * `Transition.isRunning` 只有在**它自己有子动画在跑**时才为 true。
 * `Transition.AnimatedContent` 给每个 target 注册的 enter/exit 动画挂在
 * content 内部的 `AnimatedContentScope` 上，**不保证**计入外层 transition 的
 * 子动画集合（实现细节，不同版本可能不同）。
 *
 * 所以这里显式挂一条 `animateFloat`（用**同一套** spring 规格）作为
 * `isRunning` 的可靠来源。它与真实 enter/exit 由同一个 target 驱动、
 * 用同一套 spec，因此同起同落。
 *
 * ⚠️ 上一轮（v1.19.84）正是在这里翻车：当时也用 `animateFloat`，
 * 但取值函数写成 `if (it == null) 0f else 1f` —— **所有非 null target
 * 都返回同一个值**，值不变 → 动画不启动 → `isRunning` 恒 false →
 * 屏蔽层从未渲染。所以下面这条动画的取值必须**随 target 变化**。
 *
 * ## 作用范围（重要，防止维护者误解）
 *
 * 这是**整屏**屏蔽：转场期间歌词页底板、歌词拖动、seek 全部不可交互。
 * 这是有意的 —— 转场中途操作底板同样会造成状态错乱。
 *
 * **悬浮窗是独立 Window，不受此层影响**（它在 WindowManager 里是另一套
 * View 树，Compose 的 pointerInput 管不到）。所以转场期间用户仍可
 * 拖动/操作桌面歌词窗口。
 *
 * @param target 当前目标态（调用方用 sealed class / data object 均可）
 * @param transitionKey 把 target 映射为"内容身份"字符串。
 *   用于 `contentKey`：防止同类型不同参数的目标（如 `Sub(ABOUT) → Sub(LAB)`）
 *   复用同一槽位导致页面参数读到旧值。
 *   ⚠️ 它**不负责**输入隔离，那是本组件屏蔽层的职责。
 * @param content 渲染某个 target 的内容
 */
@Composable
internal fun <T> ShellTransitionHost(
    target: T,
    modifier: Modifier = Modifier,
    transitionKey: (T) -> String,
    /**
     * v1.21.5：**层级深度**。数值越大表示层级越深（越"里面"）。
     *
     * 用于判断转场方向：`target` 深度 < `initial` 深度 ⇒ 这是「返回」，
     * 要走 [shellTransitionSpec] 的 pop 分支（旧页整屏右移）。
     *
     * ## 为什么必须由调用方注入
     *
     * 本组件是泛型的（`<T>`），不该认识 `ShellTarget` 这类具体页面类型。
     * 让调用方给一个 `depth: (T) -> Int` 是最小的耦合面。
     *
     * ## 默认实现为什么是"恒返回 0"
     *
     * 恒为 0 意味着"永远判不出返回" → 所有转场都走 push 分支。
     * 这与改造前的行为**完全一致**，所以旧调用点（和测试）不必改就能编译。
     *
     * ⚠️ 但那样 pop 的 bug 依旧存在。生产调用点**必须**传入真实深度。
     */
    depth: (T) -> Int = { 0 },
    /** 测试用：屏蔽层的语义标记，便于断言"动画结束后它不存在"。 */
    blockerTestTag: String = "transition_blocker",
    /**
     * v1.21.1：**瞬时切换**（不播转场动画）。
     *
     * ## 什么时候必须为 true
     *
     * 预测性返回手势提交后，页面已经被手势拖到 `d = 1`（完全离屏），
     * 此刻切换页面如果再播一遍 spring 转场，就会出现"两套动画"：
     * 手势已经把页拖走了，转场又把它滑一次 —— 观感是重复且卡顿。
     *
     * 因为 `d = 1` 时画面与新页面像素级一致，直接硬切是**不可见**的。
     *
     * ## 为什么用参数而不是让上层直接改 target
     *
     * 无动画切换需要 `EnterTransition.None + ExitTransition.None`，
     * 那是 `transitionSpec` 的职责，只能在这里做。
     */
    instant: Boolean = false,
    content: @Composable (T) -> Unit,
) {
    // 唯一的一条 transition —— 内容动画与屏蔽层判据共用。
    val transition = updateTransition(targetState = target, label = "shell")

    // ⚠️ v1.21.0：**不再读 LocalUiStyle**。
    //
    // 转场规格已改为两种风格共用一套（见 [shellTransitionSpec] 的 KDoc）。
    // 这里保留一行空注释而不是删掉这个位置，是为了提醒：
    // 若将来恢复风格分派，弹簧的选择必须同时改 [shellTransitionSpec]
    // 与下面的 runningSpec —— 两者不同源会造成屏蔽层与动画错位。

    Box(modifier.fillMaxSize()) {
        // ⚠️ 这里是 `Transition<T>.AnimatedContent`（扩展函数重载），
        // 不是顶层 `AnimatedContent(targetState = ...)`。
        // 区别就在"谁持有 Transition"：这里由我们持有，屏蔽层才能看到同一个 isRunning。
        // ⭐ 兜底子动画：确保 `transition.isRunning` 一定有意义。
        //
        // ## 为什么现在可能"不需要"它
        //
        // 官方文档写明 `Transition.AnimatedContent` 会把内部的
        // enter/exit/size 动画**注册到这条 transition 上**
        //（原文：*All the animations created inside of AnimatedContent for
        // size change, enter/exit will be added to the Transition*）。
        // 所以理论上 `transition.isRunning` 已能反映真实动画。
        //
        // ## 为什么仍然保留
        //
        // 这是**唯一**的屏蔽层判据，一旦它失效，串页 bug 立刻回来
        //（v1.19.84 就发生过：取值函数对所有目标返回同一个值 →
        //  动画不启动 → isRunning 恒 false → 屏蔽层从未渲染）。
        // 所以留一条自己完全掌控的子动画作为兜底，代价是几乎为零。
        //
        // 取值用 [ordinalNormalized]（纯函数）：不同 target 得不同值 →
        // 一定触发动画；同一 target 恒得同值 → 不会因重组重启动画。
        //
        // ⚠️ 取值 lambda 必须**纯**（每帧都会执行），不能在里面改状态。
        // ⭐ v1.21.5：**必须与 [shellTransitionSpec] 用同一条曲线**。
        //
        // 历史教训：改前这里跟着风格分派走，后来真实转场换成 pageSpring
        // 而这里没同步，屏蔽层就比动画多锁 136ms（"动画结束了但点不动"）。
        //
        // 现在真实转场是 `tween(300ms)`，所以这里也必须用同参数的 tween。
        // 若留 spring（≈344ms）会多锁 44ms，虽比 136ms 轻，但仍是错的。
        val runningSpec = StyleTokens.pageTweenFloat()
        transition.animateFloat(
            transitionSpec = { runningSpec },
            label = "shellRunningTick",
        ) { state -> ordinalNormalized(state) }

        transition.AnimatedContent(
            transitionSpec = {
                // v1.21.1：手势提交后的切换必须硬切（见 [instant] 的说明）。
                // 用一个零时长 tween 而不是 EnterTransition.None：
                // None 在某些版本下仍会让 AnimatedContent 走一遍尺寸动画，
                // 而 tween(0) 是明确的"立即到位"。
                if (instant) {
                    (fadeIn(tween(0)) togetherWith fadeOut(tween(0)))
                } else {
                    // v1.21.5：区分「进入」与「返回」。
                    //
                    // 判据是**层级深度**：target 比 initial 浅 ⇒ 返回。
                    // 用调用方注入的 [depth] 而不是让本组件认识具体页面类型 ——
                    // 本组件是泛型的，不该知道 `ShellTarget` 长什么样。
                    //
                    // ⚠️ 不要用 `target == None` 判断：从"歌词源"返回歌词页
                    // 确实是 None，但从二级页返回一级页 target 是 SettingsHome，
                    // 那也是返回。层级深度是唯一正确的判据。
                    shellTransitionSpec(
                        isPop = depth(targetState) < depth(initialState),
                    )
                }
            },
            contentKey = transitionKey,
        ) { t ->
            content(t)
        }

        // 全屏交互屏蔽层。必须在 AnimatedContent **之后**声明 ——
        // Compose 的 Box 中后声明者绘制在上、命中优先。
        //
        // 判据是 `transition.isRunning`：动画系统的事实状态，天然处理
        // 中断 / 反向 / 连续切换（不需要"开始/结束各写一次"）。
        if (transition.isRunning) {
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag(blockerTestTag)
                    // 语义隔离：让无障碍服务无法穿过这一层点到旧页面。
                    .clearAndSetSemantics { }
                    // 指针隔离：**只挡点击，放行边缘滑动**（v1.21.3）。
                    //
                    // ## 为什么要放行边缘滑动
                    //
                    // 用户要求「交互锁为可打断让路」。但直接把屏蔽层删掉，
                    // v1.19.84 那个串页 bug 会立刻回来（转场中旧页还在组合树
                    // 里可点，用户点右下角圆钮会点到旧页那一行）。
                    //
                    // 正确的分离是：
                    //   点击 / 长按 → **必须挡**（那正是打错页的路径）
                    //   从屏幕边缘起始的横向拖动 → **放行**（那是返回手势本身）
                    //
                    // 手指按在屏幕边缘往外滑时，物理上不可能同时在点按钮，
                    // 所以放行它不会引入串页。
                    //
                    // ## 实现要点
                    //
                    // 不能简单 `changes.forEach { it.consume() }` —— 那是全消费。
                    // 这里先判断「本次手势是否从边缘开始 + 是否横向为主」，
                    // 是则**不消费**（让事件继续传给系统的返回手势），
                    // 否则消费掉。
                    //
                    // ⚠️ `awaitPointerEventScope` 里只能同步处理，不能启动协程。
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            // 本次手势是否已被判定为「边缘返回滑动」
                            var passThrough = false
                            // 是否已经为「本次手势」采样过起始点
                            var sampledEdge = false

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: continue

                                // ⚠️ 手势结束后必须复位，否则第二次手势会沿用
                                // 第一次的结论 —— 表现为「第一次从边缘滑过后，
                                // 之后所有点击都被放行」（串页复活）。
                                val allUp = event.changes.all { !it.pressed }
                                if (allUp) {
                                    sampledEdge = false
                                    passThrough = false
                                    continue
                                }

                                // 只在 DOWN（首次按下）时判定一次，之后的 MOVE 沿用结论。
                                if (!sampledEdge) {
                                    sampledEdge = true
                                    // 判据抽到 [ShellEdgePass] —— 它是串页 bug 的守门人，
                                    // 必须能被纯 JVM 测试逐条断言（见 EdgePassThroughTest）。
                                    passThrough = ShellEdgePass.isEdgeStart(
                                        x = change.position.x,
                                        screenWidth = size.width.toFloat(),
                                    )
                                }

                                // 边缘手势：完全不碰，交给系统的预测性返回。
                                if (passThrough) continue

                                // 其余情况：全消费（拦点击、拦拖动）。
                                event.changes.forEach { it.consume() }
                            }
                        }
                    },
            )
        }
    }
}

/**
 * 产出页面转场动画规格（两种风格共用，v1.21.0 起不再按风格分派）。
 *
 * ## v1.21.0：改为「临界阻尼 + iOS 式双层位移」（用户明确要求）
 *
 * ### 改前的问题（三处叠加）
 *
 * | 问题 | 表现 |
 * --- | --- |
 * | 阻尼 0.8 / 0.75 → 2%~4% 过冲 | **整页落点反向越界再弹回** —— 用户说的「来回弹」 |
 * | 透明度复用位移弹簧 | alpha 被 clamp，淡出尾部截断 → 「淡到一半突然没了」 |
 * | 新页 1/4 屏、旧页整屏，**时长相同** | 旧页速度是新页 4 倍，两个动作不在同一节奏 |
 *
 * 另外返回时 `HomeScreen` 是常驻底板、在 `AnimatedContent` 之外，
 * **完全不参与转场** → 只有一页在动，没有层次感。
 *
 * ### 现在的规格
 *
 * ```
 * 新页：整屏宽滑入（it）        + 淡入（effects 弹簧）
 * 旧页：反向 30%（-it * 3/10）  + 淡出（effects 弹簧）
 * ```
 *
 * 这正是 iOS `UINavigationController` push/pop 的比例：
 * 上层整屏进、下层只退 30% 并压暗，视觉主体是「新页扑面而来、
 * 旧页退到后面去」，而不是「两个页面各走各的」。
 *
 * ### 为什么位移比例是 3/10 而不是 1/3
 *
 * 1/3 是改前的**退出**比例（且只作用于旧页、新页仅 1/4，方向反了）。
 * 30% 是 iOS 视差的观感值：小于 25% 显得没退，大于 40% 会让人以为
 * 旧页也要走完整个屏幕，反而失去"退到后面"的暗示。
 *
 * ### ⚠️ 旧页只退 30% 会不会重新引发串页？
 *
 * **不会**，因为交互隔离与位移量无关，由两个独立机制保证：
 *
 * 1. 屏蔽层跟随 `transition.isRunning` —— 转场期间所有指针与语义事件被吞掉；
 * 2. 转场结束时 `AnimatedContent` 把旧 content **从组合树移除**，节点销毁，不可能再命中。
 *
 * v1.19.84 的串页根因是「旧页仍留在组合树里且没有屏蔽层」，
 * 不是「旧页位移不够」。当时把退出改成全宽只是**保守的额外保险**，
 * 并不是修复本身（详见 `docs/NAV_TRANSITION_REPORT.md` 第二节）。
 *
 * 已按此结论复核过 `ShellTransitionHostTest` 的 6 项真实触摸测试，
 * 它们断言的正是"点击不穿透"，与位移比例正交。
 *
 * ### 两种风格共用同一套转场（有意为之）
 *
 * 导航动效应当一致、克制。风格差异保留在按压缩放与错峰入场上
 * （那两处仍走 [StyleTokens.m3eSpring] / [StyleTokens.styleSpring]）。
 * 若将来要让 MIUIX 略慢一点，**只能调 stiffness，dampingRatio 必须保持 1f**。
 */
private fun shellTransitionSpec(
    /** `true` = 返回（层级变浅）；`false` = 进入（层级变深）。 */
    isPop: Boolean,
): ContentTransform {
    val offsetSpec = StyleTokens.pageTweenOffset()
    // 注意：没有 fadeSpec —— 两个方向都**不再对内容做淡入淡出**。
    // 原因见下面各分支的说明：两层同时半透明会让底下常驻的歌词页透出来。

    return if (isPop) {
        // ---------------- 返回：层级变浅 ----------------
        //
        // ## v1.21.6：按开源项目的标准做法重写
        //
        // 参考实现：
        //  - Decompose 官方 iOS 配方：出页 `offsetXFactor(progress)` 滑满整屏，
        //    入页 `offsetXFactor((progress-1)*0.5)` + fade
        //  - Navigation Compose 标准：`popExitTransition = slideOut { it }`
        //    `popEnterTransition = slideIn { -it }`
        //  - compose-swipe-back：`ScrimBox(maxAlpha=0.3f)` 暗化被揭开的页
        //
        // ## 改前的两个结构性错误
        //
        // ① **入页位移只有 `-it/4`**（1/4 屏宽）。
        //    结果：新页第一帧就有 3/4 屏在屏幕内，与旧页大面积重叠，
        //    两页同时移动 → 视觉糊在一起，不是干净的推拉。
        //    业界的做法是**整屏外**（`-it`）：
        //    Decompose 用 `(progress-1)*0.5` 走到半屏，Navigation Compose
        //    官方 popEnterTransition 用整屏，这里取更明确的那一种。
        //
        //    注：没有加 scrim（暗化层）。业界几个库确实会暗化被揭开的页
        //    （compose-swipe-back 的 ScrimBox、Decompose 的 Modifier.fade），
        //    但那是**加分项**而非必需。本 App 的覆盖页底色本身是 97% 不透明
        //    的 surface，层次已经靠这个表达；再叠一层黑遮罩反而会让
        //    "从设置退回歌词页"那一下显得发灰。
        //    ⇒ 有意不做，不是遗漏。
        //
        // ② **z 序错**：`AnimatedContent` 默认把「入场的 target」放在最上层，
        //    而返回时我们要的是**旧页在上**（它是那张滑走的纸）。
        //    不清 z 序会导致新页从旧页"底下"钻出来。
        //    ⇒ 用 `targetContentZIndex = -1f` 把 target（新页）压到下面。
        //
        // ## 透明度
        //
        // 两层**都不改 alpha**。这是上一轮修「先闪出歌词页」的结论：
        // 两边同时半透明会让底下的底板透出来。
        // ⚠️ 不能写成 `A togetherWith B apply { ... }`。
        //
        // Kotlin 的解析是 `A togetherWith (B apply { ... })` ——
        // `apply` 会作用在 **ExitTransition** 上而不是 `ContentTransform` 上。
        // `ExitTransition` 没有 `targetContentZIndex` 属性，
        // 结果是编译错误（或更糟：改错了对象）。
        //
        // 必须显式先构造 ContentTransform，再设置属性。
        val exitToRight = slideOutHorizontally(offsetSpec) { it }
        val enterFromLeft = slideInHorizontally(offsetSpec) { -it }
        (enterFromLeft togetherWith exitToRight).apply {
            // ⚠️ 必须显式压到 0 以下：默认入场内容在上，
            // 那会让新页盖住正在滑走的旧页，看起来像"新页从上面掉下来"。
            targetContentZIndex = -1f
        }
    } else {
        // ---------------- 进入：层级变深 ----------------
        //
        // 新页从右侧整屏滑入，旧页左退 30% 作视差。
        //
        // ## v1.21.6：**去掉入页的 fadeIn**
        //
        // 这是与 pop 同款的透底 bug，之前只修了 pop 那一半。
        //
        // p=0.5 时：入页 alpha≈0.5、出页 fadeOut alpha≈0.5，
        // 合成遮盖率 `1-(1-0.5)(1-0.5)` = **0.75** ——
        // 底板（歌词页）透出 25%。
        //
        // 修法同 pop：入页**不淡入**（它盖过来时就该是实心的），
        // 出页**不淡出**（它整张退到左后方，不该变透明）。
        // 两层都不动 alpha ⇒ 遮盖率恒为 1。
        //
        // ⚠️ 保留出页的 30% 位移作为视差 —— 那是层次感的来源，
        // 因为它被新页完全盖住，不会露出任何东西。
        (
            slideInHorizontally(offsetSpec) { it }
        ) togetherWith (
            slideOutHorizontally(offsetSpec) { -(it * 3) / 10 }
        )
    }
}

/**
 * 把任意 target 映射到 `[0, 1)` 的一个数，用于给占位动画提供**会随目标变化**的值。
 *
 * ## 为什么不直接用 hash 取模
 *
 * hash 有碰撞：两个不同 target 撞到同一个值 → 那次转场没有值变化 →
 * 占位动画不启动 → `isRunning` 可能漏报。虽然
 * `Transition.AnimatedContent` 自己的 enter/exit 通常也会让 isRunning 为真，
 * 但这里的占位动画是**可靠来源**，不该建立在"通常"上。
 *
 * ## 做法
 *
 * 用 `toString()` 的 hash 取 32 位，再除以 `2^31` 映射到 `[0, 1)`。
 * 碰撞概率对实际页面数量（<20 个 target）可忽略；且**同一 target 恒得同值**
 *（纯函数，无状态），不会因重组莫名重启动画。
 *
 * ⚠️ 如果将来 target 数量增长到成千上万，这里的碰撞概率会上升 ——
 * 届时改用"每个 target 一个显式 id"更稳（`transitionKey` 已经提供了字符串）。
 */
private fun ordinalNormalized(state: Any?): Float {
    if (state == null) return 0f
    val h = state.toString().hashCode() and Int.MAX_VALUE
    // 加 1 并除以 2^31+1，避免 collide 到 0（首次组合值应为 0）
    return ((h % 1_000_000) + 1) / 1_000_001f
}
