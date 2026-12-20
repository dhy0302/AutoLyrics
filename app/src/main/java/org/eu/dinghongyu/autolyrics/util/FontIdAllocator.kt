package org.eu.dinghongyu.autolyrics.util

/**
 * 自定义字体 id 的分配规则。
 *
 * ## 为什么 id 是「单调递增的时间戳」而不是 UUID
 *
 * 字体 id 同时承担两个职责：
 *
 * 1. **身份** —— 它是 `f-<id>.ttf` 的文件名，也是 `SettingsStore.customFontId`
 *    记的那个字符串（决定当前生效哪个字体）。
 * 2. **排序键** —— 列表要按安装时间倒序显示（新的在上）。
 *
 * 时间戳一个字段就把两件事都办了：排序不必再存"安装时间"。
 *
 * 换成 UUID 的代价是**全量迁移**：已安装的 `f-1734680000000.ttf` 要改名成
 * `f-<uuid>.ttf`，`customFontId` 要同步改写，还要新增一个字段专门存安装时间
 * 才有得排。迁移中途失败就是「用户的字体消失了」，而换来的收益只是
 * 「id 不再依赖时钟」—— 可依赖时钟本身并不会出错，出错的只是**排序语义**。
 *
 * 所以这里不换 UUID，只把排序语义钉死：**新分配的 id 永远大于现存所有 id**。
 *
 * ## 它修的那个缺陷
 *
 * 原实现直接取 `System.currentTimeMillis()`。时钟回拨时（用户手改时间、
 * NTP 校正、换时区后手动对齐，或刷机后首次联网前的时间漂移），新装的
 * 字体反而拿到**更小**的 id，于是被排到列表末尾 —— 刚装完的字体跑到最下面，
 * 用户以为没装上。
 *
 * 文件不会互相覆盖（安装路径有 `-<序号>` 兜底 + 全新文件名），
 * 所以这不是数据损坏，是**纯粹的顺序错乱**。这也解释了它为什么一直没被发现：
 * 后果太轻，而且只在特定时钟条件下出现。
 *
 * ## 为什么「取 max(now, 现存最大 + 1)」而不是「直接 +1」
 *
 * 时钟正常时应当继续用真实时间 —— id 可读，且跨设备/跨恢复仍能反映
 * 真实安装先后。只有在时钟落后于现存最大 id 时，才退化成「最大 +1」，
 * 用一点真实性的损失换取顺序正确。
 */
object FontIdAllocator {

    /**
     * 从单个 id 里解析时间戳前缀。
     *
     * id 的形态是 `<毫秒时间戳>` 或 `<毫秒时间戳>-<序号>`（同一毫秒内连装时的
     * 兜底）。只取连字符前那段数字，因此 `...-3` 不会因为字符串更长而被误判更大。
     *
     * **分配与排序共用这同一个解析器**。分成两份的话，"分配时按规则 A、
     * 排序时按规则 B" 这种分叉迟早会让两者对不上，而且对不上时两边都不报错。
     *
     * @return 解析失败返回 null（用户手工塞进目录的怪文件名等）
     */
    fun stampOf(id: String): Long? = id.substringBefore('-').toLongOrNull()

    /**
     * 从一批 id 里取出最大的时间戳前缀。
     *
     * 解析不出来的 id **忽略而不是当作 0** —— 当作 0 会让它们参与"最大值"
     * 计算却永远不赢，语义上更绕；直接忽略更清楚：它们不提供任何时间信息。
     *
     * @return 最大时间戳；一个都解析不出来时返回 null
     */
    fun maxStamp(ids: Collection<String>): Long? {
        var max: Long? = null
        for (id in ids) {
            val v = stampOf(id) ?: continue
            if (max == null || v > max) max = v
        }
        return max
    }

    /**
     * 分配下一个 id 的时间戳部分。
     *
     * @param now 当前墙钟毫秒
     * @param existingMax 现存 id 里的最大时间戳（[maxStamp] 的结果）
     *
     * 不变量：**返回值严格大于 [existingMax]**（当 [existingMax] 非 null 时），
     * 因此新装的字体永远排在所有已安装字体之前。
     */
    fun next(now: Long, existingMax: Long?): Long {
        if (existingMax == null) return now
        // 用 +1 而不是直接复用 max：id 是文件名的一部分，
        // 复用会撞上现存那个文件，反而触发 `-<序号>` 分支。
        //
        // ⚠️ 饱和而不是直接相加。`existingMax == Long.MAX_VALUE` 时 +1 会溢出成
        // 负数，那个 id 会排到列表**最末** —— 恰好是这个函数要防的病。
        // 这种 id 只可能来自用户手工放进目录的文件，但它一旦存在，
        // 「新装的字体排第一」就无法用时间戳表达了（已经到上限）。
        // 那种极端情况下退回 [now] 而不是给出负值：顺序会乱，
        // 但至少 id 是合法正整数，不至于让排序和文件名都变得不可读。
        if (existingMax == Long.MAX_VALUE) return now
        return if (now > existingMax) now else existingMax + 1
    }
}