/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.eu.dinghongyu.autolyrics.util.TextMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CandidateMatcher 匹配质量**量化审计**（第十轮任务一，v1.20.6）。
 *
 * ## 这个文件是审计工具，不是回归测试
 *
 * 它**不修改任何生产逻辑**，只把 `CandidateMatcher.score()` 的真实行为
 * 在固定样本集上打印出来，供人判断"当前算法错在哪、错多少"。
 *
 * 任务书 4.6 明确：本轮禁止改 `score()`、禁止加硬下限。
 * 所以这里**没有** `assertTrue(score < 0.7)` 这类会失败的断言 ——
 * 那是"先定结论再测"。断言只检查**样本集自身完整**（例如每条都有期望值），
 * 实际匹配结果以打印的报表为准。
 *
 * ## 为什么必须用生产实现
 *
 * 复刻一份评分算法到测试里，等于"用同一份理解验证同一份理解"：
 * 生产改了它不会红，生产错了它跟着错。任务书 2.3 也禁止这么做。
 * 这里调用的就是 `CandidateMatcher.score()` 与 `TextMatch.*`，**同一份代码**。
 *
 * ## 数据来源的诚实声明
 *
 * | 类别 | 说明 |
 * | --- | --- |
 * | 曲目名/歌手 | 真实存在于公开曲库（QQ音乐/网易云/Spotify） |
 * | 时长 | 取自公开曲目信息，**取整到秒**；实际曲库可能差 1~3 秒 |
 * | "期望"列 | **人工标注**，依据见每条 `reason`。不是平台给出的标准答案 |
 *
 * 因此本报表证明的是"**在这些标注口径下**算法表现如何"，
 * 不是"算法在全部真实曲库上的准确率"。口径本身可讨论 —— 那正是方案评审要做的事。
 *
 * ## 如何跑
 *
 * ```
 * ./gradlew testDebugUnitTest --tests "*CandidateMatcherAuditTest*" --info
 * ```
 * 加 `--info` 才能看到 `println` 输出的报表。
 */
class CandidateMatcherAuditTest {

    /**
     * 一条样本。
     *
     * @param expectAccept 人工标注的期望：true = 应该接受这个候选
     */
    private data class Sample(
        val id: String,
        val qTitle: String,
        val qArtist: String,
        val qDurationMs: Long,
        val cTitle: String,
        val cArtist: String,
        val cDurationMs: Long,
        val expectAccept: Boolean,
        val reason: String,
    )

