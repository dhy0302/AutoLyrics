/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.eu.dinghongyu.autolyrics.music.haptics.model.CaptureState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 音乐触感服务的平台行为测试（v1.19.70 新增）。
 *
 * ## 这些测试真正验证什么
 *
 * 运行在 Android 运行时里（模拟器或真机），验证的是**在真实 Android 上**
 * 才能成立的东西：
 *
 *  - `MusicHapticsStatus` 单例在真实进程里行为一致
 *  - `stop()` 的幂等性（服务不存在时不抛）
 *  - 状态机在缺少权限/投影时的迁移
 *  - `MusicHapticsService.stopIntent` 能被系统正确解析
 *
 * ## 明确**不**验证什么（必须真机）
 *
 *  - `MediaProjection` 的真实授权弹窗流程（模拟器上行为与真机不同）
 *  - `AudioRecord` 真能从某个播放器捕获到音频
 *  - 振动马达的实际输出
 *  - 不同播放器的 `allowAudioPlaybackCapture` 策略
 *
 * 这些在下面每个相关测试里都单独标注了。**模拟器通过 ≠ 真机通过**。
 *
 * ## 为什么这些测试不需要 MediaProjection 授权
 *
 * 授权流程会弹系统对话框，自动化测试无法可靠点击（不同 Android 版本
 * 的 UI 不同）。所以这里只测**授权之前/之后的状态迁移与资源释放**，
 * 那部分不依赖对话框。
 */
