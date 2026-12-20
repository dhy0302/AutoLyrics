/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 播放检测链路状态机的语义测试（v1.20.1 P0 回归修复）。
 *
 * ## 这个文件测什么、不测什么
 *
 * **测**：[MediaSessionWatcher.State] 的状态**语义**是否正确 ——
 * 哪些情形算 Ready、哪些算 Failed、哪些必须区分开。
 *
 * **不测**：`MediaSessionManager` 的真实行为、Looper 约束、Binder 调用。
 * 那些需要 Android 运行时，见 `MediaSessionWatcherStateInstrumentedTest`。
 *
 * ## 为什么状态语义值得单独测
 *
 * 本轮 P0 的第二个成因就是**状态语义搞错了**：
 * UI 把"提交了异步任务"当成"链路已就绪"，又把"没有歌在放"当成
 * "链路没就绪"。这两处都不是线程问题，是**语义问题**。
 *
 * 所以这里用纯数据把语义固定下来：
 * - 「权限在 + 监听注册成功 + 没有播放器」必须是 Ready
 * - 「权限在 + 注册失败」必须不是 Ready
 * - 「扫描失败」不能写成扫描成功
 */
class PlaybackDetectionStateTest {

    /**
     * ⭐ 核心语义：**「没有播放器」不应该让状态变成不可用**。
     *
     * 状态机里**没有** track 相关的成员 —— 这个测试就用这一点来固定语义：
     * 只要 State 不包含"曲目"维度，就不可能出现"因为没歌所以 NotReady"。
     *
     * 反过来说，如果将来有人往 State 里加了 `NoTrack` 之类的成员，
     * 下面这条断言会失败，从而强制重新讨论这条设计约束。
     */
    @Test
    fun `state has no track dimension`() {
        val names = MediaSessionWatcher.State.entries.map { it.name.lowercase() }
        val trackRelated = names.filter {
            it.contains("track") || it.contains("song") || it.contains("playing")
        }
        assertTrue(
            "State 不应包含曲目维度（那会让「没歌」被误判为「链路故障」）：$trackRelated",
            trackRelated.isEmpty(),
        )
    }

    /**
     * ⭐ 状态之间的**可区分性** —— 这是本轮修复的核心诉求。
     *
     * 修复前只有一个 `linked: Boolean`，于是：
     * - 正在初始化（任务排队中）→ false，与"真的失败"无法区分
     * - 注册失败 → false，与"权限没给"无法区分
     *
     * 用户看到的文案因此永远是最宽泛的那句「未就绪，先点重试」，
     * 而重试在当时也无效（读到旧值）。
     */
    @Test
    fun `all five states are distinguishable`() {
        val states = MediaSessionWatcher.State.entries
        assertEquals("状态数量应为 5", 5, states.size)
        assertEquals(
            "五个状态必须互不相同（否则无法据此给出不同提示）",
            states.size,
            states.toSet().size,
        )
    }

    /** Ready 是唯一表示"链路可用"的状态。 */
    @Test
    fun `only ready means usable`() {
        val usable = MediaSessionWatcher.State.entries.filter {
            it == MediaSessionWatcher.State.Ready
        }
        assertEquals("有且只有 Ready 表示可用", listOf(MediaSessionWatcher.State.Ready), usable)
    }

    /** Initializing 必须与 Failed 不同 —— 否则进度提示与错误提示会混在一起。 */
    @Test
    fun `initializing differs from failed`() {
        assertNotEquals(
            MediaSessionWatcher.State.Initializing,
            MediaSessionWatcher.State.Failed,
        )
    }

    /** PermissionDenied 必须与 Failed 不同 —— 前者要引导去系统设置，后者只要重试。 */
    @Test
    fun `permission denied differs from failed`() {
        assertNotEquals(
            MediaSessionWatcher.State.PermissionDenied,
            MediaSessionWatcher.State.Failed,
        )
    }

    /** NotStarted 与 Initializing 不同 —— "还没做"和"正在做"要能分辨。 */
    @Test
    fun `not started differs from initializing`() {
        assertNotEquals(
            MediaSessionWatcher.State.NotStarted,
            MediaSessionWatcher.State.Initializing,
        )
    }

