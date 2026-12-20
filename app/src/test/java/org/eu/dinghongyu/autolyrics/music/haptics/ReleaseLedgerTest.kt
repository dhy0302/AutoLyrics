/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 资源释放的分步执行与诊断（v1.19.195，任务书 5.5）。
 *
 * ## 修复的是什么
 *
 * `MusicHapticsService.releaseCapture()` 原来是：
 *
 * ```kotlin
 * runCatching { captureSession?.stop() }
 * captureSession = null
 * runCatching { projection?.stop() }
 * projection = null
 * ```
 *
 * `AudioRecord.release()` 在某些 ROM 上会抛 `IllegalStateException`。
 * 被 `runCatching` 吞掉之后**没有任何痕迹** —— 用户报"关掉后仍在采集"
 * 时完全无从下手，而这类泄漏会一直占着音频通路直到进程结束。
 *
 * ## 这个文件测什么
 *
 * [ReleaseLedger] 的行为契约，纯 JVM 可跑（它不依赖 Android）：
 *  · 一步失败**不阻止**后续步骤（否则 projection 会挂着）
 *  · 失败被如实记录，成功时不留噪声
 *  · 「本来就没东西可释放」算成功（重复 stop 是正常路径）
 *
 * ## 明确不覆盖
 *
 * 真实 `AudioRecord` 的释放行为、`MediaProjection` 的撤销回调 ——
 * 那些必须真机。本文件一条都不假装覆盖。
 */
class ReleaseLedgerTest {

    /**
     * ⭐ **全部成功时 `summaryOrNull()` 必须是 null**。
     *
     * 这个值会写进 `MusicHapticsStatus.captureDetail`，而那个字段在
     * 正常状态下必须为空 —— 否则界面上会一直挂着一句无害的技术信息，
     * 用户以为出了问题。
     */
    @Test
    fun `all steps succeed yields no diagnostic noise`() {
        val ledger = ReleaseLedger()
        ledger.step("captureSession.stop") { }
        ledger.step("projection.stop") { }

        assertTrue("全部成功时 allOk 应为 true", ledger.allOk)
        assertNull(
            "全成功不该写诊断（否则界面上会常驻一句无害信息）",
            ledger.summaryOrNull(),
        )
        assertEquals("应记录两步", 2, ledger.recorded().size)
    }

    /**
     * ⭐⭐⭐ **一步失败不得阻止后续步骤**。
     *
     * 这是本类最重要的不变量。想象 `AudioRecord.release()` 抛异常后
     * 直接 `return`：`projection.stop()` 就永远不会被调用，投屏指示器
     * 会一直挂在系统通知栏里 —— 用户看到"音乐触感关了但还在投屏"。
     *
     * 一个异常不该让另一个完全无关的资源泄漏。
     */
    @Test
    fun `a failing step does not abort the following ones`() {
        val ledger = ReleaseLedger()
        val executed = mutableListOf<String>()

        ledger.step("captureSession.stop") { executed += "a" }
        val second = ledger.step("audioRecord.release") {
            throw IllegalStateException("release() called on an uninitialized AudioRecord")
        }
        ledger.step("projection.stop") { executed += "c" }

        assertFalse("失败步骤应返回 false", second)
        assertEquals(
            "后续步骤必须照常执行（否则 projection 会挂着）",
            listOf("a", "c"),
            executed,
        )
        assertEquals("三步都应被记录", 3, ledger.recorded().size)
    }

    /**
     * **失败原因必须进诊断**，且带上异常类型与消息。
     *
     * 只记"失败了"没法排查。用户报"关不掉"时，我们需要知道是哪个对象、
     * 抛了什么。这里连异常类名一起断言 —— 不同原因（未初始化 / 已被释放）
     * 区分的正是类名与消息。
     */
    @Test
    fun `failure is recorded with type and message`() {
        val ledger = ReleaseLedger()
        ledger.step("audioRecord.release") {
            throw IllegalStateException("release() called on an uninitialized AudioRecord")
        }

        val summary = ledger.summaryOrNull()
        assertNotNull("有失败时必须产出诊断", summary)
        assertTrue("应包含步骤名，实际：$summary", summary!!.contains("audioRecord.release"))
        assertTrue("应包含异常类型，实际：$summary", summary.contains("IllegalStateException"))
        assertTrue(
            "应包含异常消息，实际：$summary",
            summary.contains("uninitialized AudioRecord"),
        )
    }