    /**
     * 固定样本集（35 条）。
     *
     * 覆盖任务书 4.3 列出的 16 类场景。分类标注写在 `reason` 里，
     * 便于按类别统计——例如"歌手缺失类"的误判集中在哪里。
     */
    private val samples = listOf(
        // ---- 基准：完全匹配 ----
        Sample("S01", "晴天", "周杰伦", 269_000, "晴天", "周杰伦", 269_000, true, "同源同曲，完全匹配（基准）"),
        Sample("S09", "Shape of You", "Ed Sheeran", 234_000, "Shape of You", "Ed Sheeran", 234_000, true, "英文完全匹配"),
        Sample("S11", "起风了", "买辣椒也用券", 325_000, "起风了", "买辣椒也用券", 325_000, true, "完全匹配"),
        Sample("S13", "十年", "陈奕迅", 205_000, "十年", "陈奕迅", 205_000, true, "完全匹配"),
        Sample("S15", "Lemon", "米津玄師", 254_000, "Lemon", "米津玄師", 254_000, true, "日文完全匹配"),
        Sample("S17", "不打量别打量", "王招君", 241_000, "不打量别打量", "王招君", 241_000, true, "用户真机截图实测曲目"),
        Sample("S19", "红豆", "王菲", 258_000, "红豆", "王菲", 258_000, true, "完全匹配"),
        Sample("S23", "月亮代表我的心", "邓丽君", 197_000, "月亮代表我的心", "邓丽君", 197_000, true, "完全匹配"),
        Sample("S25", "Dynamite", "BTS", 199_000, "Dynamite", "BTS", 199_000, true, "完全匹配"),
        Sample("S32", "小情歌", "苏打绿", 264_000, "小情歌", "苏打绿", 264_000, true, "完全匹配"),

        // ---- 翻唱 / 同名不同歌手（应拒绝）----
        Sample("S02", "晴天", "周杰伦", 269_000, "晴天", "翻唱歌手", 268_000, false, "同名翻唱，歌手完全不同"),
        Sample("S10", "Shape of You", "Ed Sheeran", 234_000, "Shape of You", "Sam Smith", 235_000, false, "同名不同歌手"),
        Sample("S12", "起风了", "买辣椒也用券", 325_000, "起风了", "周深", 192_000, false, "同名翻唱且时长差 133s"),
        Sample("S14", "十年", "陈奕迅", 205_000, "十年", "刘若英", 208_000, false, "同名不同歌手，时长仅差 3s"),
        Sample("S20", "红豆", "王菲", 258_000, "红豆", "方大同", 240_000, false, "同名不同歌手 + 时长差 18s"),
        Sample("S24", "月亮代表我的心", "邓丽君", 197_000, "月亮代表我的心", "陶喆", 231_000, false, "同名翻唱"),

        // ---- 歌手缺失（本轮核心疑点）----
        Sample("S03", "晴天", "周杰伦", 269_000, "晴天", "", 0, false, "候选歌手缺失 **且** 时长未知——最危险组合"),
        Sample("S04", "晴天", "", 0, "晴天", "", 0, false, "双方歌手空 + 双方时长未知"),
        Sample("S18", "不打量别打量", "王招君", 241_000, "不打量别打量", "", 0, false, "候选缺歌手 + 时长未知，标题完全相同"),

        // ---- 仅一方歌手缺失（有其它证据时应收）----
        Sample("S05", "晴天", "", 269_000, "晴天", "周杰伦", 269_000, true, "查询歌手空，但标题+时长都对上"),
        Sample("S06", "晴天", "周杰伦", 269_000, "晴天", "", 269_000, true, "候选歌手空，但标题+时长都对上"),

        // ---- 歌手包含关系 / 别名 / 字形 ----
        Sample("S07", "七里香", "周杰伦", 299_000, "七里香", "周杰伦周杰伦", 299_000, true, "歌手重复拼接，包含关系"),
        Sample("S08", "夜曲", "周杰伦", 227_000, "夜曲", "周杰倫", 227_000, true, "繁体字形差异"),
        Sample("S16", "Lemon", "米津玄師", 254_000, "Lemon", "米津玄师", 253_000, true, "日文/中文写法混用"),
        Sample("S33", "小情歌", "苏打绿", 264_000, "小情歌", "苏打绿乐队", 264_000, true, "歌手别名/后缀差异"),

        // ---- feat. ----
        Sample("S26", "Dynamite", "BTS", 199_000, "Dynamite", "BTS feat. Someone", 199_000, true, "feat 应被归一化掉"),

        // ---- 时长档位（2/5/10/11 秒）----
        Sample("S28", "晴天", "周杰伦", 269_000, "晴天", "周杰伦", 271_000, true, "时长差 2s（满分档）"),
        Sample("S29", "晴天", "周杰伦", 269_000, "晴天", "周杰伦", 274_000, true, "时长差 5s（0.85 档）"),
        Sample("S30", "晴天", "周杰伦", 269_000, "晴天", "周杰伦", 279_000, true, "时长差 10s（0.55 档）"),
        Sample("S31", "晴天", "周杰伦", 269_000, "晴天", "周杰伦", 280_000, false, "时长差 11s，超出整齐档"),

        // ---- 同名同歌手但版本不同 ----
        Sample("S22", "Bad Guy", "Billie Eilish", 194_000, "Bad Guy", "Billie Eilish", 320_000, false, "同名同歌手，时长差 126s（不同版本）"),
        Sample("S27", "晴天", "周杰伦", 269_000, "晴天 (Live)", "周杰伦", 301_000, false, "现场版，时长差 32s"),

        // ---- 时长未知（应不扣分）----
        Sample("S34", "稻香", "周杰伦", 223_000, "稻香", "周杰伦", 0, true, "候选时长未知，标题+歌手对上"),
        Sample("S35", "稻香", "周杰伦", 0, "稻香", "周杰伦", 223_000, true, "查询时长未知"),

        // ---- 大小写 ----
        Sample("S21", "Bad Guy", "Billie Eilish", 194_000, "bad guy", "Billie Eilish", 194_000, true, "大小写差异"),
    )

    /** 样本集自身必须完整：ID 唯一、理由非空。这属于"测数据"，不测算法。 */
    @Test
    fun sampleSetIsWellFormed() {
        val ids = samples.map { it.id }
        assertEquals("样本 ID 必须唯一", ids.size, ids.toSet().size)
        assertTrue("样本集不该为空", samples.size >= 30)
        samples.forEach {
            assertTrue("${it.id} 缺少标注理由", it.reason.isNotBlank())
        }
    }

