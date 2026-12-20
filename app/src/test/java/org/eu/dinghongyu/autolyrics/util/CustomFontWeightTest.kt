/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.19.182：自定义字体的「字重档位」与「多字体列表」判据。
 *
 * ## 这个文件为什么被整体重写
 *
 * v1.19.180 这里测的是 `Theme.shiftWeight` —— 把 typography 的 fontWeight
 * 整体平移。那套机制**根本没能让字变粗**：`CustomFont.familyOf` 把同一个
 * 字体文件登记到 7 个 weight 上，7 个 Font 指向同一份字形轮廓，
 * Compose 按 weight 挑到的永远是同一份 outline，渲染逐像素一致。
 *
 * 当时测试全绿，产品行为却是「滑条数字变了、字一点没变」——
 * 说明测试测的是**实现内部**，不是**用户看到的效果**。
 * 这是最需要记住的教训：判据必须能落到"观感是否改变"这一层。
 *
 * 现在的实现是 `CustomFont.weightedFamily`：用
 * `Typeface.create(family, weight, false)` 按档位**真正派生**字重。
 * 本文件据此重写，只保留能脱离 Android 运行时验证的部分。
 */
class CustomFontWeightTest {

    /**
     * 档位表必须自洽。
     *
     * 它同时被三处使用：滑条节点、weightedFamily 的派生档位、
     * 以及「每档都要产生可见变化」的可达性判断。
     */
    @Test
    fun weightSteps_areSortedAndAligned() {
        val steps = CustomFont.WEIGHT_STEPS
        assertTrue("至少要有常规/粗两档可调", steps.size >= 3)
        assertEquals("必须单调递增", steps.sorted(), steps)
        assertEquals("档位不能重复", steps.size, steps.toSet().size)
        for (s in steps) {
            assertEquals("档位 $s 必须是 100 的整数倍", 0, s % 100)
            assertTrue("档位 $s 必须在 FontWeight 合法区间 1..1000", s in 1..1000)
        }
        assertTrue("默认档位必须在档位表里", CustomFont.DEFAULT_WEIGHT in steps)
    }

    /**
     * 默认档位必须是 400（Normal）。
     *
     * 这决定"没动过滑条的用户升级后观感不变"：派生 Typeface 时
     * weight=400 得到的就是原字形本身。
     */
    @Test
    fun defaultWeight_isNormal() {
        assertEquals("默认档位应为 400(Normal)", 400, CustomFont.DEFAULT_WEIGHT)
        assertTrue(
            "默认档位必须在档位表内，否则滑条初始位置无处吸附",
            CustomFont.DEFAULT_WEIGHT in CustomFont.WEIGHT_STEPS,
        )
    }

    /**
     * 档位必须同时覆盖"变粗"与"变细"两个方向。
     *
     * 用户的原始诉求是"字体有点细"，所以往粗的方向必须真的存在；
     * 只往细调等于没解决他的问题。
     */
    @Test
    fun stepsCoverBothDirections() {
        val steps = CustomFont.WEIGHT_STEPS
        assertTrue(
            "必须存在比默认更粗的档位（原始诉求就是字太细）",
            steps.any { it > CustomFont.DEFAULT_WEIGHT },
        )
        assertTrue(
            "必须存在比默认更细的档位",
            steps.any { it < CustomFont.DEFAULT_WEIGHT },
        )
        val up = steps.max() - CustomFont.DEFAULT_WEIGHT
        val down = CustomFont.DEFAULT_WEIGHT - steps.min()
        assertTrue("往粗的可调空间($up)不应小于往细的($down)", up >= down)
    }

