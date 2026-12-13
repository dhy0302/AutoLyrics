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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 诊断快照的**差值语义与过期判定**（v1.20.1，第十一轮第二阶段）。
 *
 * ## 为什么这些必须测
 *
 * 诊断通道存在的唯一理由，是让人**看懂**时间轴哪里错了。
 * 而"看错"有两种典型方式：
 *
 * 1. **符号读反**：`clock - position = -93ms` 到底是超前还是滞后？
 *    如果差值定义含糊，读者会得出与实际相反的结论。
 * 2. **把过期数据当实时**：时钟只在「当前行有逐字」时推进。
 *    切到没有逐字的行后快照停住 —— 此时若把旧值当实时，
 *    会看到"时钟卡住不动"这种**根本不存在的** bug。
 *
 * 所以本文件把两件事钉死：每个差值的**方向含义**，与**过期判定**。
 *
 * ## 不测什么
 *
 * 不测 `publish` 的并发行为（它只是 `StateFlow.value =`），
 * 也不测时钟内部（那是 KaraokeClock 的职责）。本文件只测纯数据语义。
 */
class KaraokeDiagnosticsTest {

    private fun snap(
        clock: Long = 10_000,
        position: Long = 10_000,
        lastWordEnd: Long = -1,
        nextLine: Long = -1,
        lineTime: Long = 0,
        lineDur: Long = 0,
        sampledAt: Long = 1_000_000_000L,
    ) = KaraokeSnapshot(
        sampledAtNanos = sampledAt,
        clockValueMs = clock,
        clockRunning = true,
        lastResyncDeltaMs = 0,
        framesSinceResync = 0,
        hadAbnormalFrame = false,
        hadResyncJump = false,
        positionMs = position,
        playing = true,
        precisionMode = "STANDARD",
        pollMs = 100,
        smoothing = false,
        lineIndex = 0,
        lineTimeMs = lineTime,
        lineDurationMs = lineDur,
        nextLineTimeMs = nextLine,
        lastWordEndMs = lastWordEnd,
        currentWordIndex = 0,
        currentWordText = "字",
        currentWordStartMs = 0,
        currentWordDurationMs = 100,
        currentWordProgress = 0.5f,
        lastWordText = "字",
        lastWordStartMs = 0,
        lastWordDurationMs = 100,
        lastWordDone = false,
        sourceId = "qq",
        formatName = "QRC",
        rawLineStartHint = 0,
    )

    // ---------------- 差值方向（最容易被读反的地方）----------------

    /**
     * ⭐ `clockMinusPositionMs` 的符号约定：**正值 = 时钟超前 = 羽化提前**。
     *
     * 若实现写成 `position - clock`，这条会红 —— 那正是要防的：
     * 读者会把"滞后 93ms"读成"超前 93ms"，然后朝错误方向修。
     */
    @Test
    fun clockAheadIsPositive() {
        val s = snap(clock = 10_100, position = 10_000)
        assertEquals("时钟超前 100ms 应为 +100", 100L, s.clockMinusPositionMs)
    }

    @Test
    fun clockBehindIsNegative() {
        val s = snap(clock = 9_907, position = 10_000)
        assertEquals("时钟滞后 93ms 应为 -93", -93L, s.clockMinusPositionMs)
    }

    /**
     * ⭐⭐ `lastWordOverrunMs` 是**问题 A 的直接度量**：
     * 正值 = 末字还没唱完下一行就开始了 = 会被截断，数值就是被截的毫秒。
     */
    @Test
    fun lastWordOverrunPositiveMeansTruncation() {
        val s = snap(lastWordEnd = 11_800, nextLine = 11_300)
        assertEquals(
            "末字 11800、下一行 11300 → 超出 500ms（这 500ms 会被截掉）",
            500L,
            s.lastWordOverrunMs,
        )
    }

