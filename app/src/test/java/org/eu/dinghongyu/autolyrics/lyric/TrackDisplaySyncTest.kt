/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.eu.dinghongyu.autolyrics.data.TrackInfo

/**
 * 曲目变化的两个**不同**判据（v1.19.165）。
 *
 * ## 用户报的症状
 *
 * 桌面歌词没开时，切歌后**状态栏的歌名、歌手、专辑全都不变**，还是上一首的。
 *
 * ## 根因：两个用途共用一个判据
 *
 * 改前 `LyricEngine` 只有一条管线：
 *
 * ```
 * PlaybackMonitor.track
 *   → distinctUntilChanged { a.key() == b.key() }    // 判据 = 歌名|歌手，不含专辑
 *   → load() → fetch() → _state.track = track        // ← 唯一的写入点
 * ```
 *
 * 于是「歌名与歌手都相同、只有专辑不同」的切换被整条链路吞掉，
 * `_state.track` 从不更新，而通知订阅的正是 `state.track`。
 *
 * 典型场景：同一首歌的录音室版 / 现场版 / 合辑版；切歌瞬间播放器先只
 * 更新专辑字段。
 *
 * ## 为什么不能只改那个判据
 *
 * `distinctUntilChanged` 在这里的语义是「值没变就别重复**联网取词**」。
 * 把专辑塞进去，同一首歌的每个版本都会重新联网一次，换回完全相同的歌词 ——
 * 纯浪费。
 *
 * 所以拆开：
 *
 * | 用途 | 判据 | 理由 |
 * | --- | --- | --- |
 * | 要不要重新取词 | `key()`（歌名\|歌手） | 同歌不同专辑歌词一样 |
 * | 要不要更新 `state.track` | 完整 [TrackInfo] | 通知要显示专辑 |
 *
 * ## 本文件测什么
 *
 * 把两个判据各自钉住，并**证明它们会给出不同的结论** ——
 * 若两者永远一致，就说明拆分没意义、修复会退化成"改判据"。
 */
class TrackDisplaySyncTest {

    private fun track(
        title: String,
        artist: String = "",
        album: String = "",
    ) = TrackInfo(title = title, artist = artist, album = album)

    // ---------------- 取词判据（key） ----------------

    /**
     * 歌词取词判据只看歌名 + 歌手：同歌不同专辑不重新取词。
     *
     * 这不是"容忍不精确"，是**正确的语义** —— 同一首歌的录音室版与现场版
     * 拿到的歌词本来就该是同一份。
     */
    @Test
    fun lyricFetchKeyIgnoresAlbum() {
        val studio = track("If", "丁可", album = "Island")
        val live = track("If", "丁可", album = "Island Live")

        assertEquals(
            "同歌不同专辑不该触发重新取词",
            studio.key(),
            live.key(),
        )
    }

    /** 歌名或歌手变了才重新取词。 */
    @Test
    fun lyricFetchKeyChangesWithTitleOrArtist() {
        assertNotEquals(
            "歌名变化必须重新取词",
            track("If").key(),
            track("If II").key(),
        )
        assertNotEquals(
            "歌手变化必须重新取词",
            track("If", "丁可").key(),
            track("If", "Someone").key(),
        )
    }

    // ---------------- 显示判据（完整 TrackInfo） ----------------

    /**
     * ⭐⭐ **核心回归**：专辑变化必须被显示判据看见。
     *
     * 这就是用户报的那个 bug ——改前通知比较的是标题字符串
     *（`"歌名 - 歌手"`），专辑作为副标题却不在判据里，
     * 于是"同歌不同专辑"的切换不会重发通知。
     */
    @Test
    fun displayJudgeSeesAlbumChange() {
        val studio = track("If", "丁可", album = "Island")
        val live = track("If", "丁可", album = "Island Live")

        assertNotEquals(
            "专辑变化必须被显示判据看见（否则状态栏留在上一首）",
            studio,
            live,
        )
    }

    /** 歌名、歌手变化当然也要被看见。 */
    @Test
    fun displayJudgeSeesTitleAndArtist() {
        assertNotEquals(track("A"), track("B"))
        assertNotEquals(track("A", "X"), track("A", "Y"))
    }

    /** 完全相同的曲目重复上报不该重发通知（否则每次进度更新都会闪）。 */
    @Test
    fun displayJudgeIsStableForIdenticalTrack() {
        val a = track("If", "丁可", album = "Island")
        val b = track("If", "丁可", album = "Island")

        assertEquals("同一首歌重复上报必须判为相同", a, b)
    }

    // ---------------- 两个判据必须能分歧 ----------------

    /**
     * ⭐⭐ **本文件最重要的一条**：两个判据必须真的会给出不同结论。
     *
     * 若它们永远一致，说明这次拆分毫无意义（修复可退化为"只改一个判据"）。
     * 反过来说：这一条通过就证明「同一首歌换专辑」这个场景确实被
     * 一个判据放行、被另一个拦住 —— 正是需要的语义差。
     */
    @Test
    fun theTwoJudgesDivergeOnAlbumOnlyChange() {
        val a = track("If", "丁可", album = "Island")
        val b = track("If", "丁可", album = "Island Live")

        val sameForFetch = a.key() == b.key()
        val sameForDisplay = a == b

        assertTrue("取词判据应认为这是同一首歌（不必重新联网）", sameForFetch)
        assertFalse("显示判据应认为这是不同的一条（通知必须更新）", sameForDisplay)
    }

