/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.capture

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * AudioPlaybackCapture 会话封装（v1.19.63 新增）。
 *
 * ## 这是整个功能唯一不可替代的能力
 *
 * `AudioPlaybackCaptureConfiguration` 让本应用能读到**其他应用播放的、
 * 允许被捕获的音频**。没有它就只能退到歌词辅助（降级方案）。
 *
 * ## ⚠️ 三条硬约束（规格反复强调，实现必须遵守）
 *
 * 1. **捕获到的是混音，不是分轨**。拿不到独立的鼓/人声/贝斯。
 * 2. **必须遵守平台捕获策略**：播放器的音频用途要符合
 *    `AudioAttributes.USAGE_MEDIA`、`allowAudioPlaybackCapture` 要允许、
 *    DRM/受保护内容不可绕过。本类**不做任何绕过尝试**。
 * 3. **MediaProjection 不是永久授权**，用户可随时撤销，系统可随时终止。
 *
 * ## 生命周期
 *
 * [start] 创建 AudioRecord 并开始读取；[stop] 停止并释放。
 * 两者都必须幂等 —— 服务被系统回收时会重复调用。
 */
@RequiresApi(Build.VERSION_CODES.Q)
class AudioCaptureSession(
    private val projection: MediaProjection,
    private val sampleRate: Int = DEFAULT_SAMPLE_RATE,
    private val channels: Int = DEFAULT_CHANNELS,
) : AudioCapture {
    private var record: AudioRecord? = null

    /** 实际协商成功的采样率（可能与请求值不同，AudioRecord 有权调整）。 */
    @Volatile
    override var actualSampleRate: Int = sampleRate
        private set

    /** 实际协商成功的声道数。 */
    @Volatile
    override var actualChannels: Int = channels
        private set

    /** 环形缓冲字节数。 */
    @Volatile
    var bufferSizeBytes: Int = 0
        private set

    /** 是否正在运行。 */
    @Volatile
    override var isRunning: Boolean = false
        private set

    /**
     * v1.19.68（工程整改 B1-2）：最近一次读取失败的原始原因。
     *
     * 此前 `read()` 把所有 Throwable 折叠成 `AudioRecord.ERROR_INVALID_OPERATION`，
     * 上层只看到"读了负数"，无法区分：
     *  - `ERROR_DEAD_OBJECT`（设备/会话掉线，不可恢复）
     *  - `SecurityException`（权限被撤，需重新授权）
     *  - `IllegalStateException`（未初始化/已释放）
     *
     * 任务书要求"诊断信息应尽可能保留原始错误原因"，所以这里把
     * 异常类名与消息留下来供诊断页读取，而不是丢弃。
     */
    @Volatile
    override var lastReadError: String? = null
        private set

    /**
     * 启动捕获。
     *
     * @return null 表示成功；非 null 是失败原因（用于状态机与诊断）
     */
    override fun start(): CaptureFailure? {
        if (isRunning) return null

        // v1.19.65：立体声失败时自动退回单声道。
        //
        // 某些播放器/音轨是纯单声道输出，AudioRecord 以立体声请求时
        // 可能拿到「成功但静音」的结果。这里先按立体声试，
        // 若 minBufferSize 异常再用单声道重试一次。
        var channelMask = if (channels >= 2) {
            AudioFormat.CHANNEL_IN_STEREO
        } else {
            AudioFormat.CHANNEL_IN_MONO
        }

        // --- 配置捕获 ---
        val config = try {
            android.media.AudioPlaybackCaptureConfiguration.Builder(projection)
                // USAGE_MEDIA 是音乐播放的标准用途，也是唯一合理的选择。
                // 规格：不要为了「抓得更多」而乱加其他用途。
                .addMatchingUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .build()
        } catch (t: Throwable) {
            return CaptureFailure.ConfigFailed(t.javaClass.simpleName + ": " + t.message)
        }

        // --- 创建 AudioRecord ---
        var minBuf = try {
            AudioRecord.getMinBufferSize(
                sampleRate,
                channelMask,
                AudioFormat.ENCODING_PCM_16BIT,
            )
        } catch (t: Throwable) {
            return CaptureFailure.InitFailed("getMinBufferSize: " + t.message)
        }
        // 立体声不被支持时退回单声道再试一次
        if (minBuf <= 0 && channelMask == AudioFormat.CHANNEL_IN_STEREO) {
            channelMask = AudioFormat.CHANNEL_IN_MONO
            minBuf = try {
                AudioRecord.getMinBufferSize(
                    sampleRate,
                    channelMask,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
            } catch (t: Throwable) {
                return CaptureFailure.InitFailed("getMinBufferSize(mono): " + t.message)
            }
        }
        if (minBuf <= 0) {
            return CaptureFailure.InitFailed("getMinBufferSize returned $minBuf")
        }
        // 取 4 倍最小缓冲：太小会频繁 underrun（读不到数据就报 NO_AUDIO_DATA，
        // 与「播放器禁止捕获」撞成同一个症状，很难区分）。
        bufferSizeBytes = minBuf * 4

        val rec = try {
            AudioRecord.Builder()
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(channelMask)
                        .build(),
                )
                .setBufferSizeInBytes(bufferSizeBytes)
                .setAudioPlaybackCaptureConfig(config)
                .build()
        } catch (t: Throwable) {
            // 这里最常见的失败原因就是「策略不允许捕获」，
            // 所以单独归到 CaptureFailure 的对应档位，方便诊断页显示准确原因。
            return CaptureFailure.NotAllowed(t.javaClass.simpleName + ": " + t.message)
        }

        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return CaptureFailure.InitFailed("AudioRecord state=${rec.state}")
        }

        actualSampleRate = rec.sampleRate.takeIf { it > 0 } ?: sampleRate
        actualChannels = if (channelMask == AudioFormat.CHANNEL_IN_STEREO) 2 else 1

        return try {
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                rec.release()
                return CaptureFailure.InitFailed("startRecording did not take effect")
            }
            record = rec
            isRunning = true
            null
        } catch (t: Throwable) {
            runCatching { rec.release() }
            CaptureFailure.InitFailed(t.javaClass.simpleName + ": " + t.message)
        }
    }

    /**
     * 读一批数据。
     *
     * @return 读取的字节数；负数表示错误（AudioRecord.ERROR_*）
     */
    override fun read(buffer: ByteArray): Int {
        val rec = record ?: run {
            lastReadError = "session not started"
            return AudioRecord.ERROR_INVALID_OPERATION
        }
        return try {
            // 成功时清掉历史错误，避免诊断页一直显示过期的失败原因。
            val n = rec.read(buffer, 0, buffer.size)
            if (n >= 0) lastReadError = null else lastReadError = "read returned $n"
            n
        } catch (t: Throwable) {
            // 保留原始原因再做折叠：调用方仍按负数分支处理，
            // 但诊断页能读到到底为什么。
            lastReadError = t.javaClass.simpleName + ": " + (t.message ?: "no message")
            AudioRecord.ERROR_INVALID_OPERATION
        }
    }

    /**
     * 停止并释放。幂等。
     *
     * ## v1.19.195 修复：引用清空顺序 + 释放失败可见
     *
     * 改前：
     * ```kotlin
     * val rec = record ?: return
     * record = null                      // ← 先清引用
     * isRunning = false
     * runCatching { if (recording) rec.stop() }
     * runCatching { rec.release() }      // ← 失败也没人知道
     * ```
     *
     * 两个问题：
     *
     * 1. **先清引用再释放**。`rec.release()` 抛异常时，那个 `AudioRecord`
     *    的引用已经丢了 —— 既没有第二次机会释放，也无法在诊断里看到它。
     *    这是**真正的资源泄漏**：麦克风/音频通路会一直被占用，
     *    直到进程结束。表现是"关掉功能后再开，捕获失败"。
     *
     * 2. **异常完全静默**。`release()` 在某些 ROM 上会抛
     *    `IllegalStateException("release() called on an uninitialized AudioRecord")`。
     *    吞掉之后，用户报"关不掉"时没有任何线索。
     *
     * ## 现在
     *
     * - `record` 只在**释放尝试之后**才置 null，避免"引用没了但对象还活着"
     * - 两次释放尝试（stop / release）各自捕获，一步失败不阻止下一步
     * - 失败原因写进 [lastReadError]（诊断页已经在展示这个字段），
     *   成功后清空 —— 与读失败共用同一个诊断出口，不新增状态字段
     *
     * ## 为什么 stop 失败仍要继续 release
     *
     * `AudioRecord.stop()` 失败通常是因为它从未真正开始录音
     *（投影中途失效）。但此时 `release()` 仍然是必须做的 ——
     * 它才是归还底层音频资源的那一步。跳过后才会真的泄漏。
     */
    override fun stop() {
        val rec = record ?: return
        // ⚠️ 注意顺序：先释放，再清引用（见上面第 1 点）。
        isRunning = false

        var failure: String? = null
        runCatching {
            if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) rec.stop()
        }.onFailure {
            failure = "stop: " + it.javaClass.simpleName + ": " + (it.message ?: "")
        }
        // 无论 stop 成功与否都要 release —— 它才是真正归还资源的一步。
        runCatching { rec.release() }.onFailure {
            val msg = "release: " + it.javaClass.simpleName + ": " + (it.message ?: "")
            failure = if (failure == null) msg else "$failure; $msg"
        }
        lastReadError = failure
        record = null
    }

    companion object {
        /**
         * 默认采样率 44100。
         *
         * 规格建议先测 44100 与 48000。选 44100 是因为它是音乐内容最常见的
         * 原生采样率，重采样最少，捕获链路失真最小。
         */
        const val DEFAULT_SAMPLE_RATE = 44100

        /** 默认立体声（混音通常是立体声；分析时会混成单声道）。 */
        const val DEFAULT_CHANNELS = 2
    }
}

/**
 * 捕获失败的原因分类。
 *
 * 分这么细是因为规格要求「诊断页面必须能够区分」不同失败原因，
 * **不能把所有失败都显示成"播放器不支持"**。
 */
sealed class CaptureFailure(val message: String) {
    /** 构造捕获配置失败。 */
    class ConfigFailed(msg: String) : CaptureFailure(msg)

    /** 策略不允许捕获（最常见：播放器 allowAudioPlaybackCapture=false）。 */
    class NotAllowed(msg: String) : CaptureFailure(msg)

    /** AudioRecord 初始化/启动失败。 */
    class InitFailed(msg: String) : CaptureFailure(msg)
}