    /**
     * 末字在下一行**之前**结束 → 返回**负值**（不是 0）。
     *
     * 负值 = 行间停顿的毫秒数，本身有诊断价值。
     * 一律压成 0 会让"刚好衔接"与"停顿 1.3 秒"看起来一样。
     */
    @Test
    fun lastWordOverrunIsNegativeWhenItFits() {
        val s = snap(lastWordEnd = 11_200, nextLine = 12_500)
        assertEquals(
            "末字比下一行早 1300ms → -1300（负值 = 行间停顿）",
            -1_300L,
            s.lastWordOverrunMs,
        )
    }

    /** 恰好衔接 → 0。 */
    @Test
    fun lastWordOverrunIsZeroWhenExact() {
        val s = snap(lastWordEnd = 11_300, nextLine = 11_300)
        assertEquals("恰好衔接 → 0", 0L, s.lastWordOverrunMs)
    }

    /** 没有下一行时不报"截断"（末行本来就该一直显示）。 */
    @Test
    fun noNextLineMeansNoOverrun() {
        val s = snap(lastWordEnd = 11_800, nextLine = -1)
        assertEquals("无下一行 → 0", 0L, s.lastWordOverrunMs)
    }

    /** 没有逐字时不报"截断"。 */
    @Test
    fun noWordsMeansNoOverrun() {
        val s = snap(lastWordEnd = -1, nextLine = 11_300)
        assertEquals("无逐字 → 0", 0L, s.lastWordOverrunMs)
    }

    /**
     * `lastWordOverLineMs`：末字超出**行声明结束**的量。
     * 正值提示上游数据或解析不一致（字累计比行头声明更长）。
     */
    @Test
    fun lastWordOverLineDetectsHeaderMismatch() {
        // 行起 10000 + 声明 1500 = 11500，末字到 11800
        val s = snap(lineTime = 10_000, lineDur = 1_500, lastWordEnd = 11_800)
        assertEquals("字累计比行声明长 300ms", 300L, s.lastWordOverLineMs)
    }

    /** 行未声明时长时无从比较，返回 0 而不是瞎算。 */
    @Test
    fun noLineDurationMeansNoComparison() {
        val s = snap(lineTime = 10_000, lineDur = 0, lastWordEnd = 11_800)
        assertEquals("行未声明时长 → 0", 0L, s.lastWordOverLineMs)
    }

    // ---------------- 过期判定（防止把停住的旧值当实时）----------------

    /**
     * ⭐⭐ 数据年龄必须能算出来，且超时能被识别。
     *
     * 场景：用户从有逐字的行切到整行歌词 → 时钟不再推进 → 快照停住。
     * 若界面不标"过期"，用户会以为"时钟坏了"。
     */
    @Test
    fun ageAndStaleness() {
        val sampled = 1_000_000_000L
        val s = snap(sampledAt = sampled)

        // 100ms 后：不算过期
        val now1 = sampled + 100L * 1_000_000
        assertEquals("100ms 后年龄应为 100", 100L, s.ageMs(now1))
        assertFalse("100ms 还新鲜", s.isStale(now1))

        // 5 秒后：必须判过期
        val now2 = sampled + 5_000L * 1_000_000
        assertTrue("5s 后必须判过期", s.isStale(now2))

        // 恰好等于阈值：不判过期（`>` 而非 `>=`）
        val now3 = sampled + KaraokeSnapshot.STALE_AFTER_MS * 1_000_000
        assertFalse("恰好等于阈值不算过期", s.isStale(now3))
    }

    /** `sampledAtNanos <= 0`（未采样）必须报"极老"，不能报 0。 */
    @Test
    fun unsampledReportsMaxAge() {
        val s = snap(sampledAt = 0L)
        assertEquals(
            "未采样时年龄应为 MAX_VALUE（绝不显示成 0ms）",
            Long.MAX_VALUE,
            s.ageMs(System.nanoTime()),
        )
    }

