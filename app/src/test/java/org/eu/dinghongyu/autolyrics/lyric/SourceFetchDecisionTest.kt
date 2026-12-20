/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 源检索结果的处置判据测试（v1.19.94，对应任务书第 5 项）。
 *
 * ## 直接测生产函数
 *
 * [classifySourceOutcome] 与 [allSourcesIncomplete] 都是生产代码里
 * `fetchFromNetwork` 真正调用的函数。测试调它们，不是复制一份规则。
 *
 * ## 修复前的 bug
 *
 * `fetchFromNetwork` 里判断顺序是"先看 failed，再看候选"：
 * ```kotlin
 * if (outcome.failed) { attempts += failed(...); continue }
 * val candidates = outcome.candidates
 * ```
 *
 * 而 `searchMerged` 会返回「候选非空 + failed = true」——
 * 它并发跑简/繁/别名多个变体，任一失败就置 failed，其余变体的候选照样合并。
 *
 * 于是"简体搜到 3 个候选、繁体超时" → 整个源被丢弃。
 * 若其他源恰好正常返回空，最终被判"没有歌词"并写负缓存。
 *
 * ## 本测试固定的是那条被违反的原则
 *
 * **"部分失败"不等于"没有结果"** —— 候选是客观存在的，
 * 不会因为另一个变体超时而消失。
 */
class SourceFetchDecisionTest {

    // ---------------- classifySourceOutcome ----------------

    /** 有候选 + 完整 → 可用。 */
    @Test
    fun `complete search with candidates is usable`() {
        val d = classifySourceOutcome(failed = false, candidateCount = 3)
        assertTrue("应判定为可用", d is SourceFetchDecision.Usable)
        assertEquals(3, (d as SourceFetchDecision.Usable).candidateCount)
    }

    /**
     * ⭐ **有候选 + 部分失败 → 仍然可用**（这就是修复前被丢掉的那一类）。
     */
    @Test
    fun `partial failure with candidates stays usable`() {
        val d = classifySourceOutcome(failed = true, candidateCount = 3)
        assertTrue(
            "部分失败但有候选必须仍可用（修复前这里整源被丢弃）",
            d is SourceFetchDecision.UsableButIncomplete,
        )
        assertEquals(3, (d as SourceFetchDecision.UsableButIncomplete).candidateCount)
    }

    /** 没有候选 + 完整 → 确实没有。 */
    @Test
    fun `complete search without candidates means none`() {
        assertEquals(
            SourceFetchDecision.NoCandidates,
            classifySourceOutcome(failed = false, candidateCount = 0),
        )
    }

    /** 没有候选 + 失败 → "没查成"，不是"没有"。 */
    @Test
    fun `failed search without candidates is incomplete not empty`() {
        assertEquals(
            SourceFetchDecision.IncompleteNoCandidates,
            classifySourceOutcome(failed = true, candidateCount = 0),
        )
    }

    /** 两种"没有候选"必须可区分 —— 否则会导致错误负缓存。 */
    @Test
    fun `empty and incomplete are distinguishable`() {
        val a = classifySourceOutcome(failed = false, candidateCount = 0)
        val b = classifySourceOutcome(failed = true, candidateCount = 0)
        assertFalse("两者不能等价", a == b)
    }

    /** 一个候选也算可用（不要因为"少"就丢弃）。 */
    @Test
    fun `single candidate is usable`() {
        assertTrue(classifySourceOutcome(false, 1) is SourceFetchDecision.Usable)
        assertTrue(classifySourceOutcome(true, 1) is SourceFetchDecision.UsableButIncomplete)
    }

    /** 大量候选 + 失败仍可用（数量不影响判据）。 */
    @Test
    fun `many candidates with failure still usable`() {
        val d = classifySourceOutcome(failed = true, candidateCount = 50)
        assertTrue(d is SourceFetchDecision.UsableButIncomplete)
    }

    // ---------------- allSourcesIncomplete ----------------

    /**
     * 全部源都是"没候选 + 失败" → 确实全部没查成 → 不写负缓存。
     */
    @Test
    fun `all incomplete when every source failed without candidates`() {
        assertTrue(
            allSourcesIncomplete(listOf(true to 0, true to 0, true to 0)),
        )
    }

