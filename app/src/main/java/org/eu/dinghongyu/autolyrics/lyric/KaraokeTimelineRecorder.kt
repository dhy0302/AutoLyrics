/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

/**
 * 整首歌的逐字时间轴**滚动记录**（v1.20.6，第十一轮）。
 *
 * ## 为什么需要它
 *
 * 前几轮都是"看到异常那一刻手动复制快照"。但末字被截断只发生在一瞬间，
 * 用户不可能刚好点到复制 —— 而且截断的特征是"末字还没亮完行就换了"，
 * 等反应过来画面已经过了。
 *
 * 所以要反过来：**程序自己把每一行都结算一遍**，事后一次性导出。
 *
 * ## 记录什么，不记录什么
 *
 * 逐帧记录是不行的：60Hz × 4 分钟 = 14400 条，导出的文本没人读得完，
 * 而且其中 99% 是"一切正常"。
 *
 * 这里只记**两件事**：
 *
 * | 类型 | 时机 | 为什么值得记 |
 * | --- | --- | --- |
 * | **行结算** | 每行离开时 | 一行一行能看出趋势；末字超出量是静态的，结算时取最差值即可 |
 * | **异常事件** | 发生时 | 时钟跳变/异常帧/位置老化 —— 这些是低频的，逐条记不占空间 |
 *
 * 一行只出一条，4 分钟的歌大约 60~100 条 —— 可以整份复制粘贴。
 *
 * ## 与 [KaraokeDiagnostics] 的分工
 *
 * - `KaraokeDiagnostics`：**当前这一刻**的实时快照（诊断面板用）
 * - 本对象：**已经过去**的历史（事后分析用）
 *
 * 两者互不替代。面板要的是"现在怎么样"，本对象要的是"刚才发生过什么"。
 *
 * ## 开销
 *
 * 行结算每行一次（约 2~5 秒一次），事件记录只在异常时触发。
 * **不做逐帧分配**。总条数上限 [MAX_RECORDS]，超出丢弃最旧的 ——
 * 防止长时间后台播放把内存吃满。
 */
object KaraokeTimelineRecorder {

    /**
     * 一条记录。
     *
     * @param kind 类型标识（见 [Kind]）
     * @param atMs 事件发生的播放位置（不是墙钟 —— 便于与歌词时间轴对齐）
     * @param detail 人类可读的一行说明
     */
    data class Record(
        val kind: Kind,
        val atMs: Long,
        val detail: String,
        /** 该记录的数值（可为 0）。用于排序/筛选，也便于导出后做统计。 */
        val value: Long = 0L,
    )

    enum class Kind {
        /** 行结算：这一行已经过去。 */
        LINE,

        /** 末字超出下一行起点（正数 = 会/已被截断）—— 源数据层面。 */
        OVERRUN,

        /**
         * **末字羽化没走完**（v1.20.7）—— 画面层面。
         *
         * 与 [OVERRUN] 的区别：
         * - OVERRUN：源数据里末字跨过下一行（时间戳问题）
         * - INCOMPLETE_WORD：行切走时时钟还没推进到末字结束（**动画没走完**）
         *
         * 后者才是用户看到"字只亮了一半就切走"的直接原因。
         * `value` 字段存完成度百分比（0~100，越小越糟）。
         */
        INCOMPLETE_WORD,

        /** 行声明时长可疑（上游数据噪音）。 */
        BAD_LINE_DUR,

        /** 时钟与播放位置偏差超过阈值（硬校准跳变）。 */
        CLOCK_JUMP,

        /** 出现异常大帧间隔（增量被丢弃）。 */
        ABNORMAL_FRAME,

        /** 播放位置值长时间未更新（轮询未跑满）。 */
        STALE_POSITION,

        /** 会话/开关状态变化（换歌、改档位等）。 */
        MARKER,
    }

    /** 最多保留多少条。超出丢最旧的。 */
    const val MAX_RECORDS = 600

    private val lock = Any()
    private val records = ArrayDeque<Record>()

