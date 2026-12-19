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
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.19.180：自定义字体「字重档位」与「多字体列表」的判据测试。
 *
 * ## 为什么这些逻辑值得单独测
 *
 * 字重是**纯数值映射**，一旦算错，表现是"整页文字粗细不对"，
 * 而这种观感问题在 CI 里没有任何别的信号能抓到 —— 没有崩溃、没有日志。
 * 列表排序/生效项选择同理：选错了只是"勾选位置不对"，也不会报错。
 *
 * 所以把这两块的可验证部分用纯函数固定下来。
 */
class CustomFontWeightTest {

    /**
     * 复刻 `Theme.shiftWeight`（生产实现是 private，无法直接调用）。
     *
     * 镜像实现在这里**必须与生产逐字一致**，否则测的是测试自己。
     * 生产代码改动时这边要同步 —— 这是本文件唯一的维护契约。
     */
    private fun shift(base: Int, weight: Int): Int {
        // 与 Theme.shiftWeight 逐字一致：偏移上限受最粗基准(600)约束。
        val delta = (weight.coerceIn(100, 900) - 400).coerceAtMost(900 - MAX_BASE)
        return (base + delta).coerceIn(100, 900)
    }

    /** 与 Theme.MAX_BASE_WEIGHT 一致。 */
    private val MAX_BASE = 600

    /**
     * ⭐⭐ **默认档位 400 必须完全不改变任何字重**。
     *
     * 这是"升级后观感不变"的保证：老用户没动过滑条，
     * 界面必须与他们升级前逐像素一致。若这条挂了，说明
     * 有人把偏移量的基准改了（比如误写成 500），
     * 后果是**所有用户的界面都悄悄变粗或变细**。
     */
    @Test
    fun defaultWeight_changesNothing() {
        for (base in listOf(400, 500, 600, 700)) {
            assertEquals(
                "档位 400 时字重 $base 必须保持原值（不平移）",
                base,
                shift(base, 400),
            )
        }
    }

    /**
     * ⭐⭐ **相对层级必须保留**：标题始终比正文粗。
     *
     * 用户调滑条想要的是"整体更粗"，不是"所有文字一样粗"。
     * 若实现成"统一设为该档位"，标题和正文会同粗细，视觉层级全塌。
     *
     * 逐档验证：任意档位下，SemiBold(600) 都必须比 Normal(400) 粗。
     */
    @Test
    fun hierarchy_isPreservedAtEveryStep() {
        for (w in CustomFont.WEIGHT_STEPS) {
            val title = shift(600, w)   // titleLarge/titleMedium 的原字重
            val body = shift(400, w)    // bodyLarge/bodyMedium 的原字重
            assertTrue(
                "档位 $w 时标题($title)必须仍比正文($body)粗 —— " +
                    "否则视觉层级消失，说明实现成了「统一赋值」而不是「整体平移」",
                title > body,
            )
        }
    }

    /**
     * 调高变粗、调低变细（方向不能反）。
     */
    @Test
    fun directionIsMonotonic() {
        val base = 400
        var prev = shift(base, 100)
        for (w in CustomFont.WEIGHT_STEPS.drop(1)) {
            val cur = shift(base, w)
            assertTrue("档位越高字重必须不降（$w: $prev → $cur）", cur >= prev)
            prev = cur
        }
        // 端点必须真的动了，避免"全程返回同一个值"的假通过
        assertNotEquals("最低档必须比默认细", shift(base, 400), shift(base, 100))
        assertNotEquals("最高档必须比默认粗", shift(base, 400), shift(base, 900))
    }

    /**
     * 越界必须夹住，不能溢出成非法值。
     *
     * `FontWeight` 的合法区间是 1..1000。偏移后可能越界
     *（700 + 500 = 1200）。夹到 900 后顶住即可，不能抛异常、
     * 也不能回绕成很细的值。
     */
    @Test
    fun outOfRange_isClamped() {
        assertEquals("超上限夹到 900", 900, shift(700, 900))
        assertEquals("超下限夹到 100", 100, shift(400, 100))
        // 非法档位（手改配置写入 12345）也要能用
        assertEquals("非法高档按 900 处理", shift(400, 12345), shift(400, 900))
        assertEquals("非法低档按 100 处理", shift(400, -50), shift(400, 100))
        // 结果必须落在 FontWeight 的合法区间
        for (base in listOf(400, 500, 600, 700)) {
            for (w in listOf(-9999, 0, 100, 400, 900, 99999)) {
                val v = shift(base, w)
                assertTrue("shift($base,$w)=$v 必须在 100..900", v in 100..900)
            }
        }
    }