    /**
     * ⭐ **有候选的源不算失败** —— 这是修复前判据的错误之处。
     *
     * 场景：QQ 有 3 个候选但检索不完整，其余两个源正常返回空。
     * 修复前：`all { o.failed }` 会因为 QQ 的 failed=true 而……
     * 实际上修复前是 `all`，只要有一个源没 failed 就是 false，
     * 所以这条在修复前也可能是 false。真正的问题是 QQ 的候选被丢弃。
     *
     * 但判据本身也不准确：一个有候选的源被计入"失败"是错的。
     */
    @Test
    fun `source with candidates does not count as incomplete`() {
        assertFalse(
            "有候选的源不该计入失败",
            allSourcesIncomplete(listOf(true to 3, false to 0)),
        )
    }

    /** 全部源都完整且空 → 不是"没查成"（是"确实没有"）。 */
    @Test
    fun `all complete means not incomplete`() {
        assertFalse(allSourcesIncomplete(listOf(false to 0, false to 0)))
    }

    /** 有源完整且有候选 → 显然不是全部没查成。 */
    @Test
    fun `some source has candidates means not all incomplete`() {
        assertFalse(allSourcesIncomplete(listOf(false to 2, true to 0)))
    }

    /** 空列表（没有源）按"全部没查成"处理（宁可不写负缓存）。 */
    @Test
    fun `empty source list is treated as incomplete`() {
        assertTrue(
            "没有任何源时不能断言「确实没有歌词」",
            allSourcesIncomplete(emptyList()),
        )
    }

    /** 单源失败无候选 → incomplete。 */
    @Test
    fun `single failed source without candidates is incomplete`() {
        assertTrue(allSourcesIncomplete(listOf(true to 0)))
    }

    // ---------------- 组合场景（对应任务书 5 的测试要求） ----------------

    /**
     * 任务书要求：**一个变体成功、另一个变体失败**。
     *
     * `searchMerged` 把这种情形表达为 (candidates 非空, failed=true)。
     * 结论必须是"可用但诊断可见"。
     */
    @Test
    fun `one variant ok one failed keeps candidates`() {
        val d = classifySourceOutcome(failed = true, candidateCount = 2)
        assertTrue(
            "一个变体成功、另一个失败的源必须仍然可用",
            d is SourceFetchDecision.UsableButIncomplete,
        )
    }

    /** 任务书要求：**多个变体均成功**。 */
    @Test
    fun `all variants ok is plain usable`() {
        assertTrue(classifySourceOutcome(false, 5) is SourceFetchDecision.Usable)
    }

    /** 任务书要求：**所有变体失败** → 无候选 + failed。 */
    @Test
    fun `all variants failed has no candidates`() {
        assertEquals(
            SourceFetchDecision.IncompleteNoCandidates,
            classifySourceOutcome(true, 0),
        )
    }

    /** 任务书要求：**所有变体成功但没有候选** → 确实没有。 */
    @Test
    fun `all variants ok but empty means none`() {
        assertEquals(
            SourceFetchDecision.NoCandidates,
            classifySourceOutcome(false, 0),
        )
    }

    /**
     * 任务书要求：**部分失败时不会错误写入负缓存**。
     *
     * 反过来说：只要所有源都是 incomplete，就不能写负缓存。
     * 这条与 `shouldCacheToTimelineSlot` 的 networkFailed 分支配合。
     */
    @Test
    fun `partial failure alone never justifies a negative cache`() {
        // 单源：部分失败有候选 → 可用，根本不会走到写负缓存
        assertTrue(
            classifySourceOutcome(true, 2) is SourceFetchDecision.UsableButIncomplete,
        )
        // 多源：只要有一个产出候选，就不是"全部没查成"
        assertFalse(allSourcesIncomplete(listOf(true to 2, true to 0)))
    }

    // ==================================================================
    // 双通道回退（v1.19.199，任务书 3.2）
    // ==================================================================

