/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

/**
 * 转场两个渲染槽的**分配规则**（v1.19.194 抽出）。
 *
 * ## 这段规则解决什么
 *
 * 用户报「从设置页 / 调试页返回歌词页时会闪一下」，而从子页返回一级页不闪。
 * 差异在于前者离开的是**用户正盯着看的设置页**。
 *
 * 根因是页面在两个渲染槽之间搬家 —— 一搬家 Compose 就重建，重建就闪。
 * 所以规则的核心是：**已经装着某页的槽继续用它**，尽量不发生搬家。
 *
 * ## 为什么抽成独立类
 *
 * 分配原先内联在 `ShellTransitionHost` 的 `SideEffect` 里，纯 JVM 驱动不了
 * 组合。而测试 `SlotAssignmentTest` 自己抄了一份 `Slots` 类 —— 两份代码
 * 一旦分叉，测试照样全绿，而用户看到的是闪烁回归。
 *
 * 这属于任务书 5.3 点名的"镜像测试"：**它测的是拷贝，不是产品**。
 *
 * 现在 [SlotBook] 是唯一实现，生产与测试共用。
 *
 * ## 为什么用可变对象而不是返回新值
 *
 * 生产那边两个槽是 `mutableStateOf`，分配要**原地更新**它们（且只在值真的
 * 变化时写，避免多余重组）。抽出的类同样是"读当前、原地改"的形态，
 * 这样生产可以直接把 `slot0Page` / `slot1Page` 的存取器转进来。
 *
 * 返回新值反而要求生产先读两槽、算完、再分别写回 —— 中间多一步快照，
 * 更容易出错。
 */
internal class SlotBook<T> {

    /** 主槽住户。 */
    var s0: T? = null

    /** 副槽住户。 */
    var s1: T? = null

    /**
     * 按本帧的舞台内容重新分配两槽。
     *
     * @param leaving 离开页（`fromPage`）；null 表示没有转场
     * @param arriving 目标页（`toPage`）
     *
     * ## 规则（幂等：同样输入永远同样结果）
     *
     * 1. **已经装着某页的槽原地不动** —— 零重建，这是"字不刷新"的全部秘密
     * 2. 转场中两个住户必须留下，且必须分处两槽
     * 3. 目标页不顶掉离开页那个槽
     * 4. 静止态：目标页已在任一槽就不动；两槽都没有才落到主槽
     *
     * ## 第 4 条为什么不能省
     *
     * 首次组合两槽皆空 —— 少了这一句两个槽都不画，**整屏空白**
     *（App 冷启动可见）。这条在 v1.22.x 实际踩过。
     */
    fun assign(leaving: T?, arriving: T) {
        if (leaving != null && leaving != arriving) {
            // ① 先安置离开页
            when {
                // 已在某槽 → 原地不动（零重建）
                s0 == leaving || s1 == leaving -> Unit
                // 目标页占了主槽 → 离开页进副槽
                s0 == arriving -> s1 = leaving
                // 主槽空着或装的是无关旧页 → 离开页占主槽（目标页去副槽）
                else -> s0 = leaving
            }
            // ② 再安置目标页：不能顶掉离开页那个槽
            when {
                s0 == arriving || s1 == arriving -> Unit
                s0 == leaving -> s1 = arriving
                s1 == leaving -> s0 = arriving
                else -> s0 = arriving
            }
        } else {
            // 静止 / 单页：目标页只要已经在某个槽里就一动不动。
            //
            // 副槽里可能还留着刚离开的那一页 —— 它暂时不渲染（`shows()` 为 false），
            // 内容被 dispose、状态写回 holder，但住户簿记留着，
            // 下次回到舞台时仍是零重建。
            if (s0 != arriving && s1 != arriving) {
                s0 = arriving
            }
        }
    }

    /** 两槽是否装了同一页（`SaveableStateHolder` 不允许，必须挡住）。 */
    val hasCollision: Boolean get() = s0 != null && s0 == s1

    /** 当前住户列表（不含空槽）。 */
    fun occupants(): List<T> = listOfNotNull(s0, s1)

    /**
     * 本帧**实际会渲染**的页面（按槽序）。
     *
     * ## 为什么需要它
     *
     * 「簿记留着」和「这一帧该画」是两件事：槽位会刻意保留上一任住户
     * 以便下次零重建，但那一页若已不在舞台上，就绝不能继续渲染 ——
     * 否则它会一直盖在新页上面。
     *
     * 判据本身在 [TransitionGeometry.shows]（生产同一个函数）。
     * 这个方法只是把两槽按 `isPrimary` 展开后套用它。
     *
     * @param onStage 判断某页是否属于当前舞台（生产传的是
     *   `it == toPage || it == fromPage`）
     */
    fun active(onStage: (T) -> Boolean): List<T> {
        val collision = hasCollision
        return listOfNotNull(
            s0?.takeIf { TransitionGeometry.shows(onStage(it), isPrimary = true, slotCollision = collision) },
            s1?.takeIf { TransitionGeometry.shows(onStage(it), isPrimary = false, slotCollision = collision) },
        )
    }
}