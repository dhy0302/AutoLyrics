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
 * 取词策略的两个判据（v1.19.191）。
 *
 * ## 修复的问题
 *
 * 用户报：「每次点击通知跳转至 App 歌词页，都重新获取一遍歌词，
 * 明明有的时候这首歌的歌词已经获取成功了」。
 *
 * 根因是 `MainActivity.handleGotoLyrics()` 里一句无条件的
 * `LyricEngine.refresh(force = true)` —— `force = true` 的语义是
 * **跳过内存和磁盘缓存**，所以每点一次通知都联网一次。
 *
 * ## 这个文件测什么
 *
 * 两个抽出来的纯判据，生产代码直接调用它们（不是镜像）：
 *  · [LyricEngine.shouldForceOnNotificationTap] —— 要不要绕过缓存
 *  · [LyricEngine.shouldKeepLyricDuringLoad]   —— 要不要保留画面上的歌词
 *
 * 它们各自对应一种用户可见的浪费/闪烁，所以判错的方向必须被锁住：
 *  · 该走缓存却强制 → 每次点通知都联网（用户报的那条）
 *  · 该保留却清空   → 闪一下
 *  · 该清空却保留   → **旧歌歌词跨曲目显示**（最严重）
 */
class LyricNotificationRefreshTest {

    // ---------------- shouldForceOnNotificationTap ----------------

    /**
     * ⭐⭐⭐ **已有歌词 → 不许绕过缓存**。
     *
     * 这是用户报的那个问题的直接判据。返回 false 意味着
     * `LyricRepository.load(forceRefresh = false)`，会先查内存、再查磁盘，
     * 命中就完全不联网。
     */
    @Test
    fun `existing lyric does not force a network refetch`() {
        assertFalse(
            "已有歌词时点通知，必须走缓存 —— 否则每次点击都重新联网",
            LyricEngine.shouldForceOnNotificationTap(hasLyric = true),
        )
    }

    /**
     * ⭐ **没有歌词 → 强制**（绕过负缓存）。
     *
     * 这是改前那条注释真正想解决的场景：用户熄屏时切歌，取词因网络受限
     * 失败 → 结果进了负缓存（TTL 3 天）。用户点亮屏幕点通知，
     * 若走缓存会直接命中那条负缓存，于是盯着空歌词页。
     *
     * 所以"没歌词"必须强制 —— 这条与上一条方向相反，两条一起
     * 才是完整的判据。
     */
    @Test
    fun `missing lyric forces a refetch to bypass negative cache`() {
        assertTrue(
            "没歌词时必须强制联网，否则会命中负缓存、页面一直空着",
            LyricEngine.shouldForceOnNotificationTap(hasLyric = false),
        )
    }

    /**
     * 判据只看"有没有歌词"，与"是不是用户点进来的"无关。
     *
     * 这条把改前的错误思路挡在门外：那时 decisions 的唯一输入是
     * "这次是通知点击"，于是两个完全不同的现状被压成同一个动作。
     */
    @Test
    fun `decision depends only on lyric presence`() {
        val withLyric = LyricEngine.shouldForceOnNotificationTap(true)
        val withoutLyric = LyricEngine.shouldForceOnNotificationTap(false)
        assertTrue("两种现状必须得出不同结论", withLyric != withoutLyric)
    }

    // ---------------- shouldKeepLyricDuringLoad ----------------

    /**
     * ⭐⭐ **同曲 + 已有歌词 → 保留**（不闪）。
     *
     * 命中缓存时中间会经过一个 LOADING 状态。若那时把 lyric 清空，
     * UI 会立刻擦掉已有歌词再填回来 —— 用户看到"闪一下"。
     */
    @Test
    fun `same track with lyric keeps the lyric during load`() {
        assertTrue(
            "同一首歌重取时应保留旧歌词，避免整页空白闪烁",
            LyricEngine.shouldKeepLyricDuringLoad(hasLyric = true, sameTrack = true),
        )
    }

    /**
     * ⭐⭐⭐ **不同曲 → 必须清空，哪怕旧歌词还在**。
     *
     * 这是最不能出错的一条：旧歌歌词跨曲目显示比"闪一下"严重得多。
     * 用户会看到新歌的名字配上一首的歌词。
     */
    @Test
    fun `different track always clears the previous lyric`() {
        assertFalse(
            "切歌必须清空 —— 旧歌歌词绝不能跨曲目显示",
            LyricEngine.shouldKeepLyricDuringLoad(hasLyric = true, sameTrack = false),
        )
    }

    /** 同曲但本来就没歌词 → 清空（空 → 加载中 → 有内容，本来就该这样）。 */
    @Test
    fun `same track without lyric clears as usual`() {
        assertFalse(
            "本来就没歌词时不需要保留什么",
            LyricEngine.shouldKeepLyricDuringLoad(hasLyric = false, sameTrack = true),
        )
    }

    /** 不同曲且没歌词 → 清空。 */
    @Test
    fun `different track without lyric clears`() {
        assertFalse(LyricEngine.shouldKeepLyricDuringLoad(hasLyric = false, sameTrack = false))
    }

    /**
     * ⭐ **两条判据的组合语义：已有歌词时点通知，既不该联网、也不该闪**。
     *
     * 这是用户报的完整场景，用两个判据一起表达：
     * ```
     * 点通知 → shouldForce = false（走缓存，零联网）
     *        → shouldKeep  = true （画面连续，不闪）
     * ```
     * 只有两条同时成立，用户才是"点进来就看到原来的歌词，什么都没发生"。
     */
    @Test
    fun `tapping notification with a lyric already shown is invisible`() {
        val hasLyric = true
        val sameTrack = true
        assertFalse("不该重新联网", LyricEngine.shouldForceOnNotificationTap(hasLyric))
        assertTrue("不该清空画面", LyricEngine.shouldKeepLyricDuringLoad(hasLyric, sameTrack))
    }
}