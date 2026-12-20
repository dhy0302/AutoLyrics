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
 * 覆盖层转场外壳。
 *
 * # 布局模型
 *
 * 只有一个进度 `controller.sep`（**1 = 静止，0 = 转场终点**），两层按它摆放：
 *
 * ```
 * 离开页: 前进 → 恒 0（不动）        返回 → x = +W·(1-sep)
 * 进入页: 前进 → x = +W·sep          返回 → x = -W·sep
 * ```
 *
 * 前进时"新页从右往左盖上来"、旧页完全不动 —— 这不是审美选择，是硬约束：
 * 给旧页加左移视差的话，`sep=0.5` 时旧页左边会露出屏幕左侧那片区域，
 * 而新页那时还盖不到，底下就是常驻的歌词页底板 → 直接露底。
 *
 * 两层都不做 alpha 动画（双边半透明会让底板透出，前几版踩过）。
 *
 * # 两条切换路径
 *
 * | 来源 | 谁播动画 | 本组件做什么 |
 * | --- | --- | --- |
 * | 点击导航 / 返回键 | [ShellTransitionController.playEnter] | 先换舞台，再让控制器播 300ms |
 * | 手势提交 | [ShellTransitionController.commit] | **一帧都不播**，只把舞台收拢成一页 |
 *
 * # ⭐ 为什么整场转场必须是**一个**状态（v1.22.9）
 *
 * ## 症状
 *
 * 从设置页 / 歌词源页返回歌词页，**歌词页已经完整出现了**，上一页又闪一下，
 * 然后才回到歌词页。用预测性返回手势时最稳定复现。
 *
 * ## 根因：角色判据比"换人"早了一帧
 *
 * 改前状态拆在三个独立变量里（`displayed` / `outgoing` / 锁存的预览页），
 * 而"这一页现在是离开还是进入"由渲染期读一个**实时标志**推：
 *
 * ```kotlin
 * val gestureLive = controller.isGestureDriven && outgoing == null
 * fun isLeavingRole(housePage: T?) =
 *     if (gestureLive) housePage == displayed else housePage != displayed
 * ```
 *
 * `commit()` 的收尾顺序是：动画走到 0 → `nav.back()` 改目标 → `finally` 把
 * `isGestureDriven` 清成 false。而 `displayed` 要等**下一次重组**才换人
 *（换人写在 `LaunchedEffect(currentKey)` 里）。于是中间有**恰好一帧**：
 *
 * | 项 | 值 | 后果 |
 * | --- | --- | --- |
 * | `isGestureDriven` | false（已清） | `gestureLive` 变 false |
 * | `displayed` | 仍是**被滑走的那页** | 角色判据翻成「进入」 |
 * | 位移公式 | `+W·(1-sep)` → `-W·sep` | sep=0 时 `+W` 跳回 **0** |
 * | zIndex | `leavingOnTop=false` 时进入页在上 | 整屏盖住歌词页 |
 *
 * 三者叠加就是用户看到的那一帧：**旧页满屏闪回**。一帧后 `displayed` 换人，
 * 它才消失。目标页是 `ShellTarget.None`（透明空盒）时最明显 ——
 * 底下没有别的不透明页替你挡着。
 *
 * ## 修法
 *
 * 把「谁离开 / 谁进入 / 往哪个方向」收进一个不可变值 [Stage]，
 * **一次赋值**同时改完。角色、z 序、位移全部是 [Stage] 的纯函数，
 * 不再看任何实时标志位 —— 没有任何中间组合能被观测到。
 *
 * ## 铁律：每次 [Stage] 切换，画面必须与切换前一帧**像素相同**
 *
 * 这一条是整个设计的支点，也是为什么收尾**绝不复位 `sep`**：
 *
 * | 切换 | 切换前 | 切换后 | 是否同像素 |
 * | --- | --- | --- | --- |
 * | 静止 → 前进 | A @0 | 离开A @0（不动）+ 进入B @+W | ✓ |
 * | 静止 → 返回 | A @0 | 离开A @0（sep=1）+ 进入B @-W | ✓ |
 * | 前进收尾 | 离开A @0（被盖住）+ 进入B @0 | 只有 B @0 | ✓ |
 * | 返回收尾 | 离开A @+W（屏外）+ 进入B @0 | 只有 B @0 | ✓ |
 * | 手势起点 | A @0 | 离开A @0（sep=1）+ 进入B @-W | ✓ |
 * | 手势提交 | 离开A @+W + 进入B @0 | 只有 B @0 | ✓ |
 * | 手势取消 | 离开A @0（sep=1）+ 进入B @-W | 只有 A @0 | ✓ |
 *
 * 只要每一行都成立，**换舞台晚一帧也看不出来** —— 这正是要的效果：
 * 不依赖"谁先跑"，只依赖"两帧像素一样"。反过来，如果在收尾把 `sep` 复位成 1，
 * 「返回收尾」那一行就变成 `离开A @0` —— 旧页跳回正中，闪一下。
 * 复位只允许发生在**转场开始**（[ShellTransitionController.playEnter] /
 * [ShellTransitionController.beginGesture]）。
 *
 * 这张表由 `TransitionStageTest` 逐条守住。
 *
 * # 两个物理槽：页面永不搬家
 *
 * Compose 里"同一个 composable 换位置"是**两棵独立子树**，而一帧内的顺序是
 * 先 compose 新位置、后 dispose 旧位置。于是新位置去 `SaveableStateHolder` 取状态时
 * 旧位置还没写回 —— `rememberSaveable` 读不到，错峰入场从头播（"字刷新"）。
 *
 * 所以页面**不在槽之间流动**：两个槽各自记住"我装的是谁"，只要某页已经
 * 在某个槽里，就继续用它。槽与物理位置绑定，内容随舞台变。
 *
 * z 序用各自的 `zIndex` 表达 —— **只改绘制顺序，不动组合结构**，不触发重建。
 */