    /**
     * ⭐ **主报表**：逐条打印评分分解 + 混淆矩阵。
     *
     * 注意这里**没有**对匹配结果的断言 —— 那会让"当前的错误行为"
     * 变成"必须保持的行为"。报表是给人看的，结论在报告里。
     */
    @Test
    fun printScoreBreakdown() {
        var tp = 0
        var tn = 0
        var fp = 0
        var fn = 0

        val lines = StringBuilder()
        lines.appendLine()
        lines.appendLine("=".repeat(150))
        lines.appendLine("CandidateMatcher 匹配质量审计 — 生产实现 CandidateMatcher.score()")
        lines.appendLine("=".repeat(150))
        lines.appendLine(
            String.format(
                "%-5s %-6s %-6s %-7s %-6s %-6s %-8s %-8s %-6s",
                "ID", "标题", "歌手", "时长", "总分", "首轮", "实际", "期望", "判定",
            ),
        )
        lines.appendLine("-".repeat(150))

        for (s in samples) {
            val track = TrackInfo(title = s.qTitle, artist = s.qArtist, durationMs = s.qDurationMs)
            val cand = Candidate(
                sourceId = "audit",
                id = s.id,
                title = s.cTitle,
                artist = s.cArtist,
                durationMs = s.cDurationMs,
            )

            val score = CandidateMatcher.score(track, cand)
            // 分级拆解：与生产 score() 相同的三个分量，用于展示（**不参与判定**）
            val t = TextMatch.similarity(
                TextMatch.normalize(s.qTitle),
                TextMatch.normalize(s.cTitle),
            )
            val a = TextMatch.similarity(
                TextMatch.normalize(s.qArtist, isArtist = true),
                TextMatch.normalize(s.cArtist, isArtist = true),
            )
            val durKnown = s.qDurationMs > 0 && s.cDurationMs > 0
            val d = if (durKnown) TextMatch.durationScore(s.qDurationMs, s.cDurationMs) else null

            val actualAccept = score >= CandidateMatcher.MIN_ACCEPT_SCORE
            val firstRound = score >= CandidateMatcher.SCORE_LADDER.first()
            val ok = actualAccept == s.expectAccept

            if (s.expectAccept && actualAccept) tp++
            else if (!s.expectAccept && !actualAccept) tn++
            else if (!s.expectAccept && actualAccept) fp++
            else fn++

            lines.appendLine(
                String.format(
                    "%-5s %-6.2f %-6.2f %-7s %-6.3f %-6s %-8s %-8s %-6s %s",
                    s.id,
                    t,
                    a,
                    d?.let { String.format("%.2f", it) } ?: "N/A",
                    score,
                    if (firstRound) "★" else "-",
                    if (actualAccept) "ACCEPT" else "REJECT",
                    if (s.expectAccept) "ACCEPT" else "REJECT",
                    if (ok) "✓" else "✗",
                    s.reason,
                ),
            )
        }

        val total = samples.size
        lines.appendLine("-".repeat(150))
        lines.appendLine("Total=$total  TP=$tp  TN=$tn  FP=$fp  FN=$fn")
        lines.appendLine(
            "Misclassification = ($fp+$fn)/$total = " +
                String.format("%.1f%%", (fp + fn).toDouble() / total * 100),
        )
        lines.appendLine(
            if (fp + tn > 0) {
                "FPR = $fp/($fp+$tn) = " + String.format("%.1f%%", fp.toDouble() / (fp + tn) * 100)
            } else {
                "FPR = N/A（分母为 0）"
            },
        )
        lines.appendLine(
            if (fn + tp > 0) {
                "FNR = $fn/($fn+$tp) = " + String.format("%.1f%%", fn.toDouble() / (fn + tp) * 100)
            } else {
                "FNR = N/A（分母为 0）"
            },
        )
        lines.appendLine()
        lines.appendLine("误判明细：")
        for (s in samples) {
            val track = TrackInfo(title = s.qTitle, artist = s.qArtist, durationMs = s.qDurationMs)
            val cand = Candidate("audit", s.id, s.cTitle, s.cArtist, s.cDurationMs)
            val score = CandidateMatcher.score(track, cand)
            val actualAccept = score >= CandidateMatcher.MIN_ACCEPT_SCORE
            if (actualAccept != s.expectAccept) {
                lines.appendLine("  ${s.id}: 期望${if (s.expectAccept) "ACCEPT" else "REJECT"} " +
                    "实际${if (actualAccept) "ACCEPT" else "REJECT"} score=${"%.3f".format(score)} — ${s.reason}")
            }
        }
        lines.appendLine("=".repeat(150))

        val report = lines.toString()
        // 1) 打到 stdout（本地 --info 时可见）
        println(report)
        // 2) 同时落盘 —— CI 默认不显示 println，靠 artifact 取报表。
        //
        //    路径放在 build/ 下（Gradle 自己会清理，不会进 git）。
        //    写失败不应让测试失败：报表是诊断产物，不是测试目标。
        runCatching {
            val dir = java.io.File("build/audit-reports")
            dir.mkdirs()
            java.io.File(dir, "candidate-matcher-audit.txt").writeText(report, Charsets.UTF_8)
        }
    }