    /** 当前记录的歌曲标识，换歌时清空历史。 */
    private var trackKey: String = ""

    /** 是否正在记录（跟随诊断开关，但可独立于面板开关）。 */
    private val _recording = kotlinx.coroutines.flow.MutableStateFlow(false)
    val recording: kotlinx.coroutines.flow.StateFlow<Boolean> = _recording

    /** 已记录条数（供界面显示"已经攒了多少"）。 */
    private val _count = kotlinx.coroutines.flow.MutableStateFlow(0)
    val count: kotlinx.coroutines.flow.StateFlow<Int> = _count

    fun setRecording(on: Boolean) {
        _recording.value = on
        if (!on) {
            // 关闭时**不清空** —— 用户可能是想先关掉、再复制。
            // 清空由 [clear] 显式触发。
        }
    }

    /**
     * 换歌时调用：清空历史。
     *
     * 为什么清空而不保留：记录的目的是"这首歌哪里错了"，
     * 混入上一首的数据会让"行下标"这类字段失去参照。
     */
    fun onTrackChanged(key: String) {
        synchronized(lock) {
            if (key == trackKey) return
            trackKey = key
            records.clear()
            _count.value = 0
        }
    }

    /** 追加一条记录。不做任何格式化，调用方给什么存什么。 */
    fun add(kind: Kind, atMs: Long, detail: String, value: Long = 0L) {
        if (!_recording.value) return
        synchronized(lock) {
            if (records.size >= MAX_RECORDS) records.removeFirst()
            records.addLast(Record(kind, atMs, detail, value))
            _count.value = records.size
        }
    }

    /** 清空（用户手动）。 */
    fun clear() {
        synchronized(lock) {
            records.clear()
            _count.value = 0
        }
    }

    /** 当前全部记录（副本，避免外部持锁修改）。 */
    fun all(): List<Record> = synchronized(lock) { records.toList() }

    /**
     * 导出的文本。
     *
     * 格式刻意做成**每行一条、字段用 `|` 分隔** ——
     * 这样粘进表格或脚本都好处理，且人能直接读。
     *
     * 每条都带**方向说明**，不出现裸毫秒数。
     */
    fun export(): String {
        val list = all()
        if (list.isEmpty()) return "(no records)"

        val sb = StringBuilder()
        sb.appendLine("=== AutoLyrics karaoke timeline log ===")
        sb.appendLine("records=${list.size} trackKey=$trackKey")
        sb.appendLine("kind|positionMs|value|detail")
        list.forEach { r ->
            sb.append(r.kind.name)
            sb.append('|')
            sb.append(r.atMs)
            sb.append('|')
            sb.append(r.value)
            sb.append('|')
            sb.appendLine(r.detail)
        }
        sb.appendLine("=== end ===")
        return sb.toString()
    }

    /** 统计：按类型计数，便于一眼看出哪类问题最多。 */
    fun summary(): String {
        val list = all()
        if (list.isEmpty()) return "no records"
        val byKind = list.groupingBy { it.kind }.eachCount()
        val overruns = list.filter { it.kind == Kind.OVERRUN }
        val worst = overruns.maxByOrNull { it.value }
        val incomplete = list.filter { it.kind == Kind.INCOMPLETE_WORD }
        val worstFill = incomplete.minByOrNull { it.value }
        // 机器可读输出（与 export 一致用英文）：这段会被直接粘进问题单，
        // 中英混排对读者没有帮助，而固定英文便于跨语言对照。
        return buildString {
            append("count=${list.size}; byKind: ")
            append(
                byKind.entries.joinToString(" ") { (k, v) -> "${k.name}=$v" },
            )
            if (worst != null) {
                append("; worstOverrun=${worst.value}ms @ ${worst.atMs}ms")
            } else {
                append("; worstOverrun=none")
            }
            if (worstFill != null) {
                append("; worstLastWordFill=${worstFill.value}% @ ${worstFill.atMs}ms")
            }
        }
    }
}