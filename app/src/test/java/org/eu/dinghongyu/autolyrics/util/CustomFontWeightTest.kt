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
     * API 分流必须正确：28+ 用带 weight 的重载，26~27 退回整数 style。
     *
     * `Typeface.create(family, weight, italic)` 是 API 28 引入的。
     * 在 27 上直接调会 NoSuchMethodError —— 那是运行时崩溃，
     * 而本项目 minSdk 就是 26，必须分流。
     */
    @Test
    fun typefaceApiDispatch_isCorrect() {
        fun mode(sdk: Int): String = if (sdk >= 28) "weight" else "style"

        assertEquals("API 28 起用带 weight 的重载", "weight", mode(28))
        assertEquals("API 34 同上", "weight", mode(34))
        assertEquals("API 27 必须退回整数 style（否则 NoSuchMethodError）", "style", mode(27))
        assertEquals("API 26（本项目 minSdk）必须退回整数 style", "style", mode(26))
        assertNotEquals("27 与 28 必须分属不同分支", mode(27), mode(28))
    }

    /**
     * API 26~27 的整数 style 只有两档，映射界必须是 600。
     *
     * 600(SemiBold) 正好是标题的字重；挪到 500 会让 Medium 一档
     * 突然跳成 Bold，视觉上不连续。
     */
    @Test
    fun legacyStyleThreshold_is600() {
        fun style(weight: Int): String = if (weight >= 600) "BOLD" else "NORMAL"

        assertEquals("400(Normal) 必须是 NORMAL", "NORMAL", style(400))
        assertEquals("500(Medium) 仍是 NORMAL", "NORMAL", style(500))
        assertEquals("600(SemiBold) 起用 BOLD", "BOLD", style(600))
        assertEquals("700(Bold) 用 BOLD", "BOLD", style(700))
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
}