    /**
     * ⭐⭐ **核心疑点验证**：双方歌手都空 + 时长未知 → 是否得 1.0 并首轮命中。
     *
     * 这一条**是**允许断言的 —— 因为它描述的是"当前实现的确定行为"，
     * 不是"我们期望的行为"。审计要回答的正是"它到底怎么算"。
     *
     * 若这条断言失败，说明 ROUND8_AUDIT 的 B-3 算术有误，必须更新报告。
     */
    @Test
    fun bothArtistsEmptyAndDurationUnknownYieldsPerfectScore() {
        val track = TrackInfo(title = "晴天", artist = "", durationMs = 0)
        val cand = Candidate("audit", "x", "晴天", "", 0)

        val score = CandidateMatcher.score(track, cand)

        assertEquals(
            "当前实现：标题 1.0 × 0.6875 + 歌手 similarity(\"\",\"\")=1.0 × 0.3125 = 1.0",
            1.0,
            score,
            0.0001,
        )
        assertTrue(
            "因此它在**首轮**（阈值 1.00）就命中 —— 不是 ROUND8_AUDIT 引用的「第 5 轮」",
            score >= CandidateMatcher.SCORE_LADDER.first(),
        )
    }

    /**
     * ⭐ 包含关系下歌手分的实际取值（决定翻唱能否过线）。
     *
     * `similarity` 对包含关系给 `0.85 + 0.15×长度比`。这里钉死具体数字，
     * 供方案评审时算"如果把歌手权重提高/加条件，翻唱会不会被挡住"。
     */
    @Test
    fun containmentArtistSimilarityIsHigh() {
        // "周杰伦" 完全包含于 "周杰伦周杰伦"
        val s1 = TextMatch.similarity(
            TextMatch.normalize("周杰伦", isArtist = true),
            TextMatch.normalize("周杰伦周杰伦", isArtist = true),
        )
        assertTrue("包含关系应给 ≥0.85（当前实现）", s1 >= 0.85)

        // "周深" 与 "买辣椒也用券" 无包含关系，应接近 0
        val s2 = TextMatch.similarity(
            TextMatch.normalize("买辣椒也用券", isArtist = true),
            TextMatch.normalize("周深", isArtist = true),
        )
        assertTrue("完全不同的歌手应接近 0（当前实现 $s2）", s2 < 0.2)
    }

    /**
     * 时长档位的边界行为（决定"同名不同版本"能否被区分）。
     *
     * 这条也属于"记录现状"：`durationScore` 的台阶是 2/5/10 秒。
     * 11 秒就掉出整齐档，但因为有 `1 - diff/60` 的线性尾巴，
     * 11 秒仍得 0.82 —— 比 10 秒的 0.55 还高。**这是台阶不单调的地方**，
     * 很可能是一个真实缺陷（审计报告里会单独列出）。
     */
    @Test
    fun durationScoreHasNonMonotonicStep() {
        assertEquals("2s → 1.00", 1.0, TextMatch.durationScore(269_000, 271_000), 0.0001)
        assertEquals("5s → 0.85", 0.85, TextMatch.durationScore(269_000, 274_000), 0.0001)
        assertEquals("10s → 0.55", 0.55, TextMatch.durationScore(269_000, 279_000), 0.0001)

        // ⚠️ 11 秒落在 `else` 分支：1 - 11/60 = 0.8167 > 0.55
        val at11 = TextMatch.durationScore(269_000, 280_000)
        assertTrue(
            "非单调：11s(${"%.3f".format(at11)}) > 10s(0.55)。" +
                "这会让「差 11 秒」比「差 10 秒」得分更高 —— 明显违背设计意图",
            at11 > 0.55,
        )
    }
}