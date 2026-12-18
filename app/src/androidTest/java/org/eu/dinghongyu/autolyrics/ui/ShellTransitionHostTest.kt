/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.runtime.CompositionLocalProvider
import org.eu.dinghongyu.autolyrics.ui.theme.LocalUiStyle
import org.eu.dinghongyu.autolyrics.data.UiStyle
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * 转场交互锁的**真实 Compose UI 测试**（v1.19.84 导航串页专项）。
 *
 * ## 这个测试证明什么
 *
 * 用户报的串页根因不是状态机错，而是：`AnimatedContent` 转场期间
 * **新旧两个 content 同时在组合树里且都可命中**，旧页面只滑出 1/3 屏，
 * 于是"点歌词源按钮 → 点到旧设置页那一行"。
 *
 * 本测试用两个**假的**页面（不依赖 MediaSession / 权限 / 服务）复现这个结构，
 * 断言：
 * 1. 转场进行中，点击**不会**穿透到旧页面
 * 2. 转场结束后，屏蔽层消失，新页面可正常点击
 * 3. 快速连续切换 20 轮，不会点错、不会残留屏蔽层
 *
 * ## 为什么用假页面而不是真页面
 *
 * 测的是**转场外壳的交互隔离**，与页面内容无关。真页面依赖
 * MediaSession / 通知权限 / 前台服务，instrumented 里很难干净启动，
 * 而一旦启动失败就变成"测试环境问题掩盖真实缺陷"。
 *
 * 真页面的导航正确性由 `NavState` 的 JVM 测试 + 真机验收覆盖。
 */
class ShellTransitionHostTest {

    // ⚠️ 方法名**不要**用反引号写中文/带空格的描述。
    //
    // JVM 单元测试允许用反引号包裹带空格的方法名，但 androidTest 会被 dex：
    //   D8: Space characters in SimpleName '...' are not allowed
    //        prior to DEX version 040
    // 也就是编译能过、dex 阶段直接失败（本轮实际踩到，CI 卡在 dexBuilder）。
    // 所以这里统一用 camelCase，可读性靠底下 `_` 分段与 KDoc 保证。

    @get:Rule
    val compose = createComposeRule()