@Composable
internal fun <T> ShellTransitionHost(
    target: T,
    controller: ShellTransitionController,
    modifier: Modifier = Modifier,
    transitionKey: (T) -> String,
    /**
     * 层级深度。**不参与方向判断**，只决定"离开栈的页要不要清状态"：
     * push 时父页仍在栈里，清掉的话返回它时滚动位置/展开状态就没了。
     */
    depth: (T) -> Int = { 0 },
    /**
     * 本次切换是**前进**（true）还是**返回**（false）。
     *
     * 前进 / 返回 / 同层级跳转的判定规则见 `NavState.lastNavWasForward`
     * 的说明：**跳到另一个页面就是前进，回到上一个页面就是返回**，
     * 与层级无关（层级只有 0/1/2 三档，而同层级前进很常见）。
     *
     * ⚠️ 本参数只在**启动一次转场时**被读一次并写进 [Stage]，之后不再影响渲染 ——
     * 否则转场跑 300ms 期间目标又变，正在跑的动画会中途反向。
     */
    forward: Boolean = false,
    /**
     * **手势期间的预览层**：手指拖动时底下将要露出的那一层。
     *
     * 拖动时 `target` 还没变，用户已经能看到下一层，所以必须是真正的
     * `nav.peekBack()`，不能拿歌词页凑。
     *
     * ⚠️ 本组件在手势开始的**那一帧**把它锁进 [Stage]，之后调用方清空也没关系。
     */
    previewTarget: T? = null,
    /** 测试用：屏蔽层的语义标记。 */
    blockerTestTag: String = "transition_blocker",
    content: @Composable (T) -> Unit,
) {
    /**
     * 转场的**全部**状态。
     *
     * ⚠️ 必须是**一个** `mutableStateOf`：拆成多个变量就会出现
     * "换人已生效、进度还没复位"这种中间组合 —— 那正是本文件类注释里
     * 记录的那一帧闪回。一个值 = 一次赋值 = 不存在中间态。
     */
    var stage by remember { mutableStateOf(Stage(from = null, to = target, forward = forward)) }

    /** 首次组合不播动画。 */
    var isFirst by remember { mutableStateOf(true) }

    val stateHolder = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()
    val currentKey = transitionKey(target)

    // ⚠️ 必须在**组合期**读一次 `isGestureDriven`。
    //
    // 只有组合期读取才会订阅它的变化；只在 `SideEffect` 里读不会订阅，
    // 于是手势开始时组合不会重组，舞台永远不切 ——
    // 表现为"手指拖了半天画面一动不动"。
    val gestureActive = controller.isGestureDriven

    // ---- 手势起点的舞台（v1.22.9）----
    //
    // ## 为什么在组合期现算，而不是等 `SideEffect` 锁存
    //
    // 锁存要等一帧。而 `beginGesture` 之后 `onGestureProgress` 是**同步**写 `sep`
    // 的 —— 手指一动，`sep` 就已经小于 1 了。若此时舞台还是"单页静止"
    //（位移恒 0），下一帧切成"离开页"（`+W·(1-sep)`），页面会**突然右移一段**。
    //
    // 所以渲染用现算值，`SideEffect` 只负责把它**持久化**：
    // 提交时调用方会立刻清空 `previewTarget`，而目标页还没换人，
    // 不持久化就会退回单页舞台 —— 被拖走的那页从 `+W` 跳回 `0`（同类闪回）。
    //
    // 判据 `from == null` 保证只在**静止态**接管：正在跑的转场有自己的舞台，
    // 不能被手势预览顶掉。
    val gesturePreview = previewTarget
    val liveStage: Stage<T> =
        if (gestureActive && gesturePreview != null &&
            gesturePreview != stage.to && stage.from == null
        ) {
            Stage(from = stage.to, to = gesturePreview, forward = false, gesture = true)
        } else {
            stage
        }

    // 持久化手势舞台（幂等：不相等才写，写的是同一个值）。
    SideEffect {
        if (liveStage != stage) stage = liveStage
    }

    // ---- 目标变化：手势提交 / 点击导航 ----
    LaunchedEffect(currentKey) {
        if (isFirst) {
            isFirst = false
            // 首次组合把进度摆正，并清掉一切残留状态。
            controller.finishImmediately()
            return@LaunchedEffect
        }

        val cur = stage

        // ---- 路径一：手势提交（手指已经把动画播完了，一帧都不许再播）----
        //
        // 判据是**结构证据**：舞台来自手势（`cur.gesture`）且装的目标就是新 target。
        // 只有手势提交会产生这种组合 —— 点击导航的舞台 `gesture` 恒为 false。
        //
        // ## v1.19.190：不再有 handoff 标志位
        //
        // 这里原先调 `controller.consumeHandoff()`（裸调、丢弃返回值），
        // 连同 `HANDOFF_TTL_MS` / `handoffAt` 一起清掉了。
        //
        // 它们是历史遗留：v1.22.3 用"一次性标志位"识别手势提交，后来改为
        // 上面这行结构判据。结构判据更强 —— 它每帧由舞台内容重新推导，
        // 没有"标记忘记复位 / 过期误判"的窗口。标志位留着只是噪音：
        // 一个没人读的返回值 + 一个只服务于该返回值的时间窗口。
        //
        // 因此现在**只有一处**判据，不存在"注释说甲、代码用乙"的分裂。
        if (cur.gesture && cur.from != null && cur.to == target && cur.from != target) {
            // 收拢成一页：此刻 sep=0，离开页在 +W（屏外）、目标页在 0 ——
            // 收拢后目标页仍在 0（静止态不看 sep）→ 像素相同，晚一帧不可见。
            stage = Stage(from = null, to = target, forward = false)
            releaseIfPopped(cur.from, target, depth, stateHolder) { transitionKey(it) }
            return@LaunchedEffect
        }

        // ---- 路径二：点击导航 / 返回键（要播 300ms）----
        //
        // 离开页必须是**用户此刻正在看的那一页**：
        //  · 正常情况：舞台静止，`cur.to` 就是那一页。
        //  · 例外：手势拖到一半被别的导航打断（如点通知跳歌词页）。
        //    此时舞台是 `from = 当前页 / to = 预览层`，用户看的是 `from`。
        //    队列里还排着这次手势的提交 —— 它认出的目标一定等于预览层，
        //    不会误吞下面这次导航。
        //
        // ⚠️ 必须排除 `leaving == target`，否则舞台会变成 from == to：
        // 同一页被两个槽抢，`slotCollision` 一挡，**两槽都不画** → 整屏空白。
        val leaving = when {
            cur.gesture && cur.from != null && cur.from != target -> cur.from
            cur.to != target -> cur.to
            else -> null
        }
        stage = Stage(from = leaving, to = target, forward = forward)
        controller.playEnter(scope) {
            // 收尾：只丢掉离开页，**不复位 sep**。
            //
            // 此刻 sep=0：离开页在 +W（前进时是 0，但被新页完整盖住），
            // 目标页在 0 —— 与动画末帧像素完全相同，清理不可见。
            // 若在这里复位 sep=1，离开页会从 +W 跳回 0，闪一下。
            //
            // 下一次转场开始时 `playEnter` / `beginGesture` 会重置起点，
            // 不需要在这里提前复位。
            stage = Stage(from = null, to = target, forward = forward)
            releaseIfPopped(leaving, target, depth, stateHolder) { transitionKey(it) }
        }
    }

    // ---- 静止后收敛：手势取消 ----
    //
    // 取消时 `target` 没变，上面那个 `LaunchedEffect(currentKey)` 根本不会重跑，
    // 舞台会一直停在「离开页 + 预览页」。`cancel()` 已把 sep 弹回 1，
    // 此刻离开页在 0、预览页在 -W（屏外）→ 收拢成一页，像素不变。
    //
    // ⚠️ 必须等 `isBusy` 变 false：`cancel()` 全程 `isBusy = true`，
    // 期间收拢会让预览页停在半路（`x = -W·sep`）—— 那才是新的闪。
    LaunchedEffect(controller.isBusy) {
        if (controller.isBusy) return@LaunchedEffect
        val cur = stage
        if (cur.from != null && cur.from == target && cur.to != target) {
            stage = Stage(from = null, to = target, forward = false)
        }
    }

    val fromPage = liveStage.from
    val toPage = liveStage.to

    // ---- 两个物理槽的住户簿记 ----
    //
    // 规则全部在 [SlotBook.assign] 里（v1.19.194 抽出）。
    //
    // ## 为什么抽出去
    //
    // 这段逻辑原先内联在下面的 `SideEffect` 里，而 `SlotAssignmentTest`
    // 自己抄了一份等同实现 —— 两份代码分叉时测试不会失败，用户看到的是
    // 闪烁回归。这属于任务书 5.3 点名的"镜像测试"：测的是拷贝，不是产品。
    //
    // 现在唯一实现是 [SlotBook]：生产把两槽的状态灌进去、算完写回，
    // 测试直接 new 一个用内存值驱动。两边跑同一份代码。
    //
    // ## 为什么仍用两个 mutableStateOf，而不是把 SlotBook 当状态
    //
    // 读槽的地方（渲染）需要**按槽订阅**：主槽变化只该让主槽那一块重组。
    // `SlotBook` 内部的普通字段没有这个粒度；把它整体做成 `mutableStateOf`
    // 会让任一槽变化都触发两槽重组。
    //
    // 所以 [SlotBook] 只承担**算法**，状态仍由 Compose 持有。
    //
    // ## 为什么写在 `SideEffect` 里
    //
    // 组合体保持纯净，且写入只影响**下一帧**的归属 —— 而下一帧才需要新归属。
    // 不能用 `LaunchedEffect`（要等一帧，换页那一帧会错）。
    //
    // ⚠️ 初值直接给首帧的目标页：`SideEffect` 要等组合跑完才写，
    // 若初值是 null，首帧两个槽都空、**一帧白屏**（App 冷启动可见）。
    var slot0Page by remember { mutableStateOf<T?>(target) }
    var slot1Page by remember { mutableStateOf<T?>(null) }

    SideEffect {
        // 把当前两槽灌进算法对象，算完写回。
        //
        // 这个"灌入—算—写回"的形态不优雅，但零风险：SlotBook 只读 s0/s1
        // 并原地改，不持有外部引用，也没有生命周期。若让它自己持有
        // Compose State，就得处理"remember key 变化时如何迁移"，
        // 而那段逻辑本身又会变成不可测的。
        val book = SlotBook<T>()
        book.s0 = slot0Page
        book.s1 = slot1Page
        book.assign(leaving = fromPage, arriving = toPage)

        // 只在真的变化时写。写相同值到 mutableStateOf 不会触发重组
        //（Compose 用 equals 比较），但显式判断让意图清楚。
        if (slot0Page != book.s0) slot0Page = book.s0
        if (slot1Page != book.s1) slot1Page = book.s1
    }

    // 本帧用上一帧的分配结果。
    val page0 = slot0Page
    val page1 = slot1Page

    Box(modifier.fillMaxSize().clipToBounds()) {

        val running = fromPage != null
        val forwardThis = liveStage.forward

        // ⚠️ `SaveableStateHolder` 不允许同一个 key 被两个 Provider 占用，
        // 重复会直接抛异常（崩溃，不是闪）。分配逻辑本来就不会让两槽装同一页，
        // 这里显式挡一下 —— 崩溃的代价太大，不值得省这一行。
        //
        // ⚠️ 挡的方式是**只让主槽画**，而不是两槽都不画：后者会整屏空白，
        // 那是比闪动严重得多的事故（v1.22.1 踩过一次）。
        val slotCollision = page0 != null && page0 == page1

        /**
         * 这一页这一帧该不该画。
         *
         * 簿记会保留上次的住户（为了下次零重建），但簿记不等于该画 ——
         * 收尾后旧页必须停画，否则会一直盖在新页上面。
         */
        fun shows(p: T?, isPrimary: Boolean): Boolean {
            if (p == null) return false
            // v1.19.194：判据抽到 [TransitionGeometry.shows]，生产与测试共用。
            // "簿记留着 ≠ 这一帧该画"这条不变量现在可被 JVM 测试直接断言。
            return TransitionGeometry.shows(
                isOnStage = p == toPage || p == fromPage,
                isPrimary = isPrimary,
                slotCollision = slotCollision,
            )
        }

        /**
         * z 序。
         *
         * | 方向 | 谁在上 | 原因 |
         * | --- | --- | --- |
         * | 前进 | **进入页**在上 | 新页从右盖上来，压住不动的旧页 |
         * | 返回 | **离开页**在上 | 旧页往右滑走，露出下面的页 |
         *
         * 前进时若反过来：`sep=0.5` 时新页占 `[540,1620]`、旧页占 `[0,1080]`，
         * 重叠区里 zIndex 高的旧页赢 ⇒ 新页可见部分全在屏幕外，屏幕一片空。
         */
        /**
         * Z 轴层级。
         *
         * v1.19.194：公式抽到 [TransitionGeometry.zOf]，生产与测试共用。
         */
        fun zOf(p: T): Float = TransitionGeometry.zOf(
            isLeaving = p == fromPage,
            forward = forwardThis,
            running = running,
        )

        /**
         * 位移（公式见类注释）。
         *
         * ⚠️ 静止态（`running == false`）**恒 0，完全不读 `sep`**。
         *
         * 这是 v1.22.9 的关键解耦：旧实现在静止时仍按公式算，于是"静止态
         * `sep` 该是 0 还是 1"成了必须靠调用时序保证的隐性契约 ——
         * 只要有一帧时序错位，页面就从 0 跳到 ±W（整屏空白或闪回）。
         * 现在静止态的坐标是常量，`sep` 在哪都无所谓。
         */
        /**
         * 某一页的水平位移。
         *
         * v1.19.194：公式抽到 [TransitionGeometry.offsetOf]，生产与测试共用。
         *
         * 原因：`ShellTransitionDirectionTest` 原先自己定义了四个函数
         *（popOldLeft / popNewLeft / pushOldLeft / pushNewLeft）来复刻位移，
         * 而它们与生产的关系只是"我以为生产是这样算的"。生产把 30% 改成 40%，
         * 那四个函数一字不改、测试照绿 —— 典型的镜像测试。
         *
         * 现在这里是薄包装，真正的算术在 [TransitionGeometry] 里。
         */
        fun xOf(p: T, width: Float, sep: Float): Float =
            TransitionGeometry.offsetOfRendered(
                isLeaving = p == fromPage,
                forward = forwardThis,
                width = width,
                sep = sep,
                // `running` 就是"舞台里有没有离开页"。静止时必须短路成 0 ——
                // 否则前进方向下新页会被推到 +W 屏幕外（整屏空白）。
                // 详见 TransitionGeometry.offsetOfRendered 的 KDoc。
                running = running,
            )

        // ---- 槽 0（先声明）----
        val p0 = page0
        Box(
            Modifier
                .fillMaxSize()
                .zIndex(if (p0 == null) 0f else zOf(p0))
                .graphicsLayer {
                    translationX = if (p0 == null) 0f else xOf(p0, size.width, controller.sep)
                },
        ) {
            if (shows(p0, isPrimary = true) && p0 != null) {
                stateHolder.SaveableStateProvider(transitionKey(p0)) {
                    content(p0)
                }
            }
        }

        // ---- 槽 1 ----
        val p1 = page1
        Box(
            Modifier
                .fillMaxSize()
                .zIndex(if (p1 == null) 0f else zOf(p1))
                .graphicsLayer {
                    translationX = if (p1 == null) 0f else xOf(p1, size.width, controller.sep)
                },
        ) {
            if (shows(p1, isPrimary = false) && p1 != null) {
                stateHolder.SaveableStateProvider(transitionKey(p1)) {
                    content(p1)
                }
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
        //
        // ## v1.19.190：逐指针判定（修多指穿透）
        //
        // 改前这里只读 `event.changes.firstOrNull()`，把整个事件压成**一个**
        // `passThrough` 布尔。后果是第二根手指继承第一根的放行资格：
        //
        // ```
        // 第一指从边缘按下 → passThrough = true
        // 第二指按在中央按钮 → 同一事件、同一 true → 放行 → 打到旧页
        // ```
        //
        // 现在每根手指各自记账（[ShellPointerOwnership]），谁从边缘起手
        // 谁才有资格。判定逻辑抽在纯类里，可被 JVM 测试直接驱动 ——
        // 写在 `awaitPointerEventScope` 里是测不到的。
        if (controller.isBusy) {
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag(blockerTestTag)
                    .clearAndSetSemantics { }
                    .pointerInput(Unit) {
                        // 每次进入这个 pointerInput 都是一段新的手势会话，
                        // 所以状态可以就地创建，不必 remember 到组合层。
                        val ownership = ShellPointerOwnership()
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()

                                // 投影成平台无关的样本（见 PointerSample 的 KDoc）。
                                // `previousPressed` 用来识别 down 那一帧 ——
                                // 只有它才可能获得穿透资格。
                                val samples = event.changes.map {
                                    PointerSample(
                                        id = it.id.value,
                                        x = it.position.x,
                                        pressed = it.pressed,
                                        previousPressed = it.previousPressed,
                                    )
                                }

                                val toConsume = ShellPointerOwnership.resolve(
                                    ownership,
                                    samples,
                                    size.width.toFloat(),
                                )
                                // `toConsume` 是"当前按着的全部被拦手指"，
                                // 可能含本帧没有对应 change 的 id（那根手指
                                // 没动）。对它们消费没有对应对象，所以这里
                                // 逐个比对再消费 —— 见 resolve 的 KDoc。
                                if (toConsume.isNotEmpty()) {
                                    event.changes.forEach { change ->
                                        if (change.id.value in toConsume) change.consume()
                                    }
                                }

                                // 手势全部结束 → 清表。理论上 resolve 已逐个
                                // release 过，这里只是防御性收尾，避免任何
                                // 漏网的 id 长期占位。
                                if (event.changes.all { !it.pressed }) {
                                    ownership.clear()
                                }
                            }
                        }
                    },
            )
        }
    }
}

