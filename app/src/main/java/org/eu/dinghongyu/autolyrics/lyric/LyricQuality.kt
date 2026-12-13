/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.eu.dinghongyu.autolyrics.data.Lyric
import org.eu.dinghongyu.autolyrics.data.isPlainTextFallback

/**
 * 歌词质量判定（第十二轮任务六，从 `LyricRepository` 抽出）。
 *
 * ## 为什么抽出来
 *
 * 这组判据决定了两件**影响很大的事**：
 *
 * 1. 取到的结果算不算"有歌词"
 * 2. 结果要不要写进 30 天磁盘缓存
 *
 * 判错任一条都会产生用户可见的错误，而且**很难回溯** ——
 * 一旦把占位歌词写进正缓存，这首歌会连续 30 天显示"暂无歌词"。
 *
 * 它们原本是 `LyricRepository` 的 `private fun`，只能通过整个取词流程间接验证。
 * 抽成纯函数后可以逐条覆盖边界。
 *
 * ## "占位"与"降级"是两件不同的事
 *
 * | 类别 | 定义 | 能否返回给用户 | 能否进正缓存 |
 * | --- | --- | --- | --- |
 * | 占位 | 没有内容（空 / 「暂无歌词」） | ❌ | ❌ |
 * | 纯文本降级 | 有文字但没有时间轴 | ✅（好过空白） | ❌（会锁死 30 天） |
 * | 正常 | 有时间轴 | ✅ | ✅ |
 *
 * 三者混为一谈就会出现"能看但不能滚"的结果被缓存成正常结果。
 */
object LyricQuality {

    /**
     * 低于这个行数时才去检查内容标记。
     *
     * 取 2：一行可能是占位文案（"暂无歌词"），两行以上基本就是真歌词了。
     * 先看行数再扫文本，避免对正常长歌词做无谓的字符串匹配。
     */
    private const val MIN_VALID_LINES = 2

    /**
     * 是否是**占位结果**（没有任何可用内容）。
     *
     * 判据顺序（有讲究，不能调换）：
     * 1. 有 `plainText` → 有内容 → **不是**占位
     *    （但也不等于"能滚"，见 [isPlainTextFallback]）
     * 2. 行数为 0 → 占位
     * 3. 行数少且首行含占位标记 → 占位
     *
     * 第 1 条必须最先：某些源会把整首歌词塞进 `plainText` 而不给时间轴，
     * 那种结果行数为 0，若先判空就会把有内容的歌词误判成占位、直接丢掉。
     */
    fun isPlaceholder(lyric: Lyric): Boolean {
        // 有纯文本 ⇒ 有内容 ⇒ 不是占位（但不等于"命中"，见 isPlainTextFallback）
        if (!lyric.plainText.isNullOrBlank()) return false
        if (lyric.lines.isEmpty()) return true
        if (lyric.lines.size < MIN_VALID_LINES) {
            val raw = lyric.lines.firstOrNull()?.text.orEmpty()
            // ⚠️ v1.21.0：英文标记必须**忽略大小写**匹配。
            //
            // 修复前是 `txt.contains("instrumental")`，而各源实际写法是
            // `Instrumental` / `INSTRUMENTAL` / `Instrumental Music` ——
            // 一个都不命中，于是「纯音乐」类占位被当成真歌词缓存 30 天。
            //
            // 这是本次单元测试抓到的真实缺陷（不是测试写错）：
            // 中文标记没有大小写概念所以一直正常，英文标记一直漏判。
            val txt = raw.lowercase()
            // 这是内容识别标记（歌词正文里就写「暂无歌词」），不是界面文案
            return txt.contains("暂无歌词") || txt.contains("纯音乐") ||  // I18N_DATA
                txt.contains("instrumental")
        }
        return false
    }

    /**
     * 是否是**纯文本降级**（有文字但无时间轴）。
     *
     * 与 [isPlaceholder] 的差别：这类结果**可以**作为最后的降级返回
     * （用户至少能看到歌词文字），但**不能**进 30 天时间轴正缓存
     * —— 否则这首歌会被锁在"不能滚"的状态整整 30 天。
     */
    fun isPlainTextFallback(lyric: Lyric): Boolean = lyric.isPlainTextFallback()

    /**
     * 某个结果是否**允许写入时间轴正缓存**。
     *
     * 三条规则：
     * 1. 网络失败 → **不写**（失败不是"这首歌没有歌词"的证据，
     *    写进去会锁死 3 天负缓存）
     * 2. 结果为空（`lyric == null`）→ 允许写**负缓存**
     *    （"确实查过、确实没有"，这是有效信息）
     * 3. 纯文本降级 → **不写**（见上）
     */
    fun shouldCacheToTimelineSlot(result: LyricResult): Boolean {
        if (result.networkFailed) return false
        val lyric = result.lyric ?: return true   // 空结果 → 负缓存
        return !isPlainTextFallback(lyric)
    }
}