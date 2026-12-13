/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 整首歌记录器（v1.20.6）。
 *
 * ## 为什么这个必须测
 *
 * 它的用途是"事后找错" —— 所以它**错了也不会有人立刻发现**：
 * 记录缺失会被读成"那一行没问题"，上限写错会静默丢历史，
 * 导出格式散了就没人能粘进问题单。
 *
 * 这里钉死四件事：
 * 1. 关闭时不记（否则正式用户也吃内存）
 * 2. 上限生效且丢**最旧**的（保留最近的历史才有诊断价值）
 * 3. 换歌清空（混入上一首会让行下标失去参照）
 * 4. 导出文本包含方向说明（裸毫秒数会被读反）
 */
class KaraokeTimelineRecorderTest {

    @Before
    fun setUp() {
        KaraokeTimelineRecorder.clear()
        KaraokeTimelineRecorder.setRecording(false)
        KaraokeTimelineRecorder.onTrackChanged("track-A")
    }

    @After
    fun tearDown() {
        KaraokeTimelineRecorder.clear()
        KaraokeTimelineRecorder.setRecording(false)
    }

    /** ⭐ 关闭时任何 add 都必须是 no-op —— 正式用户不该为此付内存。 */
    @Test
    fun recordingOffDropsEverything() {
        assertFalse(KaraokeTimelineRecorder.recording.value)
        KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.LINE, 1000, "x")
        assertEquals("关闭时不应留下任何记录", 0, KaraokeTimelineRecorder.all().size)
        assertEquals("计数也不该涨", 0, KaraokeTimelineRecorder.count.value)
    }

    /** 开启后正常累积。 */
    @Test
    fun recordingOnAccumulates() {
        KaraokeTimelineRecorder.setRecording(true)
        repeat(5) {
            KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.LINE, it * 1000L, "line=$it")
        }
        assertEquals(5, KaraokeTimelineRecorder.all().size)
        assertEquals(5, KaraokeTimelineRecorder.count.value)
    }

    /**
     * ⭐ **超出上限时丢最旧的**。
     *
     * 若丢最新的，用户播到第 10 分钟时看到的全是开头的记录 ——
     * 而要诊断的往往是刚才那一段。
     */
    @Test
    fun overflowDropsOldest() {
        KaraokeTimelineRecorder.setRecording(true)
        val total = KaraokeTimelineRecorder.MAX_RECORDS + 50
        repeat(total) {
            KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.LINE, it.toLong(), "line=$it")
        }
        val all = KaraokeTimelineRecorder.all()
        assertEquals("条数应被限制在上限", KaraokeTimelineRecorder.MAX_RECORDS, all.size)
        assertEquals("最旧的应被丢弃 —— 保留的最后一条应是最后一次写入", total - 1L, all.last().atMs)
        assertTrue(
            "第一条应来自被丢弃之后（不是 0）",
            all.first().atMs > 0L,
        )
    }

    /**
     * ⭐ **换歌清空**。
     *
     * 混入上一首的记录会让"行下标 = 30"这种字段无法判断是哪首歌的行。
     */
    @Test
    fun trackChangeClearsHistory() {
        KaraokeTimelineRecorder.setRecording(true)
        repeat(3) { KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.LINE, it.toLong(), "a") }
        assertEquals(3, KaraokeTimelineRecorder.all().size)

        KaraokeTimelineRecorder.onTrackChanged("track-B")
        assertEquals("换歌必须清空", 0, KaraokeTimelineRecorder.all().size)
        assertEquals(0, KaraokeTimelineRecorder.count.value)
    }

    /** 同一个 track key 重复通知**不应**清空（会每 6 帧清一次，什么都留不下）。 */
    @Test
    fun sameTrackDoesNotClear() {
        KaraokeTimelineRecorder.setRecording(true)
        repeat(3) { KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.LINE, it.toLong(), "a") }
        KaraokeTimelineRecorder.onTrackChanged("track-A")   // 与 setUp 相同
        assertEquals("同一首歌不该清空", 3, KaraokeTimelineRecorder.all().size)
    }

    /** 关闭记录**不清空** —— 用户可能想先关掉再复制。 */
    @Test
    fun turningOffKeepsHistory() {
        KaraokeTimelineRecorder.setRecording(true)
        repeat(3) { KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.LINE, it.toLong(), "a") }
        KaraokeTimelineRecorder.setRecording(false)
        assertEquals("关闭不应销毁已有记录", 3, KaraokeTimelineRecorder.all().size)
    }

    /**
     * 导出文本必须**可解析且带方向说明**。
     *
     * 裸的 `-638` 无法判断是"会被截断"还是"有停顿" ——
     * 那种数据拿给别人看只会造成误读。
     */
    @Test
    fun exportIsParseableWithDirection() {
        KaraokeTimelineRecorder.setRecording(true)
        KaraokeTimelineRecorder.add(
            KaraokeTimelineRecorder.Kind.OVERRUN,
            atMs = 11_300,
            detail = "line=3 lastWord='呀' overrun=500 (CUT)",
            value = 500,
        )
        val text = KaraokeTimelineRecorder.export()

        assertTrue("应有表头", text.contains("kind|positionMs|value|detail"))
        assertTrue("应有记录行", text.contains("OVERRUN|11300|500|"))
        assertTrue("应标注 CUT（会被截断）", text.contains("(CUT)"))
    }

    /** 空历史的导出要明确写出来，不能是一串空行。 */
    @Test
    fun emptyExportIsExplicit() {
        val text = KaraokeTimelineRecorder.export()
        assertEquals("(no records)", text)
    }

    /** 统计要能一眼看出"最差的那一行超出多少"。 */
    @Test
    fun summaryReportsWorstOverrun() {
        KaraokeTimelineRecorder.setRecording(true)
        KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.OVERRUN, 1000, "a", value = 120)
        KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.OVERRUN, 5000, "b", value = 830)
        KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.LINE, 9000, "c", value = -200)

        val s = KaraokeTimelineRecorder.summary()
        assertTrue("应报告最差值 830", s.contains("worstOverrun=830ms"))
        assertTrue("应报告计数", s.contains("count=3"))
    }

    /** 没有超随时 summary 要明说 none，而不是留空。 */
    @Test
    fun summaryWithoutOverrunSaysNone() {
        KaraokeTimelineRecorder.setRecording(true)
        KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.LINE, 1000, "a", value = -100)
        assertTrue(
            "没有超限时必须写 none",
            KaraokeTimelineRecorder.summary().contains("worstOverrun=none"),
        )
    }

    /**
     * `all()` 必须返回**副本**，外部持有它不会污染内部状态。
     *
     * 不能 cast 成 MutableList 去 clear（那会 ClassCastException）——
     * 这里用"取两次、各自独立"来验证：第二次取到的仍是完整的一份。
     */
    @Test
    fun allReturnsIndependentSnapshot() {
        KaraokeTimelineRecorder.setRecording(true)
        KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.LINE, 1, "a")

        val first = KaraokeTimelineRecorder.all()
        val second = KaraokeTimelineRecorder.all()

        assertEquals(1, first.size)
        assertEquals("两次取到的内容应相同", 1, second.size)
        assertTrue(
            "应是不同的列表实例（副本）",
            first !== second,
        )
    }
}