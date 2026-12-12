/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.capture

/**
 * 音频捕获的抽象接口（v1.19.69 第二阶段 P2-3 新增）。
 *
 * ## 为什么需要它
 *
 * 本机没有 Android SDK、CI 里也没有可靠模拟器，`AudioRecord` /
 * `MediaProjection` 的真实行为**无法在自动化测试里验证**。但这不代表
 * 上层逻辑也没法测——`MusicHapticsService` 里真正复杂的是**状态机**：
 *
 *  - 什么时候该进 `CAPTURING`，什么时候该进 `NO_AUDIO_DATA`
 *  - 连续多少帧静音才算「播放器禁止捕获」
 *  - 出错后是否释放了资源
 *  - 切歌时是否重置了分析历史
 *
 * 这些全是纯逻辑，与 `AudioRecord` 无关。抽出接口后，可以用一个
 * [FakeAudioCapture] 精确控制"返回多少字节、返回什么错误码、
 * 第几次调用时失败"，把状态机钉死在测试里。
 *
 * ## 设计约束（重要）
 *
 * 接口必须**薄**。它只做「把系统 API 的调用转出去」，不允许在实现里
 * 加缓冲、加重试、改语义——否则测试验证的就不是真实行为了。
 *
 * 具体到 [start] 的返回值：用的是既有的 sealed [CaptureFailure]，
 * 而不是新造一套错误类型。这样真实实现与 Fake 共用同一套失败语义，
 * 测试断言可以直接对照生产代码的分类。
 */
interface AudioCapture {

    /**
     * 启动捕获。
     *
     * @return null 表示成功；非 null 是失败原因（含具体分类）
     */
    fun start(): CaptureFailure?

    /**
     * 读一批数据。
     *
     * @return 读取字节数；负数表示错误（沿用 `AudioRecord.ERROR_*` 的约定）
     */
    fun read(buffer: ByteArray): Int

    /**
     * 停止并释放。实现必须**幂等**——服务被系统回收时会被重复调用。
     */
    fun stop()

    /** 实际协商成功的采样率；0 表示未启动。 */
    val actualSampleRate: Int

    /** 实际协商成功的声道数。 */
    val actualChannels: Int

    /** 最近一次读取失败的原始原因（诊断用）；null 表示无错误。 */
    val lastReadError: String?

    /** 是否正在运行。 */
    val isRunning: Boolean
}

/**
 * 测试用的可控实现（v1.19.69）。
 *
 * ## 用法
 *
 * 通过 [script] 预设「每次 read 返回什么」，然后驱动服务/状态机，
 * 断言状态迁移与资源释放。
 *
 * ```kotlin
 * val fake = FakeAudioCapture().apply {
 *     script += ScriptStep.Silence(times = 50)   // 连续 50 次全静音
 * }
 * fake.start()   // → null（成功）
 * ```
 *
 * ## 为什么放在主源码而不是 test 源码
 *
 * `MusicHapticsService` 在 production 里也需要一个"永远不工作的捕获"
 * 用于降级路径（歌词辅助模式）。放在这里可以让生产与测试共用，
 * 避免两边各写一个行为不同的假实现。
 */
class FakeAudioCapture(
    override val actualSampleRate: Int = 44_100,
    override val actualChannels: Int = 2,
) : AudioCapture {

    /** 单次 read 的返回脚本。跑完后 [defaultStep] 生效。 */
    val script: MutableList<ScriptStep> = mutableListOf()

    /** 脚本耗尽后的默认行为。 */
    var defaultStep: ScriptStep = ScriptStep.Silence

    /** start 的预设结果（默认成功）。 */
    var startResult: CaptureFailure? = null

    override var lastReadError: String? = null
        private set

    override var isRunning: Boolean = false
        private set

    /** start / read / stop 各被调用了多少次，用于断言资源释放。 */
    var startCalls = 0
        private set
    var readCalls = 0
        private set
    var stopCalls = 0
        private set

    private var stepIndex = 0

    override fun start(): CaptureFailure? {
        startCalls++
        if (startResult != null) return startResult
        isRunning = true
        return null
    }

    override fun read(buffer: ByteArray): Int {
        readCalls++
        if (!isRunning) {
            lastReadError = "not running"
            return ERROR_INVALID_OPERATION
        }
        val step = script.getOrNull(stepIndex) ?: defaultStep
        if (stepIndex < script.size) stepIndex++

        return when (step) {
            ScriptStep.Silence -> {
                // 填充 0（PCM16 静音），返回满缓冲
                buffer.fill(0)
                lastReadError = null
                buffer.size
            }

            ScriptStep.Sine -> {
                // 简单正弦：让分析器能算出非零能量
                val frames = buffer.size / 4      // 立体声 16bit
                for (i in 0 until frames) {
                    val v = (kotlin.math.sin(i * 0.06) * 12000).toInt()
                    buffer[i * 4] = (v and 0xFF).toByte()
                    buffer[i * 4 + 1] = ((v shr 8) and 0xFF).toByte()
                    buffer[i * 4 + 2] = (v and 0xFF).toByte()
                    buffer[i * 4 + 3] = ((v shr 8) and 0xFF).toByte()
                }
                lastReadError = null
                buffer.size
            }

            ScriptStep.ZeroBytes -> {
                // 读到 0 字节：服务应 delay 后继续，不算错误
                lastReadError = null
                0
            }

            is ScriptStep.Error -> {
                lastReadError = "fake: " + step.code
                step.code
            }
        }
    }

    override fun stop() {
        stopCalls++
        isRunning = false
    }

    /** 一次 read 的预设行为。 */
    sealed class ScriptStep {
        /** 全静音（PCM 全 0）。 */
        object Silence : ScriptStep()

        /** 合成的正弦波，用于让分析器产出非零能量。 */
        object Sine : ScriptStep()

        /** 返回 0 字节（相当于这一批没数据）。 */
        object ZeroBytes : ScriptStep()

        /** 返回指定错误码（如 `AudioRecord.ERROR_DEAD_OBJECT`）。 */
        class Error(val code: Int) : ScriptStep()
    }

    companion object {
        /** 与 `AudioRecord.ERROR_INVALID_OPERATION` 同值，避免测试代码依赖 Android 类。 */
        const val ERROR_INVALID_OPERATION = -3
    }
}