    /** 一个可点击的假页面：点击把自己记到 [clicks]。 */
    @androidx.compose.runtime.Composable
    private fun FakePage(
        tag: String,
        label: String,
        clicks: MutableList<String>,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.White)
                .testTag(tag),
        ) {
            Column(Modifier.fillMaxSize()) {
                // 上半部分放一个"页面标题"，用于断言当前是哪一页
                Text(
                    text = label,
                    color = Color.Black,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(80.dp)
                        .padding(8.dp)
                        .testTag("$tag-title"),
                )
                Box(Modifier.fillMaxSize())
            }
            // 右下角放一个"按钮"——复现用户点错的那个位置
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(24.dp)
                    .height(48.dp)
                    .fillMaxWidth(0.4f)
                    .clickable { clicks.add(label) }
                    .testTag("$tag-button"),
            )
        }
    }

    /**
     * 在**指定节点所在的位置**做一次真实按压（DOWN + MOVE + UP）。
     *
     * ## 为什么不能用 `onNodeWithTag(...).performClick()`
     *
     * `performClick()` 走**语义动作** `SemanticsActions.OnClick` ——
     * 它直接调用节点的 onClick 回调，**完全绕过指针命中测试**。
     * 于是无论有没有屏蔽层，它都会"成功"，测不出任何东西。
     *
     * ## 为什么 `performTouchInput` 能测出屏蔽层
     *
     * `performTouchInput` 注入的是**真实指针事件序列**（MotionEvent 级别的
     * down/move/up），由 Compose 从根节点开始做命中测试并分派。
     * 若某层（这里是 `transition_blocker`）在更上层且消费了事件，
     * 那么目标节点的 `clickable` 就**收不到** —— 这正是我们要验证的行为。
     *
     * 用 `center`（节点自身坐标系里的中心点）作为按压位置，
     * 因为我们要按的就是"用户看到那个按钮的地方"。
     */
    private fun touchWhereNodeIs(tag: String) {
        compose.onNodeWithTag(tag).performTouchInput {
            val c = center
            down(c)
            moveTo(c)          // 补一个 MOVE，覆盖"只拦 tap 不拦拖动"的漏洞
            up()
        }
    }

    /**
     * ⭐ 核心用例：**转场进行中，旧页面的按钮不能被点到**。
     *
     * 构造：初始显示 A，然后切到 B，在动画**尚未结束**时点 B 的按钮位置。
     *
     * 修复前：A 还在组合树里且可命中，点下去可能记到 A。
     * 修复后：屏蔽层吃掉这次点击，什么都不会记。
     */
    @Test
    fun clickDuringTransition_doesNotReachOldPage() {
        val clicks = mutableListOf<String>()
        var target by mutableStateOf("A")

        compose.mainClock.autoAdvance = false
        compose.setContent {
            ShellTransitionHost(
                target = target,
                controller = remember { ShellTransitionController() },
                transitionKey = { it },
            ) { t ->
                FakePage(tag = "page_$t", label = t, clicks = clicks)
            }
        }

        // 让初始 A 完全稳定
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag("page_A").assertIsDisplayed()

        // 切到 B
        target = "B"
        // 推进到"转场中段"。
        //
        // v1.19.90：屏蔽层跟随 `transition.isRunning`（真实动画状态），
        // 不再有固定时长常量。
        //
        // ⭐ v1.21.0：转场弹簧改为**临界阻尼 1f / 700**（`pageSpring`），
        // Compose 估算 settle ≈ **344ms**；改前是 0.8/380 ≈ 436ms。
        //
        // 所以这里的推进量必须**跟着收小**：原来推进 250ms，在新弹簧下
        // 只剩约 94ms 余量，一旦不同 ROM 的帧时钟略快就会越过动画末尾，
        // 断言"仍在转场中"就会假失败。
        //
        // 取 **120ms**（约为总时长的 35%）：既确实落在转场中段，
        // 又留 220ms 余量，对帧时钟抖动不敏感。
        //
        // ⚠️ 不要为了"看起来更稳妥"改回 250ms，也不要改大到超过 300ms。
        compose.mainClock.advanceTimeBy(120)

        // 此时屏蔽层必须在
        compose.onNodeWithTag("transition_blocker").assertExists()

        // 在"按钮"的**真实屏幕坐标**上按一下 —— 这次触摸必须被吞掉
        // （用真实触摸而不是 performClick：后者走语义动作会绕过命中测试）
        touchWhereNodeIs("page_B-button")
        compose.mainClock.advanceTimeBy(1_000)

        assert(
            clicks.isEmpty(),
        ) { "转场期间的点击不应到达任何页面，实际记到了 $clicks" }
    }

    /**
     * ⭐ 转场结束后屏蔽层必须**消失**，且新页面可正常点击。
     *
     * 这条守住"屏蔽层残留"（任务书禁止事项第 7 条）。
     */
    @Test
    fun blocker_removedAfterTransition_newPageClickable() {
        val clicks = mutableListOf<String>()
        var target by mutableStateOf("A")

        compose.mainClock.autoAdvance = false
        compose.setContent {
            ShellTransitionHost(
                target = target,
                controller = remember { ShellTransitionController() },
                transitionKey = { it },
            ) { t ->
                FakePage(tag = "page_$t", label = t, clicks = clicks)
            }
        }

        compose.mainClock.advanceTimeBy(1_000)
        target = "B"
        compose.mainClock.advanceTimeBy(2_000)   // 动画肯定结束了

        compose.onNodeWithTag("transition_blocker").assertDoesNotExist()

        touchWhereNodeIs("page_B-button")
        compose.mainClock.advanceTimeBy(200)

        assertEquals("转场结束后点击应正常生效", listOf("B"), clicks)
    }

    /**
     * 初始状态（没有发生过转场）不应有屏蔽层。
     */
    @Test
    fun noBlocker_onFirstComposition() {
        compose.setContent {
            ShellTransitionHost(
                target = "A",
                controller = remember { ShellTransitionController() },
                transitionKey = { it },
            ) { t ->
                Box(Modifier.fillMaxSize().testTag("page_$t"))
            }
        }
        compose.onNodeWithTag("transition_blocker").assertDoesNotExist()
    }

    /**
     * ⭐ 快速连续切换 20 轮：每次切完等稳定，然后点击应命中**当前**页面。
     *
     * 验证的是"转场结束后不残留 + 不延迟执行 + 不命中旧页"。
     */
    @Test
    fun rapidTargetChanges_alwaysEndOnLatestPage() {
        val clicks = mutableListOf<String>()
        var target by mutableStateOf("A")

        compose.mainClock.autoAdvance = false
        compose.setContent {
            ShellTransitionHost(
                target = target,
                controller = remember { ShellTransitionController() },
                transitionKey = { it },
            ) { t ->
                FakePage(tag = "page_$t", label = t, clicks = clicks)
            }
        }
        compose.mainClock.advanceTimeBy(1_000)

        repeat(20) { round ->
            val next = if (round % 2 == 0) "B" else "A"
            target = next
            compose.mainClock.advanceTimeBy(1_500)   // 远超两种风格的弹簧时长

            // ⚠️ 这里必须是**真断言**。
            //
            // 我第一版写的是 `runCatching { it.assertDoesNotExist() }.getOrNull()`
            // —— 那是把断言失败的异常吞掉，等于什么都没检查（而且是"看起来很严格"
            // 的那种假检查）。现在直接断言，失败就让测试红。
            compose.onNodeWithTag("transition_blocker").assertDoesNotExist()

            // 稳定后按当前页按钮（真实触摸，不是语义点击）
            touchWhereNodeIs("page_$next-button")
            compose.mainClock.advanceTimeBy(100)
        }

        assertEquals(
            "20 轮切换后，每次点击都应命中当时那一页（实际 $clicks）",
            20, clicks.size,
        )
        // 每轮期望值交替：B, A, B, A...
        val expected = (0 until 20).map { if (it % 2 == 0) "B" else "A" }
        assertEquals("点击顺序应与目标切换顺序一致", expected, clicks)
    }

    /**
     * ⭐ 转场**中断**：目标在动画未结束时再次变化。
     *
     * 必须保证：中途的点击被拦、最终稳定在最后一个目标、屏蔽层最终消失。
     */
    @Test
    fun interruptedTransition_stillEndsClean() {
        val clicks = mutableListOf<String>()
        var target by mutableStateOf("A")

        compose.mainClock.autoAdvance = false
        compose.setContent {
            ShellTransitionHost(
                target = target,
                controller = remember { ShellTransitionController() },
                transitionKey = { it },
            ) { t ->
                FakePage(tag = "page_$t", label = t, clicks = clicks)
            }
        }
        compose.mainClock.advanceTimeBy(1_000)

        // A→B，动画中途再切 C（中断第一次转场）
        target = "B"
        compose.mainClock.advanceTimeBy(50)
        target = "C"
        // 第二次转场已启动（isRunning 重新为 true），推进 100ms → 仍在转场中
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithTag("transition_blocker").assertExists()

        // 中断期间在按钮真实坐标按一下：不该生效
        touchWhereNodeIs("page_C-button")
        compose.mainClock.advanceTimeBy(3_000)

        // 最终必须稳定在 C，且屏蔽层消失
        compose.onNodeWithTag("page_C").assertIsDisplayed()
        compose.onNodeWithTag("transition_blocker").assertDoesNotExist()

        // 此时点击应生效
        touchWhereNodeIs("page_C-button")
        compose.mainClock.advanceTimeBy(200)
        assertEquals("中断后应稳定在最后一个目标", listOf("C"), clicks)
    }

    /**
     * 转场期间点击**不会延迟执行**（任务书禁止事项第 8 条）。
     *
     * 构造：转场中连点 5 次，动画结束后一点反应都不该有。
     */
    @Test
    fun clicksDuringTransition_notReplayedLater() {
        val clicks = mutableListOf<String>()
        var target by mutableStateOf("A")

        compose.mainClock.autoAdvance = false
        compose.setContent {
            ShellTransitionHost(
                target = target,
                controller = remember { ShellTransitionController() },
                transitionKey = { it },
            ) { t ->
                FakePage(tag = "page_$t", label = t, clicks = clicks)
            }
        }
        compose.mainClock.advanceTimeBy(1_000)

        target = "B"
        compose.mainClock.advanceTimeBy(40)   // 屏蔽期内
        repeat(5) {
            // 每次先确认屏蔽层还在（否则后面的断言就没有意义）
            compose.onNodeWithTag("transition_blocker").assertExists()
            touchWhereNodeIs("page_B-button")
            // v1.21.0：步进由 50 收到 40 —— 新弹簧 settle≈344ms，
            // 5 次断言分别落在 40/80/120/160/200ms，最紧的一次仍有 144ms 余量。
            // （原 50ms 步进累计到 240ms，余量只剩约 104ms，偏紧。）
            compose.mainClock.advanceTimeBy(40)
        }
        // 等动画彻底结束 + 再等一段（若事件被缓存，这段时间会回放）
        compose.mainClock.advanceTimeBy(5_000)

        assert(clicks.isEmpty()) {
            "转场期间的 5 次点击必须作废，不得在结束后回放（实际 $clicks）"
        }
    }

    // ---------------- v1.19.90：风格分派 + 语义隔离 ----------------

    /**
     * ⭐ **MIUIX 风格下转场期间的点击也必须被拦**（任务书 2.1 + 2.2 验收）。
     *
     * ## 为什么这条必须单独测
     *
     * MIUIX 弹簧（0.75 / StiffnessMediumLow）比 M3E（0.8 / 380）更软、更久。
     * v1.19.87 用固定 500ms 屏蔽，若只恢复风格分派而不改屏蔽判据，
     * MIUIX 会在动画还在跑时就撤掉屏蔽 → **串页复活**。
     *
     * 现在屏蔽层跟随 `transition.isRunning`，所以两种风格都该被完整覆盖。
     */
    @Test
    fun miuixStyle_blocksClicksDuringTransition() {
        val clicks = mutableListOf<String>()
        var target by mutableStateOf("A")

        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalUiStyle provides UiStyle.MIUIX) {
                ShellTransitionHost(
                target = target,
                controller = remember { ShellTransitionController() },
                transitionKey = { it },
            ) { t ->
                    FakePage(tag = "page_$t", label = t, clicks = clicks)
                }
            }
        }
        compose.mainClock.advanceTimeBy(1_000)

        target = "B"
        // ⭐ v1.21.0：两种风格已共用同一套转场弹簧（`pageSpring`，settle≈344ms），
        // 这条测试的性质随之变化 —— 它不再验证"MIUIX 弹簧更久也能被覆盖"，
        // 而是验证**风格设置不再影响交互锁的正确性**。
        //
        // 这条仍然值得保留：它保证了"MIUIX 下界面可用且不串页"这个用户可见结论。
        // 推进量同步收到 120ms（原因见 clickDuringTransition_doesNotReachOldPage）。
        compose.mainClock.advanceTimeBy(120)

        compose.onNodeWithTag("transition_blocker").assertExists()
        touchWhereNodeIs("page_B-button")
        compose.mainClock.advanceTimeBy(3_000)

        assert(clicks.isEmpty()) { "MIUIX 转场期间的点击必须被拦，实际 $clicks" }
    }

    /**
     * ⭐ **MIUIX 转场结束后必须能正常点击**（不能长期锁住界面）。
     *
     * 这条与上一条配对：只证明"拦得住"不够，还要证明"该放的时候放得开"。
     * 若屏蔽层判据永远为 true（例如 isRunning 失效退化成恒真），
     * 上一条会通过、这一条会失败。
     */
    @Test
    fun miuixStyle_allowsClicksAfterTransitionEnds() {
        val clicks = mutableListOf<String>()
        var target by mutableStateOf("A")

        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalUiStyle provides UiStyle.MIUIX) {
                ShellTransitionHost(
                target = target,
                controller = remember { ShellTransitionController() },
                transitionKey = { it },
            ) { t ->
                    FakePage(tag = "page_$t", label = t, clicks = clicks)
                }
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
        target = "B"
        compose.mainClock.advanceTimeBy(3_000)   // 远超 MIUIX 弹簧时长

        compose.onNodeWithTag("transition_blocker").assertDoesNotExist()
        touchWhereNodeIs("page_B-button")
        compose.mainClock.advanceTimeBy(200)

        assertEquals("MIUIX 动画结束后点击应生效", listOf("B"), clicks)
    }

    /**
     * ⭐⭐ **无障碍语义点击也必须被拦住**（任务书 2.3 验收）。
     *
     * ## 这条测的是什么
     *
     * `performClick()` **不走指针命中测试** —— 它直接派发
     * `SemanticsActions.OnClick`。修复前的屏蔽层只有 `pointerInput`，
     * 所以这种点击会**穿过屏蔽层打到旧页面**。
     *
     * 现在屏蔽层带 `clearAndSetSemantics {}`，它占据语义层最上层，
     * 于是下面旧内容的语义不可被命中。
     *
     * ## 期望
     *
     * 用 `performClick()` 点按钮，要么抛异常（节点不可达），
     * 要么点到但**不记录**（被屏蔽）。两种都可接受，
     * 关键是 `clicks` 必须保持为空。
     */
    @Test
    fun semanticsClickDuringTransition_isBlocked() {
        val clicks = mutableListOf<String>()
        var target by mutableStateOf("A")

        compose.mainClock.autoAdvance = false
        compose.setContent {
            ShellTransitionHost(
                target = target,
                controller = remember { ShellTransitionController() },
                transitionKey = { it },
            ) { t ->
                FakePage(tag = "page_$t", label = t, clicks = clicks)
            }
        }
        compose.mainClock.advanceTimeBy(1_000)

        target = "B"
        compose.mainClock.advanceTimeBy(120)   // v1.21.0：pageSpring settle≈344ms，120ms 稳在转场中
        compose.onNodeWithTag("transition_blocker").assertExists()

        // 语义动作点击（模拟 TalkBack）—— 与指针路径完全不同的入口
        runCatching { compose.onNodeWithTag("page_B-button").performClick() }
        compose.mainClock.advanceTimeBy(3_000)

        assert(clicks.isEmpty()) {
            "无障碍语义点击不应穿过屏蔽层（实际 $clicks）。" +
                "若这条失败，说明 clearAndSetSemantics 没有起作用。"
        }
    }

    /**
     * 语义点击在**转场结束后**必须恢复正常 —— 不能为了防穿透而永久破坏无障碍。
     */
    @Test
    fun semanticsClickAfterTransition_works() {
        val clicks = mutableListOf<String>()
        var target by mutableStateOf("A")

        compose.mainClock.autoAdvance = false
        compose.setContent {
            ShellTransitionHost(
                target = target,
                controller = remember { ShellTransitionController() },
                transitionKey = { it },
            ) { t ->
                FakePage(tag = "page_$t", label = t, clicks = clicks)
            }
        }
        compose.mainClock.advanceTimeBy(1_000)
        target = "B"
        compose.mainClock.advanceTimeBy(3_000)

        compose.onNodeWithTag("transition_blocker").assertDoesNotExist()
        compose.onNodeWithTag("page_B-button").performClick()
        compose.mainClock.advanceTimeBy(200)

        assertEquals("转场结束后无障碍点击应正常", listOf("B"), clicks)
    }

    /**
     * ⭐ 反向转场（B → A，与进入方向相反）期间也必须拦住。
     *
     * 任务书 2.4 要求测"快速反向转场"。
     */
    @Test
    fun reverseTransition_alsoBlocks() {
        val clicks = mutableListOf<String>()
        var target by mutableStateOf("A")

        compose.mainClock.autoAdvance = false
        compose.setContent {
            ShellTransitionHost(
                target = target,
                controller = remember { ShellTransitionController() },
                transitionKey = { it },
            ) { t ->
                FakePage(tag = "page_$t", label = t, clicks = clicks)
            }
        }
        compose.mainClock.advanceTimeBy(1_000)

        target = "B"
        compose.mainClock.advanceTimeBy(2_000)   // 先稳定到 B
        compose.onNodeWithTag("page_B").assertIsDisplayed()

        // 反向：B → A，转场中途点 A 的按钮
        target = "A"
        // v1.21.0：150ms 在 pageSpring（settle≈344ms）下仍稳在转场中段，
        // 余量约 194ms，无需随其他用例一起收小。
        compose.mainClock.advanceTimeBy(150)
        compose.onNodeWithTag("transition_blocker").assertExists()
        touchWhereNodeIs("page_A-button")
        compose.mainClock.advanceTimeBy(3_000)

        assert(clicks.isEmpty()) { "反向转场期间点击必须被拦，实际 $clicks" }
    }

}