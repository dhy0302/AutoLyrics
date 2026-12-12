/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics

import org.eu.dinghongyu.autolyrics.music.haptics.model.CaptureState
import org.eu.dinghongyu.autolyrics.music.haptics.model.MusicFeatureFrame
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 音乐触感的运行状态（v1.19.63 新增）。
 *
 * ## 为什么单独一个状态对象
 *
 * 设置页的「后台运行状态」「诊断信息」要实时显示捕获状态、采样率、
 * BPM 等十几个字段。若每个字段各开一个 StateFlow，界面会重组十几次。
 * 这里聚合成一个不可变快照，一次更新一次重组。
 *
 * ## 与设置的区别
 *
 * **设置**是用户的选择（开关、强度、灵敏度），持久化；
 * **状态**是当前的运行事实（是否在捕获、实际采样率），不持久化，
 * 进程结束即消失。
 *
 * @property enabled 用户是否开启了功能（来自设置）
 * @property captureState 音频捕获状态机
 * @property captureDetail 状态的具体原因（失败时是错误信息，成功时可为空）
 * @property playingApp 当前识别到的播放器包名（仅诊断用，不收集用户数据）
 * @property sampleRate 实际协商的采样率，0 = 未启动
 * @property analysisHz 当前分析帧率
 * @property analysisCostMs 单帧分析耗时
 * @property bpm 当前 BPM 估计；null = 不足以下结论
 * @property bpmConfidence BPM 置信度
 * @property bassEnergy 当前低频能量
 * @property rmsEnergy 当前整体能量
 * @property outputMode 当前触感输出模式（"Envelope" / "Waveform" / "No vibrator"）
 * @property deviceCapability 设备振动能力描述
 * @property usingLyricFallback 当前是否在使用歌词辅助（而非完整分析）
 */
data class MusicHapticsState(
    val enabled: Boolean = false,
    val captureState: CaptureState = CaptureState.DISABLED,
    val captureDetail: String? = null,
    val playingApp: String? = null,
    val sampleRate: Int = 0,
    val analysisHz: Float = 0f,
    val analysisCostMs: Long = 0L,
    val bpm: Float? = null,
    val bpmConfidence: Float = 0f,
    val bassEnergy: Float = 0f,
    val rmsEnergy: Float = 0f,
    val outputMode: String = "",
    val deviceCapability: String = "",

    /**
     * v1.19.68：振动输出是否可用。
     *
     * 任务书要求用户能区分「分析没成」和「分析成了但马达不响应」。
     * 此前设备无振动器只在 [deviceCapability] 字符串里体现，
     * 不参与任何判断，用户看不出「分析在跑但永远不会震」。
     */
    val outputAvailable: Boolean = true,
    val usingLyricFallback: Boolean = false,
)

/**
 * 状态持有者。由服务写入、界面读取。
 */
object MusicHapticsStatus {
    private val _state = MutableStateFlow(MusicHapticsState())
    val state: StateFlow<MusicHapticsState> = _state.asStateFlow()

    @Volatile
    private var latestFrame: MusicFeatureFrame? = null

    fun current(): MusicHapticsState = _state.value

    /** 整体替换状态。 */
    fun publish(next: MusicHapticsState) {
        _state.value = next
    }

    /** 局部更新（用旧值做基底，避免每处都写全字段）。 */
    fun update(block: (MusicHapticsState) -> MusicHapticsState) {
        _state.value = block(_state.value)
    }

    /** 更新最新特征帧（供诊断页读取瞬时值）。 */
    fun publishFrame(frame: MusicFeatureFrame?) {
        latestFrame = frame
    }

    fun lastFrame(): MusicFeatureFrame? = latestFrame

    /** 停止时复位到「未启用」以外的字段。 */
    fun resetRuntimeFields() {
        _state.value = _state.value.copy(
            captureDetail = null,
            playingApp = null,
            sampleRate = 0,
            analysisHz = 0f,
            analysisCostMs = 0L,
            bpm = null,
            bpmConfidence = 0f,
            bassEnergy = 0f,
            rmsEnergy = 0f,
            usingLyricFallback = false,
            // v1.19.70：outputMode 之前**漏了重置**。
            //
            // 这是 instrumentation 测试抓到的第一个真实缺陷：
            // 关闭功能后诊断页仍显示「Fine waveform」等上次的输出模式，
            // 看起来像"还在跑"。日志里没有任何报错，纯逻辑遗漏。
            outputMode = "",
        )
        latestFrame = null
    }
}