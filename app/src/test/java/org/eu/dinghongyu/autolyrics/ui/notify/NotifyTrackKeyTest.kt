/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.notify

import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 通知去重键（v1.19.165）。
 *
 * ## 用户报的症状
 *
 * 桌面歌词没开时切歌，状态栏的**歌名、歌手、专辑全都还是上一首的**，
 * 整条通知完全不刷新。
 *
 * ## 两层原因
 *
 * ### ① `state.track` 根本没更新（主因）
 *
 * 改前 `_state.track` 只在 `LyricEngine.fetch()` 里写，而 `fetch` 被
 * `distinctUntilChanged { key() }` 拦着，判据是「歌名|歌手」，不含专辑。
 * 那条管线的注释见 `TrackDisplaySyncTest`，这里不重复。
 *
 * ### ② 就算 `state.track` 更新了，通知的去重键也看不见专辑
 *
 * 改前判据是标题字符串 `"歌名 - 歌手"`：
 *
 * ```
 * if (title == lastTitle && overlayOn == lastOverlayOn && locked == lastLocked) return
 * ```
 *
 * 而副标题是专辑名（`setContentText(track.album)`）—— **专辑不在判据里**。
 * 于是"歌名歌手相同、专辑不同"的曲目会被判成"没变化"，通知不重发。
 *
 * 本文件守的是 ②，用生产函数 `NotifyLyrics.trackKeyOf` 而不是复制一份规则。
 */
class NotifyTrackKeyTest {

    private fun track(
        title: String,
        artist: String = "",
        album: String = "",
        durationMs: Long = 0L,
    ) = TrackInfo(title = title, artist = artist, album = album, durationMs = durationMs)

    /**
     * ⭐⭐ **核心回归**：专辑变化必须产生不同的去重键。
     *
     * 改前这里会相等（判据只是 `"歌名 - 歌手"`），通知因此不重发 ——
     * 用户看到的就是"状态栏还留着上一首的专辑"。
     */
    @Test
    fun albumChange_producesDifferentKey() {
        val studio = track("If", "丁可", album = "Island")
        val live = track("If", "丁可", album = "Island Live")

        assertNotEquals(
            "专辑变化必须让去重键不同，否则通知不重发",
            NotifyLyrics.trackKeyOf(studio),
            NotifyLyrics.trackKeyOf(live),
        )
    }

    /** 歌名、歌手变化当然也要产生不同键。 */
    @Test
    fun titleAndArtistChanges_produceDifferentKeys() {
        assertNotEquals(NotifyLyrics.trackKeyOf(track("If")), NotifyLyrics.trackKeyOf(track("If II")))
        assertNotEquals(NotifyLyrics.trackKeyOf(track("If", "丁可")), NotifyLyrics.trackKeyOf(track("If", "别人")))
    }

    /**
     * 同样的曲目必须产生同样的键 —— 否则每次进度上报都会重发通知。
     *
     * `durationMs` 刻意不参与：它在播放期间可能被播放器修正，
     * 那不是"换了首歌"，不该重建通知。
     */
    @Test
    fun identicalDisplayFields_produceSameKey() {
        val a = track("If", "丁可", album = "Island", durationMs = 1000)
        val b = track("If", "丁可", album = "Island", durationMs = 2000)

        assertEquals(
            "显示字段相同就必须判为同一首（时长不参与）",
            NotifyLyrics.trackKeyOf(a),
            NotifyLyrics.trackKeyOf(b),
        )
    }

    /**
     * `null` 曲目（停止播放）必须有独立的键，不能与任何真实曲目相同。
     *
     * 否则「停止播放 → 重新播放同一首」会被判成没变化，
     * 通知停在「AutoLyrics 运行中」上再也不恢复。
     */
    @Test
    fun nullTrack_hasDistinctKey() {
        assertEquals("null 曲目的键固定为空串", "", NotifyLyrics.trackKeyOf(null))
        assertNotEquals(
            "真实曲目不能与 null 撞键",
            NotifyLyrics.trackKeyOf(null),
            NotifyLyrics.trackKeyOf(track("If", "丁可", album = "Island")),
        )
    }

    /**
     * 分隔符必须避免**字段内容拼接歧义**。
     *
     * 用 `|` 之类的普通符号，`title="A|B" + artist=""` 与
     * `title="A" + artist="B"` 会拼出同一个字符串，
     * 于是换歌被判成没换。这里用不可见控制字符做分隔，天然不会出现在
     * 歌名里。
     */
    @Test
    fun separator_avoidsFieldConcatenationAmbiguity() {
        val a = track("A|B", "", album = "")
        val b = track("A", "B", album = "")

        assertNotEquals(
            "字段内容里含分隔符时不能撞键",
            NotifyLyrics.trackKeyOf(a),
            NotifyLyrics.trackKeyOf(b),
        )
    }

    /**
     * 空白曲目（标题全是空格）与 `null` 应能区分开。
     *
     * 虽然 `TrackInfo.isBlank()` 会把它们当成"没有曲目"，
     * 但去重键层面不该把两者混为一谈 —— 那属于上游的判断，不是这里的职责。
     */
    @Test
    fun blankTitle_isStillDistinguishableFromNull() {
        assertNotEquals(
            "空白标题与 null 的键不该相同",
            NotifyLyrics.trackKeyOf(null),
            NotifyLyrics.trackKeyOf(track("   ")),
        )
    }
}