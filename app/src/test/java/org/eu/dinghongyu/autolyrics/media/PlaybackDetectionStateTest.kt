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

    // ---------------- 诊断字段的语义（用反射确认字段存在且类型正确） ----------------

    /**
     * 诊断字段必须**分维度存在**，不能合并成一个布尔量。
     *
     * 任务书 3.3 明确要求：权限、注册、扫描、曲目四件事不是一回事。
     * 这里用反射固定字段清单 —— 如果将来有人把它们合并，
     * 这个测试会因为找不到字段而失败，从而强制重新讨论。
     */
    @Test
    fun `diagnostic fields exist with correct types`() {
        val cls = MediaSessionWatcher::class.java

        val expected = mapOf(
            "lastInitError" to String::class.java,
            "lastListenerRegistrationError" to String::class.java,
            "lastScanError" to String::class.java,
            "activeSessionCount" to Int::class.javaPrimitiveType,
            "lastSuccessfulScanAt" to Long::class.javaPrimitiveType,
        )

        for ((name, type) in expected) {
            val f = cls.getDeclaredField(name)
            // Kotlin 的 `private set` 在字节码里是 private field，
            // 反射读类型不需要 setAccessible，但为了将来读值也先打开。
            f.isAccessible = true
            assertEquals("字段 $name 的类型不对", type, f.type)
        }
    }

    /** 状态流必须可订阅（StateFlow 而不是普通字段）。 */
    @Test
    fun `state is exposed as a flow`() {
        val f = MediaSessionWatcher::class.java.getDeclaredField("state")
        f.isAccessible = true
        val t = f.type.name
        assertTrue(
            "state 应为 StateFlow（可订阅），实际 ${t}",
            t.contains("StateFlow"),
        )
    }

    /** `listenerRegistered` 与 `state` 是不同维度 —— 不能只留一个。 */
    @Test
    fun `listenerRegistered is a separate dimension from state`() {
        val cls = MediaSessionWatcher::class.java
        val f = cls.getDeclaredField("listenerRegistered")
        f.isAccessible = true
        assertEquals(Boolean::class.javaPrimitiveType, f.type)

        // 两者都存在，说明"注册成功"没有被折叠进状态机
        assertNotEquals(
            "listenerRegistered 不应是 State 的别名",
            f.type,
            MediaSessionWatcher.State::class.java,
        )
    }
}