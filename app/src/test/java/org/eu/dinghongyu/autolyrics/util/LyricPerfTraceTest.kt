/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [LyricPerfTrace] 的语义测试（v1.19.189，任务书 3.3）。
 *
 * ## 这个文件修的是什么
 *
 * `recordParse()` 在 v1.19.189 之前**零调用点** —— 全仓库只有定义，没有
 * 任何地方写它。DebugScreen 那一行 `parse -` 因此永远显示 `-`。
 *
 * 一个永远没有数据的诊断字段比没有更糟：它让人以为"解析很快，不是瓶颈"，
 * 而实际上根本没测过。
 *
 * ## 为什么测语义而不是测数字
 *
 * 具体毫秒数不可断言（依赖机器）。这里断言的是**读数的含义**：
 *  · 没解析过 → `-1`（显示 `-`），不是上次的残留
 *  · 解析过 → 是本次的值
 *  · `beginLoad()` 必须清掉上一轮
 *
 * 这三条才是"这个数字能不能用来判断问题"的前提。
 */
class LyricPerfTraceTest {

    /**
     * 每个用例前重置。
     *
     * ⚠️ 必须做：`LyricPerfTrace` 是 `object`，状态跨用例共享。
     * 漏了这个，用例会互相污染 —— 而且失败信息会指向错误的用例。
     */
    @Before
    fun setUp() {
        LyricPerfTrace.reset()
    }

    @After
    fun tearDown() {
        LyricPerfTrace.reset()
    }

    /**
     * ⭐ **没解析过时必须是 -1，且摘要显示 `-`**。
     *
     * 这是"不谎报"的基线：新进程启动、或这次 load 命中了缓存而没有
     * 现场解析时，读数必须是"未测量"，不能是 0（0ms 会被读成"解析极快"）。
     */
    @Test
    fun `parse is unmeasured before any parse happens`() {
        assertEquals("未经解析时应为 -1", -1L, LyricPerfTrace.lastParseMs)
        assertTrue(
            "摘要里应显示 '-' 而不是 0ms（实际 ${LyricPerfTrace.summary()}）",
            LyricPerfTrace.summary().contains("parse -"),
        )
    }

    /** 记录后读到的就是记录的值。 */
    @Test
    fun `recordParse stores the value`() {
        LyricPerfTrace.recordParse(37L)
        assertEquals(37L, LyricPerfTrace.lastParseMs)
        assertTrue(LyricPerfTrace.summary().contains("parse 37ms"))
    }

    /**
     * ⭐⭐ **`beginLoad()` 必须清掉上一轮的解析耗时**。
     *
     * ## 不清会怎样（真实的谎报场景）
     *
     * ```
     * 第一次 load：走网络，解析 40ms → lastParseMs = 40
     * 第二次 load：命中内存缓存，压根没解析
     *              → 若不清，调试页仍显示 "parse 40ms"
     *              → 用户以为这次解析花了 40ms
     * ```
     *
     * 任务书 3.3 明确禁止「在缓存命中时伪造新的解析耗时」。
     */
    @Test
    fun `beginLoad clears stale parse time`() {
        LyricPerfTrace.recordParse(40L)
        assertEquals(40L, LyricPerfTrace.lastParseMs)

        // 下一次 load 开始（可能命中缓存，不会再有 recordParse）
        LyricPerfTrace.beginLoad()

        assertEquals(
            "新一轮 load 开始时，上一轮的解析耗时必须被清掉",
            -1L,
            LyricPerfTrace.lastParseMs,
        )
        assertTrue(
            "摘要应回到 '-'（实际 ${LyricPerfTrace.summary()}）",
            LyricPerfTrace.summary().contains("parse -"),
        )
    }

    /**
     * ⭐ **`beginLoad()` 不能误伤 load 总耗时与阶段**。
     *
     * 只清解析那个槽位。`recordLoad` 是在 `finally` 里调用的、发生在解析之后，
     * 所以两者时序上不冲突；但若有人"顺手"在 beginLoad 里调了 reset()，
     * 上一轮的 load 读数会被一起抹掉 —— 那是另一个方向的谎报。
     */
    @Test
    fun `beginLoad does not clobber load or stage`() {
        LyricPerfTrace.recordLoad(128L, LyricPerfTrace.Stage.NETWORK)
        LyricPerfTrace.recordParse(9L)

        LyricPerfTrace.beginLoad()

        assertEquals("load 耗时不该被 beginLoad 清掉", 128L, LyricPerfTrace.lastLoadMs)
        assertEquals(
            "阶段不该被 beginLoad 清掉（它由 recordLoad 更新）",
            LyricPerfTrace.Stage.NETWORK,
            LyricPerfTrace.lastStage,
        )
    }

    /** `reset()` 清全部三个字段（切歌 / 调试页重置用）。 */
    @Test
    fun `reset clears everything`() {
        LyricPerfTrace.recordLoad(128L, LyricPerfTrace.Stage.DISK_CACHE)
        LyricPerfTrace.recordParse(9L)

        LyricPerfTrace.reset()

        assertEquals(-1L, LyricPerfTrace.lastLoadMs)
        assertEquals(-1L, LyricPerfTrace.lastParseMs)
        assertEquals(LyricPerfTrace.Stage.UNKNOWN, LyricPerfTrace.lastStage)
        assertEquals("load - (-) · parse -", LyricPerfTrace.summary())
    }
}