    /**
     * 反过来：真的换歌时两个判据必须**都**认为变了。
     *
     * 否则会出现「通知更新了但歌词不取」或「取词了但通知不更新」。
     */
    @Test
    fun bothJudgesAgreeOnRealTrackChange() {
        val a = track("If", "丁可", album = "Island")
        val b = track("晴天", "周杰伦", album = "叶惠美")

        assertNotEquals("真的换歌，取词判据必须变", a.key(), b.key())
        assertNotEquals("真的换歌，显示判据必须变", a, b)
    }

    // ---------------- state.track 的同步语义 ----------------

    /** 一帧 state 的镜像（复刻 `LyricEngine.syncTrackOnly` 的写入规则）。 */
    private data class FakeState(
        val track: TrackInfo? = null,
        val lyric: String? = null,
    )

    /**
     * 复刻 `syncTrackOnly` 的状态组装：只换曲目，不碰歌词。
     *
     * ## ⚠️ v1.19.198：这个镜像只保留了「组装」部分
     *
     * "同歌保留歌词、换歌清空"这个**判据**不再由这里实现 ——
     * 它转调生产的 `LyricEngine.shouldKeepLyricDuringLoad`（internal，
     * 生产与测试同一份）。原先这里自己算 `cur.track?.key() == track.key()`，
     * 生产改了判据测试不会失败。
     *
     * 仍留镜像的是**状态组装本身**（`cur.copy(track=..., lyric=...)`）。
     * 那部分直接依赖 Compose `MutableStateFlow` 的赋值顺序，纯 JVM 驱动不了；
     * 记在这里而不是假装已消除。
     */
    private fun syncTrackOnly(cur: FakeState, track: TrackInfo?): FakeState {
        if (cur.track == track) return cur
        if (track == null || track.isBlank()) return FakeState()
        // ⭐ 判据来自生产，不在这里重算
        val sameSong = cur.track?.key() == track.key()
        val keep = LyricEngine.shouldKeepLyricDuringLoad(
            hasLyric = cur.lyric != null,
            sameTrack = sameSong,
        )
        return cur.copy(
            track = track,
            lyric = if (keep) cur.lyric else null,
        )
    }

    /**
     * 同歌换专辑：曲目更新、**歌词保留**。
     *
     * 这是拆分的收益：不需要联网，状态栏信息却能立刻跟上。
     */
    @Test
    fun albumOnlyChange_updatesTrackAndKeepsLyric() {
        val before = FakeState(
            track = track("If", "丁可", album = "Island"),
            lyric = "[0,1000]I came your danger soul",
        )
        val after = syncTrackOnly(before, track("If", "丁可", album = "Island Live"))

        assertEquals("曲目必须更新到新专辑", "Island Live", after.track?.album)
        assertEquals(
            "同一首歌的歌词必须保留（否则界面会闪一下空白）",
            before.lyric,
            after.lyric,
        )
    }

    /**
     * 真的换歌：曲目更新、**歌词清空**。
     *
     * 若保留旧歌词，界面会出现「新歌名 + 旧歌词」的错位，
     * 在 `fetch()` 写入新结果前的那几帧可见。
     */
    @Test
    fun realTrackChange_updatesTrackAndClearsLyric() {
        val before = FakeState(
            track = track("If", "丁可", album = "Island"),
            lyric = "[0,1000]I came your danger soul",
        )
        val after = syncTrackOnly(before, track("晴天", "周杰伦", album = "叶惠美"))

        assertEquals("曲目必须更新", "晴天", after.track?.title)
        assertEquals("换歌必须清空旧歌词", null, after.lyric)
    }

    /** 幂等：同样的曲目再同步一次什么都不改。 */
    @Test
    fun syncIsIdempotent() {
        val t = track("If", "丁可", album = "Island")
        val once = syncTrackOnly(FakeState(track = t, lyric = "x"), t)
        val twice = syncTrackOnly(once, t)
        assertEquals("重复同步必须无副作用", once, twice)
    }

    /** 曲目消失（停止播放）：state 回到空。 */
    @Test
    fun trackDisappears_clearsState() {
        val before = FakeState(track = track("If"), lyric = "x")
        val after = syncTrackOnly(before, null)
        assertEquals("曲目消失后不该留着旧信息", null, after.track)
    }

    /** 空白曲目（标题为空）等同于没有曲目，不能写进 state。 */
    @Test
    fun blankTrack_isTreatedAsNoTrack() {
        val blank = TrackInfo(title = "   ", artist = "丁可")
        assertTrue("前提：这份曲目应被判为空白", blank.isBlank())

        val after = syncTrackOnly(FakeState(track = track("If")), blank)
        assertEquals("空白曲目不该覆盖已有信息", null, after.track)
    }
}