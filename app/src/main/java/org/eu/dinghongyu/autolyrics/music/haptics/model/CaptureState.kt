/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.model

/**
 * 音频捕获状态（v1.19.63 新增）。
 *
 * ## 为什么状态要分这么细
 *
 * 规格明确要求「诊断页面必须能够区分」七类失败原因，且
 * **不能把所有失败都显示成"播放器不支持"**。粗粒度的
 * 「成功/失败」会让用户无从判断该去开权限还是换播放器，
 * 也让开发者无法定位。所以每一档都对应一个具体成因。
 */
enum class CaptureState {
    /** 用户没开这个功能。 */
    DISABLED,

    /** 已开启，但还没拿到 MediaProjection 授权。 */
    WAITING_PERMISSION,

    /** 已授权，正在创建 AudioRecord。 */
    STARTING,

    /** 正在持续收到 PCM。 */
    CAPTURING,

    /**
     * 已成功创建 AudioRecord，但读到的 PCM 全是静音/极低电平。
     *
     * 典型原因：播放器把 `allowAudioPlaybackCapture` 设为 false（此时系统给的
     * 是静音而不是报错）、音频用途不符合捕获策略、或当前确实没在放声音。
     */
    NO_AUDIO_DATA,

    /**
     * 系统/播放器明确不允许捕获。
     *
     * 与 [NO_AUDIO_DATA] 的区别：这一档是**明确拒绝**（如 AudioRecord 抛
     * 权限/策略异常），不是「授权了但没数据」。
     */
    CAPTURE_NOT_ALLOWED,

    /** MediaProjection 被系统终止或用户撤销授权。 */
    PROJECTION_REVOKED,

    /**
     * 初始化阶段的失败：配置构建失败、AudioRecord 建不出来等。
     *
     * v1.19.68：与 [ANALYSIS_FAILED] 分开。任务书第五阶段第 4 条要求
     * 用户能区分 8 个层次。「建不起来」和「建起来了但分析出错」
     * 的处置完全不同——前者基本没救，后者可能只是某次数据异常。
     */
    ERROR,

    /**
     * 运行中分析失败（捕获正常、FFT/特征计算抛异常）。
     *
     * v1.19.68 新增。与 [ERROR] 的区别：
     *  - ERROR：还没开始跑就失败了（配置/初始化）
     *  - ANALYSIS_FAILED：跑起来了，但某一批数据算不下去
     *
     * 后者通常可恢复（重试下一批即可），前者不可。
     */
    ANALYSIS_FAILED,

    /** 正在停止中（资源还没释放完）。 */
    STOPPING,
    ;

    /** 是否处于「正常运行」的档位（界面可显示为绿色）。 */
    val isHealthy: Boolean get() = this == CAPTURING

    /** 是否是「需要用户操作」的档位（界面应给出明确指引）。 */
    val needsUserAction: Boolean
        get() = this == WAITING_PERMISSION || this == CAPTURE_NOT_ALLOWED ||
            this == PROJECTION_REVOKED
}