    /**
     * 档位表本身必须自洽。
     *
     * `WEIGHT_STEPS` 是滑条的节点，也被 `familyOf` 用来登记字型 ——
     * 两处都要求它是 100 的整数倍且升序，否则：
     *  · 非整百 ⇒ `FontWeight` 匹配落到意外的一档
     *  · 乱序 ⇒ 滑条拖动方向与数值不一致
     */
    @Test
    fun weightSteps_areSortedAndAligned() {
        val steps = CustomFont.WEIGHT_STEPS
        assertTrue("至少要有正常/粗两档可调", steps.size >= 3)
        assertEquals("必须单调递增", steps.sorted(), steps)
        assertEquals("首档应为 100(Thin)", 100, steps.first())
        assertEquals("末档应为 700(Bold)", 700, steps.last())
        for (s in steps) {
            assertEquals("档位 $s 必须是 100 的整数倍", 0, s % 100)
            assertTrue("档位 $s 必须在 FontWeight 合法区间", s in 1..1000)
        }
        assertTrue("默认档位必须在档位表里", CustomFont.DEFAULT_WEIGHT in steps)
    }

    /**
     * ⭐ **生效项必须排在列表首位**。
     *
     * 界面把第一条渲染成"当前使用"。若排序与 `activeId` 不一致，
     * 用户看到的勾选位置和实际渲染用的字体就是两个东西 ——
     * 这种不一致极难自查（界面看起来"正常"，只是标错了行）。
     *
     * 这里复刻 `sortWithActive` 的语义。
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

        // activeId 不存在时原样返回：宁可顺序不变，也不能把某一条错误地提到首位
        assertEquals(
            "activeId 不存在时列表不应被改动",
            list,
            sortWithActive(list, "999"),
        )
        // null（系统默认字体）时同样原样返回
        assertEquals("系统默认时列表不变", list, sortWithActive(list, null))
    }

    /**
     * ⭐⭐⭐ **每一档都必须真的产生可见变化**（防"死档"）。
     *
     * ## 这条守的是一个实测发现的缺陷
     *
     * 最初档位表是 100..900 九档，偏移上限没有约束。结果在 800/900 档：
     *
     * ```
     * 标题 600 + 500 = 1100 → 夹到 900
     * 正文 400 + 500 =  900 → 900
     * ⇒ 标题与正文同粗细，层级塌陷，且 800 与 900 看起来完全一样
     * ```
     *
     * 滑条上有两格"能动但看不出变化"，用户会以为滑条坏了。
     *
     * 现在档位收到 100..700，并让偏移上限受最粗基准约束。这条测试保证
     * **相邻档位的标题字重必须不同** —— 一旦有人把档位放宽到 900，
     * 它会立刻红，而不是等用户发现"最后两格没反应"。
     */
    @Test
    fun everyStep_producesVisibleChange() {
        val titleWeights = CustomFont.WEIGHT_STEPS.map { shift(600, it) }
        for (i in 1 until titleWeights.size) {
            assertNotEquals(
                "档位 ${CustomFont.WEIGHT_STEPS[i - 1]} 与 ${CustomFont.WEIGHT_STEPS[i]} " +
                    "渲染出的标题字重相同（都是 ${titleWeights[i]}）—— 这是一档"死档"，" +
                    "滑条该档位不会产生任何视觉变化",
                titleWeights[i - 1],
                titleWeights[i],
            )
        }
        // 端点也必须与默认不同：否则"调到最粗/最细"没有意义
        assertNotEquals("最粗档必须比默认更粗", shift(600, 400), titleWeights.last())
        assertNotEquals("最细档必须比默认更细", shift(600, 400), titleWeights.first())
    }

    /**
     * 档位上限与偏移上限必须互相自洽。
     *
     * 两个常量分别位于 `CustomFont.WEIGHT_STEPS` 与 `Theme.MAX_BASE_WEIGHT`，
     * 但描述的是同一个约束（最粗基准 + 最大偏移 ≤ 900）。
     * 只改一处会分别导致「死档」或「层级塌陷」，这条把它们绑在一起。
     */
    @Test
    fun weightCeiling_matchesShiftClamp() {
        val maxStep = CustomFont.WEIGHT_STEPS.max()
        val maxDelta = maxStep - 400
        assertTrue(
            "最粗基准 600 + 最大偏移 $maxDelta 必须 ≤ 900（否则被夹紧，层级塌陷）",
            600 + maxDelta <= 900,
        )
        // 且必须"刚好用满"：留太多余量会让最高档显得不够粗
        assertEquals(
            "最高档应正好把标题顶到 900，不浪费可用范围",
            900,
            shift(600, maxStep),
        )
    }