    /**
     * ⭐⭐ **模糊通道失败时，不能无条件说「库里没有」。**
     *
     * 这是 Lrclib 那条真实缺陷的回归测试。
     *
     * 修复前的代码：
     *
     * ```kotlin
     * if (exactBody == null && body == null) return failed()
     * if (body == null) return empty()      // ← 精确通道有响应时也走这里
     * ```
     *
     * 场景：精确接口返回了 body 但**解析失败**（结构变了 / 返回 HTML 错误页），
     * 模糊接口请求也失败。此时 `exactBody != null` 让第一行不成立，
     * 第二行直接把结果判成 `empty` —— 而上层把 `empty` 理解为
     * 「这个库里确实没有这首歌」，于是写进 3 天负缓存。
     *
     * 用户可见后果：熄屏切歌时断网，亮屏后看到「没找到歌词」，持续 3 天。
     */
    @Test
    fun fuzzyFailedWithoutExactAnswer_isFailed() {
        assertEquals(
            "精确通道没给出可用结果 + 模糊通道请求失败 ⇒ 没查成，不是「没有」",
            DualChannelVerdict.FAILED,
            dualChannelFallback(exactAnswered = false, fuzzyBody = false, fuzzyParsed = false),
        )
    }

    /**
     * 精确通道**确实**给出过可用结果时，模糊通道失败可以说「没有」。
     *
     * 这条是上面那条的反面：判据必须能区分两种情形，
     * 否则就不是「能区分」而只是「一律 failed」。
     *
     * 注：Lrclib 当前的调用顺序里走不到这个组合（精确命中会提前返回），
     * 保留它是因为判据本身要表达完整语义 —— 将来加第三条通道或被改顺序时仍正确。
     */
    @Test
    fun fuzzyFailedWithExactAnswer_isEmpty() {
        assertEquals(
            "精确通道给过可用结果 + 模糊通道失败 ⇒ 可以断言「没有」",
            DualChannelVerdict.EMPTY,
            dualChannelFallback(exactAnswered = true, fuzzyBody = false, fuzzyParsed = false),
        )
    }

    /**
     * ⭐ **有响应但解析不了 ⇒ 没查成，绝不能当成空数组。**
     *
     * 一个 200 的 HTML 错误页也是 body。它的 existence 不能证明
     * 「库里没有这首歌」—— 只能证明服务器回了点什么。
     */
    @Test
    fun malformedResponse_isFailedNotParsed() {
        assertEquals(
            "响应存在但解析失败（结构变了/HTML）⇒ 没查成",
            DualChannelVerdict.FAILED,
            dualChannelFallback(exactAnswered = false, fuzzyBody = true, fuzzyParsed = false),
        )
        // 即使精确通道给过答案，模糊通道畸形仍是"这一路没查成"
        assertEquals(
            "精确有答案也不改变「模糊通道畸形 = 没查成」",
            DualChannelVerdict.FAILED,
            dualChannelFallback(exactAnswered = true, fuzzyBody = true, fuzzyParsed = false),
        )
    }

    /** 正常解析出数组（哪怕长度 0）就是真实答案，交给上层按候选数判断。 */
    @Test
    fun parsedArray_isParsed() {
        assertEquals(
            "能解析成数组 ⇒ 交给上层（空数组也是真实的「没有」）",
            DualChannelVerdict.PARSED,
            dualChannelFallback(exactAnswered = false, fuzzyBody = true, fuzzyParsed = true),
        )
    }

    /**
     * **穷举全部 8 种组合**，把语义钉死。
     *
     * 前几条各测一个面，这条保证没有漏掉任何组合 ——
     * 尤其是「精确有答案 + 模糊畸形」这种容易被简化实现的写法搞错的分支。
     */
    @Test
    fun everyCombinationHasDefinedVerdict() {
        var count = 0
        for (exact in listOf(false, true)) {
            for (hasBody in listOf(false, true)) {
                for (parsed in listOf(false, true)) {
                    // 只有"有响应"才谈得上"解析成功"；这个组合不存在，跳过
                    if (!hasBody && parsed) continue
                    val v = dualChannelFallback(exact, hasBody, parsed)
                    count++
                    // 不变量：只要模糊通道没能给出可解析的响应，就绝不是 PARSED
                    if (!(hasBody && parsed)) {
                        assertTrue(
                            "exact=$exact hasBody=$hasBody parsed=$parsed 时不该是 PARSED",
                            v != DualChannelVerdict.PARSED,
                        )
                    }
                    // 不变量：除非精确通道给过答案，否则**永远不许**判 EMPTY
                    if (!exact && !(hasBody && parsed)) {
                        assertEquals(
                            "exact=false 且模糊通道没给出结果 ⇒ 必须 FAILED（不能凭空说「没有」）",
                            DualChannelVerdict.FAILED,
                            v,
                        )
                    }
                }
            }
        }
        assertEquals("应当覆盖 6 种有效组合", 6, count)
    }
}