/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.19.186：字重档位生成、层级偏移、以及"吸附到已登记档"的判据。
 *
 * ## 这个文件为什么反复重写（三次）
 *
 * | 版本 | 测的东西 | 产品行为 |
 * | --- | --- | --- |
 * | v1.19.180 | `shiftWeight` 平移算得对不对 | 滑条数字变、字**完全没变** |
 * | v1.19.184 | 派生 Typeface 是否存在 | 档位被硬编码整百，**无级字体只能选 7 档** |
 * | v1.19.186 | 档位是否按真实范围生成 | （本版） |
 *
 * 教训：**测试必须能回答"用户拖到某一档，屏幕上会不会变"**。
 * 只验证"我的函数算出了合理数字"是不够的 —— 前两版都因此全绿却无效。
 */
class CustomFontWeightTest {

    /**
     * 复刻 `CustomFont.stepsFor`。
     *
     * 镜像实现必须与生产逐字一致，否则测的是测试自己。
     */
    private fun stepsFor(lo: Int, hi: Int): List<Int> {
        val span = hi - lo
        if (span < 20) return emptyList()
        for (step in intArrayOf(100, 50, 25, 10)) {
            val cand = ArrayList<Int>()
            cand.add(lo)
            var v = if (lo % step == 0) lo else (lo / step + 1) * step
            while (v < hi) {
                if (v > lo) cand.add(v)
                v += step
            }
            if (hi > lo) cand.add(hi)
            if (cand.size >= 3) return cand.distinct().sorted()
        }
        val fb = ArrayList<Int>()
        fb.add(lo)
        var v = lo + 10
        while (v < hi) { fb.add(v); v += 10 }
        fb.add(hi)
        return fb.distinct().sorted()
    }

    /** 复刻 `CustomFont.titleTier`：层级偏移按可用范围自适应。 */
    private fun titleTier(lo: Int, hi: Int): Int = minOf(200, (hi - lo) / 3)

    /** 复刻 `CustomFont.bodyRange`：给标题留出层级偏移的空间。 */
    private fun bodyRange(lo: Int, hi: Int): IntRange {
        val t = titleTier(lo, hi)
        return lo..maxOf(lo, hi - t)
    }

    /**
     * 复刻 `CustomFont.familyWeights`：登记集合 = 滑条档位 + 两级标题偏移。
     *
     * ⚠️ v1.19.187 之前这里用的是新写法、生产用的却是旧写法 ——
     * 测试**自己绿着**而产品是错的。镜像实现必须与生产逐字一致，
     * 所以每次动 `familyWeights` 都要同步这一份。
     */
    private fun familyWeights(lo: Int, hi: Int): List<Int> {
        val b = bodyRange(lo, hi)
        val base = stepsFor(b.first, b.last).ifEmpty { (100..900 step 100).toList() }
        val t = titleTier(lo, hi)
        val extra = (base.map { it + t / 2 } + base.map { it + t }).filter { it in 101..1000 }
        return (base + extra).distinct().sorted()
    }

    /** 复刻 `Theme.tierOf`：向上吸附到已登记档。 */
    private fun tierOf(weight: Int, tier: Int, registered: List<Int>): Int {
        val target = (weight + tier).coerceIn(1, 1000)
        return registered.firstOrNull { it >= target }
            ?: registered.lastOrNull { it <= target }
            ?: target
    }

    /**
     * ⭐⭐⭐ **无级字体必须拿到细档位，不能被压成 7 个整百**。
     *
     * 用户明确问过「如果遇上支持无级调节的怎么办」。旧实现是
     * `listOf(100..700).filter { it in range }` —— 无论字体多能调，
     * 最多只给 7 个整百值，450 这种中间值根本拿不到。
     *
     * 现在按范围动态生成：宽字体仍优先整百（观感自然），
     * 但两端与窄带会自动细化。
     */
    @Test
    fun wideRange_getsFineStepsAtEnds() {
        // 100..900：整百够用，给 7 档（正文范围已扣除标题偏移）
        val b = bodyRange(100, 900)
        val s = stepsFor(b.first, b.last)
        assertTrue("宽字体应给出多档，实际 $s", s.size >= 5)
        assertTrue("必须包含范围下界", s.contains(b.first))
        assertTrue("必须包含范围上界", s.contains(b.last))
        assertEquals("档位不能重复", s.size, s.toSet().size)
        assertEquals("档位必须升序", s.sorted(), s)
    }

