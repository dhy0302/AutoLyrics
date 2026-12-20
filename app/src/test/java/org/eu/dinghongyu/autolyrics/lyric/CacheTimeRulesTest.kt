package org.eu.dinghongyu.autolyrics.lyric

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [CacheTimeRules] 的确定性测试。
 *
 * ## 为什么这些用例全部用字面量而不用真时间
 *
 * 时间相关的缺陷极难在真机上复现：要等用户改系统时间、等 NTP 校正、
 * 或者从时钟更快的机器还原备份。**用真实时间写测试就永远等不到那一刻**。
 *
 * 所以这里把 `now` / `ts` / `mtime` 全部写成参数，穷举"时间不正常"的每一种形态。
 * 这类测试的价值不在于覆盖率，而在于把**每一个曾经想过的异常方向**都变成
 * 可执行断言 —— 包括那些只会在三年后出现的。
 *
 * ## 两类判据的偏向相反
 *
 * | 判据 | 异常时 | 为什么 |
 * | --- | --- | --- |
 * | 缓存是否新鲜 | 判**失效** | 代价只是多联网一次 |
 * | 临时文件是否陈旧 | 判**陈旧（删）** | 不删就永久占位，且界面上看不见 |
 */
class CacheTimeRulesTest {

    private companion object {
        const val NOW = 1_734_680_000_000L
        const val DAY = 86_400_000L
        const val TTL_30D = 30 * DAY
        const val STALE = 60_000L
    }

    // ==================================================================
    // isFresh：缓存条目 TTL
    // ==================================================================

    @Test
    fun `fresh entry within ttl`() {
        assertTrue(CacheTimeRules.isFresh(NOW - 10 * DAY, NOW, TTL_30D))
    }

    @Test
    fun `just written is fresh`() {
        assertTrue(CacheTimeRules.isFresh(NOW, NOW, TTL_30D))
    }

    @Test
    fun `exactly at the ttl boundary is still fresh`() {
        // 边界包含在内：age == ttl 不算过期。
        // 这条钉住 `<=` 而不是 `<`，避免将来有人"顺手"改成严格小于。
        assertTrue(CacheTimeRules.isFresh(NOW - TTL_30D, NOW, TTL_30D))
    }

    @Test
    fun `one millisecond past the ttl is stale`() {
        assertFalse(CacheTimeRules.isFresh(NOW - TTL_30D - 1, NOW, TTL_30D))
    }

    @Test
    fun `zero timestamp is not fresh`() {
        // 旧数据 / 写入中断 / 人为损坏：没有可信的创建时间。
        assertFalse(CacheTimeRules.isFresh(0L, NOW, TTL_30D))
    }

    @Test
    fun `negative timestamp is not fresh`() {
        assertFalse(CacheTimeRules.isFresh(-1L, NOW, TTL_30D))
    }

    /**
     * ⭐ **时间戳在未来 → 判失效。**
     *
     * 这是时钟回拨（或文件来自时钟更快的设备）的形态。若判"有效"，
     * 这条缓存会**永不过期** —— 用户改了时间之后再也拿不到新歌词，
     * 而且清缓存之外没有别的办法。
     *
     * 反过来判失效的代价只是多联网一次。
     */
    @Test
    fun `future timestamp is not fresh`() {
        assertFalse(CacheTimeRules.isFresh(NOW + 10 * DAY, NOW, TTL_30D))
    }

    @Test
    fun `one millisecond in the future is not fresh`() {
        // age = -1，是最容易被"差不多对"的实现放过的边界。
        assertFalse(CacheTimeRules.isFresh(NOW + 1, NOW, TTL_30D))
    }

    @Test
    fun `zero ttl means only the exact instant is fresh`() {
        // 用户把正缓存 TTL 设为 0（不限？不是 —— 是"立刻过期"）。
        // 这条只为确认 TTL=0 不会把边界算错。
        assertTrue(CacheTimeRules.isFresh(NOW, NOW, 0L))
        assertFalse(CacheTimeRules.isFresh(NOW - 1, NOW, 0L))
    }