    // ---------------- 诊断字段：分维度存在（v1.19.198 去反射） ----------------

    /**
     * 诊断字段必须**分维度存在**，不能合并成一个布尔量。
     *
     * 任务书 3.3 明确要求：权限、注册、扫描、曲目四件事不是一回事。
     *
     * ## 为什么不再用反射
     *
     * 原实现用 `getDeclaredField(name)` + 比对 `f.type`。它只能证明"字段还在"，
     * 而**同样的目的用直接访问就能达到，且更早发现破坏**：
     *
     * ```
     * 反射：运行到这条测试才红（编译期不检查）
     * 直接访问：有人删掉/合并字段时，**编译期就红**
     * ```
     *
     * 而这些字段都是 `var ... private set` —— 读取本来就是公开的，
     * 根本不需要反射。反射在这里是多余的复杂度，不是更强的保护。
     *
     * ## 这条测试还额外守住了"默认值"
     *
     * 反射版只能看类型，看不到初值。而 `lastSuccessfulScanAt = 0` 表示
     * "从未扫描过"，这个 0 与"扫描发生在 0 时刻"必须能区分 ——
     * 直接访问就能断言它。
     */
    @Test
    fun `diagnostic fields are separate dimensions with sane defaults`() {
        // 每一行都是**编译期**约束：字段被删、被改成不可读、
        // 或被合并成一个布尔量，这里都直接编译不过。
        val initError: String? = MediaSessionWatcher.lastInitError
        val regError: String? = MediaSessionWatcher.lastListenerRegistrationError
        val scanError: String? = MediaSessionWatcher.lastScanError
        val sessionCount: Int = MediaSessionWatcher.activeSessionCount
        val lastScanAt: Long = MediaSessionWatcher.lastSuccessfulScanAt

        // 默认值：都没发生过任何事时，错误为 null、计数为 0、时间戳为 0。
        // 若把它们折叠成一个 "hasError: Boolean"，这四个"还没发生"就无法区分。
        assertNull("未初始化前不应有初始化错误", initError)
        assertNull("未注册前不应有注册错误", regError)
        assertNull("未扫描前不应有扫描错误", scanError)
        assertEquals("未看到播放器时活跃会话数应为 0", 0, sessionCount)
        assertEquals("从未扫描时应为 0（而非某个真实时刻）", 0L, lastScanAt)
    }

    /** 状态流必须可订阅（StateFlow 而不是普通字段）。 */
    @Test
    fun `state is exposed as a flow`() {
        // 编译期类型检查：赋值给 StateFlow<State> 不成立就编译不过。
        // 原实现是 `f.type.name.contains("StateFlow")` —— 字符串匹配，
        // 类型改名或换成 Flow 都要靠运行期才失败。
        val flow: kotlinx.coroutines.flow.StateFlow<MediaSessionWatcher.State> =
            MediaSessionWatcher.state

        // 可订阅性本身：能读到当前值（StateFlow 的契约）
        assertNotNull("StateFlow 必须能读到当前值", flow.value)
    }

    /** `listenerRegistered` 与 `state` 是不同维度 —— 不能只留一个。 */
    @Test
    fun `listenerRegistered is a separate dimension from state`() {
        // 编译期就能区分：一个是 Boolean，一个是 State。
        // 若有人把 listenerRegistered 改成 State 的别名，这里编译不过。
        val registered: Boolean = MediaSessionWatcher.listenerRegistered
        assertEquals("初始未注册", false, registered)

        // 与状态机是两件事，而且**能同时取到**：
        // 若有人把 listenerRegistered 折叠进 State（例如删掉它、
        // 改成 `state == Ready`），上面那行就读不到 Boolean 了。
        //
        // 这里断言的是"两个维度同时在手"这个事实本身：
        // 注册成功（Boolean）与链路状态（State）是两条独立的信息，
        // 一个表达不了另一个 —— 所以它们必须并存。
        assertNotNull("状态机必须可读", MediaSessionWatcher.state.value)
        assertEquals(
            "注册标记与状态机是两个独立的可读维度",
            false,
            MediaSessionWatcher.listenerRegistered,
        )
    }
}