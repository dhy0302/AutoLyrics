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

    fun isUntried(c: Candidate): Boolean = c.id !in tried
    fun markTried(c: Candidate) { tried += c.id }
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

    /**
     * 旧入口（保留兼容）。
     *
     * ⚠️ **不要再在新的八轮循环里用它**：它把纯文本降级当成返回值，
     * 会让调用方误认为命中而短路后续轮次。新代码请用 [selectWithFallback]。
     */
    suspend fun select(
        pools: List<SourcePool>,
        threshold: Double,
        roundNo: Int,
        attempts: MutableList<SourceAttempt>,
        onFetchFailed: () -> Unit,
    ): LyricResult? {
        var plainTextFallback: LyricResult? = null
        val hit = selectInternal(
            pools, threshold, roundNo, attempts, onFetchFailed,
            onPlainText = { if (plainTextFallback == null) plainTextFallback = it },
        )
        return hit ?: plainTextFallback
    }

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

        for (pool in pools) {
            val source = pool.source
            // 本轮只考虑达到本档、且前面几轮没试过的候选。
            val usable = pool.ranked.filter { it.second >= threshold && pool.isUntried(it.first) }
            if (usable.isEmpty()) continue

            for ((cand, sc) in usable) {
                // 注意：标记必须在取词**之前**。若放在之后，
                // 取词中途抛异常就会导致同一候选在后续轮次被反复重试，
                // 每轮都发一次请求——那正是 v1.12.1 修过的浪费。
                pool.markTried(cand)

                val fetched = try {
                    source.fetch(cand)
                } catch (t: Throwable) {
                    // 取消必须放出去，否则切歌后旧歌仍占着 IO。
                    if (t is CancellationException) throw t
                    // 取词阶段的网络异常要如实上报，否则断网会被当成
                    // 「没歌词」写进负缓存三天。
                    onFetchFailed()
                    attempts += failed(
                        source,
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
                        source,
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
                        source,
                        tr(
                            "《${cand.title}》无歌词",
                            "No lyrics for ${cand.title}",
                            "《${cand.title}》無歌詞",
                        ),
                    )
                    continue
                }

                val lyric = parseRaw(raw, source.id)

                // v1.19.72（P0-1）：分三种情况处理
                //
                // 1. 有**纯文本但无时间轴** → 存为降级候选，继续找更好的
                // 2. 真占位（暂无歌词 / 纯音乐 / 空） → 跳过
                // 3. 有时间轴的正常歌词 → 返回（走下面的成功分支）
                if (lyric.plainText.isNullOrBlank().not()) {
                    // ⭐ v1.19.72 第三轮：纯文本**只回调、不返回**。
                    // 调用方（八轮循环）负责跨轮暂存，保证所有时间轴候选
                    // 都有机会被尝试后才降级。
                    onPlainText(LyricResult(lyric, source.id, attempts))
                    attempts += failed(
                        source,
                        tr(
                            "《${cand.title}》仅纯文本(无时间轴)，暂存为降级",
                            "${cand.title} is plain text (no timeline), kept as fallback",
                            "《${cand.title}》僅純文字(無時間軸)，暫存為降級",
                        ),
                    )
                    continue
                }

                // 占位歌词（暂无歌词 / 纯音乐）不算命中，继续试下一个候选
                if (isPlaceholder(lyric)) {
                    attempts += failed(
                        source,
                        tr(
                            "《${cand.title}》仅占位歌词",
                            "${cand.title} only has placeholder lyrics",
                            "《${cand.title}》僅有佔位歌詞",
                        ),
                    )
                    continue
                }

                val kind = if (lyric.wordLevel) {
                    tr("逐字", "Word", "逐字")
                } else {
                    tr("整行", "Line", "整行")
                }
                attempts += SourceAttempt(
                    sourceId = source.id,
                    displayName = source.displayName,
                    ok = true,
                    note = tr(
                        "$kind · 第$roundNo 轮(≥%.2f)命中《${cand.title}》得分 %.2f",
                        "$kind · round $roundNo (≥%.2f) hit ${cand.title}, score %.2f",
                        "$kind · 第 $roundNo 輪(≥%.2f)命中《${cand.title}》分數 %.2f",
                    ).format(threshold, sc),
                )
                return LyricResult(lyric, source.id, attempts)
            }
        }
        // 本轮的池与候选都试完，没有时间轴命中。
        // 纯文本已通过 onPlainText 交给调用方暂存，这里返回 null 表示"本轮无命中"。
        return null
    }

    /**
     * 按源声明的原始格式选择解析器。
     *
     * 这些格式常量必须用字面量（`RawFormat.QRC` 等），
     * 不能用 `.name`——R8 混淆后 name 会变。
     */
    private fun parseRaw(raw: RawLyric, sourceId: String): Lyric = when (raw.format) {
        RawFormat.QRC -> org.eu.dinghongyu.autolyrics.lyric.parser.QrcParser
            .parse(raw.main, raw.translation, sourceId)
        RawFormat.YRC -> org.eu.dinghongyu.autolyrics.lyric.parser.YrcParser
            .parse(raw.main, raw.translation, sourceId)
        RawFormat.KRC -> org.eu.dinghongyu.autolyrics.lyric.parser.KrcParser
            .parse(raw.main, raw.translation, sourceId)
        RawFormat.LRC -> org.eu.dinghongyu.autolyrics.lyric.parser.LyricParser
            .parse(raw.main, raw.translation, sourceId)
    }

    private fun failed(source: LyricSource, reason: String) =
        SourceAttempt(source.id, source.displayName, false, reason)
}