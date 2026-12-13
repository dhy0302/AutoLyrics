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
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/**
 * 初始化代次的**生产字段**行为测试（v1.20.2，第八轮 C-1）。
 *
 * ## 为什么直接测生产对象
 *
 * 上一版草稿里我写了一个 `GenGate` 内部类"复刻"代次判定 —— 那是任务书
 * 明令禁止的"复制一份算法自测"：生产代码改了它不会失败，等于没测。
 *
 * 这里改为：**通过反射拿 `MediaSessionWatcher` 真实的 `initGeneration` 字段**，
 * 调真实的 `stop()`，断言真实的代次变化。生产逻辑一旦改动，这些断言会失效。
 *
 * ## 测什么、不测什么（证明边界）
 *
 * | 覆盖 | 不覆盖 |
 * | --- | --- |
 * | 字段存在且是 `AtomicInteger` | `start()` 是否在每个返回点都做了校验（靠代码审查） |
 * | `stop()` 确实推进代次 | 真实 Binder 慢调用下的时序 |
 * | 代次单调递增、不复用 | 端到端"stop 后不会回到 Ready" |
 *
 * ⚠️ 最后一行是**明确缺口**：需要可控的慢 `MediaSessionManager`
 * （项目里没有注入点），本轮未做。**不把本文件当成竞态已被端到端证明。**
 *
 * ## ⚠️ 方法名不能用反引号带空格
 *
 * androidTest 的 class 要被 dex，而 D8 在 DEX < 040 时**拒绝含空格的方法名**
 *（Kotlin 编译能过、JVM 单测也能过，只在 `dexBuilder*AndroidTest` 阶段炸）。
 * 这个坑本项目踩过两次，可读的完整表述放在各方法的 KDoc 里。
 *
 * ## 为什么放在 androidTest 而不是 test
 *
 * `MediaSessionWatcher` 是 `object`，类初始化时会构造 `HandlerThread` 并
 * `start()`、再构造 `Handler`。这些是**真实的 Android 类**，纯 JVM 单测里
 * 即使 `isReturnDefaultValues = true` 也只影响方法返回值，构造与 `start()`
 * 的行为不可依赖。放到带 Android 运行时的环境里才谈得上真实。
 */
@RunWith(AndroidJUnit4::class)
class InitGenerationTest {

    private val cls = MediaSessionWatcher::class.java

    private fun genOf(): Int {
        val f = cls.getDeclaredField("initGeneration").apply { isAccessible = true }
        return (f.get(MediaSessionWatcher) as AtomicInteger).get()
    }

    /**
     * 字段必须是 `AtomicInteger`。
     *
     * 若是普通 `Int`，`incrementAndGet` 会退化成非原子读改写，
     * 并发下丢更新 —— 代次一旦重复，校验就失去意义。
     */
    @Test
    fun generation_isAtomic() {
        val f = cls.getDeclaredField("initGeneration").apply { isAccessible = true }
        assertEquals(
            "必须是 AtomicInteger（普通 Int 在并发下会丢更新，代次重复则校验失效）",
            AtomicInteger::class.java,
            f.type,
        )
    }

    /**
     * ⭐ `stop()` 必须推进代次。
     *
     * 这是竞态修复的关键一环：stop 之后，任何在途 `start()` 领到的代次
     * 都不再等于当前值，于是它的 `publishStateIfCurrent` 会拒绝发布。
     *
     * 若这条失败，说明 stop 没有让在途初始化作废 → 竞态修复无效。
     */
    @Test
    fun stop_advancesGeneration() {
        val before = genOf()
        MediaSessionWatcher.stop()
        val after = genOf()

        assertNotEquals(
            "stop() 必须推进代次，否则在途 start 会把状态覆盖回 Ready",
            before,
            after,
        )
    }

    /** 连续 stop 每次都推进（不能只推一次就失效）。 */
    @Test
    fun everyStop_advancesGeneration() {
        val g0 = genOf()
        MediaSessionWatcher.stop()
        val g1 = genOf()
        MediaSessionWatcher.stop()
        val g2 = genOf()

        assertNotEquals(g0, g1)
        assertNotEquals(g1, g2)
        assertEquals("两次 stop 应推进 2", 2, g2 - g0)
    }

    /** 代次单调递增，每次恰好 +1。 */
    @Test
    fun generation_neverDecreases() {
        var last = genOf()
        repeat(20) {
            MediaSessionWatcher.stop()
            val cur = genOf()
            assertEquals("每次 stop 应恰好 +1", last + 1, cur)
            last = cur
        }
    }

    /**
     * stop 之后状态必须是 `NotStarted`。
     *
     * 这一条与代次配合，共同保证"停止之后 UI 不会再认为已就绪"。
     */
    @Test
    fun stop_publishesNotStartedState() {
        MediaSessionWatcher.stop()
        assertEquals(
            "stop 之后状态必须是 NotStarted",
            MediaSessionWatcher.State.NotStarted,
            MediaSessionWatcher.state.value,
        )
    }

    /** stop 幂等：重复调用不抛、状态一致。 */
    @Test
    fun stop_isIdempotent() {
        repeat(3) { MediaSessionWatcher.stop() }
        assertEquals(MediaSessionWatcher.State.NotStarted, MediaSessionWatcher.state.value)
    }
}