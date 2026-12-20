/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 一次性强制意图判据（v1.19.205）。
 *
 * ## 这组测试为什么必须存在
 *
 * 用户先后报了三个互相矛盾的症状，都落在同一个判据上：
 *
 * 1. 「重取点了没反应」
 * 2. 「换源后源名变了、歌词没变」
 * 3. 「换源后必须再点一次重取」
 *
 * 前两版修法各错一次：v1.19.202 让强制请求被自动链路取消；
 * v1.19.203 让自动链路彻底不干活。两次都"看起来合理"，只有真机能发现。
 *
 * 所以这个判据必须有**证伪型**测试：每一条都针对一个具体的错法。
 * 判据是纯函数（[LyricEngine.forcedIntentActive]），生产与测试同一份。
 */
class ForcedReloadIntentTest {

    private val ttl = LyricEngine.FORCED_INTENT_TTL_MS

    private fun active(
        registered: String?,
        target: String = "song|artist",
        atMs: Long = 1_000L,
        nowMs: Long = 1_000L,
    ): Boolean = LyricEngine.forcedIntentActive(
        registeredKey = registered,
        targetKey = target,
        registeredAtMs = atMs,
        nowMs = nowMs,
        ttlMs = ttl,
    )

    // ---------------- 曲目匹配维度 ----------------

    /**
     * ⭐⭐ 核心：同一首歌、刚登记 ⇒ 生效。
     *
     * 这是「用此源」能绕过缓存的前提。若这里为 false，
     * 用户会看到症状 2（源名变了、歌词没变）。
     */
    @Test
    fun `same track within ttl is active`() {
        assertTrue("刚登记且曲目相同，必须生效", active(registered = "song|artist"))
    }

    /**
     * ⭐⭐ 别的歌登记的不生效 —— 切歌不能被上一首的意图带偏。
     *
     * 若判错，切歌后的加载会被误升级成强制，白耗一次联网。
     * 更糟的是如果那个意图来自另一首歌的「用此源」，
     * 会让新歌也走强制，掩盖真正的缓存问题。
     */
    @Test
    fun `different track is not active`() {
        assertFalse(
            "A 曲的意图不能作用于 B 曲",
            active(registered = "other|song", target = "song|artist"),
        )
    }

    /** 没有登记（null）⇒ 不生效。这是绝大多数正常加载的情形。 */
    @Test
    fun `no intent is not active`() {
        assertFalse("从未登记时必须是 false", active(registered = null))
    }

    /**
     * ⭐ 空字符串 key 不能被当成"匹配空目标"。
     *
     * `DebugScreen` 在 `trackKey.isBlank()` 时会直接 return，但
     * `requestForcedReloadFor` 也做了判空 —— 这里锁住"空 key 永不生效"，
     * 防止有人删掉那层判空后空 key 意外匹配。
     */
    @Test
    fun `blank key never matches`() {
        assertFalse(
            "空 key 与空目标不应互相匹配",
            active(registered = "", target = ""),
        )
    }

    // ---------------- 过期维度 ----------------

    /**
     * ⭐⭐ 恰好等于 TTL ⇒ 仍生效（边界含等号）。
     *
     * 为什么含等号：登记到请求发出的真实间隔是毫秒级，TTL 是它的千倍。
     * 边界值本身没有现实意义，但**判据必须确定** ——
     * 用 `<=` 还是 `<` 若随实现漂移，测试会变得不可靠。
     */
    @Test
    fun `exactly at ttl is still active`() {
        assertTrue(
            "恰好 $ttl ms 应仍在有效期内",
            active(registered = "song|artist", atMs = 1_000L, nowMs = 1_000L + ttl),
        )
    }

    /** 超过 TTL 一个毫秒 ⇒ 失效。这是"代号不会永久残留"的保证。 */
    @Test
    fun `one ms past ttl is inactive`() {
        assertFalse(
            "超过 TTL 必须失效，否则这首歌每次加载都重新联网",
            active(registered = "song|artist", atMs = 1_000L, nowMs = 1_000L + ttl + 1),
        )
    }

    /**
     * ⭐⭐ 长期未清（例如 10 分钟后）必须失效。
     *
     * 这是症状 3 的根因防线之一：v1.19.203 的代号只靠 `finally` 清，
     * 一旦那条路径没跑到就会永久残留。TTL 是第二道闸。
     */
    @Test
    fun `stale intent after minutes is inactive`() {
        assertFalse(
            "10 分钟前的意图早已无效",
            active(registered = "song|artist", atMs = 0L, nowMs = 600_000L),
        )
    }

    /**
     * **时钟回拨**时按"有效"处理。
     *
     * `SystemClock.uptimeMillis()` 单调，正常不会回拨；但若有人换成
     * `currentTimeMillis()`（用户改系统时间即可回拨），`age` 会变负。
     *
     * 两个方向都有代价：
     * - 判"有效" → 最坏多一次强制请求（多耗一点流量）
     * - 判"失效" → 用户的「用此源」静默失效（功能不可用）
     *
     * 后者严重得多，所以选前者。
     */
    @Test
    fun `clock going backwards keeps intent active`() {
        assertTrue(
            "时钟回拨时应保守判为有效（宁可多联网，不可静默失效）",
            active(registered = "song|artist", atMs = 10_000L, nowMs = 5_000L),
        )
    }

    // ---------------- 两个维度叠加 ----------------

    /**
     * ⭐ 曲目匹配但过期 ⇒ 失效。曲目不匹配但新鲜 ⇒ 也失效。
     *
     * 这两个"单维正确、叠加后失效"的组合是最容易写错的：
     * 若实现写成 `return matchesKey || notExpired`（用 or 连接），
     * 任一条为 true 就放行，两个缺陷都会溜过去。
     */
    @Test
    fun `both dimensions must hold`() {
        // 匹配 + 过期 → 不生效
        assertFalse(
            "曲目匹配但过期，不能生效",
            active(registered = "song|artist", atMs = 1_000L, nowMs = 1_000L + ttl + 1),
        )
        // 不匹配 + 新鲜 → 不生效
        assertFalse(
            "新鲜但曲目不同，不能生效",
            active(registered = "other", target = "song|artist", atMs = 1_000L, nowMs = 1_000L),
        )
        // 两者都满足 → 生效
        assertTrue(
            "两者都满足才生效",
            active(registered = "song|artist", atMs = 1_000L, nowMs = 1_000L),
        )
    }
}