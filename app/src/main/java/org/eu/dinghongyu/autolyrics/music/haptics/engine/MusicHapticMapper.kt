/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.engine

import org.eu.dinghongyu.autolyrics.music.haptics.model.HapticEventType
import org.eu.dinghongyu.autolyrics.music.haptics.model.MusicFeatureFrame
import org.eu.dinghongyu.autolyrics.music.haptics.model.MusicHapticEvent

/**
 * 把音乐特征映射成触感事件（v1.19.63 新增）。
 *
 * ## 映射表（来自规格，参数需真机微调）
 *
 * | 音乐特征 | 触感 |
 * | --- | --- |
 * | 高置信度普通节拍 | 短促轻触 |
 * | 高置信度强拍 | 中等短触 |
 * | 强烈低频冲击 | 较明显的短触 |
 * | 突然出现的瞬态 | 轻触或中等触感 |
 * | 能量持续上升 | 逐渐增强 |
 * | 能量下降 | 逐渐减弱 |
 * | 突然静音 | 停止触感 |
 * | 音乐重新进入 | 轻微提示 |
 *
 * ## ⚠️ 禁止把音量线性映射成振幅
 *
 * 规格明令禁止。音量与主观强度不是线性关系，而且线性映射会让每个鼓点
 * 都一样重，失去层次。这里用**加权组合 + 非线性缩放**：音乐特征是主因，
 * 强度档位是全局增益，灵敏度只调**触发门槛**（不调振幅），
 * 置信度是质量闸门。
 *
 * ## 同一特征不得重复触发
 *
 * 规格：「不要让同一音乐特征同时触发多个重复触感」。
 * 用 `if` 链的**互斥分支 + 优先级顺序**保证：一帧最多产出一个主事件，
 * 高优先级命中后低优先级不再检查。另加同类型 90ms 去抖。
 */
class MusicHapticMapper {

    /**
     * 用户强度档位（0=轻柔, 1=适中, 2=强烈）对应的全局增益。
     *
     * 不是等差的 0.5/1.0/1.5：轻柔档太弱会被误认为「没反应」，
     * 强烈档到 1.5 又容易在低阻尼马达上糊成一片。取 0.55/1.0/1.35。
     */
    private val intensityGain = floatArrayOf(0.55f, 1.0f, 1.35f)

    /** 当前强度档位（0/1/2）。 */
    @Volatile
    var intensityLevel: Int = 1

    /**
     * 灵敏度 0~100。
     *
     * 影响**触发阈值**而不是振幅：高灵敏度 = 更容易触发。
     * 这样「灵敏度」与「强度」是两个正交的旋钮，不会互相抵消。
     */
    @Volatile
    var sensitivity: Int = 50

    private var lastType: HapticEventType? = null
    private var lastEmitMs = -100_000L
    private var silentSinceMs = -1L
    private var wasSilent = false