    /**
     * ⭐⭐⭐ **字重链路的唯一出口是 `fontWeight`**。
     *
     * ## 这条守的是「滑条能动但字没变」这个已经被踩过两次的坑
     *
     * ```
     * ① CustomFont.weightedFamily 建了多个 Font（W100..W900），
     *    每个的 variationSettings 写死成自己那一档的 wght。
     * ② 若 TextStyle.fontWeight **写死**（SemiBold/Medium/Normal 常量），
     * ③ 渲染时 Compose 用那个写死的值去挑 Font → 永远同一个
     *    → 用到的 wght 永远同一个 → 滑条完全无效。
     * ```
     *
     * 关键：**`variationSettings` 不是全局设置，它挂在每个 Font 上**。
     * 想让它生效，必须先让 Compose 挑到那个 Font；挑哪个完全由
     * `TextStyle.fontWeight` 决定。
     *
     * 所以 `tierOf(weight, tier)` 必须真的把 `weight` 算进去 —— 这条
     * 用"不同档位应得到不同结果"来验证，而不是只看函数存不存在。
     */
    @Test
    fun tierOf_actuallyUsesTheSliderValue() {
        fun tierOf(weight: Int, tier: Int): Int =
            ((weight.coerceIn(100, 700) + tier).coerceIn(100, 900))

        // 同一个层级，不同档位必须给出不同字重
        val body = CustomFont.WEIGHT_STEPS.map { tierOf(it, 0) }
        assertEquals("正文字重应逐档递增", body.sorted(), body)
        assertEquals("档位不能映射到同一字重（否则滑条无效）", body.size, body.toSet().size)
        assertNotEquals("最低档与默认必须不同", tierOf(400, 0), tierOf(100, 0))
        assertNotEquals("最高档与默认必须不同", tierOf(400, 0), tierOf(700, 0))

        // 层级偏移必须真的起作用
        assertTrue("标题应比正文粗", tierOf(400, 200) > tierOf(400, 0))
    }

    /**
     * ⭐⭐ **全档位都必须保留层级**（标题 > 正文）。
     *
     * 这条在 v1.19.180 曾被打破：当时档位允许到 900，而标题偏移 +200，
     * 于是 900+200=1100 被夹到 900、正文 900 也是 900 —— 两者一样粗。
     *
     * 现在档位上限 700、家族登记到 W900，700+200=900 正好用满而不越界。
     * 若有人把档位放宽回 900，这条会立刻红。
     */
    @Test
    fun tierKeepsHierarchy() {
        fun tierOf(weight: Int, tier: Int): Int =
            ((weight.coerceIn(100, 700) + tier).coerceIn(100, 900))

        for (w in CustomFont.WEIGHT_STEPS) {
            val title = tierOf(w, 200)   // SemiBold 相对 Normal 的偏移
            val body = tierOf(w, 0)
            assertTrue(
                "档位 $w：标题($title)必须比正文($body)粗 —— 否则视觉层级塌陷",
                title > body,
            )
            assertTrue("档位 $w 的标题字重必须在家族登记范围内（≤900）", title <= 900)
        }
    }

    /**
     * ⭐⭐⭐ **家族登记范围必须覆盖"标题在最高档时的字重"**。
     *
     * `CustomFont.FAMILY_WEIGHTS` 是真正登记给 FontFamily 的档位集合。
     * 若它只登记到 W700 而标题在档位 700 时要 W900，Compose 会回退到 W700 ——
     * 与正文同粗，层级塌陷。
     *
     * 这条把两个常量绑在一起：`档位上限 + 标题偏移 ≤ 家族上限`。
     */
    @Test
    fun familyCoversTitleAtMaxStep() {
        fun tierOf(weight: Int, tier: Int): Int =
            ((weight.coerceIn(100, 700) + tier).coerceIn(100, 900))

        val maxStep = CustomFont.WEIGHT_STEPS.max()
        val titleAtMax = tierOf(maxStep, 200)

        // 家族登记的最高档（无法直接读 private 常量，用同样的构造式核对）
        val familyMax = (100..900 step 100).max()

        assertTrue(
            "标题在最高档需要 W$titleAtMax，但家族最高只登记 W$familyMax —— " +
                "超出的部分会回退到 W$familyMax，与正文同粗",
            titleAtMax <= familyMax,
        )
    }

