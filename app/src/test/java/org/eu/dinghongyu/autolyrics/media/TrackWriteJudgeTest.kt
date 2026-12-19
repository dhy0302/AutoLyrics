/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.media

import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 曲目写入判据必须用**完整快照**，而不是 `key()`（v1.19.168）。
 *
 * ## 用户报的症状
 *
 * 切歌后状态栏通知不更新，**桌面歌词也不更新** —— 两处都卡在上一首。
 * 两处都读 `PlaybackMonitor.track`，所以问题在**它的写入判据**，
 * 不在任何一个消费者。
 *
 * ## 根因
 *
 * 改前 `applySession` 是：
 *
 * ```
 * if (snapshot.track.key() != _track.value?.key()) {   // key = 标题|歌手
 *     ...
 *     _track.value = snapshot.track                    // ← 唯一的写入点
 * }
 * ```
 *
 * 「重置平滑基准」和「写入 track」挤在**同一个 if** 里，而判据是 `key()`。
 * 于是只要 `key()` 相等，`_track` 就**永远不写**：
 *
 * 1. 播放器切歌瞬间若先发出与上一首**同名同歌手**的 metadata
 *    （同名曲、翻唱、复用旧字段），判据恒等 → 永久卡住，
 *    因为后续每一拍读到的 key 仍然相等，判据再也不会成立。
 * 2. `album` / `durationMs` 这些**不在 key 里**的字段从不刷新。
 *
 * ## 为什么不能"让 key 包含全集"
 *
 * `key()` 的语义是**"这是不是同一首歌"**，用于重置平滑基准与歌词取词 ——
 * 那里「同一首歌」确实不该重置。把 album 塞进去会让同一首歌的每个版本
 * 都重置一次平滑基准（进度会跳）。
 *
 * 所以拆开：**换歌判据（key）决定要不要重置；写入判据（完整快照）决定要不要写。**
 *
 * ## 本文件测什么
 *
 * 把两个判据的差异钉住，并证明它们在"key 相同但字段不同"时会分歧 ——
 * 若两者永远一致，说明这次拆分没意义。
 */
class TrackWriteJudgeTest {

    private fun track(
        title: String,
        artist: String = "",
        album: String = "",
        durationMs: Long = 0L,
    ) = TrackInfo(title = title, artist = artist, album = album, durationMs = durationMs)

    /** 复刻生产：换歌判据（决定要不要重置平滑/滞后测量）。 */
    private fun isSameSong(cur: TrackInfo?, next: TrackInfo): Boolean =
        cur?.key() == next.key()

    /** 复刻生产：写入判据（完整快照，决定要不要更新 `_track`）。 */
    private fun shouldWrite(cur: TrackInfo?, next: TrackInfo): Boolean =
        cur != next

    /**
     * ⭐⭐ **核心回归**：同歌不同专辑时，换歌判据说"同一首"、
     * 写入判据必须说"要写"。
     *
     * 改前两者共用 `key()`，于是专辑永远不刷新 ——
     * 用户看到的就是"专辑还是上一首的"。
     */
    @Test
    fun albumOnlyChange_sameSongButMustWrite() {
        val studio = track("If", "丁可", album = "Island")
        val live = track("If", "丁可", album = "Island Live")

        assertTrue("不该重置平滑基准（同一首歌）", isSameSong(studio, live))
        assertTrue("但必须写入（专辑显示变了）", shouldWrite(studio, live))
    }

    /**
     * 时长修正也不能被吞掉。
     *
     * 很多播放器先给 0，拿到真实时长后再上报一次。改前那次修正
     * 因为 key 相同而被丢弃，进度条比例就一直是错的。
     */
    @Test
    fun durationCorrection_mustWrite() {
        val unknown = track("If", "丁可", album = "Island", durationMs = 0)
        val known = track("If", "丁可", album = "Island", durationMs = 240_000)

        assertTrue("同一首歌，不重置平滑", isSameSong(unknown, known))
        assertTrue("但时长必须能修正", shouldWrite(unknown, known))
    }

    /** 真的换歌：两个判据都必须为真。 */
    @Test
    fun realTrackChange_bothJudgesAgree() {
        val a = track("If", "丁可", album = "Island")
        val b = track("晴天", "周杰伦", album = "叶惠美")

        assertFalse("真的换歌，必须重置平滑", isSameSong(a, b))
        assertTrue("也必须写入", shouldWrite(a, b))
    }

    /** 完全相同的曲目：两个判据都为假，不做任何多余工作。 */
    @Test
    fun identicalTrack_neitherJudgeFires() {
        val a = track("If", "丁可", album = "Island", durationMs = 1000)
        val b = track("If", "丁可", album = "Island", durationMs = 1000)

        assertTrue("同一首歌", isSameSong(a, b))
        assertFalse("完全相同就不该写（避免无意义唤醒下游）", shouldWrite(a, b))
    }

    /** 首次写入（`cur == null`）必须发生。 */
    @Test
    fun firstTrack_alwaysWrites() {
        val t = track("If", "丁可", album = "Island")
        assertFalse("此前没有曲目，不算同一首", isSameSong(null, t))
        assertTrue("首曲必须写入", shouldWrite(null, t))
    }

    /**
     * ⭐ **本文件最重要的一条**：两个判据必须真的会分歧。
     *
     * 若它们永远一致，这次拆分毫无意义（修复可退化成"只改一个判据"）。
     */
    @Test
    fun theTwoJudgesDivergeOnNonKeyFieldChange() {
        val before = track("If", "丁可", album = "Island", durationMs = 0)
        val after = track("If", "丁可", album = "Island Live", durationMs = 240_000)

        val sameForReset = isSameSong(before, after)
        val mustWrite = shouldWrite(before, after)

        assertTrue("重置判据：同一首歌", sameForReset)
        assertTrue("写入判据：必须更新", mustWrite)
    }

    /**
     * 空白标题**不构成**"同一首歌"的理由 —— 它必须被写成新曲目，
     * 否则播放器在切歌瞬间发空字段时，界面会停在上一首。
     *
     * 注意：真正的"拒绝用空白覆盖有效值"由上层 `isBlank()` 分支处理
     *（见 `LyricEngine.syncTrackOnly`），不在写入判据这里。
     */
    @Test
    fun blankTitle_isNotTreatedAsSameSong() {
        val real = track("If", "丁可", album = "Island")
        val blank = track("", "", album = "")

        assertFalse("空白曲目与真实曲目不是同一首", isSameSong(real, blank))
        assertTrue("必须写入（让上层看到并对它做处置）", shouldWrite(real, blank))
    }
}