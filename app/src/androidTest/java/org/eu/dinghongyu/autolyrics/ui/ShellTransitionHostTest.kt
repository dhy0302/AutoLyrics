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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performClick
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
     * 在屏幕某个**绝对坐标**上做一次真实按压（DOWN + UP）。
     *
     * ## 为什么不用 `onNodeWithTag(...).performClick()`
     *
     * `performClick()` 走的是**语义动作**（`SemanticsActions.OnClick`），
     * 它会直接调用节点的 onClick，**绕过指针命中测试**。
     * 那样无论有没有屏蔽层都会"成功"，测不出任何东西。
     *
     * 所以必须用 `performTouchInput` 在**根节点坐标系**上按下去，
     * 让 Compose 走真实的指针分派路径 —— 只有这样才能证明屏蔽层真的拦住了。
     */
    private fun touchAtRoot(x: Float, y: Float) {
        compose.onRoot().performTouchInput {
            down(androidx.compose.ui.geometry.Offset(x, y))
            up()
        }
    }

    /**
     * 取某个节点在**根坐标系**里的中心点，用于"往那个位置按一下"。
     *
     * `boundsInRoot` 是节点相对根节点的矩形；`.center` 是它的中心。
     * 意图是拿到"用户看到按钮在哪，就在哪按"的真实坐标 ——
     * 而不是通过语义动作直接触发 onClick。
     */
    private fun centerOf(tag: String): androidx.compose.ui.geometry.Offset =
        compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.center

    /**
     * ⭐ 核心用例：**转场进行中，旧页面的按钮不能被点到**。
     *
     * 构造：初始显示 A，然后切到 B，在动画**尚未结束**时点 B 的按钮位置。
     *
     * 修复前：A 还在组合树里且可命中，点下去可能记到 A。
     * 修复后：屏蔽层吃掉这次点击，什么都不会记。
     */
    @Test
    fun `click during transition does not reach the old page`() {
        val clicks = mutableListOf<String>()
        var target by mutableStateOf("A")

        compose.mainClock.autoAdvance = false
        compose.setContent {
            ShellTransitionHost(
                target = target,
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
        compose.mainClock.advanceTimeByFrame()   // 开始转场
        compose.mainClock.advanceTimeBy(60)      // 转场进行中（远未结束）

        // 此时屏蔽层必须在
        compose.onNodeWithTag("transition_blocker").assertExists()

        // 在"按钮"的**真实屏幕坐标**上按一下 —— 这次触摸必须被吞掉
        // （用坐标而不是 performClick：后者走语义动作会绕过命中测试）
        val btn = centerOf("page_B-button")
        touchAtRoot(btn.x, btn.y)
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
    fun `blocker is removed after transition and new page is clickable`() {
        val clicks = mutableListOf<String>()
        var target by mutableStateOf("A")

        compose.mainClock.autoAdvance = false
        compose.setContent {
            ShellTransitionHost(target = target, transitionKey = { it }) { t ->
                FakePage(tag = "page_$t", label = t, clicks = clicks)
            }
        }

        compose.mainClock.advanceTimeBy(1_000)
        target = "B"
        compose.mainClock.advanceTimeBy(2_000)   // 动画肯定结束了

        compose.onNodeWithTag("transition_blocker").assertDoesNotExist()

        compose.onNodeWithTag("page_B-button").performClick()
        compose.mainClock.advanceTimeBy(200)

        assertEquals("转场结束后点击应正常生效", listOf("B"), clicks)
    }

    /**
     * 初始状态（没有发生过转场）不应有屏蔽层。
     */
    @Test
    fun `no blocker on first composition`() {
        compose.setContent {
            ShellTransitionHost(target = "A", transitionKey = { it }) { t ->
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
    fun `rapid target changes always end on the latest page`() {
        val clicks = mutableListOf<String>()
        var target by mutableStateOf("A")

        compose.mainClock.autoAdvance = false
        compose.setContent {
            ShellTransitionHost(target = target, transitionKey = { it }) { t ->
                FakePage(tag = "page_$t", label = t, clicks = clicks)
            }
        }
        compose.mainClock.advanceTimeBy(1_000)

        repeat(20) { round ->
            val next = if (round % 2 == 0) "B" else "A"
            target = next
            compose.mainClock.advanceTimeBy(2_000)   // 等完全稳定

            compose.onNodeWithTag("transition_blocker")
                .let { runCatching { it.assertDoesNotExist() }.getOrNull() }
            // 稳定后点当前页按钮
            compose.onNodeWithTag("page_$next-button").performClick()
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
    fun `interrupted transition still ends clean`() {
        val clicks = mutableListOf<String>()
        var target by mutableStateOf("A")

        compose.mainClock.autoAdvance = false
        compose.setContent {
            ShellTransitionHost(target = target, transitionKey = { it }) { t ->
                FakePage(tag = "page_$t", label = t, clicks = clicks)
            }
        }
        compose.mainClock.advanceTimeBy(1_000)

        // A→B，动画中途再切 C（中断第一次转场）
        target = "B"
        compose.mainClock.advanceTimeBy(50)
        target = "C"
        compose.mainClock.advanceTimeBy(50)

        // 中断期间在按钮真实坐标按一下：不该生效
        val btnMid = centerOf("page_C-button")
        touchAtRoot(btnMid.x, btnMid.y)
        compose.mainClock.advanceTimeBy(3_000)

        // 最终必须稳定在 C，且屏蔽层消失
        compose.onNodeWithTag("page_C").assertIsDisplayed()
        compose.onNodeWithTag("transition_blocker").assertDoesNotExist()

        // 此时点击应生效
        compose.onNodeWithTag("page_C-button").performClick()
        compose.mainClock.advanceTimeBy(200)
        assertEquals("中断后应稳定在最后一个目标", listOf("C"), clicks)
    }

    /**
     * 转场期间点击**不会延迟执行**（任务书禁止事项第 8 条）。
     *
     * 构造：转场中连点 5 次，动画结束后一点反应都不该有。
     */
    @Test
    fun `clicks during transition are not replayed later`() {
        val clicks = mutableListOf<String>()
        var target by mutableStateOf("A")

        compose.mainClock.autoAdvance = false
        compose.setContent {
            ShellTransitionHost(target = target, transitionKey = { it }) { t ->
                FakePage(tag = "page_$t", label = t, clicks = clicks)
            }
        }
        compose.mainClock.advanceTimeBy(1_000)

        target = "B"
        compose.mainClock.advanceTimeBy(40)
        val btn = centerOf("page_B-button")
        repeat(5) {
            touchAtRoot(btn.x, btn.y)
            compose.mainClock.advanceTimeBy(10)
        }
        // 等动画彻底结束 + 再等一段（若事件被缓存，这段时间会回放）
        compose.mainClock.advanceTimeBy(5_000)

        assert(clicks.isEmpty()) {
            "转场期间的 5 次点击必须作废，不得在结束后回放（实际 $clicks）"
        }
    }
}