    /**
     * ⭐ **"没有对象可释放"算成功**。
     *
     * 重复 stop 是正常路径：`ACTION_STOP` → `stopSelf` → `onDestroy`
     * 三条路都会到达 `stopEverything()`，第一次之后 `captureSession`
     * 就是 null 了。
     *
     * 若把 null 报成失败，诊断信息会永远带着噪声 —— 真正的失败反而被淹没。
     * `captureSession?.stop()` 在 null 时是**无操作且成功**的。
     */
    @Test
    fun `releasing nothing counts as success`() {
        val ledger = ReleaseLedger()
        var session: Any? = null
        ledger.step("captureSession.stop") { session?.toString() }

        assertTrue("null 对象上的释放应算成功", ledger.allOk)
        assertNull(ledger.summaryOrNull())
    }

    /**
     * ⭐ **多步失败应全部出现在诊断里**（不是只报第一个）。
     *
     * 若只报第一个，修完第一个才发现还有第二个 —— 排障要来回几轮。
     */
    @Test
    fun `multiple failures are all reported`() {
        val ledger = ReleaseLedger()
        ledger.step("captureSession.stop") { throw RuntimeException("boom") }
        ledger.step("projection.stop") { throw IllegalStateException("gone") }

        assertEquals("两步都应记为失败", 2, ledger.failures().size)

        val summary = ledger.summaryOrNull()!!
        assertTrue("应含第一步", summary.contains("captureSession.stop"))
        assertTrue("应含第二步", summary.contains("projection.stop"))
        // 用分号分隔，便于一行展示
        assertTrue("多步之间应用分号分隔，实际：$summary", summary.contains("; "))
    }

    /**
     * **成功与失败混合时，诊断只含失败项**。
     *
     * 诊断里掺进成功的步骤名会让"到底哪一步坏了"变得需要逐行读。
     */
    @Test
    fun `diagnostic contains only the failing steps`() {
        val ledger = ReleaseLedger()
        ledger.step("a.ok") { }
        ledger.step("b.bad") { throw RuntimeException("x") }
        ledger.step("c.ok") { }

        val summary = ledger.summaryOrNull()!!
        assertFalse("不该出现成功的步骤名", summary.contains("a.ok"))
        assertFalse("不该出现成功的步骤名", summary.contains("c.ok"))
        assertTrue("应出现失败的步骤名", summary.contains("b.bad"))
    }

    /**
     * ⭐ **抛出 `CancellationException` 也按失败记录，而不是向上传播**。
     *
     * 释放逻辑跑在服务销毁路径上。若把取消当成控制流往上抛，
     * 它会走完一个 `CoroutineScope` 的取消传播 —— 而这里根本不在协程里，
     * 抛出去就是崩溃。用户点关闭不该看到崩溃。
     *
     * 单测层面表达为：**任何 Throwable 都被捕获**。
     */
    @Test
    fun `any throwable is captured not propagated`() {
        val ledger = ReleaseLedger()
        val ok = ledger.step("weird") {
            throw kotlinx.coroutines.CancellationException("cancelled")
        }
        assertFalse("取消也算这一步失败", ok)
        assertTrue(
            "诊断里应能看到它（而不是静默）",
            ledger.summaryOrNull()!!.contains("CancellationException"),
        )
    }

    /**
     * **零步骤时不算失败**。
     *
     * 某些路径可能没有任何资源需要释放（服务还没开始捕获就被销毁）。
     * 此时 `allOk` 应为 true、诊断为 null —— 空集合的"全部"是 true。
     */
    @Test
    fun `empty ledger is ok`() {
        val ledger = ReleaseLedger()
        assertTrue(ledger.allOk)
        assertNull(ledger.summaryOrNull())
        assertTrue(ledger.failures().isEmpty())
    }
}