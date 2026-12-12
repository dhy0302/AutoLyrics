/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 音频捕获抽象层的契约测试（v1.19.69 第二阶段 P2-3 新增）。
 *
 * ## 这个测试在验证什么
 *
 * 不是验证 `AudioRecord` 的行为（那只能真机测），而是验证
 * **接口契约本身**——即 `FakeAudioCapture` 与 `AudioCaptureSession`
 * 必须遵守同一套语义。若两者语义不一致，用它写出来的状态机测试
 * 就毫无意义（测的是假实现，不是真实现）。
 *
 * ## 明确不覆盖的
 *
 * - 真实 `AudioRecord` 的初始化/读取/释放
 * - `MediaProjection` 授权流程
 * - 任何需要 Android 运行时的路径
 *
 * 这些必须真机验收，本文件里一条都不假装覆盖。
 */
class AudioCaptureContractTest {

    // ---------------- Fake 自身的行为 ----------------

    /** start 成功后应处于运行态。 */
    @Test
    fun `fake start sets running state`() {
        val fake = FakeAudioCapture()
        assertFalse("初始不应在运行", fake.isRunning)
        assertNull("默认启动应成功", fake.start())
        assertTrue("启动后应在运行", fake.isRunning)
        assertEquals(1, fake.startCalls)
    }

    /** start 预设失败时不应进入运行态。 */
    @Test
    fun `fake start failure leaves it stopped`() {
        val fake = FakeAudioCapture().apply {
            startResult = CaptureFailure.NotAllowed("denied")
        }
        val failure = fake.start()
        assertNotNull("应返回失败", failure)
        assertTrue("应是 NotAllowed 类型", failure is CaptureFailure.NotAllowed)
        assertFalse("失败后不应在运行", fake.isRunning)
    }

    /** stop 必须幂等（服务可能被重复回收）。 */
    @Test
    fun `fake stop is idempotent`() {
        val fake = FakeAudioCapture()
        fake.start()
        fake.stop()
        fake.stop()
        fake.stop()
        assertFalse(fake.isRunning)
        assertEquals("stop 应被调用 3 次（记录调用次数，不因重复而异常）", 3, fake.stopCalls)
    }

    /** 未启动时 read 应返回错误码，不应崩溃。 */
    @Test
    fun `fake read before start returns error`() {
        val fake = FakeAudioCapture()
        val buf = ByteArray(1024)
        val n = fake.read(buf)
        assertTrue("未启动时 read 应返回负数，实际 $n", n < 0)
        assertNotNull("应记录原因", fake.lastReadError)
    }

    /** 静音脚本应填满缓冲并返回完整长度。 */
    @Test
    fun `fake silence fills buffer`() {
        val fake = FakeAudioCapture().apply { defaultStep = FakeAudioCapture.ScriptStep.Silence }
        fake.start()
        val buf = ByteArray(1024)
        val n = fake.read(buf)
        assertEquals(1024, n)
        assertTrue("静音应全 0", buf.all { it == 0.toByte() })
    }

    /** 正弦脚本应产出非零数据（让分析器能算出能量）。 */
    @Test
    fun `fake sine produces non zero data`() {
        val fake = FakeAudioCapture().apply { defaultStep = FakeAudioCapture.ScriptStep.Sine }
        fake.start()
        val buf = ByteArray(1024)
        fake.read(buf)
        assertTrue(
            "正弦应产生非零样本",
            buf.any { it != 0.toByte() },
        )
    }

    /** 错误脚本应返回指定错误码并记录原因。 */
    @Test
    fun `fake error step returns code`() {
        val fake = FakeAudioCapture().apply {
            defaultStep = FakeAudioCapture.ScriptStep.Error(-6)   // ERROR_DEAD_OBJECT
        }
        fake.start()
        val n = fake.read(ByteArray(64))
        assertEquals(-6, n)
        assertTrue("应记录原因", fake.lastReadError?.contains("-6") == true)
    }

    /** 脚本应按顺序消费，用完后回落到默认行为。 */
    @Test
    fun `fake script is consumed in order`() {
        val fake = FakeAudioCapture().apply {
            script += FakeAudioCapture.ScriptStep.Error(-1)
            script += FakeAudioCapture.ScriptStep.Error(-2)
            defaultStep = FakeAudioCapture.ScriptStep.Silence
        }
        fake.start()
        val buf = ByteArray(64)
        assertEquals("第一次应返回 -1", -1, fake.read(buf))
        assertEquals("第二次应返回 -2", -2, fake.read(buf))
        assertEquals("脚本耗尽后应用默认（静音=满缓冲）", 64, fake.read(buf))
    }

    // ---------------- 两份实现的语义一致性 ----------------

    /**
     * 【契约】成功启动后 `isRunning` 必须为 true。
     *
     * 真实实现与 Fake 必须一致——否则用它写的状态机测试就是自欺。
     * 这里只断言 Fake（真实实现需要 Android 环境，见文件头说明），
     * 但把契约写清楚，将来写 Instrumentation 测试时可以直接复用这条断言。
     */
    @Test
    fun `contract running state after successful start`() {
        val fake = FakeAudioCapture()
        fake.start()
        assertTrue("契约：成功启动后 isRunning == true", fake.isRunning)
    }

    /**
     * 【契约】无论是否启动过，stop 都不得抛异常。
     *
     * 这条对真实实现尤其重要：`AudioRecord.release()` 在已释放后再调
     * 会抛 `IllegalStateException`，服务被系统重复回收时会踩到。
     */
    @Test
    fun `contract stop never throws`() {
        val never = FakeAudioCapture()
        never.stop()   // 从未 start 就 stop

        val started = FakeAudioCapture()
        started.start()
        started.stop()
        started.stop()

        // 能走到这里说明没有抛异常——这就是断言本身
        assertTrue("契约：stop 幂等且不抛", true)
    }
}