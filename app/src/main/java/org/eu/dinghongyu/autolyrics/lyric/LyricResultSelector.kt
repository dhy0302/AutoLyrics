/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import kotlinx.coroutines.CancellationException
import org.eu.dinghongyu.autolyrics.data.Lyric
import org.eu.dinghongyu.autolyrics.i18n.tr

/**
 * 候选池：一个源在检索阶段留下的全部可用候选（v1.19.69 从 LyricRepository 抽出）。
 *
 * @property source 归属的歌词源
 * @property ranked 已过滤掉低于准入线、并按得分降序的候选
 */
internal class SourcePool(
    val source: LyricSource,
    val ranked: List<Pair<Candidate, Double>>,
) {
    /** 已尝试过的候选 id，避免同一候选被反复取词。 */
    private val tried = HashSet<String>()

    /**
     * v1.20.10：已取到但因**逐行扣分后低于本轮阈值**而延后的歌词。
     * 下一轮直接复用结果，不重复发网络请求。
     */
    private val deferredLines = HashMap<String, Lyric>()

    fun isUntried(c: Candidate): Boolean = c.id !in tried
    fun markTried(c: Candidate) { tried += c.id }

    /**
     * 撤销 tried —— 只用于「逐行扣 0.01 后掉出本轮阈值」：
     * 候选本身没问题（歌词已取到并缓存在 [deferredLines]），下一轮还要参与竞争。
     */
    fun untry(c: Candidate) { tried -= c.id }

    fun deferLine(c: Candidate, lyric: Lyric) { deferredLines[c.id] = lyric }
    fun deferredLine(c: Candidate): Lyric? = deferredLines[c.id]
}

/**
 * 从候选池里按阈值递降挑选并取词（v1.19.69 第二阶段 P2-5 抽出）。
 *
 * ## 为什么把它单独抽出来
 *
 * 这是 `LyricRepository` 里**最独立的一段逻辑**：
 *  - 纯流程：输入 pools + 阈值，输出结果，不碰缓存、不碰并发
 *  - 无全局依赖：只需要 `LyricSource` 和已算好的 `ranked`
 *  - 行为最容易用测试钉死
 *
 * 抽出它的直接收益不是"文件变小了"，而是**终于可以测了**：
 * 在此之前 `SourcePool` 是 private，测试碰不到；现在可以用
 * [FakeLyricSource] 构造任意候选池，验证八轮递降、占位过滤、
 * 失败继续等行为。
 *
 * ## 必须保持不变的行为（写测试钉死）
 *
 * 1. **遍历顺序**：pools 按传入顺序，池内按得分降序
 * 2. **markTried 时机**：取词**之前**标记，失败也不回退（避免死循环）
 * 3. **onFetchFailed 触发条件**：抛异常、或源自己报 `failed`
 * 4. **占位歌词**继续试下一个候选，不算命中
 * 5. **取消透传**：`CancellationException` 必须重抛
 *
 * ## v1.20.10：逐行歌词在原分上减 0.001（v1.20.11 由 0.01 调整）
 *
 * 逐字歌词打分规则不变；逐行（有时间轴、无逐字）最终分 = 原分 − 0.001
 * （见 [CandidateMatcher.finalScore]）。它决定两件事：
 *  - **阈值轮次**：逐行 1.00 扣成 0.999 后不满足 1.00 档，延后到下一档；
 *    取词结果缓存在 [SourcePool] 里、撤销 tried，下一轮直接复用不重取。
 *  - **同轮择优**：逐行命中时，若本轮后面还有原分 ≥ 其最终分的候选，
 *    先不返回、继续扫描，让同分/更高分的逐字候选先胜出；同分归逐字。
 *  - 命中记录（attempts）与 `DebugSearchHit` 只显示最终分，不解释扣分。
 *  - 入池底线 0.70 的逐行不扣（否则 0.699 会掉出最后一档导致永远取不到）。
 *
 * ## 不负责什么
 *
 * 不负责检索、不负责评分、不负责缓存。这些仍在 `LyricRepository`。
 */
