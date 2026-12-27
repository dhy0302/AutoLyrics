/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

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
 * ## ⚠️ 别名不能无条件参与认定（v1.20.4：受限的例外，方案 B）
 *
 * [score] 与 [scoreMerged] 默认收的 track.artist **永远是播报原名**。
 * searchVariants 为别名生成的变体只用于发搜索请求，绝不能直接把别名
 * 当成「同一个人」：一旦错映射，别的歌手的候选会被判为匹配，
 * 拿错歌词远比取不到歌词糟糕。
 *
 * 但普通规则也把「与原名毫无字面重合的真艺名」挡在候选池外：
 * `周杰伦 → Jay Chou` 的歌手项相似度是 0，时长未知时总分仅 0.688，
 * 低于入池线 0.70 —— 别名等于白填。
 *
 * v1.20.4 起加一条**受限通道**：只有同时满足下面三条，才按别名抬歌手项：
 *
 * 1. `viaAlias` 非空（该候选确实是由这个别名变体召回的）；
 * 2. 候选歌手的归一化名与别名的归一化名相等或互为包含（候选为多艺人时
 *    任一段匹配也算，见 [aliasGuardMatches]）；
 * 3. 歌名相似度 ≥ [ALIAS_TITLE_MIN]（0.99），且时长满足以下之一：
 *    - 两边都有时长且差 ≤ [ALIAS_DURATION_TOLERANCE_MS]（2 秒）；
 *    - 两边都没有时长；
 *    - v1.20.5：只有一边有时长，但候选歌手（或其中一段）归一化后与别名**完全相等**
 *      （真正同一个人，缺失时长不作为拒绝理由；仅包含关系不放行）。
 *
 * 抬分算法（v1.20.5 修正）：
 *
 * ```
 * artist = max(原名直接相似度, ALIAS_ARTIST_FLOOR, 别名与候选歌手的相似度)
 * ```
 *
 * - 候选歌手**就是别名本身**（归一化相等）→ 别名相似度 1.0 → 歌手项满分。
 *   对齐「别名 = 用户声明的同一歌手」：`F.I.R.飞儿乐团` 不再只有 0.95，
 *   总分为 1.000，与原名精确匹配同分（同分后按源顺序决定优先级）。
 * - 只是包含关系（别名相似度 < 0.95）→ 仍由 [ALIAS_ARTIST_FLOOR] 兜底。
 *
 * 任一条不满足就按原名照旧打分。别名填错时要误认，必须同时碰巧
 * 有「同名 + 同时长 + 源返回候选的歌手名与错别名吻合」的歌，概率极低；
 * 而这三条正是为了把这个概率压到最低。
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

    /**
     * 逐行（整行）歌词在候选原分上的扣分（v1.20.10 引入，v1.20.11 改为 0.001）。
     *
     * ## 为什么
     *
     * 同一首歌常常同时存在「逐字」与「逐行」两份都完全匹配（1.00）的歌词：
     * 候选匹配分在取词前算，完全看不出格式差异，于是同分时只看源顺序/源
     * 返回顺序，可能选中逐行 —— 用户看到的是「本来能逐字，却只有整行」。
     *
     * 规则：逐字歌词打分不变；逐行歌词（含有时间轴但无逐字时间）最终分
     * 在原分上减 0.001。1.00 的逐行落到 0.999，仍会在 1.00 档被延后，
     * 让同为 1.00 的逐字候选先被选中（同分时也归逐字），但几乎不影响
     * 逐行候选与本身分更低候选之间的正常排序。
     */
    const val LINE_LYRIC_PENALTY: Double = 0.001

    /**
     * 按歌词格式修正后的**最终分**（v1.20.10）。
     *
     * - 逐字：原分不变；
     * - 逐行：原分 − [LINE_LYRIC_PENALTY]（0.001）；
     * - 原分已经等于入池底线（[MIN_ACCEPT_SCORE] = 0.70）的逐行**不再扣**：
     *   0.70 是最后一档阈值，扣成 0.699 会掉出入池线，让本来可用的歌词
     *   永远取不到（会被写成负缓存）。0.701 的逐行扣到 0.700 仍能在最后一档命中。
     *
     * 只做 `> MIN_ACCEPT_SCORE` 才扣的边界判断，不涉及浮点相等：
     * 入池分数来自本对象的权重和，0.70 与 `MIN_ACCEPT_SCORE` 同源。
     */
    fun finalScore(rawScore: Double, wordLevel: Boolean): Double {
        if (wordLevel) return rawScore
        return if (rawScore > MIN_ACCEPT_SCORE) rawScore - LINE_LYRIC_PENALTY else rawScore
    }

    private const val W_TITLE = 0.55
    private const val W_ARTIST = 0.25
    private const val W_DURATION = 0.20

    /** v1.20.4：受限别名通道（方案 B）的常量，语义见类 KDoc。 */
    private const val ALIAS_ARTIST_FLOOR = 0.95
    private const val ALIAS_TITLE_MIN = 0.99
    private const val ALIAS_DURATION_TOLERANCE_MS = 2_000L

    /**
     * v1.20.4：别名候选的受限认定护栏 —— **三条同时满足**才返回 true。
     *
     * 1. 候选歌手（归一化）与别名（归一化）**相等或互为包含**：
     *    证明这个候选确实与用户填的那个别名对得上，而不是碰巧搜到；
     * 2. 歌名相似度 ≥ [ALIAS_TITLE_MIN]（0.99）：基本要求一字不差；
     * 3. 时长：两边都已知时差 ≤ [ALIAS_DURATION_TOLERANCE_MS]（2 秒），
     *    或两边都未知。v1.20.5：只有一边未知时，仅当候选歌手（或其中一段）
     *    归一化后与别名完全相等才放行（缺时长又只靠包含关系，信息不足）。
     *
     * 单独暴露成 internal 纯函数，是为了让测试直接锁住每一条护栏的边界
     * （尤其是「任一条不满足必须拒」——只用总分断言会漏掉互相抵消）。
     */
    internal fun aliasGuardMatches(track: TrackInfo, c: Candidate, alias: String): Boolean {
        if (alias.isBlank()) return false
        val aliasN = TextMatch.normalize(alias, isArtist = true)
        val candN = TextMatch.normalize(c.artist, isArtist = true)
        if (aliasN.isBlank() || candN.isBlank()) return false
        // 候选可以是多艺人串：任一段（按 / 、 , & feat. 拆）与别名相等或互为包含也算。
        // 例：播报「周兴哲/张三」的别名「Eric周兴哲」，候选「Eric周兴哲 / 张三」。
        val singerOk = aliasN == candN || aliasN in candN || candN in aliasN ||
            ArtistAliases.artistSegments(c.artist).any { seg ->
                val segN = TextMatch.normalize(seg, isArtist = true)
                segN.isNotBlank() && (segN == aliasN || segN in aliasN || aliasN in segN)
            }
        if (!singerOk) return false
        val titleSim = TextMatch.similarity(
            TextMatch.normalize(track.title),
            TextMatch.normalize(c.title),
        )
        if (titleSim < ALIAS_TITLE_MIN) return false
        val bothKnown = track.durationMs > 0 && c.durationMs > 0
        val bothUnknown = track.durationMs <= 0 && c.durationMs <= 0
        return when {
            bothKnown -> kotlin.math.abs(track.durationMs - c.durationMs) <= ALIAS_DURATION_TOLERANCE_MS
            bothUnknown -> true
            // v1.20.5：只有一边有时长 —— 只有候选歌手确实就是别名（或其中一段）
            // 才放行；仅包含关系不接受（没有时长可核对，证据不足）。
            else -> aliasIsExactSinger(aliasN, candN, c)
        }
    }

    /**
     * v1.20.5：候选歌手是否**完全就是**别名。
     *
     * 整串归一化相等，或多艺人候选的某一段归一化相等（如候选
     * 「Eric周兴哲 / 张三」的段「Eric周兴哲」）。只做相等，不做包含。
     */
    private fun aliasIsExactSinger(aliasN: String, candN: String, c: Candidate): Boolean {
        if (aliasN == candN) return true
        return ArtistAliases.artistSegments(c.artist).any { seg ->
            TextMatch.normalize(seg, isArtist = true) == aliasN
        }
    }

    /**
     * v1.20.5：别名与候选歌手的归一化相似度。
     *
     * 归一化相等（别名原样就是该候选的歌手名）→ 1.0，与播报原名精确匹配同权；
     * 仅互为包含（如别名「Eric周兴哲」vs 候选「周兴哲」）不会超过
     * [ALIAS_ARTIST_FLOOR] 的兜底。
     */
    private fun aliasArtistSimilarity(alias: String, c: Candidate): Double =
        TextMatch.similarity(
            TextMatch.normalize(alias, isArtist = true),
            TextMatch.normalize(c.artist, isArtist = true),
        )

    /**
     * v1.20.5：一次评分的拆解（调试页展示用）。
     *
     * [durationKnown] 为 false 表示任一方时长缺失：此时 `durationSim` 只是
     * `durationScore` 的中性 0.5，不参与加权（权重归一到歌名/歌手）。
     * [artistSim] 是**已包含别名通道结果**的最终歌手项（不是原始直接相似度）。
     */
    internal data class ScoreParts(
        val titleSim: Double,
        val artistSim: Double,
        val durationSim: Double,
        val durationKnown: Boolean,
        val aliasAccepted: Boolean,
        val total: Double,
    )

    /**
     * 综合匹配度：标题权重最高，歌手次之，时长做校验。
     *
     * @param viaAlias v1.20.4：该候选由哪个别名变体召回（`null` / 默认 = 普通路径）。
     *   只有 [aliasGuardMatches] 三条全过才按别名抬歌手项
     *   （`max(直接相似度, 0.95, 别名与候选歌手相似度)`；归一化相等时为 1.0）；
     *   其余情况行为与改前完全一致。
     */
    fun score(track: TrackInfo, c: Candidate, viaAlias: String? = null): Double =
        scoreParts(track, c, viaAlias).total

    /**
     * v1.20.5：[score] 的唯一实现，同时产出拆解数据（调试页显示分数来源）。
     *
     * 拆成一份而不是「score 一套、拆解再写一套」：两份逻辑一旦漂移，
     * 调试页会展示一个与真实选择不一致的公式 —— 那比没有拆解更误导。
     */
    internal fun scoreParts(track: TrackInfo, c: Candidate, viaAlias: String? = null): ScoreParts {
        val title = TextMatch.similarity(
            TextMatch.normalize(track.title),
            TextMatch.normalize(c.title),
        )
        val directArtist = TextMatch.similarity(
            TextMatch.normalize(track.artist, isArtist = true),
            TextMatch.normalize(c.artist, isArtist = true),
        )
        var artist = directArtist
        var aliasAccepted = false
        if (viaAlias != null && aliasGuardMatches(track, c, viaAlias)) {
            aliasAccepted = true
            // v1.20.5：候选歌手 == 别名（归一化相等）给满分 1.0；包含关系仍由 0.95 兜底。
            artist = maxOf(directArtist, ALIAS_ARTIST_FLOOR, aliasArtistSimilarity(viaAlias, c))
        }
        val duration = TextMatch.durationScore(track.durationMs, c.durationMs)
        // ⭐ v1.19.72（第四阶段·时长缺失修复）：时长未知时**重新归一化权重**。
        //
        // ## 修复前的错误
        //
        // `durationScore` 在任一方时长未知时返回 **0.5**（中性分，"不奖不罚"）。
        // 但权重仍按 0.20 参与计算：
        //     满分 = 0.55 + 0.25 + 0.20×0.5 = 0.90
        //
        // 也就是说「标题完全一致 + 歌手完全一致 + 时长未知」只能得 0.90，
        // 而 SCORE_LADDER 首轮阈值是 **1.00** —— 这首正确的歌在首轮直接被淘汰，
        // 要等到第 4 轮（0.90）才可能命中。
        //
        // 更糟的是竞争场景：两首同名不同版本的歌，一首时长已知且匹配（1.00）、
        // 一首时长未知（0.90），后者会被系统性地排到后面——即便它才是对的。
        //
        // ## 修法：未知即不参与，其余权重等比放大
        //
        // 当任一方时长未知（<=0）时，把 0.20 的份额按 0.55:0.25 的比例
        // 还给标题与歌手：
        //     新W_TITLE = 0.55/0.80 = 0.6875
        //     新W_ARTIST = 0.25/0.80 = 0.3125
        // 这样「标题+歌手全对」仍是 1.00，不会因缺时长被无故扣分。
        //
        // 「有时长但不匹配」的情况**不变**——那是有信息的负面证据，必须扣分。
        val durationKnown = track.durationMs > 0 && c.durationMs > 0
        val total = if (!durationKnown) {
            val denom = W_TITLE + W_ARTIST
            (W_TITLE / denom) * title + (W_ARTIST / denom) * artist
        } else {
            W_TITLE * title + W_ARTIST * artist + W_DURATION * duration
        }
        return ScoreParts(
            titleSim = title,
            artistSim = artist,
            durationSim = duration,
            durationKnown = durationKnown,
            aliasAccepted = aliasAccepted,
            total = total,
        )
    }

    /**
     * 同时按繁体原词与简体变体打分取较优者，兼容「源返回简体候选 /
     * 源返回繁体候选」。简体转换在 map 为空时会静默返回原串，所以即使
     * 歌名本来就是简体也不会出问题。
     *
     * ⚠️ 默认只做繁简变换，不做别名替换（见类 KDoc）。
     * v1.20.4：传入 [viaAlias] 时额外计算一次受限别名通道，
     * 但它同样只在 [aliasGuardMatches] 三条全过时才抬高歌手项。
     */
    fun scoreMerged(track: TrackInfo, c: Candidate, viaAlias: String? = null): Double {
        val base = maxOf(score(track, c), score(ChineseConverter.simplify(track), c))
        if (viaAlias == null) return base
        return maxOf(base, score(track, c, viaAlias))
    }

    /**
     * v1.20.5：候选排序 —— 分数降序；**同分时**优先时长更接近播报时长的候选，
     * 未知时长的排在后面；仍相同则保持传入顺序（稳定排序）。
     *
     * ## 为什么只做同分 tie-break
     *
     * 时长容差规定 ±2 秒都拿满 0.20（`TextMatch.durationScore`），所以 287s 与
     * 289s 的候选得分完全相同。旧实现只按分数排，同分先后纯看源返回顺序，
     * 可能把 289s 排在 287s 前。这里不改任何分数/阈值，只把「同分时谁先」
     * 定为更接近精确时长者先；跨源同分仍由源顺序决定（见 `LyricResultSelector`）。
     */
    internal fun rankByScoreAndDuration(
        track: TrackInfo,
        scored: List<Pair<Candidate, Double>>,
    ): List<Pair<Candidate, Double>> {
        fun distance(c: Candidate): Long =
            if (track.durationMs > 0 && c.durationMs > 0) {
                kotlin.math.abs(track.durationMs - c.durationMs)
            } else {
                Long.MAX_VALUE
            }
        return scored.sortedWith(
            compareByDescending<Pair<Candidate, Double>> { it.second }
                .thenBy { distance(it.first) },
        )
    }

}