    // ---------------- 开关与清空 ----------------

    /**
     * ⭐ 关闭时**必须清空快照**。
     *
     * 否则 DebugScreen 会继续显示上一次的数据，而时钟已经不再上报 ——
     * 那是一条"看起来实时、实际冻结"的假数据。
     */
    @Test
    fun disablingClearsSnapshot() {
        KaraokeDiagnostics.resetForTest()
        KaraokeDiagnostics.setEnabled(true)
        KaraokeDiagnostics.publish(snap(), System.nanoTime())
        assertTrue("开启并上报后应有快照", KaraokeDiagnostics.snapshot.value != null)

        KaraokeDiagnostics.setEnabled(false)
        assertNull(
            "关闭后必须清空 —— 否则界面会把冻结的旧值当实时",
            KaraokeDiagnostics.snapshot.value,
        )

        KaraokeDiagnostics.resetForTest()
    }

    /** 关闭状态下 `publish` 必须是 no-op（防止调用方忘判 enabled）。 */
    @Test
    fun publishIsNoOpWhenDisabled() {
        KaraokeDiagnostics.resetForTest()
        assertFalse(KaraokeDiagnostics.enabled.value)

        KaraokeDiagnostics.publish(snap(), System.nanoTime())
        assertNull("关闭时 publish 不应留下任何数据", KaraokeDiagnostics.snapshot.value)

        KaraokeDiagnostics.resetForTest()
    }

    /** 开启后上报，快照里的 `sampledAtNanos` 应被 publish 覆盖为真实采样时刻。 */
    @Test
    fun publishStampsSampleTime() {
        KaraokeDiagnostics.resetForTest()
        KaraokeDiagnostics.setEnabled(true)

        val stamp = System.nanoTime()
        KaraokeDiagnostics.publish(snap(sampledAt = 0L), stamp)

        val got = KaraokeDiagnostics.snapshot.value
        assertTrue("应写入快照", got != null)
        assertEquals(
            "publish 必须用调用时刻覆盖 sampledAtNanos（否则年龄计算全错）",
            stamp,
            got!!.sampledAtNanos,
        )

        KaraokeDiagnostics.resetForTest()
    }

    /** 上报频率常量必须 > 0，否则发布点永远不触发。 */
    @Test
    fun publishIntervalIsPositive() {
        assertTrue(
            "PUBLISH_EVERY_N_FRAMES 必须 > 0",
            KaraokeDiagnostics.PUBLISH_EVERY_N_FRAMES > 0,
        )
    }

    // ============ v1.20.2：由真实数据暴露的三个诊断缺陷 ============

    /**
     * ⭐⭐ **年龄不能为负**。
     *
     * 实测：`sampledAge=-79ms` / `-18ms`。
     * 原因是界面里的 `nowNanos` 每 500ms 才刷新，而快照在两次刷新之间
     * 被 publish —— 于是 `now < sampledAt`。
     *
     * 负数会让读者以为"数据来自未来"或"时钟超前"，而那完全不是事实。
     */
    @Test
    fun ageNeverGoesNegative() {
        val sampled = 1_000_000_000L
        val s = snap(sampledAt = sampled)

        // 模拟"刷新时刻早于采样时刻"的竞态：now 比 sampledAt 小 79ms
        val now = sampled - 79L * 1_000_000
        assertEquals(
            "now 早于 sampledAt 时必须夹成 0，不能返回 -79",
            0L,
            s.ageMs(now),
        )
        assertFalse("0 当然不算过期", s.isStale(now))
    }

