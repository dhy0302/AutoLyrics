/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.eu.dinghongyu.autolyrics.data.Candidate
import org.eu.dinghongyu.autolyrics.data.TrackInfo

import org.eu.dinghongyu.autolyrics.util.ChineseConverter
import org.eu.dinghongyu.autolyrics.util.TextMatch

/**
 * 候选匹配打分器（v1.19.61 从 LyricRepository 拆出）。
 *
 * ## 为什么拆
 *
 * 这是**纯函数**：给定曲目与候选，返回一个分数，不读全局状态、不写缓存、
 * 不碰网络。放在 800 行的 Repository 里有两个坏处：
 *  1. 想验证「歌名带 feat. 时分数对不对」必须把整个 Repository 拉起来；
 *  2. 改一处打分权重，容易连带影响到旁边的检索/缓存代码。
 *
 * 独立出来后，它既是可单独测试的单元，也是一眼能看完的规则说明。
 *
 * ## 权重（v1.13.8 起未变）
 *
 * 歌名 0.55 / 歌手 0.25 / 时长 0.20。歌名占大头是因为歌手别名与 featuring
 * 写法各平台差异很大，而时长只是校验项（0 时长视为不参与）。
 *
 * ## ⚠️ 别名只能用于「多搜几遍」
 *
 * [score] 与 [scoreMerged] 收的 track.artist **永远是播报原名**。
 * searchVariants 为别名生成的变体只用于发搜索请求，绝不能进打分——
 * 一旦用别名认定「是同一个人」，错误映射就会把别的歌手的候选判为匹配。
 * 拿错歌词远比取不到歌词糟糕。
 *
 * ## 八轮递降
 *
 * [SCORE_LADDER] 从 1.00 降到 0.70；[MIN_ACCEPT_SCORE] 是**候选池准入线**，
 * 等于最后一档。低于它的候选连池都不进，因为它在一轮里都不可能被命中。
 */
object CandidateMatcher {

    /** 八轮递降阈值，取代 v1.13.8 之前单一的 0.55 门槛。 */
    val SCORE_LADDER: List<Double> =
        listOf(1.00, 0.97, 0.95, 0.90, 0.85, 0.80, 0.75, 0.70)

    /** 候选池准入底线（= [SCORE_LADDER] 最后一项）。 */
    const val MIN_ACCEPT_SCORE: Double = 0.70

    /** 每个源最多留下几个候选。 */
    const val MAX_CANDIDATES_PER_SOURCE: Int = 3

    private const val W_TITLE = 0.55
    private const val W_ARTIST = 0.25
    private const val W_DURATION = 0.20

    /** 综合匹配度：标题权重最高，歌手次之，时长做校验。 */
    fun score(track: TrackInfo, c: Candidate): Double {
        val title = TextMatch.similarity(
            TextMatch.normalize(track.title),
            TextMatch.normalize(c.title),
        )
        val artist = TextMatch.similarity(
            TextMatch.normalize(track.artist, isArtist = true),
            TextMatch.normalize(c.artist, isArtist = true),
        )
        val duration = TextMatch.durationScore(track.durationMs, c.durationMs)
        return W_TITLE * title + W_ARTIST * artist + W_DURATION * duration
    }

    /**
     * 同时按繁体原词与简体变体打分取较优者，兼容「源返回简体候选 /
     * 源返回繁体候选」。简体转换在 map 为空时会静默返回原串，所以即使
     * 歌名本来就是简体也不会出问题。
     *
     * ⚠️ 这里只做繁简变换，绝不做别名替换（见类 KDoc）。
     */
    fun scoreMerged(track: TrackInfo, c: Candidate): Double =
        maxOf(score(track, c), score(ChineseConverter.simplify(track), c))
}
