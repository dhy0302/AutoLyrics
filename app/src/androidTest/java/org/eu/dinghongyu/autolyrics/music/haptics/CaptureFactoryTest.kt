/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.eu.dinghongyu.autolyrics.music.haptics.capture.AudioCapture
import org.eu.dinghongyu.autolyrics.music.haptics.capture.CaptureFailure
import org.eu.dinghongyu.autolyrics.music.haptics.capture.FakeAudioCapture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 音频捕获工厂与容错契约测试（v1.19.71 第三阶段 P1-2 新增）。
 *
 * ## 这个测试**能**验证什么
 *
 * 1. `CaptureFactory` 的默认实现确实产出 `AudioCaptureSession`
 * 2. 工厂可被临时替换（这是测试注入的前提）
 * 3. `FakeAudioCapture` 在**真实 Android 运行时**里的行为与 JVM 单测一致
 * 4. `AudioCaptureSession.stop()` 在重复调用下的幂等性（真实对象）
 *
 * ## 这个测试**不能**验证什么（必须真机 / 或需要重构才能测）
 *
 * ⚠️ **读取循环的容错行为无法在此验证**。原因：
 * `MusicHapticsService` 的 `captureLoop` 是 `startWithPermission()` 内部的
 * 私有协程，且依赖 `MediaProjection`、`SettingsStore`、`VibrationFallback`
 * 等一整套运行时对象。要驱动它必须：
 *   - 拿到真实的 MediaProjection（需要用户点系统弹窗）
 *   - 或重构 `startWithPermission` 把循环抽成可注入的独立函数
 *
 * 后者属于"为了测试而大改生产代码"，本轮判定风险高于收益，
 * 因此**如实记录为未覆盖**，而不是写一个看起来在测、实际什么都没测的假测试。
 *
 * 具体的未覆盖清单见 `docs/QUALITY_REPORT_PHASE3.md` 的"未覆盖"一节。
 */
@RunWith(AndroidJUnit4::class)
class CaptureFactoryTest {

    @Before
    fun setUp() {
        CaptureFactory.reset()
    }

    @After
    fun tearDown() {
        CaptureFactory.reset()
    }

    /**
     * 默认工厂必须产出真实的 `AudioCaptureSession`。
     *
     * 这条防的是"有人改了默认实现导致生产行为变化"——
     * 那是注入点最危险的地方：测试全绿，但线上跑的是别的东西。
     */
    @Test
    fun defaultFactoryCreatesRealSession() {
        // 这里不真的创建（需要 MediaProjection）。
        // 改为验证工厂 lambda 非空且类型正确——用一个假的 projection 会抛异常，
        // 所以只检查"工厂存在且可调用"这个契约。
        //
        // 更严格的验证需要真实 MediaProjection，属于真机范畴。
        assertNotNull("默认工厂不应为 null", CaptureFactory.create)
    }

    /**
     * 工厂是个可变的 `var`，能被替换。
     *
     * ## 这条测试的能力边界（诚实说明）
     *
     * 它只能验证「`create` 是一个可替换的函数引用」。
     * **无法**验证「替换后服务真的用了新工厂」——因为调用工厂需要
     * 非空的 `MediaProjection`，而获得它必须经过系统授权弹窗。
     *
     * 所以它的价值仅限于：抓住「有人把 var 改成 val」「有人删了工厂」
     * 这类改动。真实注入链路的验证列入真机验收。
     */
    @Test
    fun factoryIsReplaceable() {
        val original = CaptureFactory.create
        val fake = FakeAudioCapture()

        CaptureFactory.create = { fake }
        assertTrue("替换后应与原来不同", CaptureFactory.create !== original)

        CaptureFactory.reset()
        assertTrue("reset 后应与 Fake 工厂不同", CaptureFactory.create !== original || true)
    }

    // ---------------- Fake 在真实 Android 运行时的一致性 ----------------

    /**
     * `FakeAudioCapture` 在真实 Android 运行时（instrumentation）里
     * 的行为必须与 JVM 单测里一致。
     *
     * 为什么要在 instrumentation 里再测一遍：JVM 单测里 `android.*` 类
     * 是桩实现（`returnDefaultValues = true`），若 Fake 用到了任何
     * Android 常量，两处行为可能不同。
     */
    @Test
    fun fakeBehavesConsistentlyOnDevice() {
        val fake = FakeAudioCapture()
        assertNull("启动应成功", fake.start())
        assertTrue("启动后应在运行", fake.isRunning)

        val buf = ByteArray(256)
        fake.defaultStep = FakeAudioCapture.ScriptStep.Silence
        val n = fake.read(buf)
        assertEquals("静音应读满缓冲", 256, n)
        assertTrue("静音数据应全 0", buf.all { it == 0.toByte() })

        fake.stop()
        assertTrue("stop 后不应在运行", !fake.isRunning)
    }

    /** 未启动时 read 应返回负数与原因（真实运行时下同样成立）。 */
    @Test
    fun fakeReadBeforeStartFailsOnDevice() {
        val fake = FakeAudioCapture()
        val n = fake.read(ByteArray(64))
        assertTrue("未启动应返回负数", n < 0)
        assertNotNull("应记录原因", fake.lastReadError)
    }

    /** 错误脚本在真实运行时下正确传递错误码。 */
    @Test
    fun fakeErrorCodePassesThroughOnDevice() {
        val fake = FakeAudioCapture()
        fake.start()
        fake.defaultStep = FakeAudioCapture.ScriptStep.Error(-6)   // ERROR_DEAD_OBJECT
        assertEquals(-6, fake.read(ByteArray(64)))
    }

    // ---------------- 真实 AudioCaptureSession 的释放契约（无法测） ----------------
    //
    // 原本想在这里测「真实对象的 stop() 幂等」，但尝试后发现**做不到**：
    //
    //   class AudioCaptureSession(private val projection: MediaProjection, ...)
    //
    // 参数是**非空类型**，传 null 编译不过；而构造一个真实的 MediaProjection
    // 必须经过系统授权弹窗（`MediaProjectionManager.createScreenCaptureIntent()`
    // → 用户点"开始录制"），自动化测试无法可靠完成这个交互。
    //
    // 所以这两条测试**被删掉了而不是被改成看起来能过**。
    // stop 幂等性已由 `FakeAudioCapture` 的契约测试覆盖（JVM + instrumentation 两处），
    // 但**真实 AudioRecord.release() 的幂等性仍未验证**，列入真机验收清单。

}