internal class LyricResultSelector(
    /** 判断解析出的歌词是否只是占位（「暂无歌词」/「纯音乐」）。 */
    private val isPlaceholder: (Lyric) -> Boolean,
) {

    /**
     * 在给定阈值下，从各池挑一个候选取词。
     *
     * @param pools 已按源顺序排好的候选池
     * @param threshold 本轮的最低得分
     * @param roundNo 轮次（1 起），仅用于记录
     * @param attempts 累积的尝试记录（会被追加）
     * @param onFetchFailed 取词阶段遇到网络类失败时回调（用于标记 networkFailed）
     * @return 命中则返回 [LyricResult]；本轮无命中返回 null
     */
    /**
     * 单轮选择的结果（v1.19.72 第三轮整改新增）。
     *
     * ## 为什么要把 hit 与 fallback 分开
     *
     * 原 `select()` 把两者混在一个返回值里：找不到时间轴歌词就返回纯文本降级。
     * 调用方（`fetchFromNetwork` 的八轮循环）看到"非 null"就认为命中、
     * 立刻 return —— 于是**第 1 轮拿到纯文本就短路了后面七轮**。
     *
     * 现在显式分开：
     *  - [hit]      本轮找到的**时间轴**歌词（真正的命中，调用方应立即返回）
     *  - [fallback] 本轮遇到的纯文本降级（调用方应**暂存**，等八轮走完再决定）
     *
     * 两个字段都可能是 null（本轮什么都没找到）。
     */
    internal data class SelectOutcome(
        val hit: LyricResult?,
        val fallback: LyricResult?,
    )

    /**
     * 单轮选择（v1.19.72 新增，取代原 [select] 的三态混淆语义）。
     *
     * 与旧 [select] 的唯一行为差异：**纯文本降级不再作为返回值**，
     * 而是放进 [SelectOutcome.fallback]，由调用方跨轮暂存。
     */
    suspend fun selectWithFallback(
        pools: List<SourcePool>,
        threshold: Double,
        roundNo: Int,
        attempts: MutableList<SourceAttempt>,
        onFetchFailed: () -> Unit,
    ): SelectOutcome {
        var roundFallback: LyricResult? = null
        val hit = selectInternal(
            pools = pools,
            threshold = threshold,
            roundNo = roundNo,
            attempts = attempts,
            onFetchFailed = onFetchFailed,
            onPlainText = { if (roundFallback == null) roundFallback = it },
        )
        return SelectOutcome(hit = hit, fallback = roundFallback)
    }

    // v1.19.79 第六轮（P2-K）：**删除旧入口 `select()`**。
    //
    // 它的语义是"把纯文本降级当成返回值"，正是八轮短路的成因：
    // 调用方看到非 null 就 return，后面七轮永不执行。
    //
    // 全库检查结果：**生产代码零调用**，只有 `LyricResultSelectorTest`
    // 在用它（那几个测试实际验证的是"短路行为"本身，已随本删除一起改写）。
    //
    // 保留一个"不要用"的公开入口没有意义 —— 将来总有人误用。
    // 唯一入口现在是 `selectWithFallback()`，它把 hit 与 fallback 分开返回。

    /**
     * 真正的单轮扫描实现（private）。
     *
     * @param onPlainText 遇到纯文本歌词时回调，由调用方决定怎么暂存。
     *   **不返回**——这正是修掉"八轮短路"的关键：纯文本不进返回值。
     */
    private suspend fun selectInternal(
        pools: List<SourcePool>,
        threshold: Double,
        roundNo: Int,
        attempts: MutableList<SourceAttempt>,
        onFetchFailed: () -> Unit,
        onPlainText: (LyricResult) -> Unit,
    ): LyricResult? {
        // v1.20.10：本轮所有可用候选先按「源顺序 → 池内 ranked 顺序」展平。
        // 逐行扣分后是否能命中，要看队列**后面**还有没有可能胜出的候选，
        // 所以必须能访问后缀，不能再像旧版那样两层循环里直接 return。
        val queue = ArrayList<RoundCandidate>()
        for (pool in pools) {
            for ((cand, sc) in pool.ranked) {
                if (sc >= threshold && pool.isUntried(cand)) {
                    queue += RoundCandidate(pool, cand, sc)
                }
            }
        }
        if (queue.isEmpty()) return null

        // 本轮暂存的逐行候选（最终分最高者）。逐字候选一旦出现，只有
        // 严格更高分的逐行才会胜过它；同分归逐字（避免选中逐行）。
        var lineBest: PendingHit? = null

        for (idx in queue.indices) {
            val item = queue[idx]
            val pool = item.pool
            val cand = item.candidate
            val sc = item.score
            if (!pool.isUntried(cand)) continue

            // 上一轮因逐行扣分掉档而延后的结果：直接复用，不重复发网络请求。
            var resolved: Lyric? = pool.deferredLine(cand)
            if (resolved == null) {
                // 注意：标记必须在取词**之前**。若放在之后，
                // 取词中途抛异常就会导致同一候选在后续轮次被反复重试，
                // 每轮都发一次请求——那正是 v1.12.1 修过的浪费。
                pool.markTried(cand)

                val fetched = try {
                    pool.source.fetch(cand)
                } catch (t: Throwable) {
                    // 取消必须放出去，否则切歌后旧歌仍占着 IO。
                    if (t is CancellationException) throw t
                    // 取词阶段的网络异常要如实上报，否则断网会被当成
                    // 「没歌词」写进负缓存三天。
                    onFetchFailed()
                    attempts += failed(
                        pool.source,
                        tr(
                            "取词失败(${cand.title})：${t.message}",
                            "Fetch failed (${cand.title}): ${t.message}",
                            "取詞失敗(${cand.title})：${t.message}",
                        ),
                    )
                    continue
                }

                // 源自己报告「没查成」（如网易云多个 host 全被风控）
                // 同样必须调 onFetchFailed，否则会被记成「无歌词」。
                if (fetched.failed) {
                    onFetchFailed()
                    attempts += failed(
                        pool.source,
                        tr(
                            "《${cand.title}》取词请求失败",
                            "Fetch request failed for ${cand.title}",
                            "《${cand.title}》取詞要求失敗",
                        ),
                    )
                    continue
                }

                val raw = fetched.lyric
                if (raw == null) {
                    attempts += failed(
                        pool.source,
                        tr(
                            "《${cand.title}》无歌词",
                            "No lyrics for ${cand.title}",
                            "《${cand.title}》無歌詞",
                        ),
                    )
                    continue
                }

                val parsed = parseRawLyric(raw, pool.source.id)

                // v1.19.72（P0-1）：分三种情况处理
                //
                // 1. 有**纯文本但无时间轴** → 存为降级候选，继续找更好的
                // 2. 真占位（暂无歌词 / 纯音乐 / 空） → 跳过
                // 3. 有时间轴的正常歌词 → 走下面的命中/竞争分支
                if (parsed.plainText.isNullOrBlank().not()) {
                    // ⭐ v1.19.72 第三轮：纯文本**只回调、不返回**。
                    // 调用方（八轮循环）负责跨轮暂存，保证所有时间轴候选
                    // 都有机会被尝试后才降级。
                    onPlainText(LyricResult(parsed, pool.source.id, attempts))
                    attempts += failed(
                        pool.source,
                        tr(
                            "《${cand.title}》仅纯文本(无时间轴)，暂存为降级",
                            "${cand.title} is plain text (no timeline), kept as fallback",
                            "《${cand.title}》僅純文字(無時間軸)，暫存為降級",
                        ),
                    )
                    continue
                }

                // 占位歌词（暂无歌词 / 纯音乐）不算命中，继续试下一个候选
                if (isPlaceholder(parsed)) {
                    attempts += failed(
                        pool.source,
                        tr(
                            "《${cand.title}》仅占位歌词",
                            "${cand.title} only has placeholder lyrics",
                            "《${cand.title}》僅有佔位歌詞",
                        ),
                    )
                    continue
                }
                resolved = parsed
            }

            // 显式收窄：Kotlin 不对可空 var 做智能转换。
            val lyric = resolved ?: continue
            val wordLevel = lyric.wordLevel
            val finalScore = CandidateMatcher.finalScore(sc, wordLevel)

            // v1.20.10：逐行扣 0.01 后不够本轮阈值 ⇒ 本轮不算命中。
            // 结果缓存在池里、撤销 tried，下一轮（阈值更低时）再参与竞争：
            // 不重新取词、也不算失败（不写 attempts 的 ✗ 记录）。
            if (!wordLevel && finalScore < threshold) {
                pool.untry(cand)
                pool.deferLine(cand, lyric)
                continue
            }

            // 队列后面若没有「原分 ≥ 本候选最终分」的候选，就不可能再有胜者。
            val laterCanBeat = queue.asSequence()
                .drop(idx + 1)
                .any { it.score >= finalScore }

            val hit = PendingHit(pool.source, cand, lyric, wordLevel, finalScore)
            if (wordLevel) {
                // 逐字：打分规则不变。只有之前暂存的逐行最终分**严格更高**才输给它；
                // 同分时逐字胜。
                val best = lineBest
                return if (best != null && best.finalScore > finalScore) {
                    finish(best, roundNo, threshold, attempts)
                } else {
                    finish(hit, roundNo, threshold, attempts)
                }
            }

            // 逐行且本轮达阈值：后面若有能胜过它的候选（例如同为 1.00 的逐字），
            // 先记下继续扫描；否则它就是本轮最佳，直接命中。
            if (!laterCanBeat) {
                val best = lineBest
                return if (best != null && best.finalScore > finalScore) {
                    finish(best, roundNo, threshold, attempts)
                } else {
                    finish(hit, roundNo, threshold, attempts)
                }
            }
            val bestSoFar = lineBest
            if (bestSoFar == null || finalScore > bestSoFar.finalScore) {
                lineBest = hit
            }
        }

        val best = lineBest ?: return null
        return finish(best, roundNo, threshold, attempts)
    }

    /** 本轮队列里的一项（池 + 候选 + 候选原分）。 */
    private class RoundCandidate(
        val pool: SourcePool,
        val candidate: Candidate,
        val score: Double,
    )

    /** 已确定可命中、尚未写入 attempts 的候选（分数为最终分）。 */
    private class PendingHit(
        val source: LyricSource,
        val candidate: Candidate,
        val lyric: Lyric,
        val wordLevel: Boolean,
        val finalScore: Double,
    )

    /** 追加命中诊断记录（显示**最终分**，不解释扣分原因）并返回结果。 */
    private fun finish(
        hit: PendingHit,
        roundNo: Int,
        threshold: Double,
        attempts: MutableList<SourceAttempt>,
    ): LyricResult {
        val kind = if (hit.wordLevel) {
            tr("逐字", "Word", "逐字")
        } else {
            tr("整行", "Line", "整行")
        }
        attempts += SourceAttempt(
            sourceId = hit.source.id,
            displayName = hit.source.displayName,
            ok = true,
            note = tr(
                "$kind · 第$roundNo 轮(≥%.2f)命中《${hit.candidate.title}》得分 %.3f",
                "$kind · round $roundNo (≥%.2f) hit ${hit.candidate.title}, score %.3f",
                "$kind · 第 $roundNo 輪(≥%.2f)命中《${hit.candidate.title}》分數 %.3f",
            ).format(threshold, hit.finalScore),
        )
        return LyricResult(hit.lyric, hit.source.id, attempts)
    }

    private fun failed(source: LyricSource, reason: String) =
        SourceAttempt(source.id, source.displayName, false, reason)
}

/**
 * 按源声明的原始格式选择解析器（生产取词与调试页共用，避免两处规则漂移）。
 *
 * 这些格式常量必须用字面量（`RawFormat.QRC` 等），
 * 不能用 `.name`——R8 混淆后 name 会变。
 */
internal fun parseRawLyric(raw: RawLyric, sourceId: String): Lyric = when (raw.format) {
    RawFormat.QRC -> org.eu.dinghongyu.autolyrics.lyric.parser.QrcParser
        .parse(raw.main, raw.translation, sourceId)
    RawFormat.YRC -> org.eu.dinghongyu.autolyrics.lyric.parser.YrcParser
        .parse(raw.main, raw.translation, sourceId)
    RawFormat.KRC -> org.eu.dinghongyu.autolyrics.lyric.parser.KrcParser
        .parse(raw.main, raw.translation, sourceId)
    RawFormat.LRC -> org.eu.dinghongyu.autolyrics.lyric.parser.LyricParser
        .parse(raw.main, raw.translation, sourceId)
}