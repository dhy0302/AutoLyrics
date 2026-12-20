/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui

/**
 * 转场交互锁的**逐指针放行判定**（v1.19.190）。
 *
 * ## 修复的缺陷：第二根手指继承了第一根的放行资格
 *
 * 改前 `ShellTransitionHost` 的屏蔽层只看 `event.changes.firstOrNull()`：
 *
 * ```kotlin
 * val change = event.changes.firstOrNull() ?: continue
 * if (!sampled) passThrough = ShellEdgePass.isEdgeStart(change.position.x, ...)
 * if (passThrough) continue              // ← 整个事件一个布尔
 * event.changes.forEach { it.consume() }
 * ```
 *
 * `passThrough` 是**单个布尔**，代表"这个事件要不要放行"。于是：
 *
 * ```
 * 第一指从屏幕边缘按下 → passThrough = true
 * 第二指按在屏幕中央的按钮上 → 同一个事件、同一个 true
 *                          → 这次按下被放行 → 打到旧页 → 串页复活
 * ```
 *
 * 任务书 4.2 明确禁止这一条：「不允许让第二根手指继承第一根手指的边缘放行资格」。
 *
 * ## 为什么不能"只消费第一根手指"
 *
 * 反过来做（每帧只处理第一根）也不行：第二根手指会**永远不被消费**，
 * 于是它在旧页上的点击照样生效 —— 只是从"放行"变成"漏拦"，症状相同。
 *
 * 正确做法是**每根手指各自记账**：谁从边缘起手，谁才有资格穿透；
 * 其余一律消费。判定必须逐 `PointerId` 独立，不能汇成一个布尔。
 *
 * ## 为什么抽成独立类
 *
 * 这段逻辑写在 `pointerInput { awaitPointerEventScope { ... } }` 里时
 * 纯 JVM 根本驱动不了（需要真实指针事件流）。抽出来之后：
 *  · 生产层只做"把事件里的每个 change 喂进来、按结论决定 consume"
 *  · 判定本身可以逐条断言（任务书 4.2 允许「纯逻辑 PointerOwnership 测试」）
 *
 * 类是无状态的容器 + 一个持有 per-pointer 表的实例，**不依赖 Compose**。
 *
 * ## 生命周期
 *
 * 跟随 `pointerInput(Unit)` 的协程。手势全部抬起后表会被清空，
 * 但即使没清空也不会污染下一次 —— 新手指的 `PointerId` 不会与旧的重复
 *（Compose 在指针离开后才会复用 id，而那时该 id 已被 [release] 移除）。
 */
class ShellPointerOwnership {

    /**
     * 一根手指的状态。
     *
     * @param passThrough 这根手指**自己**是否从边缘起手（有穿透资格）
     */
    private data class Finger(
        val passThrough: Boolean,
    )

    /** 当前按下的手指，键是 `PointerId.value`。 */
    private val fingers = HashMap<Long, Finger>()

    /**
     * 登记一次 `down`（`pressed` 从 false 变 true 的那个事件里的 change）。
     *
     * @param id 该指针的 `PointerId.value`（必须逐指针唯一）
     * @param x 按下点 X
     * @param screenWidth 屏幕宽度
     */
    fun down(id: Long, x: Float, screenWidth: Float) {
        fingers[id] = Finger(passThrough = ShellEdgePass.isEdgeStart(x, screenWidth))
    }

    /**
     * 该指针当前是否有穿透资格。
     *
     * 未登记的指针返回 `false` —— 没看到它的 `down` 就当它没有资格。
     * 这是**安全方向**：宁可多拦一次，也不能放行一个来路不明的点击。
     */
    fun canPassThrough(id: Long): Boolean = fingers[id]?.passThrough ?: false

    /** 该指针是否仍在按下状态（已登记）。 */
    fun isTracked(id: Long): Boolean = fingers.containsKey(id)

    /** 一根手指抬起 / 取消。 */
    fun release(id: Long) {
        fingers.remove(id)
    }

    /** 清空（全部手指都抬起时调用）。 */
    fun clear() {
        fingers.clear()
    }

    /** 当前跟踪的手指数量（供测试与调试断言）。 */
    fun size(): Int = fingers.size