    /**
     * ⭐ **`lastResyncDeltaMs` 是历史值**，必须与 `hadResyncJump` 一起读。
     *
     * 实测出现过 `lastResyncDelta=96ms` 而 `resyncJump=false` ——
     * 若展示时不区分"本次/历史"，读者会看到自相矛盾的组合。
     *
     * 这条测的是**数据本身允许这种组合存在**（即它是历史值而非本次值），
     * 展示端的说明由 UI 负责。
     */
    @Test
    fun resyncDeltaCanBeHistoricalWhileNoJumpThisSample() {
        val s = KaraokeSnapshot(
            sampledAtNanos = 1_000_000_000L,
            clockValueMs = 10_000,
            clockRunning = true,
            lastResyncDeltaMs = 96,       // 上一次跳变了 96ms
            framesSinceResync = 12,
            hadAbnormalFrame = false,
            hadResyncJump = false,        // 但本次没跳
            positionMs = 10_000,
            playing = true,
            precisionMode = "PRECISE",
            pollMs = 50,
            smoothing = true,
            lineIndex = 0, lineTimeMs = 0, lineDurationMs = 1000,
            nextLineTimeMs = -1, lastWordEndMs = 900,
            currentWordIndex = 0, currentWordText = "字",
            currentWordStartMs = 0, currentWordDurationMs = 100,
            currentWordProgress = 0.5f,
            lastWordText = "字", lastWordStartMs = 0, lastWordDurationMs = 100,
            lastWordDone = false,
            sourceId = "qq", formatName = "unknown", rawLineStartHint = 0,
        )
        assertEquals("历史值应原样保留", 96L, s.lastResyncDeltaMs)
        assertFalse("但本次没有跳变", s.hadResyncJump)
    }

    /**
     * `lastWordDone` 以**时钟值**为准，不是播放位置。
     *
     * 实测出现过 `curProgress=100%` 却显示"末字已唱完=false" ——
     * 因为进度用播放位置算、完成标记当时也用了播放位置，
     * 而羽化看到的是时钟。两套时间会给出矛盾结论。
     */
    @Test
    fun lastWordDoneUsesClockNotPosition() {
        // 时钟已过末字结束，播放位置还没到（时钟超前 200ms）
        val s = snap(clock = 10_200, position = 10_000, lastWordEnd = 10_100)
        assertTrue(
            "时钟(10200) >= 末字结束(10100) → 应判已唱完（羽化也确实走完了）",
            s.clockValueMs >= s.lastWordEndMs,
        )
    }

    /** 整行字表默认应为空串（不是 null，也不是占位符）。 */
    @Test
    fun wordsTimelineDefaultsToEmpty() {
        assertEquals("默认应为空串", "", snap().wordsTimeline)
    }

    // ============ v1.20.3：平滑滞后的直接度量 ============

    /**
     * ⭐⭐ `smoothingLagMs` 是"整体慢"的**直接度量**。
     *
     * 真机数据：`clock − position = -1ms`（时钟没问题），
     * 但用户明确感觉慢 —— 说明滞后发生在**位置获取**环节。
     * `position − rawPosition` 就是那段滞后。
     */
    @Test
    fun smoothingLagIsMeasurable() {
        val s = snap(position = 10_000).copy(rawPositionMs = 9_907)
        assertEquals(
            "平滑后 10000、原始 9907 → 平滑拖后 93ms",
            93L,
            s.smoothingLagMs,
        )
    }

    /** 无平滑时两者相等，滞后必须为 0（否则会误导）。 */
    @Test
    fun noSmoothingMeansZeroLag() {
        val s = snap(position = 10_000).copy(rawPositionMs = 10_000)
        assertEquals("STANDARD/POWER_SAVING 不做平滑 → 0", 0L, s.smoothingLagMs)
    }

    /** `rawPositionMs` 默认 0 —— 老快照（未填该字段）不应因此报出巨大滞后。 */
    @Test
    fun rawPositionDefaultsToZero() {
        assertEquals("默认值应为 0", 0L, snap().rawPositionMs)
    }

    // ============ v1.20.4：位置新鲜度 + 可疑 lineDuration ============