    // ==================================================================
    // isStaleTemp：临时文件清理
    // ==================================================================

    @Test
    fun `just created temp file is not stale`() {
        // 本进程正在写的文件，mtime 就是此刻 —— 绝不能删。
        assertFalse(CacheTimeRules.isStaleTemp(NOW, NOW, STALE))
    }

    @Test
    fun `temp file from a dead process yesterday is stale`() {
        assertTrue(CacheTimeRules.isStaleTemp(NOW - DAY, NOW, STALE))
    }

    @Test
    fun `temp file slightly older than the window is stale`() {
        assertTrue(CacheTimeRules.isStaleTemp(NOW - STALE - 1, NOW, STALE))
    }

    @Test
    fun `temp file exactly at the window edge is not stale`() {
        // 保守：边界上不删。多留一分钟无害，误删正在写的文件会丢数据。
        assertFalse(CacheTimeRules.isStaleTemp(NOW - STALE, NOW, STALE))
    }

    /**
     * ⭐⭐ **mtime 在未来 → 也必须判陈旧。**
     *
     * 这是修复的那个真实缺陷。原实现 `mtime < now - STALE` 对这种文件恒为
     * false，于是：
     *
     * ```
     * 设备曾联网校准到未来 30 天 → 那个时间点进程被杀，留下 .tmp
     * → 之后时钟被校正回来 → mtime 永远是"未来 30 天"
     * → 每次启动都判断"它还年轻"，永不删除
     * ```
     *
     * 而 `.tmp` 被 stats/prune 排除在统计之外：不会因容量超限被删，
     * 界面上也看不见。它会一直躺到应用被卸载。
     */
    @Test
    fun `temp file with a future mtime is stale`() {
        assertTrue(CacheTimeRules.isStaleTemp(NOW + 30 * DAY, NOW, STALE))
    }

    @Test
    fun `temp file one millisecond in the future is not stale`() {
        // 对称的边界：仅差 1ms 仍在窗口内，不该删。
        assertFalse(CacheTimeRules.isStaleTemp(NOW + STALE, NOW, STALE))
        assertTrue(CacheTimeRules.isStaleTemp(NOW + STALE + 1, NOW, STALE))
    }

    /**
     * ⭐ **对称性**：过去的距离与未来的距离必须被同等对待。
     *
     * 原实现只朝一个方向看。这条断言把"对称"本身钉住，
     * 而不是逐个列举具体数值 —— 将来改窗口大小时它仍然成立。
     */
    @Test
    fun `staleness is symmetric around now`() {
        for (offset in listOf(STALE + 1, DAY, 30 * DAY, 365 * DAY)) {
            val past = CacheTimeRules.isStaleTemp(NOW - offset, NOW, STALE)
            val future = CacheTimeRules.isStaleTemp(NOW + offset, NOW, STALE)
            assertTrue("偏移 $offset 时过去与未来应同样判陈旧（past=$past future=$future）", past && future)
        }
    }

    @Test
    fun `mtime of zero is treated as ancient`() {
        // 文件系统不支持 mtime 时返回 0 —— 那是"很久以前"，应当清掉。
        assertTrue(CacheTimeRules.isStaleTemp(0L, NOW, STALE))
    }

    /**
     * ⭐ **极端值不因取绝对值而溢出。**
     *
     * 若实现写成 `kotlin.math.abs(now - mtime)`，当差值为 `Long.MIN_VALUE` 时
     * `abs` 仍返回负数，判据会翻转 —— 把最异常的文件判成"最新"。
     *
     * 这里用 `Long.MIN_VALUE` / `Long.MAX_VALUE` 做 mtime，确认结果始终是"陈旧"。
     */
    @Test
    fun `extreme timestamps never wrap into not stale`() {
        assertTrue(CacheTimeRules.isStaleTemp(Long.MIN_VALUE, NOW, STALE))
        assertTrue(CacheTimeRules.isStaleTemp(Long.MAX_VALUE, NOW, STALE))
    }
}