    /**
     * ⭐⭐⭐ **`null` 必须表示"使用系统字体"，不能是"随便挑一个"**。
     *
     * ## 这条守的是「恢复默认后又变回去」这个经典坑
     *
     * 若 `refresh(preferredId = null)` 在目录里还有字体时自动套用第一个：
     *
     * ```
     * 用户点"恢复系统默认"  → 界面变回系统字体 ✓
     * 杀掉进程重新打开      → 启动时传 customFontId=null
     *                      → 被当成"没指定"，自动套用第一个字体
     *                      → 用户：「我明明恢复默认了，重启又变回去了」
     * ```
     *
     * 所以语义必须是：`null` = 明确不应用任何自定义字体。
     * 只有 id **存在但失效**（字体被删、数据被清）时才退回系统字体 ——
     * 那种情况下用户确实选过某个字体，只是它没了，退回默认是合理降级。
     */
    @Test
    fun nullMeansSystemFont_notPickFirstAvailable() {
        // 复刻 refresh 的决策分支（生产实现依赖 Android Context，无法直接调用）。
        data class E(val id: String)

        /** @return 实际生效的 id；null = 系统字体 */
        fun decide(list: List<E>, preferredId: String?): String? = when {
            // 关键：null 直接返回 null，**不看 list**
            preferredId == null -> null
            // id 存在 → 用它；失效 → 退回系统（不是挑第一个）
            list.any { it.id == preferredId } -> preferredId
            else -> null
        }

        val fonts = listOf(E("100"), E("200"))

        assertEquals(
            "preferredId=null 时必须是系统字体，即使目录里有字体",
            null,
            decide(fonts, null),
        )
        assertEquals("指定了存在的 id 就用它", "200", decide(fonts, "200"))
        assertEquals(
            "指定的 id 已失效时退回系统字体，而不是挑第一个",
            null,
            decide(fonts, "999"),
        )
        // 空列表时任何输入都不该崩
        assertEquals("空列表 + null", null, decide(emptyList(), null))
        assertEquals("空列表 + id", null, decide(emptyList(), "100"))
    }

    /**
     * ⭐ **删除当前字体时应切到剩下的第一个，而不是直接退回系统字体**。
     *
     * ## 为什么这个选择需要钉住
     *
     * 用户的意图通常是"清理这个字体"，不是"取消自定义字体"。装了 3 个、
     * 删掉正在用的那个，界面突然变回系统字体，看起来像"操作失误的后果"。
     * 切到下一个更符合预期；一个都不剩时才真正回系统字体。
     *
     * ## 另一种情况：删的不是当前生效的
     *
     * 那时**生效项不能变**。若误改成"总取第一个"，用户会发现自己只是
     * 删了个没在用的字体，正在用的却被换掉了。
     */
    @Test
    fun deletingActiveFont_movesToNextNotEmptyToSystem() {
        data class R(val left: List<String>, val active: String?, val written: String?)

        // 复刻 CustomFont.remove 的决策
        fun remove(fonts: List<String>, active: String?, removing: String): R {
            val left = fonts.filter { it != removing }
            if (active != removing) return R(left, active, active)
            val next = left.firstOrNull()
            return R(left, next, next)
        }

        // 删当前、还有别的 → 切到剩下的第一个
        val a = remove(listOf("a", "b", "c"), "b", "b")
        assertEquals("删当前后切到下一个", "a", a.active)
        assertEquals("新 id 必须写回设置（否则重启后又找不到）", "a", a.written)
        assertEquals("列表要移除被删的那个", listOf("a", "c"), a.left)

        // 删当前、一个不剩 → 回系统字体
        val b = remove(listOf("a"), "a", "a")
        assertEquals("最后一个被删后回到系统字体", null, b.active)
        assertEquals("设置也要写成 null", null, b.written)

        // 删的不是当前 → 生效项不变
        val c = remove(listOf("a", "b"), "b", "a")
        assertEquals("删非当前字体不应改变生效项", "b", c.active)
        assertEquals("应把当前生效的写回设置", "b", c.written)
        assertEquals("列表只剩 b", listOf("b"), c.left)

        // 删一个不存在的 id（并发/重复点击）→ 整体不变
        val d = remove(listOf("a", "b"), "a", "c")
        assertEquals("删不存在的 id 不影响生效项", "a", d.active)
        assertEquals("列表原样", listOf("a", "b"), d.left)
    }
}