    /**
     * 把一帧特征映射成事件。
     *
     * @return 最多一个事件；null 表示这一帧不产生触感
     */
    fun map(frame: MusicFeatureFrame): MusicHapticEvent? {
        val now = frame.timestampMs
        val gain = intensityGain[intensityLevel.coerceIn(0, 2)]
        // 灵敏度越高，阈值越低（100 → 0.55 倍门槛）
        val thresholdScale = 1.0f - (sensitivity.coerceIn(0, 100) / 100f) * 0.45f

        // ---------- 静音 / 重入 ----------
        // 这一支必须最先判定：它决定「是否停止输出」，优先级高于任何脉冲。
        if (frame.rmsEnergy < SILENCE_RMS) {
            if (silentSinceMs < 0) silentSinceMs = now
            val silentFor = now - silentSinceMs
            if (silentFor >= SILENCE_CONFIRM_MS && !wasSilent) {
                wasSilent = true
            }
            return null
        }
        if (wasSilent) {
            wasSilent = false
            silentSinceMs = -1L
            return emit(HapticEventType.SECTION_CHANGE, 0.3f * gain, 40L, 0.8f, now)
        }
        silentSinceMs = -1L

        // ---------- 按优先级互斥判定（强 → 弱）----------

        // 强拍：高置信度 + 足够能量
        if (frame.beatConfidence >= 0.60f * thresholdScale && frame.rmsEnergy >= 0.45f) {
            val i = (0.55f + 0.45f * frame.rmsEnergy) * gain
            return emit(HapticEventType.STRONG_BEAT, i, 35L, frame.beatConfidence, now)
        }

        // 低频冲击：低频突出 + 有瞬态
        if (frame.bassEnergy >= 0.72f * thresholdScale &&
            frame.rmsEnergy >= 0.28f &&
            frame.onsetStrength >= 0.25f * thresholdScale
        ) {
            val i = (0.50f + 0.50f * frame.bassEnergy) * gain
            return emit(HapticEventType.BASS_IMPACT, i, 30L, frame.bassEnergy, now)
        }

        // 普通节拍
        if (frame.beatConfidence >= 0.45f * thresholdScale) {
            val i = (0.35f + 0.30f * frame.beatConfidence) * gain
            return emit(HapticEventType.BEAT, i, 22L, frame.beatConfidence, now)
        }

        // 瞬态（不保证是鼓点，只是能量突跳）
        //
        // v1.19.65：这条是「无规律乱振」的主要来源。
        // 用户实测：刷抖音时触感一直在振但看不出规律。原因是口播视频里
        // 音节密集，全频段瞬态几乎每 100ms 一次，于是触感变成随机震动。
        //
        // 现在改为**分档门槛**：
        //  - 已经有可靠节拍（bpm 非 null）→ 瞬态只做点缀，门槛高；
        //  - 没有节拍 → 只接受**低频**瞬态（bassFlux 派生的 onsetStrength
        //    在无节拍时已由 AudioFeatureAnalyzer 降权到 0.7 倍），
        //    且要求更高强度，宁可不振也不要乱振。
        val hasBeat = frame.estimatedBpm != null && frame.beatConfidence >= 0.20f
        val onsetGate = if (hasBeat) 0.55f else 0.78f
        if (!hasBeat && frame.onsetStrength >= onsetGate * thresholdScale) {
            // 无节拍时只给很轻的提示，且时间上被限流器进一步压住
            val i = (0.18f + 0.15f * frame.onsetStrength) * gain
            return emit(HapticEventType.ONSET, i, 14L, frame.onsetStrength, now)
        }

        // 能量趋势：无节拍时不触发（否则又是随机振动），有节拍时才做辅助提示
        if (hasBeat && frame.energyTrend >= 0.72f && frame.rmsEnergy >= 0.35f) {
            val i = (0.18f + 0.18f * frame.rmsEnergy) * gain
            return emit(HapticEventType.ENERGY_RISE, i, 40L, frame.energyTrend, now)
        }

        return null
    }

    /** 发出事件前做同类型去抖。 */
    private fun emit(
        type: HapticEventType,
        intensity: Float,
        durationMs: Long,
        confidence: Float,
        now: Long,
    ): MusicHapticEvent? {
        if (type == lastType && now - lastEmitMs < SAME_TYPE_GAP_MS) return null
        lastType = type
        lastEmitMs = now
        return MusicHapticEvent(
            timestampMs = now,
            type = type,
            intensity = intensity.coerceIn(0.05f, 1f),
            durationMs = durationMs,
            confidence = confidence.coerceIn(0f, 1f),
        )
    }

    /** 切歌 / 暂停时清状态。 */
    fun reset() {
        lastType = null
        lastEmitMs = -100_000L
        silentSinceMs = -1L
        wasSilent = false
    }

    private companion object {
        /** 静音判定阈值（RMS 归一化后）。 */
        const val SILENCE_RMS = 0.06f

        /** 连续静音超过此时长才算「真的静了」，避免乐句间隙误判。 */
        const val SILENCE_CONFIRM_MS = 450L

        /** 同类型事件最小间隔。 */
        const val SAME_TYPE_GAP_MS = 90L
    }
}