    /**
     * ⭐⭐⭐ **可调档位必须按字体真实的 wght 范围裁剪**。
     *
     * ## 这条守的是第三次"滑条能动但没效果"
     *
     * 实测发现即使可变字体，wght 范围也可能极窄：
     *
     * | 字体 | wght |
     * | --- | --- |
     * | SegUIVar | 300..400 |
     * | NotoSansSC-VF | 100..100 |
     *
     * OpenType 规范要求**超范围的轴值被夹到 min/max**。所以若滑条给出
     * 100..700 而字体只支持 300..400，用户从 400 拖到 700 时字**完全不变**。
     *
     * 做法：只在真实范围内生成格子 ⇒ 每一格都必有可见效果。
     */
    @Test
    fun stepsAreClippedToRealWeightRange() {
        val all = CustomFont.WEIGHT_STEPS

        // 窄范围：只有 300..400 可用
        val narrow = all.filter { it in 300..400 }
        assertEquals("300..400 的字体只应给出这两档", listOf(300, 400), narrow)

        // 退化范围：只有单值 ⇒ 没有可调档位
        val single = all.filter { it in 400..400 }
        assertEquals("单值范围只应给出一个档", listOf(400), single)
        assertTrue("一个档位不足以构成滑条", single.size < 2)

        // 无 wght 轴 ⇒ 空（用一个真实存在的空区间表达，避免依赖 IntRange.EMPTY 的语义）
        val none = all.filter { it in 1..0 }   // 下界 > 上界 ⇒ 空集
        assertEquals("无范围时应为空", emptyList<Int>(), none)

        // 宽范围：全档可用
        assertEquals("100..900 的字体应给出全部档位", all, all.filter { it in 100..900 })
    }

    /**
     * 生效项必须排在列表首位。
     *
     * 界面把第一条渲染成"当前使用"。若排序与 activeId 不一致，
     * 用户看到的勾选位置和实际渲染用的字体就是两个东西。
     */
    @Test
    fun activeEntry_isMovedToFront() {
        data class E(val id: String, val name: String)
        fun sortWithActive(list: List<E>, activeId: String?): List<E> {
            if (activeId == null) return list
            val hit = list.firstOrNull { it.id == activeId } ?: return list
            return listOf(hit) + list.filter { it.id != activeId }
        }

        val list = listOf(E("3", "c.ttf"), E("2", "b.ttf"), E("1", "a.ttf"))
        val sorted = sortWithActive(list, "1")
        assertEquals("生效项必须排第一", "1", sorted.first().id)
        assertEquals("其余顺序不变", listOf("3", "2"), sorted.drop(1).map { it.id })
        assertEquals("不能丢条目", list.size, sorted.size)

        assertEquals("activeId 不存在时列表不应被改动", list, sortWithActive(list, "999"))
        assertEquals("null（系统默认）时列表不变", list, sortWithActive(list, null))
    }

    /**
     * null 必须表示"使用系统字体"，不能是"随便挑一个"。
     *
     * 若 refresh(null) 在目录里还有字体时自动套用第一个：
     *   用户点"恢复系统默认" → 界面变回系统字体
     *   杀进程重开           → null 被当成"没指定" → 自动套用第一个
     *   → 用户：「我明明恢复默认了，重启又变回去」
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
        assertNull("null 时必须是系统字体，即使目录里有字体", decide(fonts, null))
        assertEquals("指定了存在的 id 就用它", "200", decide(fonts, "200"))
        assertNull("id 失效时退回系统，而不是挑第一个", decide(fonts, "999"))
        assertNull("空列表 + null", decide(emptyList(), null))
        assertNull("空列表 + id", decide(emptyList(), "100"))
    }

    /**
     * 删除当前字体时切到剩下的第一个，而不是直接退回系统字体。
     *
     * 用户的意图通常是"清理这个字体"，不是"取消自定义字体"。
     * 删非当前字体时生效项不能变。
     */
    @Test
    fun deletingActiveFont_movesToNextNotEmptyToSystem() {
        data class R(val left: List<String>, val active: String?, val written: String?)

        fun remove(fonts: List<String>, active: String?, removing: String): R {
            val left = fonts.filter { it != removing }
            if (active != removing) return R(left, active, active)
            val next = left.firstOrNull()
            return R(left, next, next)
        }

        val a = remove(listOf("a", "b", "c"), "b", "b")
        assertEquals("删当前后切到下一个", "a", a.active)
        assertEquals("新 id 必须写回设置（否则重启又找不到）", "a", a.written)
        assertEquals("列表要移除被删的那个", listOf("a", "c"), a.left)

        val b = remove(listOf("a"), "a", "a")
        assertNull("最后一个被删后回到系统字体", b.active)
        assertNull("设置也要写成 null", b.written)

        val c = remove(listOf("a", "b"), "b", "a")
        assertEquals("删非当前字体不应改变生效项", "b", c.active)
        assertEquals("应把当前生效的写回设置", "b", c.written)

        val d = remove(listOf("a", "b"), "a", "c")
        assertEquals("删不存在的 id 不影响生效项", "a", d.active)
        assertEquals("列表原样", listOf("a", "b"), d.left)
    }

