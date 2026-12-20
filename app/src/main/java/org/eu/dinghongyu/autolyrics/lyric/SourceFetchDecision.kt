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

/**
 * 双通道源的**回退判定**：精确通道没命中、只剩模糊通道时，该怎么收场。
 *
 * ## 为什么需要这个函数
 *
 * Lrclib 的检索有两条通道（精确 `get` + 模糊 `search`）。原实现在
 * 模糊通道失败时无条件返回 `empty`，而 `empty` 的语义是
 * 「这个库里确实没有这首歌」—— 上层据此计入「无歌词」，
 * 最终可能写进 3 天负缓存。
 *
 * 但当精确通道**也没给出可用结果**时，这个断言是无根据的：
 * 两次尝试都没成，凭什么说库里没有？（任务书 3.2 点名的路径）
 *
 * ## 关键：`exactAnswered` 不是「精确通道有响应」
 *
 * 它是「精确通道给出了**可解析的可用结果**」。一个 200 的 HTML 错误页
 * 也是 body，但它的存在不能证明库里没有这首歌 —— 用「有无响应」
 * 当判据会把 malformed 误当成 empty，正是要修的那个 bug。
 *
 * 注：实际调用点里走到这里时精确通道必然未命中（命中的话已提前返回），
 * 所以本函数在 Lrclib 当前的调用顺序下恒为 `failed`。保留双参数是因为
 * **判据本身要表达完整语义**，而且将来若有第三条通道（或提前返回被改），
 * 这个判据仍然正确。测试直接驱动它，避免"生产改了测试不知道"。
 *
 * @param exactAnswered 精确通道是否给出过可解析结果
 * @param fuzzyBody 模糊通道的响应体（null = 请求失败）
 * @param fuzzyParsed 模糊通道的响应能否解析成数组
 */
internal fun dualChannelFallback(
    exactAnswered: Boolean,
    fuzzyBody: Boolean,
    fuzzyParsed: Boolean,
): DualChannelVerdict = when {
    // 模糊通道连响应都没有 → 只有精确通道给过答案时才敢说"没有"
    !fuzzyBody -> if (exactAnswered) DualChannelVerdict.EMPTY else DualChannelVerdict.FAILED
    // 有响应但解析不了（结构变了 / 返回 HTML）→ 没查成
    !fuzzyParsed -> DualChannelVerdict.FAILED
    // 正常拿到数组（哪怕长度 0）：这是真实答案
    else -> DualChannelVerdict.PARSED
}

/** [dualChannelFallback] 的三种结论。 */
internal enum class DualChannelVerdict {
    /** 拿到可用数组（长度可能为 0 —— 那是真实的「没有」）。 */
    PARSED,

    /** 能确定库里没有这首歌。 */
    EMPTY,

    /** 没查成，绝不能断言「没有」。 */
    FAILED,
}