    /**
     * ⭐⭐⭐ **窄带字体不能被误判成"不可调"**。
     *
     * 旧实现：250..350 只滤出 `[300]` 一档 → 滑条被禁用。
     * 但那个字体实际有 100 个单位的可调宽度，完全应该能用。
     */
    @Test
    fun narrowRange_stillGetsUsableSteps() {
        val cases = listOf(250 to 350, 400 to 450, 300 to 400, 600 to 900)
        for ((lo, hi) in cases) {
            val b = bodyRange(lo, hi)
            val s = stepsFor(b.first, b.last)
            assertTrue(
                "范围 $lo..$hi 应至少给出 2 档（否则滑条作废），实际 $s",
                s.size >= 2,
            )
            // 每档都必须在可用范围内
            for (v in s) {
                assertTrue("档位 $v 超出可用范围 ${b.first}..${b.last}", v in b)
            }
        }
    }

    /**
     * 单值范围（如 100..100）确实无级可调，应返回空。
     *
     * 这不是"误判"——那个字体真的只有一个字重。
     */
    @Test
    fun singleValueRange_hasNoSteps() {
        assertEquals("单值范围应无档位", emptyList<Int>(), stepsFor(400, 400))
        assertEquals("跨度不足 20 也应无档位", emptyList<Int>(), stepsFor(400, 410))
    }

    /**
     * ⭐⭐ **层级偏移必须自适应：宽字体 200，窄字体更小**。
     *
     * 若一律用 200，300..400 这种窄字体会只剩单档（正文没空间）；
     * 若一律用小值，宽字体的标题就看不出比正文粗。
     */
    @Test
    fun titleTier_adaptsToRange() {
        assertEquals("宽字体用标准 200", 200, titleTier(100, 900))
        assertEquals("超宽字体封顶仍为 200", 200, titleTier(100, 1000))
        assertTrue("窄字体偏移应更小", titleTier(300, 400) < 200)
        assertEquals("窄字体按 1/3 取", 33, titleTier(300, 400))
        assertEquals("无跨度时偏移为 0", 0, titleTier(400, 400))
    }

    /**
     * ⭐⭐⭐ **全档位都必须保留层级**（标题 > 正文）。
     *
     * 这条在 v1.19.180 被打破过：档位允许到 900、标题偏移 +200，
     * 900+200 被夹到 900、正文 900 也是 900 —— 两者同粗。
     *
     * 现在靠两件事保证：正文范围先扣掉层级偏移（`bodyRange`），
     * 且标题字重向上吸附到已登记档（`tierOf`）。
     */
    @Test
    fun everyStep_keepsHierarchy() {
        val fonts = listOf(
            100 to 900,    // 典型可变字体
            100 to 1000,   // 超宽范围
            300 to 400,    // 窄带
            250 to 850,    // 非整百
            600 to 900,    // 高位
        )
        for ((lo, hi) in fonts) {
            val b = bodyRange(lo, hi)
            val reg = familyWeights(lo, hi)
            val t = titleTier(lo, hi)
            val s = stepsFor(b.first, b.last)
            assertTrue("字体 $lo..$hi 没生成档位", s.isNotEmpty())
            for (w in s) {
                val body = tierOf(w, 0, reg)
                val title = tierOf(w, t, reg)
                assertTrue(
                    "字体 $lo..$hi 档位 $w：标题($title)必须比正文($body)粗",
                    title > body,
                )
            }
        }
    }