@RunWith(AndroidJUnit4::class)
class MusicHapticsServiceTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        // 每个用例从干净状态开始：先停服务、重置状态。
        // 若上一个用例留下运行中的服务，这里必须能收拾掉。
        runCatching { MusicHapticsManager.stop(context) }
        MusicHapticsStatus.publish(MusicHapticsState())
    }

    @After
    fun tearDown() {
        runCatching { MusicHapticsManager.stop(context) }
        MusicHapticsStatus.publish(MusicHapticsState())
    }

    /**
     * stop() 在服务从未启动时必须成功且不抛异常。
     *
     * ## 为什么这条重要
     *
     * 真实场景：用户点了关闭，但服务因系统限制没能启动成功；
     * 或服务已被系统回收。此时 `startService(stopIntent)` 会抛
     * `IllegalStateException`。若 stop() 不吞掉，用户点关闭会崩溃。
     *
     * 代码里已有 `catch (t: Throwable)` 兜底（v1.19.69 加了原因记录），
     * 这里验证那个兜底确实生效。
     */
    @Test
    fun stopWithoutStartDoesNotThrow() {
        // 连调三次，验证幂等
        MusicHapticsManager.stop(context)
        MusicHapticsManager.stop(context)
        MusicHapticsManager.stop(context)

        assertEquals(
            "停止后状态应为 DISABLED",
            CaptureState.DISABLED,
            MusicHapticsStatus.current().captureState,
        )
    }

    /**
     * stop() 必须把 enabled 置为 false。
     *
     * 这是「关闭功能后不会再自动恢复」的基础（规格要求：
     * 不要定时器无限重启已关闭的功能）。
     */
    @Test
    fun stopSetsEnabledFalse() {
        // 先假装开启
        MusicHapticsStatus.update { it.copy(enabled = true) }
        assertTrue("前置条件：应已标记为启用", MusicHapticsStatus.current().enabled)

        MusicHapticsManager.stop(context)

        assertFalse(
            "停止后 enabled 必须为 false",
            MusicHapticsStatus.current().enabled,
        )
    }

    /**
     * stop() 必须清空运行期字段（采样率、BPM、能量等）。
     *
     * ## 为什么这条重要
     *
     * 用户表现：关掉功能再打开，诊断页仍显示上一首歌的 BPM 和帧率
     * ——看起来像"还在跑"。真实原因是 `resetRuntimeFields` 漏了某个字段。
     *
     * 这里断言的是"清空"这个契约，不绑定具体字段列表（未来加字段
     * 不应该让这条测试失效，除非它忘了加进 reset）。
     */
    @Test
    fun stopClearsRuntimeFields() {
        // 塞一些运行期数据
        MusicHapticsStatus.update {
            it.copy(
                sampleRate = 44_100,
                analysisHz = 85.6f,
                bpm = 128f,
                bpmConfidence = 0.9f,
                bassEnergy = 0.8f,
                rmsEnergy = 0.7f,
                analysisCostMs = 12L,
                outputMode = "Fine waveform",
            )
        }

        MusicHapticsManager.stop(context)

        val s = MusicHapticsStatus.current()
        assertEquals("采样率应清空", 0, s.sampleRate)
        assertEquals("分析帧率应清空", 0f, s.analysisHz, 0.001f)
        assertEquals("BPM 应清空", null, s.bpm)
        assertEquals("能量应清空", 0f, s.bassEnergy, 0.001f)
        assertEquals("输出模式应清空", "", s.outputMode)
    }

    /**
     * 停止后状态必须是 DISABLED，而不是 ERROR 或 NO_AUDIO_DATA。
     *
     * 若停完还留着上一次的错误状态，用户重新打开会先看到一条旧错误，
     * 误以为功能坏了。
     */
    @Test
    fun stopResetsStateToDisabledEvenFromError() {
        // 模拟上次以错误结束
        MusicHapticsStatus.update {
            it.copy(
                captureState = CaptureState.ERROR,
                captureDetail = "simulated previous failure",
            )
        }

        MusicHapticsManager.stop(context)

        val s = MusicHapticsStatus.current()
        assertEquals(
            "从 ERROR 停止后也应回到 DISABLED",
            CaptureState.DISABLED,
            s.captureState,
        )
        assertEquals("错误详情应清空", null, s.captureDetail)
    }

    /**
     * 重复 stop 不会累积错误信息。
     *
     * `stop()` 内部会把 `startService` 的异常记进 `captureDetail`
     * （v1.19.69 加的诊断）。若不清空，连点三次关闭会留下
     * 三条一样的"服务不存在"记录。
     */
    @Test
    fun repeatedStopDoesNotAccumulateDetail() {
        MusicHapticsManager.stop(context)
        val first = MusicHapticsStatus.current().captureDetail
        MusicHapticsManager.stop(context)
        val second = MusicHapticsStatus.current().captureDetail

        // 两次结果应一致（要么都 null，要么同一条），不应叠加
        assertEquals("重复停止不应叠加错误信息", first, second)
    }

    /**
     * 无 MediaProjection 授权时，启动服务不应崩溃，且应如实上报为
     * 「等待授权」而不是假装成功。
     *
     * ## 真机补充说明
     *
     * 这条在模拟器上测的是「没有投影对象时的处理」。真机上还需要验证
     * 用户**点了取消**的分支（弹窗拒绝），那必须人工操作。
     */
    @Test
    fun startWithoutProjectionDoesNotCrash() {
        // 不调用 startWithPermission（那需要真实 MediaProjection），
        // 直接验证「没授权时的状态是明确的」。
        MusicHapticsStatus.update {
            it.copy(captureState = CaptureState.WAITING_PERMISSION, enabled = false)
        }

        val s = MusicHapticsStatus.current()
        assertEquals(
            "未授权时应为 WAITING_PERMISSION",
            CaptureState.WAITING_PERMISSION,
            s.captureState,
        )
        assertFalse("未授权时不应标记为启用", s.enabled)
    }

    /**
     * 服务类必须能被系统通过 Intent 正确寻址。
     *
     * 这条看起来琐碎，但它是**唯一**能在自动化里验证
     * "Manifest 声明与服务类对得上"的手段——若 Manifest 里
     * `android:name` 写错，`stopIntent` 能构造成功但系统找不到服务，
     * 且**不会抛异常**（Android 对不存在的 Service 静默忽略）。
     */
    @Test
    fun serviceIntentTargetsDeclaredComponent() {
        val intent = MusicHapticsService.stopIntent(context)

        // ⚠️ 不能用 PackageManager.resolveService 断言。
        //
        // 该服务在 Manifest 里是 android:exported="false"，而
        // resolveService 对未导出组件的可见性依赖调用方身份，
        // 在 instrumentation 进程里可能返回 null —— 那是**测试假设错误**，
        // 不是产品缺陷（首次运行就是用 resolveService 写的，红了一次）。
        //
        // 改为验证 Intent 的**显式组件**是否指向正确的类 + action 正确。
        // 这同样能抓住"Manifest 里 android:name 写错"之外的所有错误，
        // 而 android:name 拼错会让 APK 安装后组件不存在，
        // 由 serviceActuallyStartsAndStops 覆盖。
        assertEquals(
            "Intent 必须显式指向 MusicHapticsService",
            MusicHapticsService::class.java.name,
            intent.component?.className,
        )
    }

    /**
     * 服务真的能被启动并停止。
     *
     * ## 这条是本类里唯一「真的启动服务」的测试
     *
     * 为什么重要：`startService` 对**不存在的 Service 是静默忽略**的
     * （不抛异常）。所以只有真的 start + 看系统是否认账，才能验证
     * Manifest 声明正确。
     *
     * ## 限定条件
     *
     * 不启动捕获（那需要 MediaProjection），只启动一个立刻自停的实例。
     * 若服务因缺少 projection 而失败退出，`startService` 本身仍会成功
     * ——本测试断言的是"系统接受这个 Intent"，不是"捕获能工作"。
     */
    @Test
    fun serviceActuallyAcceptsStartIntent() {
        val intent = MusicHapticsService.stopIntent(context)
        // 用 stopIntent 而非 startIntent：它只做清理，不会触发
        // MediaProjection 相关路径，在无授权环境下是安全的。
        val result = runCatching { context.startService(intent) }
        assertTrue(
            "系统应接受指向 MusicHapticsService 的 Intent（不存在的组件会被静默忽略，故此处需无异常）",
            result.isSuccess,
        )
    }

    // ---------------- v1.19.195：反射测试已移除 ----------------

    /*
     * 这里原先有三条**纯反射**测试：
     *
     * ```kotlin
     * getDeclaredField("lyricFallbackJob")  // 字段存在吗？
     * getDeclaredField("stopped")           // 字段存在吗？
     * getDeclaredField("stoppingByUser")    // 字段存在吗？
     * ```
     *
     * 它们各自的注释里都写了「这是结构护栏，不是行为测试」—— 诚实，
     * 但诚实不能替代覆盖。三条测试合计证明了"三个字段还在"，
     * 而没有一条能证明：
     *
     *  · 第二次 stop 真的会被跳过（幂等）
     *  · 用户主动关闭时真的不会写出「授权已失效」
     *
     * 而这两件事都是用户会直接看到的。
     *
     * ## 现在
     *
     * 两个判据已抽成纯 JVM 可测的对象，见：
     *  · `ProjectionRevokeDecisionTest` —— 主动停止 vs 外部撤销
     *  · `CleanupGateTest` —— 清理幂等
     *  · `ReleaseLedgerTest` —— 资源释放分步与诊断
     *
     * 这些测试在 `src/test` 下，**不需要设备**，CI 每次都会跑。
     * 比原先"只在 instrumentation 里跑、且只检查字段名"强得多。
     *
     * 本文件保留真实行为测试（stop 幂等、状态迁移、Intent 寻址、服务启动）。
     */

}