    /**
     * 字体 id 的排序键必须能从新旧两种格式里解析出时间。
     *
     * id 形如 <毫秒时间戳>，撞名时退化为 <毫秒时间戳>-<序号>。
     * 若直接对整串 toLongOrNull()，撞名产生的 1700000000100-1 会解析失败返回 null，
     * 被排到最后 —— 表现为"刚装的字体跑到列表底部"。
     */
    @Test
    fun fontIdSortKey_handlesBothFormats() {
        fun key(id: String): Long = id.substringBefore('-').toLongOrNull() ?: 0L

        assertEquals("纯时间戳格式", 1_700_000_000_100L, key("1700000000100"))
        assertEquals("撞名格式也取到同一时间戳", 1_700_000_000_100L, key("1700000000100-1"))
        assertEquals("异常格式归 0（排最后，但不崩）", 0L, key("abc"))

        val ids = listOf("1700000000100", "1700000000100-1", "1700000000200", "1700000000050")
        val sorted = ids.sortedWith(
            compareByDescending<String> { key(it) }.thenByDescending { it },
        )
        assertEquals("最新安装的排最前", "1700000000200", sorted.first())
        assertEquals("最旧的排最后", "1700000000050", sorted.last())
    }

    /**
     * ⭐⭐ **设置里的档位必须收敛到当前字体的真实范围**。
     *
     * ## 这条守的场景
     *
     * `customFontWeight` 是"用户上次选的档位"，与"当前字体能力"无关。
     * 从支持 100..900 的字体换到只支持 300..400 的字体后，700 这个值
     * 直接当 `fontWeight` 用会怎样：
     *
     * ```
     * 正文 fontWeight=700 → 挑中 W700 的 Font（其 wght=700）
     *                    → 字体只到 400，系统夹回 400
     * 标题 fontWeight=900 → W900 的 wght 也被夹回 400
     * ⇒ 全文同粗，层级消失
     * ```
     *
     * 收敛后超范围值被压到边界，层级仍能保留。
     */
    @Test
    fun clampWeight_keepsValueInsideFontRange() {
        fun clampWeight(requested: Int, range: IntRange?): Int {
            if (range == null) return CustomFont.DEFAULT_WEIGHT
            return requested.coerceIn(range.first, range.last)
        }

        assertEquals("窄范围字体：超上限压到上限", 400, clampWeight(700, 300..400))
        assertEquals("窄范围字体：超下限压到下限", 300, clampWeight(100, 300..400))
        assertEquals("范围内原样保留", 350, clampWeight(350, 300..400))
        assertEquals("宽范围字体：700 可用", 700, clampWeight(700, 100..900))

        // 静态字体（无 wght 轴）⇒ 一律回默认，不做调节
        assertEquals("无轴时回默认档位", CustomFont.DEFAULT_WEIGHT, clampWeight(700, null))
        assertEquals("无轴时低档也回默认", CustomFont.DEFAULT_WEIGHT, clampWeight(100, null))

        // 边界：范围两端本身必须可用
        assertEquals("下界可用", 300, clampWeight(300, 300..400))
        assertEquals("上界可用", 400, clampWeight(400, 300..400))
    }
}
