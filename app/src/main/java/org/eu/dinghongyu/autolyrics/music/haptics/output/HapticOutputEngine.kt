/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.output

import org.eu.dinghongyu.autolyrics.music.haptics.model.MusicHapticEvent

/**
 * 触感输出引擎接口（v1.19.63 新增）。
 *
 * 抽象出两种实现（[WaveformHapticEngine] / [EnvelopeHapticEngine]），
 * 让调用方只需 `play(event)`，不必关心设备能力。
 *
 * 实现必须遵守：
 *  - **不得在构造时假设能力**：能力要由 `VibratorCapabilities` 实测得出；
 *  - **不得吞掉异常**：`play` 内部捕获后应上报，避免一个接口调用异常
 *    带崩整个音频分析服务（规格第 10 条）；
 *  - [cancel] 与 [release] 必须幂等，可重复调用。
 */
interface HapticOutputEngine {

    /** 输出一个触感事件。实现内部应消化异常并上报，不向上抛。 */
    fun play(event: MusicHapticEvent)

    /** 取消当前所有待执行/正在执行的触感。 */
    fun cancel()

    /** 释放底层资源（Vibrator 无需显式释放，但缓冲/线程要清）。 */
    fun release()

    /** 该引擎的显示名，供诊断页使用。 */
    val displayName: String
}