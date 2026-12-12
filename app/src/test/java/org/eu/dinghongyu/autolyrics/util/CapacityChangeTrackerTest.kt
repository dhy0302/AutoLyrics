/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [CapacityChangeTracker] 的行为测试（v1.19.79 第六轮，P0-A）。
 *
 * ## 这个测试在固定什么
 *
 * 修复前 `AdvancedPage` 的容量防抖**从未执行过**：
 *
 * ```
 * LaunchedEffect(s.cacheMaxFiles, s.cacheMaxMegabytes) {   ← key 是被监听的状态
 *     snapshotFlow { s.cacheMaxFiles to s.cacheMaxMegabytes }
 *         .drop(1)                                          ← 丢掉唯一的一次发射
 *         .debounce(400)
 *         .collect { prune() }
 * }
 * ```
 *
 * 1. 改容量 → key 变化 → **旧 Effect 被取消**
 * 2. 新 Effect 的 `snapshotFlow` 立即发射当前值（已是新值）
 * 3. 被 `drop(1)` 丢弃 → 之后不再变化 → **没有第二次发射**
 *
 * 所以 `collect` 的 lambda 从未执行。
 *
 * 现在"变没变"的判定在 [CapacityChangeTracker] 里，生产与测试共用。
 * 本测试证明：改成新值 → 返回 true（会清理）；重复同一值 → 返回 false。
 */
class CapacityChangeTrackerTest {

    /** 任务书 A 第 6 条：文件数上限单独变化必须触发。 */
    @Test
    fun `changing file limit triggers`() {
        val t = CapacityChangeTracker(initialFiles = 500, initialMegabytes = 20)
        assertTrue("500→20 应触发清理", t.onObserved(files = 20, megabytes = 20))
    }

    /** 任务书 A 第 6 条：容量上限单独变化必须触发。 */
    @Test
    fun `changing megabyte limit triggers`() {
        val t = CapacityChangeTracker(initialFiles = 500, initialMegabytes = 20)
        assertTrue("20MB→5MB 应触发清理", t.onObserved(files = 500, megabytes = 5))
    }

    /** 两项同时变化也算变化（一次清理覆盖两者）。 */
    @Test
    fun `changing both triggers once`() {
        val t = CapacityChangeTracker(initialFiles = 500, initialMegabytes = 20)
        assertTrue(t.onObserved(files = 50, megabytes = 5))
    }

    /**
     * ⭐ 进入页面时**不应**触发清理。
     *
     * 这是原 `drop(1)` 想表达的语义。新实现通过"构造时就有初始基线"实现，
     * 而不是丢弃发射 —— 丢弃发射正是那个 bug 的成因。
     */
    @Test
    fun `initial observation does not trigger`() {
        val t = CapacityChangeTracker(initialFiles = 500, initialMegabytes = 20)
        assertFalse(
            "首次观测到与初始值相同的容量时不该清理（进入页面不清一次）",
            t.onObserved(files = 500, megabytes = 20),
        )
    }

    /** 同一值重复到达（重组、distinctUntilChanged 之后的残留）不该重复清理。 */
    @Test
    fun `repeated same value does not retrigger`() {
        val t = CapacityChangeTracker(initialFiles = 500, initialMegabytes = 20)
        assertTrue("第一次变化触发", t.onObserved(files = 50, megabytes = 20))
        assertFalse("同值再来不触发", t.onObserved(files = 50, megabytes = 20))
        assertFalse("再来一次也不触发", t.onObserved(files = 50, megabytes = 20))
    }

    /**
     * 连续拖动：每一步都算"变化"。
     *
     * ⚠️ 这里**只验证变化判据**（每一步都为 true）。
     * 把"连续拖动只清一次"交给 Compose 的 `debounce(400)` —— 那是时序节流，
     * 不该混进业务判据里（修复前把两件事混在一起，才导致难以验证）。
     *
     * 这个测试同时说明了为什么需要 debounce：若没有它，拖动一次滑块会
     * 触发几十次 prune（每次都是目录扫描）。
     */
    @Test
    fun `every step of a drag counts as a change`() {
        val t = CapacityChangeTracker(initialFiles = 500, initialMegabytes = 20)
        val steps = listOf(450, 400, 350, 300, 250, 200, 150, 100, 50)
        var triggers = 0
        steps.forEach { f ->
            if (t.onObserved(files = f, megabytes = 20)) triggers++
        }
        assertEquals("拖动 9 步，判据层面每步都是变化", steps.size, triggers)
    }

    /** 改回去也算变化（用户拖走了又拖回来，最终值不同仍需收敛）。 */
    @Test
    fun `dragging back still triggers`() {
        val t = CapacityChangeTracker(initialFiles = 500, initialMegabytes = 20)
        assertTrue(t.onObserved(files = 50, megabytes = 20))
        assertTrue("拖回 500 也是变化", t.onObserved(files = 500, megabytes = 20))
    }

    /** 基线必须跟随最后一次观测（否则会重复触发同一次变化）。 */
    @Test
    fun `baseline follows the last observation`() {
        val t = CapacityChangeTracker(initialFiles = 500, initialMegabytes = 20)
        t.onObserved(files = 50, megabytes = 5)
        assertEquals("基线应更新为最后观测值", 50 to 5, t.baseline())

        // 基于新基线：再改成 50/5 不该触发
        assertFalse(t.onObserved(files = 50, megabytes = 5))
        // 改成别的仍触发
        assertTrue(t.onObserved(files = 60, megabytes = 5))
    }

    /**
     * 任务书 A 第 7 条：**TTL 变化不能触发容量清理**。
     *
     * 本类只接收 files/megabytes 两个参数，TTL 根本不进这条链路 ——
     * 从签名上就杜绝了误触发。这条测试是把这个约束记录下来。
     */
    @Test
    fun `ttl changes cannot reach this tracker by construction`() {
        val t = CapacityChangeTracker(initialFiles = 500, initialMegabytes = 20)
        // 只有容量两个值能进来；改 TTL 时调用方不会调 onObserved（值没变）
        assertFalse(
            "仅改 TTL 时，容量值未变 → 不应触发清理",
            t.onObserved(files = 500, megabytes = 20),
        )
    }

    /** 设为"不限"（0）也是合法变化，应触发清理（把超额的清掉）。 */
    @Test
    fun `setting to unlimited triggers`() {
        val t = CapacityChangeTracker(initialFiles = 500, initialMegabytes = 20)
        assertTrue(t.onObserved(files = 0, megabytes = 0))
    }

    /** 从"不限"改为有限也应触发。 */
    @Test
    fun `switching from unlimited to limited triggers`() {
        val t = CapacityChangeTracker(initialFiles = 0, initialMegabytes = 0)
        assertTrue(t.onObserved(files = 500, megabytes = 20))
    }
}