/**
 * 一次转场的全部状态（v1.22.9）。
 *
 * 之所以是一个不可变值而不是三个 `var`：快照写入是**逐个**生效的，
 * 而读它的一方（组合 / 绘制）可能在两次写入之间被调度一次。
 * 那时就会看到「角色已翻、进度还没复位」这种自相矛盾的组合 ——
 * 这是 v1.22.3 ~ v1.22.8 反复修不干净的"闪一下"的真正来源。
 *
 * @param from 正在离开的那一页；`null` = 静止（只显示 [to]）。
 * @param to 用户**该看到**的那一页。
 * @param forward 本次方向：`true` = 前进（新页从右盖入、旧页不动）。
 * @param gesture 这个舞台是否由**返回手势**建立（不是点击导航）。
 *   提交时用它区分"手指已经播完了，别再播"与"该播一遍"。
 */
private data class Stage<T>(
    val from: T?,
    val to: T,
    val forward: Boolean,
    val gesture: Boolean = false,
)

/**
 * 判断「离开的页是否已不在栈里」，并据此清掉它的存档。
 *
 * 抽成独立函数只为一件事：**让栈语义写在一处**。手势提交路径与点击路径的
 * 清理条件必须完全一致，否则会出现「点击返回后状态还在、滑动返回后状态没了」。
 *
 * 只有**层级变浅**（pop）时，离开的那页才真正离开栈。push 时它是父页，
 * 仍在栈里，清掉的话返回它时 `rememberSaveable`（滚动位置、展开状态）就没了。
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