    /**
     * ⭐⭐ **字重必须吸附到家族真实登记的档**。
     *
     * 家族只登记有限个 Font。若算出的字重不在其中，Compose 会回退到最近档 ——
     * 于是"标题更粗"的意图可能落空。无级字体把这个风险放大：
     * 档位可能是 450，而登记的集合未必含 450。
     *
     * 吸附方向取**向上**：保证标题不比设计意图更细。
     */
    @Test
    fun tierSnapsUpToRegisteredWeight() {
        val reg = listOf(100, 300, 500, 700, 900)
        assertEquals("精确命中保持不变", 300, tierOf(300, 0, reg))
        assertEquals("450 应向上吸附到 500", 500, tierOf(450, 0, reg))
        assertEquals("460 应向上吸附到 500", 500, tierOf(460, 0, reg))
        assertEquals("超出最高档时取最高档", 900, tierOf(950, 0, reg))
        // 吸附结果必须总是在登记集合里（否则 Compose 仍会回退）
        for (w in listOf(100, 250, 449, 700, 1000)) {
            val got = tierOf(w, 0, reg)
            assertTrue("吸附结果 $got 必须在登记集合 $reg 内", got in reg)
        }
    }

    /**
     * ⭐⭐⭐ **滑条上的每一档都必须精确命中登记集合**（不被向上吸附）。
     *
     * 这是 v1.19.187 修的缺陷：`familyWeights` 的基准集取的是**全范围**档位
     * （`stepsFor(range)`），而滑条出的是**正文范围**档位（`stepsFor(bodyRange)`）。
     * 窄字体上两者上界不同：
     *
     * ```
     * 字体 300..400 → 滑条档 [300, 350, 367]，登记集 [300, 350, 400]
     *                用户拖到 367 → 不在集合里 → 向上吸附到 400
     *                屏幕上是 400，滑条写着 367
     * ```
     *
     * 后果比"没效果"更隐蔽：选的不是它显示的，而且 367 与 400 都撞到 400 时
     * 正文跨度被吞掉一档。判据很直接 —— 正文档位 `tierOf(w, 0)` 必须 == w。
     */
    @Test
    fun everySliderStep_hitsRegisteredExact() {
        val fonts = listOf(
            100 to 900, 100 to 1000, 300 to 400, 250 to 850, 600 to 900,
            400 to 450, 250 to 350, 300 to 500, 200 to 700,
        )
        for ((lo, hi) in fonts) {
            val b = bodyRange(lo, hi)
            val reg = familyWeights(lo, hi)
            for (w in stepsFor(b.first, b.last)) {
                assertEquals(
                    "字体 $lo..$hi：滑条档 $w 被吸附跑了（登记集 $reg）",
                    w,
                    tierOf(w, 0, reg),
                )
            }
        }
    }

    /**
     * ⭐⭐ **标题与副标题的两级偏移都必须落在字体能力范围内**。
     *
     * 旧实现硬编码 `+200`：300..400 的字体被登记 500/550/600，
     * 全部超出 `wght` 上限。OpenType 规定超范围轴值被夹到 max，
     * 于是标题实际渲染仍是 400 —— 与正文同粗，`tierOf` 的"向上吸附"白费。
     *
     * 现在的偏移是 `titleTier` 自适应的（窄字体 33），登记值必然 ≤ 上限。
     */
    @Test
    fun titleWeights_neverExceedFontCeiling() {
        for ((lo, hi) in listOf(300 to 400, 250 to 350, 400 to 450, 100 to 900)) {
            val reg = familyWeights(lo, hi)
            val t = titleTier(lo, hi)
            // 登记集合里可以超过上限的只有「回退用的整百全集」那种情况，
            // 但只要有真实范围，所有值都必须 ≤ hi。
            for (v in reg) {
                assertTrue(
                    "字体 $lo..$hi：登记了 $v，超出字体上限 —— 会被夹紧，层级失效",
                    v <= hi,
                )
            }
            assertTrue("字体 $lo..$hi 的层级偏移应 ≥ 0", t >= 0)
        }
    }

    /**
     * 档位表本身的健壮性：任意合法范围都不能崩、不能产生越界值。
     */
    @Test
    fun stepsFor_isRobustForAnyRange() {
        for (lo in listOf(1, 100, 250, 400, 700)) {
            for (hi in listOf(lo, lo + 10, lo + 50, lo + 200, 1000)) {
                if (hi > 1000) continue
                val s = stepsFor(lo, hi)
                for (v in s) {
                    assertTrue("档位 $v 超出 $lo..$hi", v in lo..hi)
                }
                assertEquals("档位不应重复（$lo..$hi）", s.size, s.toSet().size)
                assertEquals("档位应升序（$lo..$hi）", s.sorted(), s)
            }
        }
    }

