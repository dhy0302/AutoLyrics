/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 *
 * 部分歌词格式的解析流程参考了以下开源项目（详见 BUILD.md 的调研记录）：
 *   - lyswhut/lx-music-desktop (Apache-2.0)
 *   - Robotxm/ESLyric-LyricsSource (GPL-3.0)
 *   - jsososo/QQMusicApi (GPL-3.0)
 */

package org.eu.dinghongyu.autolyrics.util

/** 标题/艺人归一化 + 相似度打分，用于跨源匹配。 */
object TextMatch {

    /** 标题里常见的噪音后缀：remaster / live / official audio … */
    private val SUFFIX = Regex(
        """(?i)[\s\-_、,，\.]*(remaster(ed)?(\s*\d*)?|re-?master(ed)?|live(\s+(at|from|in)\b.*)?|""" +
                """official\s*(audio|video|music\s*video|mv|lyric\s*video)|explicit|mono|stereo|""" +
                """\d{4}\s*remaster|deluxe(\s*edition)?|version|ver\.?|radio\s*edit|single(\s*version)?|""" +
                """bonus\s*track|cover(\s*version)?|instrumental|acoustic(\s*version)?|remix|""" +
                """feat\.?.*|with\s+.*)\s*$"""
    )

    /**
     * v1.20.5：Unicode 标点 / 符号 / 分隔符统一折叠为空格。
     *
     * 旧写法 `[\p{Punct}\p{Space}]` 在 JVM/Android 默认识别的是 **ASCII** POSIX 类：
     * 中间点 `·`、破折号 `—`、书名号《》等 Unicode 标点不会被折叠 ——
     * 「F·I·R」与「F.I.R」归一化结果不同，别名 key 与相似度都会受影响。
     * 改用 Unicode 一般类别：P（标点）、S（符号）、Z（分隔）+ 空白字符。
     * 旧的 ASCII 标点与符号（含 + = $ 等属于 S 类的）照旧折叠。
     */
    private val PUNCT = Regex("[\\p{P}\\p{S}\\p{Z}\\s]+")

    /**
     * 括号补充说明：(Live版) 【现场】 [feat. xxx] (From "xxx")。
     *
     * v1.12.1：原来写在 [normalize] 函数体里（`t.replace(Regex(...), " ")`），
     * 每次调用都要**重新编译一遍Pattern**。
     * normalize 每首歌每源约被调 240 次（多候选取词比对），
     * 一次几百个字符的正则重新编译不是小数目。
     *
     * 与上面 SUFFIX / PUNCT 保持一致，提到 object 顶层做单例。
     */
    private val BRACKETED = Regex("[（(\\[【][^）)\\]】]*[）)\\]】]")

    /**
     * 归一化：小写、去括号补充、去 feat、去版本后缀、去标点、全角转半角。
     * [isArtist] 为真时不去版本后缀（歌手名里不该被误伤）。
     */
    fun normalize(s: String, isArtist: Boolean = false): String {
        var t = s.lowercase().trim()
        // 统一字形：繁体折叠成简体（Spotify 繁体元数据 vs 国内源的简体收录）
        t = ChineseConverter.toSimplified(t)
        // 去掉括号内的补充说明：(Live版) 【现场】 [feat. xxx] (From "xxx")
        t = t.replace(BRACKETED, " ")
        t = t.replace("（", " ").replace("）", " ")
        // ⚠️ 顺序有讲究（v1.19.56 修）：
        //
        // 原实现先用 `replace("feat.", " ")` 把 feat 标记替换成空格，
        // 然后才跑 SUFFIX。问题在于 SUFFIX 里的 `feat\.?.*` 要靠**匹配到
        // feat 本身**才能把后面那一整段歌手名一起吃掉；先 replace 掉之后
        // 就只剩「 somebody」这种裸文本，SUFFIX 无从下手 ——
        // 结果是 "Shape of You feat. Somebody" 归一化成 "shape of you somebody"，
        // 与 "Shape of You" 不相等，跨源匹配直接漏掉这首歌
        // （用户表现为「明明有歌词却搜不到」）。
        //
        // 正确做法：SUFFIX 先行（它内部已有 feat 分支），replace 只作为
        // 「SUFFIX 没覆盖到」时的兜底，且必须在 SUFFIX 之后。
        if (!isArtist) t = t.replace(SUFFIX, " ")
        t = t.replace("feat.", " ").replace("featuring", " ")
        t = foldToHalfWidth(t)
        return PUNCT.replace(t, " ").trim()
    }

    /** 中文场景下常见的全角字符转半角，避免「歌　名」与「歌 名」被判为不同。 */
    private fun foldToHalfWidth(s: String): String = s.map { c ->
        val code = c.code
        when {
            code in 0xFF01..0xFF5E -> (code - 0xFEE0).toChar()
            code == 0x3000.toInt() -> ' '
            else -> c
        }
    }.joinToString("")

    /**
     * 0~1 的相似度。中文按字比较同样有效（没有空格分词，退化为逐字）。
     * 取「编辑距离相似度」与「token 重合度」的较大值：
     * 前者抗语序变化，后者抗长标题稀释。
     */
    fun similarity(aRaw: String, bRaw: String): Double {
        val a = aRaw.trim()
        val b = bRaw.trim()
        if (a.isEmpty() && b.isEmpty()) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        if (a.contains(b) || b.contains(a)) {
            val ratio = minOf(a.length, b.length).toDouble() / maxOf(a.length, b.length).toDouble()
            return 0.85 + 0.15 * ratio
        }

        val lev = 1.0 - levenshtein(a, b).toDouble() / maxOf(a.length, b.length).toDouble()

        val ta = a.split(" ").filter { it.isNotBlank() }.toSet()
        val tb = b.split(" ").filter { it.isNotBlank() }.toSet()
        val inter = if (ta.isEmpty() || tb.isEmpty()) 0.0
        else ta.intersect(tb).size.toDouble() / minOf(ta.size, tb.size).toDouble()

        return maxOf(lev, inter * 0.9).coerceIn(0.0, 1.0)
    }

    private fun levenshtein(a: String, b: String): Int {
        // 超长串直接放弃精确计算，避免异常歌词把主线程拖死
        if (a.length > 200 || b.length > 200) return maxOf(a.length, b.length)
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val tmp = prev
            prev = cur
            cur = tmp
        }
        return prev[b.length]
    }

    /** 时长一致度。完全对不上是很强的排除信号（同名不同版本的歌）。 */
    fun durationScore(a: Long, b: Long): Double {
        if (a <= 0 || b <= 0) return 0.5
        val diff = kotlin.math.abs(a - b) / 1000.0
        return when {
            diff <= 2 -> 1.0
            diff <= 5 -> 0.85
            diff <= 10 -> 0.55
            else -> (1.0 - diff / 60.0).coerceAtLeast(0.0)
        }
    }
}
