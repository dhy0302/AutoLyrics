/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 *
 * 部分歌词格式的解析流程参考了以下开源项目（详见 BUILD.md 的调研记录）：
 *   - lyswhut/lx-music-desktop (Apache-2.0)
 *   - Robotxm/ESLyric-LyricsSource (GPL-3.0)
 *   - jsososo/QQMusicApi (GPL-3.0)
 */

package org.eu.dinghongyu.autolyrics.data

import org.eu.dinghongyu.autolyrics.i18n.tr

/** 当前正在播放的曲目信息。 */
data class TrackInfo(
    val title: String,
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val pkg: String = "",
    val origin: String = ORIGIN_SESSION,
) {
    companion object {
        /** 来自 MediaSession（有精确进度） */
        const val ORIGIN_SESSION = "MediaSession"

        /** 来自媒体通知兜底（只能估算进度） */
        const val ORIGIN_NOTIFICATION = "通知兜底"
    }

    fun isBlank(): Boolean = title.isBlank()

    /** 缓存与去抖动用的稳定 key：切歌时才认为变化。 */
    fun key(): String = "${title.trim().lowercase()}|${artist.trim().lowercase()}"
}

/** 逐字歌词中的一个字（或一小段）。 */
data class LyricWord(
    /** 该字开始的绝对时间（毫秒，已加上行起始时间） */
    val startMs: Long,
    /** 该字持续的时长（毫秒） */
    val durationMs: Long,
    val text: String,
) {
    val endMs: Long get() = startMs + durationMs
}

data class LyricLine(
    /** 本行起始时间 */
    val timeMs: Long,
    val text: String,
    /** 译文（来自 tlyric / trans） */
    val translation: String? = null,
    /** 逐字信息；为空表示这是整行歌词 */
    val words: List<LyricWord> = emptyList(),
    /** 本行总时长（QRC 提供，整行歌词为 0） */
    val durationMs: Long = 0L,
) {
    val isWordLevel: Boolean get() = words.isNotEmpty()
}

data class Lyric(
    val lines: List<LyricLine> = emptyList(),
    val sourceId: String = "",
    /** 歌词自带的整体偏移（LRC 的 [offset:]），正=延后出现 */
    val offsetMs: Long = 0L,
    /** 是否包含译文 */
    val hasTranslation: Boolean = false,
    /** 是否逐字歌词 */
    val wordLevel: Boolean = false,
    /** 纯音乐（无歌词可显示） */
    val instrumental: Boolean = false,
    /** 无时间轴的纯文本歌词 */
    val plainText: String? = null,
)

/**
 * 是否为**纯文本降级**结果：有文字但没有时间轴（v1.19.79 新增）。
 *
 * ## 为什么它必须是**唯一**实现
 *
 * 这个判据原来在两处各写了一遍：
 * - `LyricRepository.isPlainTextFallback(lyric: Lyric)`
 * - `MemoryLyricCache.isPlainTextFallback(result: LyricResult)`
 *
 * 语义完全相同（后者只是先解出 `result.lyric`），但分散在两处意味着
 * **改一处会漏另一处** —— 而这两处控制的正是"要不要把这个结果缓存下来"，
 * 一旦不一致就会出现"内存认为是降级、磁盘认为不是"这类难以排查的错配。
 *
 * ## 判据的含义
 *
 * - `plainText` 非空白 → 确实拿到了文字
 * - `lines` 为空 → **没有时间轴**，所以不能滚动
 *
 * 两者同时成立才是"降级"：有内容但不可用。这种结果**不该进缓存**
 * （包括内存与磁盘），否则会永久剥夺"去别的源找可滚动版本"的机会。
 *
 * ⚠️ 不要为了"更严格"往这里加行数阈值等条件 ——
 * 那会改变歌词识别规则，属于产品行为变更。
 */
fun Lyric.isPlainTextFallback(): Boolean =
    !plainText.isNullOrBlank() && lines.isEmpty()

/**
 * 进度刷新精度档位。
 *
 * 逐字歌词对时间精度敏感：档位越高，逐字染色越贴合，但轮询越密、耗电越多。
 * 三档都带「时间插值」（用 PlaybackState 的上报时刻推算真实位置），
 * 只有 PRECISE 额外做位置平滑滤波。
 */
enum class PrecisionMode(
    /** 轮询间隔。 */
    val pollMs: Long,
    private val labelZh: String,
    private val descZh: String,
    private val labelEn: String,
    private val descEn: String,
    /** 繁体中文标签（v1.21.2 补：原实现缺此参数，繁体下漏出简体）。 */
    private val labelZhTw: String,
    /** 繁体中文说明。 */
    private val descZhTw: String,
    /** 是否启用低通平滑滤波 */
    val smoothing: Boolean,
) {
    POWER_SAVING(
        pollMs = 200L,
        labelZh = "流畅省电",
        descZh = "200ms 刷新，够用且最省电，适合整行歌词",
        labelEn = "Power saving",
        descEn = "200 ms refresh; adequate and cheapest, good for line-level lyrics",
        labelZhTw = "流暢省電",
        descZhTw = "200ms 刷新，夠用且最省電，適合整行歌詞",
        smoothing = false,
    ),
    STANDARD(
        pollMs = 100L,
        labelZh = "标准",
        descZh = "100ms 刷新 + 时间插值，逐字级准确",
        labelEn = "Standard",
        descEn = "100 ms refresh with interpolation; accurate to the word",
        labelZhTw = "標準",
        descZhTw = "100ms 刷新 + 時間插值，逐字級準確",
        smoothing = false,
    ),
    PRECISE(
        pollMs = 50L,
        labelZh = "极致精准",
        descZh = "50ms 刷新 + 插值 + 平滑滤波，逐字最贴合，耗电较高",
        labelEn = "Maximum precision",
        descEn = "50 ms refresh with interpolation and smoothing; tightest sync, higher battery use",
        labelZhTw = "極致精準",
        descZhTw = "50ms 刷新 + 插值 + 平滑濾波，逐字最貼合，耗電較高",
        smoothing = true,
    ),
    ;

    /**
     * v1.19.58：label/desc 用 getter 而非构造参数。
     *
     * 枚举项在**类初始化时求值一次**。若写成 `label = tr("流畅省电", ...)`，
     * tr() 只在进程启动那一刻执行一次，之后切语言这两项永远停在启动时的
     * 语言（其他文字都换了，就它们不变）。
     *
     * ⚠️ 必须写在枚举项之后：Kotlin 要求枚举常量先于成员声明。
     */
    val label: String get() = tr(labelZh, labelEn, labelZhTw)
    val desc: String get() = tr(descZh, descEn, descZhTw)
}

/** 播放器支持的传输控制能力（来自 PlaybackState.actions）。 */
data class TransportCapabilities(
    val canSeek: Boolean = false,
    val canSkipPrev: Boolean = false,
    val canSkipNext: Boolean = false,
    val canPlayPause: Boolean = false,
)