    // ------------------------------------------------------------------
    // 列表管理（与档位无关，但同属字体设置的正确性）
    // ------------------------------------------------------------------

    /**
     * `null` 必须表示"使用系统字体"，不能是"随便挑一个"。
     *
     * 否则用户点"恢复系统默认"后，下次启动会被自动套用第一个字体。
     */
    @Test
    fun nullMeansSystemFont_notPickFirstAvailable() {
        data class E(val id: String)
        fun decide(list: List<E>, preferredId: String?): String? = when {
            preferredId == null -> null
            list.any { it.id == preferredId } -> preferredId
            else -> null
        }
        val fonts = listOf(E("100"), E("200"))
        assertNull("null 时必须是系统字体", decide(fonts, null))
        assertEquals("指定存在的 id 就用它", "200", decide(fonts, "200"))
        assertNull("id 失效时退回系统", decide(fonts, "999"))
    }

    /**
     * 删除当前字体时切到剩下的第一个；删非当前字体时生效项不变。
     */
    @Test
    fun deletingActiveFont_movesToNext() {
        fun remove(fonts: List<String>, active: String?, removing: String): Triple<List<String>, String?, String?> {
            val left = fonts.filter { it != removing }
            if (active != removing) return Triple(left, active, active ?: "")
            val next = left.firstOrNull()
            return Triple(left, next, next)
        }
        val a = remove(listOf("a", "b", "c"), "b", "b")
        assertEquals("删当前后切到下一个", "a", a.second)
        val b = remove(listOf("a"), "a", "a")
        assertNull("最后一个被删后回系统字体", b.second)
        val c = remove(listOf("a", "b"), "b", "a")
        assertEquals("删非当前字体不改变生效项", "b", c.second)
    }

    /**
     * 生效项必须排在列表首位（界面把第一条标成"当前使用"）。
     */
    @Test
    fun activeEntry_isMovedToFront() {
        data class E(val id: String)
        fun sortWithActive(list: List<E>, activeId: String?): List<E> {
            if (activeId == null) return list
            val hit = list.firstOrNull { it.id == activeId } ?: return list
            return listOf(hit) + list.filter { it.id != activeId }
        }
        val list = listOf(E("3"), E("2"), E("1"))
        val sorted = sortWithActive(list, "1")
        assertEquals("生效项排第一", "1", sorted.first().id)
        assertEquals("其余顺序不变", listOf("3", "2"), sorted.drop(1).map { it.id })
        assertEquals("activeId 不存在时原样", list, sortWithActive(list, "999"))
    }

    /**
     * 字体 id 排序键必须兼容 `时间戳` 与 `时间戳-序号` 两种格式。
     */
    @Test
    fun fontIdSortKey_handlesBothFormats() {
        fun key(id: String): Long = id.substringBefore('-').toLongOrNull() ?: 0L
        assertEquals("纯时间戳", 1_700_000_000_100L, key("1700000000100"))
        assertEquals("撞名格式取同一时间戳", 1_700_000_000_100L, key("1700000000100-1"))
        assertEquals("异常格式归 0", 0L, key("abc"))

        val ids = listOf("1700000000100", "1700000000100-1", "1700000000200")
        val sorted = ids.sortedWith(compareByDescending<String> { key(it) }.thenByDescending { it })
        assertEquals("最新排最前", "1700000000200", sorted.first())
    }

    /**
     * 读取的 wght 范围被系统夹紧后仍必须是一个合法区间。
     *
     * `readWeightRange` 把 min/max 各自 coerceIn(1,1000)，极端值
     *（某些字体声明 0 或负数）会退化成同一值 —— 那是"不可调"，
     * 必须返回空档位而不是让后续除法算出怪档。
     */
    @Test
    fun degenerateRangeYieldsNoSteps() {
        // 两端被夹到同值
        assertEquals("同值范围无档位", emptyList<Int>(), stepsFor(400, 400))
        // 反向范围（理论上不该出现，但要能容忍）
        assertEquals("反向范围无档位", emptyList<Int>(), stepsFor(400, 300))
    }
}
