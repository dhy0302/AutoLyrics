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

    /**
     * 标记"一次 load 开始"，把上一轮的解析耗时清掉（v1.19.189）。
     *
     * ## 为什么必须有这一步
     *
     * [lastParseMs] 只有一个槽位。若不重置，会出现两种**谎报**：
     *
     * ```
     * ① 上次走网络，解析花了 40ms → lastParseMs = 40
     *    这次命中内存缓存，压根没解析
     *    → 调试页仍显示 "parse 40ms"，看起来这次解析花了 40ms
     *
     * ② 上次是 40ms，这次解析花了 3ms，但本次没触发 recordParse
     *    （例如解析入口在某个分支上被跳过）
     *    → 显示 40ms，比真实值大一个数量级
     * ```
     *
     * 任务书 3.3 明确要求「不在缓存命中时伪造新的解析耗时」。
     * 重置后语义变得干净：**`lastParseMs` 描述的是"最近一次 load 里
     * 是否发生过真实解析、花了多久"** —— 没解析就是 `-1`（显示 `-`），
     * 而不是上一次的残留值。
     *
     * ## 为什么不在 [recordLoad] 里重置
     *
     * `recordLoad` 在 `finally` 里调用，而解析发生在那之前。若在那里重置，
     * 会把本次刚记下的解析耗时一起抹掉。所以重置只能放在 load 入口。
     *
     * @see recordParse
     */
    fun beginLoad() {
        lastParseMs = -1L
    }

    /**
     * 记录一次解析耗时（唯一的合法调用点是 `LyricRepository` 里
     * 「原始载荷 → Lyric」的那一处，见该处注释）。
     *
     * ## 不要在多处调用
     *
     * 这个值是给用户判断"慢在网络还是慢在解析"的。若网络路径和缓存
     * 反序列化路径都写它，同一次 load 里后写的会覆盖前写的，读到的
     * 就是一个**混合语义**的数字 —— 看着精确，实际上不可解释。
     *
     * 目前只有网络取词那条路径写（真正从网络载荷现场解析），
     * 缓存命中时 `load` 不做现场解析（反序列化算在磁盘读里）。
     */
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