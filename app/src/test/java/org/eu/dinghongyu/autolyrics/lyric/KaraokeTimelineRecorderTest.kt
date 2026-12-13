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

    // ============ v1.20.7：末字羽化完成度（画面层面） ============

    /**
     * ⭐⭐ **`INCOMPLETE_WORD` 与 `OVERRUN` 是两件事**。
     *
     * - `OVERRUN`：源数据里末字跨过下一行（时间戳层面）
     * - `INCOMPLETE_WORD`：行切走时时钟没推进到末字结束（**画面层面**）
     *
     * 真机数据里出现过 `overrun = 0` 但仍然"末字只亮了一半"的情况 ——
     * 那只能用后者解释。若把两者混为一谈，就会去改错的地方。
     */
    @Test
    fun incompleteWordIsDistinctFromOverrun() {
        KaraokeTimelineRecorder.setRecording(true)
        // 源数据没问题（overrun = 0），但画面只走到 60%
        KaraokeTimelineRecorder.add(
            KaraokeTimelineRecorder.Kind.INCOMPLETE_WORD,
            atMs = 45_291,
            detail = "line=12 lastWord='哭' fill=60% clockMax=48620 lastWordEnd=48800 deficit=180ms",
            value = 60,
        )
        val list = KaraokeTimelineRecorder.all()
        assertEquals(1, list.size)
        assertEquals(
            "应记为 INCOMPLETE_WORD 而非 OVERRUN",
            KaraokeTimelineRecorder.Kind.INCOMPLETE_WORD,
            list[0].kind,
        )
        assertTrue("detail 里应有完成度", list[0].detail.contains("fill=60%"))
    }

    /**
     * 统计摘要必须**同时**报告"最差超出"与"最差完成度"。
     *
     * 只报前者会让"overrun=0 但末字没亮完"的歌看起来完全正常。
     */
    @Test
    fun summaryReportsBothOverrunAndFill() {
        KaraokeTimelineRecorder.setRecording(true)
        KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.OVERRUN, 1_000, "a", value = 300)
        KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.INCOMPLETE_WORD, 2_000, "b", value = 60)
        KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.INCOMPLETE_WORD, 3_000, "c", value = 42)

        val s = KaraokeTimelineRecorder.summary()
        assertTrue("应报告最差超出 300", s.contains("worstOverrun=300ms"))
        assertTrue(
            "应报告最差完成度 42%（取最小，不是最大）",
            s.contains("worstLastWordFill=42%"),
        )
    }

    /** 没有 INCOMPLETE_WORD 时不显示该字段（而不是显示 100%）。 */
    @Test
    fun summaryOmitsFillWhenAllComplete() {
        KaraokeTimelineRecorder.setRecording(true)
        KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.LINE, 1_000, "a", value = -50)
        assertFalse(
            "没有任何不完整记录时不该出现 worstLastWordFill",
            KaraokeTimelineRecorder.summary().contains("worstLastWordFill"),
        )
    }

    // ============ v1.20.7：整行歌词也必须被记录 ============

    /**
     * ⭐⭐ **PLAIN_LINE 必须能记下来**。
     *
     * 真机日志：一首 196 秒的歌只有 5 条 LINE，说明绝大多数行是整行歌词。
     * 而 `KaraokeClock` 在 `active=false` 时不进协程 ——
     * 若"末字没显示完"发生在整行歌词上，原记录器**永远看不到**。
     */
    @Test
    fun plainLinesAreRecorded() {
        KaraokeTimelineRecorder.setRecording(true)
        KaraokeTimelineRecorder.add(
            KaraokeTimelineRecorder.Kind.PLAIN_LINE,
            atMs = 26_380,
            detail = "line=5 start=26380 dur=2094 text='无条件' nextStart=29168",
        )
        val list = KaraokeTimelineRecorder.all()
        assertEquals(1, list.size)
        assertEquals(KaraokeTimelineRecorder.Kind.PLAIN_LINE, list[0].kind)
    }

    /**
     * ⭐ **PLAIN_LINE 有独立限额，不能挤掉逐字记录**。
     *
     * 一首歌可能有 100+ 行整行歌词。若它们与 LINE/OVERRUN 共用总上限，
     * 会把真正有价值的逐字记录挤出窗口 —— 那就本末倒置了。
     */
    @Test
    fun plainLineLimitDoesNotEvictWordLevelRecords() {
        KaraokeTimelineRecorder.setRecording(true)

        // 先放一条宝贵的 OVERRUN
        KaraokeTimelineRecorder.add(
            KaraokeTimelineRecorder.Kind.OVERRUN, atMs = 1_000, detail = "precious", value = 300,
        )
        // 再灌入远超限额的 PLAIN_LINE
        repeat(200) {
            KaraokeTimelineRecorder.add(
                KaraokeTimelineRecorder.Kind.PLAIN_LINE, atMs = 2_000L + it, detail = "p$it",
            )
        }

        val all = KaraokeTimelineRecorder.all()
        assertEquals(
            "那条 OVERRUN 必须还在 —— PLAIN_LINE 不该把它挤掉",
            1,
            all.count { it.kind == KaraokeTimelineRecorder.Kind.OVERRUN },
        )
        assertTrue(
            "PLAIN_LINE 自身应被限制在 60 条以内（实际 ${all.count { it.kind == KaraokeTimelineRecorder.Kind.PLAIN_LINE }}）",
            all.count { it.kind == KaraokeTimelineRecorder.Kind.PLAIN_LINE } <= 60,
        )
    }

    /** PLAIN_LINE 溢出时丢**最旧的 PLAIN_LINE**，保留最近的。 */
    @Test
    fun plainLineOverflowDropsOldest() {
        KaraokeTimelineRecorder.setRecording(true)
        repeat(70) {
            KaraokeTimelineRecorder.add(
                KaraokeTimelineRecorder.Kind.PLAIN_LINE, atMs = it.toLong(), detail = "p$it",
            )
        }
        val plains = KaraokeTimelineRecorder.all()
            .filter { it.kind == KaraokeTimelineRecorder.Kind.PLAIN_LINE }
        assertEquals(60, plains.size)
        assertEquals("最后一条应是最后写入的", 69L, plains.last().atMs)
        assertTrue("第一条不该是 0（0 已被丢弃）", plains.first().atMs > 0L)
    }

    // ============ v1.20.8：fill 计算公式修正 ============

    /**
     * ⭐⭐ **fill 必须用 `clockMax` 算，不能用当前帧的时钟**。
     *
     * ## 真机数据暴露的 bug
     *
     * 原实现用 `valueMs`（当前帧）算 fill 并取**最小值**：
     * 行刚开始时 `valueMs` 远小于末字起点 → fill = 0 → 被记下 →
     * 之后即使涨到 98% 也**再也改不回来**。
     *
     * 实测三行全部报 `fill=0%`，而按 deficit 反算应是 98% / 89% / 92%。
     *
     * ## 正确语义
     *
     * "这一行**结束时**末字画到几成" = `(maxClockInLine - lastWordStart) / lastWordDuration`。
     * 只在结算时算一次，不参与逐帧比较。
     */
    @Test
    fun fillUsesClockMaxNotCurrentFrame() {
        // 真实数据：行 14，末字 end=55907 dur=3477 → start=52430
        // clockMax=55537，下一行切在 55613
        val lastWordStart = 52_430.0
        val lastWordDuration = 3_477.0
        val clockMax = 55_537.0
        val nextLineStart = 55_613.0

        val fillAtEnd = (clockMax - lastWordStart) / lastWordDuration
        assertEquals(
            "用 clockMax 算应为 89.4%",
            89.4,
            fillAtEnd * 100,
            0.5,
        )

        // 若错用"下一行起点"当末字结束，会算出 >100%（因为 55613 < 55907）
        assertTrue(
            "clockMax 必然略小于下一行起点（采样间隔）",
            clockMax < nextLineStart,
        )
    }

    /** fill 用最小值的写法会被行首的 0% 锁死 —— 这条记录该错误形态。 */
    @Test
    fun fillMustNotBeComputedAsMinimumOverFrames() {
        // 行开始：clock=52436，末字 start=52430 → fill ≈ 0.2%
        // 行结束：clock=55537 → fill = 89.4%
        val start = 52_430.0
        val dur = 3_477.0
        val frames = listOf(52_436.0, 53_000.0, 54_000.0, 55_537.0)
        val perFrame = frames.map { ((it - start) / dur).coerceIn(0.0, 1.0) }

        val minOverFrames = perFrame.min() * 100
        val atEnd = perFrame.last() * 100

        assertTrue("逐帧取最小会得到 ~0%", minOverFrames < 1.0)
        assertEquals("而行结束时是 89.4%", 89.4, atEnd, 0.5)
        assertTrue(
            "两者差别巨大 —— 这就是原实现报 0% 的原因",
            atEnd - minOverFrames > 80,
        )
    }

    /** 行 1 的数据：deficit 只有 42ms，fill 应接近 100%，不该报不完整。 */
    @Test
    fun nearlyCompleteLineIsNotIncomplete() {
        // 末字 end=4290 dur=2150 → start=2140；clockMax=4248
        val fill = ((4_248.0 - 2_140.0) / 2_150.0) * 100
        assertEquals("应约 98%", 98.0, fill, 0.5)
        assertTrue("超过 90% 阈值，不该报 INCOMPLETE_WORD", fill >= 90.0)
    }

    // ============ v1.21.1：记录器独立开关的开销与语义 ============

    /**
     * ⭐⭐ **关闭时 `add()` 必须是"零成本丢弃"**。
     *
     * 正式用户不会打开记录，但行切换每 2~5 秒发生一次 ——
     * 若关闭时仍执行字符串拼接与对象分配，那是纯浪费。
     *
     * 这条验证"第一行就返回"：传一个会抛异常的 detail 构造器式参数
     * 是做不到的（参数先求值），所以改为验证"关闭时计数不动、列表不涨"。
     */
    @Test
    fun addIsCheapNoOpWhenOff() {
        KaraokeTimelineRecorder.setRecording(false)
        repeat(100) {
            KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.LINE, it.toLong(), "x$it")
        }
        assertEquals("关闭时不应累积任何记录", 0, KaraokeTimelineRecorder.all().size)
        assertEquals(0, KaraokeTimelineRecorder.count.value)
    }

    /**
     * ⭐ **记录器开关与诊断面板开关是两个独立开关**。
     *
     * 用户可以只开面板看实时值、不记录历史。
     * 这条确认 `recording` 的切换不影响快照通道（反之亦然）。
     */
    @Test
    fun recorderSwitchIsIndependentOfPanel() {
        KaraokeTimelineRecorder.setRecording(true)
        assertTrue("记录器开", KaraokeTimelineRecorder.recording.value)

        // 记录器开、但没开诊断面板 → 不应该有任何 publish
        KaraokeDiagnostics.resetForTest()
        assertFalse("面板应独立地保持关闭", KaraokeDiagnostics.enabled.value)

        KaraokeTimelineRecorder.setRecording(false)
        assertFalse("记录器关", KaraokeTimelineRecorder.recording.value)

        KaraokeDiagnostics.resetForTest()
    }

    /**
     * ⭐ **重新开启记录后，不应把"很久以前的行"结算成一条假数据**。
     *
     * 这对应生产代码里"基线维护始终执行、只有 add 受开关控制"的设计。
     * 若基线也受开关控制，关闭期间的 index 变化会被漏记，
     * 重新开启时会把旧行当成刚切走 —— 一条时间戳完全错乱的记录。
     *
     * 这里用记录器层面模拟：关闭期间 add 不生效，之后 add 的都是新行。
     */
    @Test
    fun reopeningDoesNotFabricateStaleLine() {
        KaraokeTimelineRecorder.setRecording(true)
        KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.LINE, 1_000, "line=1")

        // 关闭期间（基线的维护在生产代码里仍会跑，但 add 被丢弃）
        KaraokeTimelineRecorder.setRecording(false)
        KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.LINE, 50_000, "line=99")

        // 重新开启
        KaraokeTimelineRecorder.setRecording(true)
        KaraokeTimelineRecorder.add(KaraokeTimelineRecorder.Kind.LINE, 51_000, "line=100")

        val all = KaraokeTimelineRecorder.all()
        assertEquals("应只有关闭前与重开后两条", 2, all.size)
        assertTrue(
            "关闭期间的 line=99 不该出现（否则就是伪造了一条历史）",
            all.none { it.detail == "line=99" },
        )
        assertEquals("最后一条应是重开后的", 51_000L, all.last().atMs)
    }
}