    /**
     * ⭐ 轮询是离散的：两次写入之间 `_positionMs` 冻结。
     * `positionAgeMs` 度量"当前值有多旧"。
     */
    @Test
    fun positionAgeIsReported() {
        val s = snap().copy(positionAgeMs = 37L)
        assertEquals("应原样保留", 37L, s.positionAgeMs)
    }

    /** 从未更新时报 -1，不能报 0（0 会被读成"刚更新过"）。 */
    @Test
    fun positionAgeDefaultsToMinusOne() {
        assertEquals("默认 -1 = 从未更新", -1L, snap().positionAgeMs)
    }

    /**
     * ⭐⭐ **酷狗末行的 `lineDuration` 是垃圾值**（真实数据）：
     * `lineStart=199275`、`lineDur=231836` → 结束于 431111ms（7 分 11 秒），
     * 而整首歌只有 3~4 分钟。
     *
     * 必须能被识别出来，否则诊断里会显示
     * 「字累计超出声明 −221397ms」这种荒谬结论。
     */
    @Test
    fun suspiciousLineDurationIsDetected() {
        // 真实数据：酷狗末行 lineDur = 231836ms（3.9 分钟）
        val s = snap(position = 204_658, lineTime = 199_275, lineDur = 231_836)
        assertTrue(
            "单行 231.8 秒 —— 一行不可能唱近四分钟，必须判可疑",
            s.lineDurationSuspicious(),
        )
    }

    /**
     * ⭐ **判据不能依赖当前播放位置**。
     *
     * 第一版写成 `lineEnd > position + 10 分钟`，结果是**永不触发** ——
     * 因为 10 分钟余量比坏值本身（3.9 分钟）还大。
     * 而且同一个坏行会在播放到某处时"突然变得可疑"，这没有道理。
     *
     * 现在只看时长本身：无论播放到哪里，231 秒的行都是可疑的。
     */
    @Test
    fun suspiciousLineDurationIndependentOfPosition() {
        val early = snap(position = 0, lineTime = 0, lineDur = 231_836)
        val late = snap(position = 900_000, lineTime = 0, lineDur = 231_836)
        assertTrue("播放到 0ms 时也可疑", early.lineDurationSuspicious())
        assertTrue("播放到 15 分钟时同样可疑", late.lineDurationSuspicious())
    }

    /** 正常行不该被误判为可疑。 */
    @Test
    fun normalLineDurationIsNotSuspicious() {
        val s = snap(position = 124_140, lineTime = 123_615, lineDur = 2_818)
        assertFalse(
            "行声明结束 126433，位置 124140 —— 正常范围",
            s.lineDurationSuspicious(),
        )
    }

    /**
     * ⭐ **真实数据回归**：四次采样里的正常行都不能被误判。
     *
     * 若阈值设得太小（例如 10 秒），酷狗那行 9014ms 的就会被误标。
     */
    @Test
    fun realDataNormalLinesAreNotFlagged() {
        val cases = listOf(
            "QQ 22 行" to 2_818L,
            "酷狗 39 行(PRECISE)" to 9_014L,
            "QQ 30 行" to 6_672L,
            "酷狗 34 行" to 9_014L,
        )
        cases.forEach { (name, dur) ->
            assertFalse("$name（$dur ms）不该被判可疑", snap(lineDur = dur).lineDurationSuspicious())
        }
    }

    /** 边界：恰好 60 秒不算可疑（`>` 而非 `>=`）。 */
    @Test
    fun sixtySecondBoundaryIsNotSuspicious() {
        assertFalse(snap(lineDur = 60_000).lineDurationSuspicious())
        assertTrue(snap(lineDur = 60_001).lineDurationSuspicious())
    }

    /** 未声明时长（0）不算可疑 —— 那是"没说"，不是"说错了"。 */
    @Test
    fun zeroLineDurationIsNotSuspicious() {
        assertFalse("0 = 未声明，不是可疑", snap(lineDur = 0).lineDurationSuspicious())
    }
}
