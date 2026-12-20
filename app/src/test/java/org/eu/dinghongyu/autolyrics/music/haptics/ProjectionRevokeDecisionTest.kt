/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics

import org.eu.dinghongyu.autolyrics.music.haptics.ProjectionRevokeDecision.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 投屏撤销回调的决策（v1.19.195，任务书 5.4）。
 *
 * ## 取代了什么
 *
 * `MusicHapticsServiceTest` 里原有一条反射测试：
 *
 * ```kotlin
 * fun stoppingByUserFlagExists() {
 *     assertTrue(cls.getDeclaredField("stoppingByUser").isSuccess)
 *     assertEquals(Boolean::class.javaPrimitiveType, f.type)
 * }
 * ```
 *
 * 它证明了**字段还在且是布尔**。它没有证明——也无法证明——这个字段
 * 用对了。而用错的后果是用户直接看到一句错误提示：
 *
 * ```
 * 投影授权已失效，需重新授权
 * ```
 *
 * 用户点的是「关闭音乐触感」，系统却告诉他授权失效了。他会去系统设置里
 * 反复重授权，怎么都好不了。
 */
class ProjectionRevokeDecisionTest {

    /**
     * ⭐⭐⭐ **我们主动停止时，不得报告「授权失效」**。
     *
     * 这是这条判据存在的全部理由。`releaseCapture()` 会调 `projection.stop()`，
     * 那个调用**同步触发** `onStop()` 回调 —— 与用户从系统指示器撤销
     * 走的是同一条路径。不区分就会把"用户自己关的"报成"授权坏了"。
     */
    @Test
    fun `user initiated stop does not report revocation`() {
        assertEquals(
            "主动停止时必须忽略，不写 REVOKED 提示",
            Outcome.IGNORE,
            ProjectionRevokeDecision.decide(stoppingByUser = true),
        )
    }

    /**
     * ⭐ **外部撤销必须如实报告**。
     *
     * 用户从系统投屏指示器关掉、或系统终止投影时，`stoppingByUser` 为 false。
     * 这种情况**必须**写 REVOKED —— 否则歌词突然不动了，用户不知道为什么，
     * 也不知道要去重新授权。
     *
     * 两个方向都要测：只测一个方向的话，把 `decide()` 写成恒返回 IGNORE
     * 也能通过 —— 那样"授权失效"就再也不会提示了。
     */
    @Test
    fun `external revocation is reported`() {
        assertEquals(
            "外部撤销必须写 REVOKED 并提示重新授权",
            Outcome.REPORT_REVOKED,
            ProjectionRevokeDecision.decide(stoppingByUser = false),
        )
    }

    /**
     * ⭐ **两种输入的结论必须相反**。
     *
     * 这条防的是"两个分支返回同一个值"这类错误 —— 例如重构时
     * 把 if 写反、或把两个分支都改成 return。上面两条各自断言了具体值，
     * 这条额外锁住"它们确实是两个不同的结果"。
     */
    @Test
    fun `the two inputs yield opposite outcomes`() {
        val a = ProjectionRevokeDecision.decide(true)
        val b = ProjectionRevokeDecision.decide(false)
        assertTrue(
            "主动停止与外部撤销必须产生不同结论（否则这条判据没有意义）",
            a != b,
        )
    }

    /**
     * 判据是**纯函数**：同样输入永远同样输出，没有隐藏状态。
     *
     * 若它将来读了什么全局标志，这条会失败 —— 那是有价值的提醒，
     * 因为读全局状态意味着这个决策不再能被确定性推理。
     */
    @Test
    fun `decision is deterministic`() {
        repeat(5) {
            assertEquals(Outcome.IGNORE, ProjectionRevokeDecision.decide(true))
            assertEquals(Outcome.REPORT_REVOKED, ProjectionRevokeDecision.decide(false))
        }
    }
}

/**
 * 清理流程的幂等闸门（v1.19.195，任务书 5.4）。
 *
 * ## 取代了什么
 *
 * 原有一条反射测试断言 `stopped` 字段存在且是 Boolean。它没证明
 * "第二次调用会跳过" —— 而那才是幂等的实质。
 *
 * 重复清理的代价不是抽象的：每一步都涉及资源释放与状态写入，
 * 重复执行会把 `DISABLED` 状态再写一遍、把 `stopSelf()` 再调一次。
 * 目前侥幸不出错，但任何新增清理步骤都必须自己保证幂等 ——
 * 这是没有机制强制的隐性契约。
 */
class CleanupGateTest {

    /**
     * ⭐⭐ **第一次进入返回 true，之后返回 false**。
     *
     * 这就是幂等的全部定义。三条路径（ACTION_STOP / onStop→onDestroy /
     * 直接 onDestroy）会依次到达，只有第一条应该执行清理。
     */
    @Test
    fun `only the first entry proceeds`() {
        val gate = CleanupGate()
        assertTrue("第一次应放行", gate.tryEnter())
        assertFalse("第二次必须拦住", gate.tryEnter())
        assertFalse("第三次同样拦住", gate.tryEnter())
    }

    /**
     * ⭐⭐ **`reset()` 之后可以再次进入**。
     *
     * 服务实例会被复用：用户关掉功能再打开时，`ACTION_START` 会在
     * 同一次 `onCreate` 之后再来。若闸门一直是"已进入"，第二次关闭
     * 就**完全没反应** —— 用户点了关闭，什么都没发生。
     *
     * 这正是 `onStartCommand` 里 `stopped = false` 存在的原因。
     */
    @Test
    fun `reset allows the next lifecycle to clean up again`() {
        val gate = CleanupGate()
        assertTrue(gate.tryEnter())
        assertFalse("第一轮已进入", gate.tryEnter())

        gate.reset()

        assertTrue("重置后应能再次进入（用户关掉再打开的场景）", gate.tryEnter())
        assertFalse("新一轮的第二次仍要拦住", gate.tryEnter())
    }

    /**
     * **初始状态未进入**。
     *
     * 若初值是 true，服务的**第一次**关闭就什么都不做 —— 资源全泄漏。
     */
    @Test
    fun `starts unentered`() {
        val gate = CleanupGate()
        assertFalse("新建的闸门不该是已进入状态", gate.hasEntered)
        assertTrue("第一次进入必须放行", gate.tryEnter())
    }

    /**
     * **进入即标记，不等清理做完**。
     *
     * 这是刻意的语义：若等清理完成才标记，中途抛异常或服务被系统杀掉时
     * 标记永远不置位，下次进来会重跑一遍可能已部分完成的副作用。
     *
     * 表现：`tryEnter()` 返回 true 之后，即使调用方立刻放弃清理，
     * 闸门也已经是"已进入"。
     */
    @Test
    fun `entering marks immediately even if caller abandons`() {
        val gate = CleanupGate()
        gate.tryEnter()
        // 调用方"放弃清理"——闸门状态不受影响
        assertTrue("进入即标记，与调用方后续是否真的清理无关", gate.hasEntered)
        assertFalse("因此后续调用必须被拦住", gate.tryEnter())
    }

    /** `reset()` 可重复调用（幂等）。 */
    @Test
    fun `reset is idempotent`() {
        val gate = CleanupGate()
        gate.reset()
        gate.reset()
        assertFalse(gate.hasEntered)
        assertTrue(gate.tryEnter())
    }
}