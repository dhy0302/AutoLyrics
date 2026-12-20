package org.eu.dinghongyu.autolyrics.lyric

/**
 * 磁盘缓存里「时间戳是否可信 / 是否已经陈旧」的判定规则。
 *
 * ## 为什么需要一个独立对象
 *
 * 磁盘缓存跨进程重启，时间戳必须持久化到文件里的 `ts`（JSON 字段）或文件的
 * mtime。这两处都**逃不开墙钟**，而墙钟会被用户改、被 NTP 校正、被时区切换影响，
 * 还会因为备份还原出现"未来时间"。
 *
 * 内存缓存用 `SystemClock.elapsedRealtime()`（单调钟）就够，但**绝不能**把它
 * 写进跨重启的持久化缓存 —— 开机后它会归零，于是"上次的 100 万毫秒"变成
 * "这次刚写的时候"，缓存会永久有效。
 *
 * 所以这里不抽象 Clock 接口，而是把这些异常**穷举成纯函数**：规则本身能被
 * JVM 测试逐条钉住，而生产只调用它。抽 Clock 接口反而会让调用方多一层间接、
 * 却仍然要在测试里伪造墙钟 —— 拿不到更多保证。
 *
 * ## 两类判据，方向不同
 *
 * | 用途 | 判据 | 异常时偏向 |
 * | --- | --- | --- |
 * | 缓存条目 TTL | `ts` 在 `(now - ttl, now]` 内 | 偏向**失效**（多联网一次） |
 * | 临时文件清理 | `mtime` 在 `(now - stale, now]` **之外** | 偏向**删除**（清掉残骸） |
 *
 * 两者的偏向**相反**，因为代价不对称：把好缓存判失效只是多一次网络请求，
 * 而让残骸永久占位则会一直占着磁盘、还不在界面上体现。
 */
internal object CacheTimeRules {

    /**
     * 缓存条目是否仍然有效。
     *
     * @param createdTs 条目写入时记下的时间戳
     * @param now 当前墙钟毫秒
     * @param ttlMs 允许的最大年龄
     *
     * 三种异常一律**判失效**：
     *
     * 1. `createdTs <= 0` —— 没有可信的创建时间（旧数据、写入中断、人为损坏）。
     *    判"有效"会让坏数据永久霸占缓存位。
     * 2. `age < 0` —— 时间戳在未来，说明时钟被回拨过，或文件来自另一台时钟更快的设备。
     *    判"有效"会让它永不过期。
     * 3. `age > ttl` —— 正常过期。
     *
     * 为什么对「未来时间戳」不选择"把它当作刚写入"：那等于相信一个明显错误的
     * 时间，而且无法判断错多少。失效的代价只是重新联网一次。
     */
    fun isFresh(createdTs: Long, now: Long, ttlMs: Long): Boolean {
        if (createdTs <= 0L) return false
        val age = now - createdTs
        if (age < 0L) return false
        return age <= ttlMs
    }

    /**
     * 临时文件是否**陈旧到可以删除**（上一个进程的残骸）。
     *
     * @param mtime 文件 `lastModified()`
     * @param now 当前墙钟毫秒
     * @param staleMs 判定为陈旧的年龄下限（正常写入是毫秒级，不可能活过这个值）
     *
     * ## 为什么必须写成区间而不是 `mtime < now - staleMs`
     *
     * 单边比较只覆盖"过去"，对**未来**的 mtime 完全失效：
     *
     * ```
     * mtime = now + 30 天   →   mtime < cutoff 恒为 false   →   永不删除
     * ```
     *
     * 而未来时间戳是真实存在的：设备曾联网校准到未来、备份从时钟更快的机器还原、
     * 某些文件系统在时区切换后给出偏移的时间。这些 `.tmp` 文件被
     * [LyricDiskCache.stats] 排除在统计之外，所以既永远不会因容量超限被删，
     * 也不在界面上体现 —— 会一直躺到应用被卸载。
     *
     * 改成 `|mtime - now| > staleMs`：任何一个"离现在太远"的 mtime
     *（无论过去还是未来）都属于不可信时间，按残骸处理。
     *
     * ## 不会误删正在写的文件
     *
     * 正在写的临时文件 mtime 就是"此刻"，`|0| <= staleMs` 必然成立。
     * 唯一风险是写入跨越 [staleMs]（60 秒）—— 而缓存条目只有几十 KB，
     * 且本方法只应在**启动初始化**阶段调用（那时本进程还没开始写）。
     */
    fun isStaleTemp(mtime: Long, now: Long, staleMs: Long): Boolean {
        val delta = now - mtime
        // 绝对值比较：过去太远与未来太远同样不可信。
        //
        // 用 delta 的正负分别判断而不是 abs()：abs(Long.MIN_VALUE) 会溢出成负数。
        if (delta > staleMs) return true    // 过去太远
        if (delta < -staleMs) return true   // 未来太远
        return false
    }
}