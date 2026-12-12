/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

/**
 * 一个源在一次检索后的**处置结论**（v1.19.94 第七轮新增，对应任务书第 5 项）。
 *
 * ## 为什么需要这个类型
 *
 * 修复前 `fetchFromNetwork` 里只有两种判断，而且**顺序错了**：
 *
 * ```kotlin
 * if (outcome.failed) { attempts += failed(...); continue }   // ← 先看完整性
 * val candidates = outcome.candidates                          // ← 永远到这里不了
 * ```
 *
 * 但 `searchMerged` 会返回「**候选非空 + failed = true**」——
 * 它并发跑多个搜索变体（简体名 / 繁体名 / 别名），
 * 只要有**任意一个**变体失败就置 `failed`，而其余变体拿到的候选照样合并进来。
 *
 * 于是"简体名搜到 3 个候选、繁体名超时"被整源丢弃。
 * 若别的源恰好都正常返回空，最终被判成"没有歌词"并写负缓存 ——
 * 用户明明每次都能看到这首歌的歌词，却被锁死若干天。
 *
 * ## 现在的判据（本类型表达的正是它）
 *
 * **先看有没有候选，再看检索是否完整** —— 候选是客观存在的结果，
 * 不会因为另一个变体超时而消失。
 *
 * | 有候选 | failed | 结论 |
 * | --- | --- | --- |
 * | 有 | 否 | [Usable] —— 正常可用 |
 * | 有 | **是** | [UsableButIncomplete] —— 可用，但检索不完整（记诊断） |
 * | 无 | 否 | [NoCandidates] —— 确实没有 |
 * | 无 | 是 | [IncompleteNoCandidates] —— 没查成，**不能当"没有"** |
 *
 * ## 这个类型的作用
 *
 * 它把"决策"从 `fetchFromNetwork` 的循环体里抽出来，成为**纯函数、可测**。
 * 生产代码必须通过 [classifySourceOutcome] 得到结论，
 * 测试也直接调它 —— 两边同一份逻辑（任务书十五要求）。
 */
internal sealed interface SourceFetchDecision {

    /** 该源有可用候选（检索完整）。 */
    data class Usable(val candidateCount: Int) : SourceFetchDecision

    /**
     * 有候选，但检索不完整（部分变体失败）。
     *
     * 候选**照常使用**；`candidateCount` 与 `failedVariantsHint` 供诊断。
     */
    data class UsableButIncomplete(
        val candidateCount: Int,
    ) : SourceFetchDecision

    /** 检索完整但没有候选 —— 确实没有这首歌。 */
    data object NoCandidates : SourceFetchDecision

    /**
     * 检索不完整且没有候选 —— **"没查成"，不是"没有"**。
     *
     * 这种源不能让整次取词被判定为"确认无歌词"，
     * 否则会错误写负缓存。
     */
    data object IncompleteNoCandidates : SourceFetchDecision
}

/**
 * 判定一个源的检索结果该怎么处置（**纯函数**，生产与测试共用）。
 *
 * @param failed 源是否报告"检索不完整"（网络/接口/风控异常）
 * @param candidateCount 该源拿到的候选数
 */
internal fun classifySourceOutcome(
    failed: Boolean,
    candidateCount: Int,
): SourceFetchDecision = when {
    // 有候选：无论完整与否都可用 —— 候选是客观存在的结果
    candidateCount > 0 && failed -> SourceFetchDecision.UsableButIncomplete(candidateCount)
    candidateCount > 0 -> SourceFetchDecision.Usable(candidateCount)
    // 没候选：完整性决定它是"没有"还是"没查成"
    failed -> SourceFetchDecision.IncompleteNoCandidates
    else -> SourceFetchDecision.NoCandidates
}

/**
 * 判断一组源结果是否"全部都没查成"（决定是否写负缓存）。
 *
 * ## 为什么不能简单 all { it.failed }
 *
 * 修复前的判据是 `searched.all { (_, o) -> o == null || o.failed }`。
 * 但 `failed` 只表示"某个变体没查成"，源可能照样产出了候选。
 * 把这种源算作失败会让 `networkFailed` 偏保守（方向上无害），
 * 但语义不准确，且会掩盖真正的"有结果但检索不完整"这种情况。
 *
 * 现在的判据：**有候选的源不算失败**（它确实产出了可用结果）。
 * 只有"没候选 + failed/null"才计入。
 *
 * ## 这个判据的方向性
 *
 * 它只会让 `networkFailed` **更容易为 false**（更愿意写负缓存）。
 * 所以必须确认：走到这里的调用点已经处理过"有候选"的源
 *（有候选就会去取词，不会走到写负缓存的分支）。
 * 见 `fetchFromNetwork` 的调用顺序。
 */
internal fun allSourcesIncomplete(
    outcomes: List<Pair<Boolean, Int>>,
): Boolean = outcomes.all { (failed, count) -> failed && count == 0 }