    companion object {
        /**
         * 把一个指针事件换算成"每根手指该如何处理"。
         *
         * ## 为什么这个方法存在
         *
         * 生产代码的循环不该自己拼装这套规则 —— 它只要把事件透传进来、
         * 按返回的集合决定消费哪些。规则本身放在这里，测试能直接断言。
         *
         * ## 处理顺序（顺序本身是语义的一部分）
         *
         * ```
         * ① 先登记本帧新出现的 down（此时才可能获得穿透资格）
         * ② 再结算本帧的 up/cancel（释放资格）
         * ③ 最后给出"本帧应当消费哪些指针"
         * ```
         *
         * 若先结算再登记，一个"按下即抬起"的极短触点会先被 [release]
         * 移除，再登记成新手指 —— 状态错位。先登记后结算可以容忍这种
         * 极端帧：它会被登记、然后立刻释放，两件事互不干扰。
         *
         * ## ⚠️ 第 ③ 步必须包含**所有按下中的指针**，不只是本帧变化的那些
         *
         * 这是 v1.19.190 开发中发现的第二个坑，比"多指继承资格"更隐蔽：
         *
         * ```
         * 第一指在中央按下（被拦）→ 表里记着 0 号无资格
         * 第二指从边缘按下      → 这一帧的 changes 里**只有 1 号**
         *                        （0 号没动，Compose 不为它生成 change）
         * → 只按 changes 判的话，这一帧没人被拦
         * → 0 号手指的事件在本帧"漏拦"一次
         * ```
         *
         * 单次漏帧看似轻微，但 `consume()` 是**逐事件**生效的：
         * 漏掉的那一帧里，旧页会收到一次未消费的指针事件。手指按着不动时
         * 连续多帧都如此，于是旧页上的按压/长按可能被触发。
         *
         * 所以返回集合要按**当前跟踪的全部手指**算，而不是按本帧 changes 算。
         * 调用方据此消费 —— 对"本帧没有对应 change 的 id"，消费是无操作，
         * 不会出错（见生产层的过滤）。
         *
         * @param changes 本帧的指针变化（`PointerInputChange` 的最小投影）
         * @return 本帧**应当消费**（拦截）的指针 id 集合。
         *   不在集合里的指针获得放行 —— 那正是边缘返回手势本身。
         */
        fun resolve(
            self: ShellPointerOwnership,
            changes: List<PointerSample>,
            screenWidth: Float,
        ): Set<Long> {
            // ① 新的 down
            for (c in changes) {
                if (c.pressed && !c.previousPressed) {
                    self.down(c.id, c.x, screenWidth)
                }
            }

            // ② 结算抬起 / 取消。
            // 注意 `pressed == false` 既可能是 up 也可能是 cancel ——
            // 两者对"资格"的影响相同（这个指针不再参与），所以不必区分。
            for (c in changes) {
                if (!c.pressed) self.release(c.id)
            }

            // ③ 要消费的 = **所有仍在按下**且没有穿透资格的手指。
            //
            // ⚠️ 不是 `changes.filter { it.pressed }` —— 那样会漏掉
            // "本帧没动但按着"的手指（见上面 KDoc 里的漏帧说明）。
            // 表本身就是"当前按着谁"的权威来源。
            return self.blockedIds()
        }
    }

    /**
     * 当前**按着且没有穿透资格**的指针 id 集合。
     *
     * 生产层拿它去决定消费哪些 change；对"本帧没有对应 change"的 id
     * 消费是空操作，调用方自行过滤即可。
     */
    fun blockedIds(): Set<Long> =
        fingers.filterValues { !it.passThrough }.keys.toSet()
}

/**
 * 一个指针样本的最小投影（v1.19.190）。
 *
 * ## 为什么不用 `PointerInputChange` 直接当参数
 *
 * 那会把判定逻辑绑死在 Compose 的 UI 类型上，`test/` 里的纯 JVM 测试
 * 就构造不出实例（`PointerInputChange` 的构造需要许多内部参数）。
 *
 * 投影只有四个字段，生产层一行 `map` 就能转过来 —— 这是任务书 9.1
 * 「生产与测试共用逻辑」要求的最小代价。
 */
data class PointerSample(
    /** `PointerId.value` */
    val id: Long,
    /** 当前位置 X（屏幕坐标） */
    val x: Float,
    /** 本帧是否按下 */
    val pressed: Boolean,
    /** 上一帧是否按下（用来识别 `down` 那一帧） */
    val previousPressed: Boolean,
)