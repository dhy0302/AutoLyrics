/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

/**
 * 取词耗时观测（v1.19.69 第二阶段 P2-7 新增）。
 *
 * ## 为什么是"观测"而不是"优化"
 *
 * 任务书 G 阶段明确要求：**先建立基准，不要直接修改算法**。
 * 当前项目没有任何耗时数据，此时优化等于凭感觉改参数——
 * 违反"每项修改必须有明确问题依据"。
 *
 * 所以这里只做**记录**：
 *  - 不改任何算法参数
 *  - 不改任何控制流
 *  - 不引入新依赖
 *
 * 数据只在调试页显示，不落盘、不上传。
 *
 * ## 为什么单独一个类，而不是塞进 LyricResult
 *
 * `LyricResult` 是**业务结果**，构造点有十几处（含测试）。
 * 为它加一个只在调试时看的耗时字段，会让每个构造点都要传 0L，
 * 属于"为了观测污染业务模型"。
 *
 * 这里用独立的单例记录最近一次的值，调试页按需读取，互不干扰。
 *
 * ## 线程安全
 *
 * 只被 IO 线程写、被主线程读。用 `@Volatile` 保证可见性，
 * 读到的可能是一两帧旧值——观测用途可以接受，不需要加锁。
 */
object LyricPerfTrace {

    /** 最近一次 `load()` 的总耗时（毫秒）；-1 表示尚未测量。 */
    @Volatile
    var lastLoadMs: Long = -1L
        private set

    /** 最近一次命中的阶段，便于判断耗时花在哪。 */
    @Volatile
    var lastStage: Stage = Stage.UNKNOWN
        private set

    /** 最近一次解析（RawLyric → Lyric）的耗时；-1 表示未测量。 */
    @Volatile
    var lastParseMs: Long = -1L
        private set

    /** 耗时来自哪一段。 */
    enum class Stage {
        /** 尚未取过词。 */
        UNKNOWN,

        /** 内存缓存命中（几乎零耗时）。 */
        MEMORY_CACHE,

        /** 磁盘缓存命中（含反序列化）。 */
        DISK_CACHE,

        /** 走了网络（多源检索 + 取词 + 解析）。 */
        NETWORK,

        /** 手动锁定来源，直接取词。 */
        FORCED,
        ;

        /** 用于调试页展示的短名（不翻译：这是技术诊断标签）。 */
        val label: String
            get() = when (this) {
                UNKNOWN -> "-"
                MEMORY_CACHE -> "mem"
                DISK_CACHE -> "disk"
                NETWORK -> "net"
                FORCED -> "forced"
            }
    }

    /** 记录一次 load 的耗时与阶段。 */
    fun recordLoad(elapsedMs: Long, stage: Stage) {
        lastLoadMs = elapsedMs
        lastStage = stage
    }

    /** 记录一次解析耗时。 */
    fun recordParse(elapsedMs: Long) {
        lastParseMs = elapsedMs
    }

    /** 清空（切歌或调试页重置时用）。 */
    fun reset() {
        lastLoadMs = -1L
        lastStage = Stage.UNKNOWN
        lastParseMs = -1L
    }

    /**
     * 单行摘要，供调试页直接显示。
     *
     * 例：`load 128ms (net) · parse 3ms`
     */
    fun summary(): String {
        val load = if (lastLoadMs < 0) "-" else "${lastLoadMs}ms"
        val parse = if (lastParseMs < 0) "-" else "${lastParseMs}ms"
        return "load $load (${lastStage.label}) · parse $parse"
    }
}