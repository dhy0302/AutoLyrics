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

package org.eu.dinghongyu.autolyrics.lyric

import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.eu.dinghongyu.autolyrics.util.SettingsStore
import org.eu.dinghongyu.autolyrics.util.TextMatch

/**
 * v1.15.0：歌手别名表。
 *
 * ## 要解决的问题
 *
 * 同一个歌手在不同平台的元数据里名字不同，用播报名去搜会扑空：
 * ```
 * 周兴哲  网易云=周兴哲    酷狗=Eric周兴哲     Lrclib=周兴哲
 * 福禄寿  网易云=福禄寿    酷狗=福禄寿FloruitShow
 * ```
 * 能不能搜到，取决于「哪一家的写法恰好和播报方一致」——纯属运气。
 *
 * ## 关键纪律：别名只用于「搜候选」，不用于「认定同一人」
 *
 * 这是整个机制最容易写错的地方。
 *
 * `[LyricRepository.score]` 永远拿**播报原名**与候选的歌手名比对，
 * 别名**不直接参与打分**。别名只是「让同一个歌手多几种写法去搜」，
 * 搜回来的东西仍由原有的相似度逻辑验证。
 *
 * v1.20.4（方案 B）：加了一条**受限例外**（[CandidateMatcher.aliasGuardMatches]）——
 * 仅当候选由该别名变体召回、候选歌手与别名吻合、歌名 ≥0.99、时长差 ≤2 秒
 * （或两边都未知）时，才把该候选的歌手项抬到 0.95。并不取消上面的纪律：
 * 别名填错时，仍要同时碰巧撞上同名同时长的歌才可能误认。
 *
 * 为什么不省这个事：别名可能填错。若让别名也参与「认定」，
 * 一次错误映射（如误把「周杰伦」映射到「周杰倫」以外的东西）
 * 就会让**别的歌手的候选**被判为同一个人。
 * **拿错歌词远比取不到歌词糟糕** —— 用户看到的是词跟唱的对不上，
 * 而「没找到歌词」至少是诚实的失败。
 *
 * ## 内置表为什么刻意保守
 *
 * 只有经过实测、确认「不加就真的搜不到」的条目才收录。
 * 错一条比空着更糟：用户看到内置值会默认它是对的，
 * 反而不会自己去填正确的那个。
 *
 * 用户表优先于内置表（见 [aliasesFor]），所以内置填错了用户能覆盖。
 */
object ArtistAliases {

    /**
     * 内置别名表（播报名 → 该歌手在其他平台的写法）。
     *
     * 键用**归一化后**的形式（见 [keyOf]），不是原样歌名 ——
     * 查表前必须先归一化，否则大小写/全角/繁简差异会让查找直接落空。
     */
    private val BUILT_IN_RAW: Map<String, List<String>> = mapOf(
        // 酷狗把周兴哲标成「Eric周兴哲」，实测：只搜「周兴哲」在酷狗扑空
        "周兴哲" to listOf("Eric周兴哲"),
        // 酷狗把福禄寿标成「福禄寿FloruitShow」，实测同上
        "福禄寿" to listOf("福禄寿FloruitShow"),
    )

    /** v1.20.5：由 [BUILT_IN_RAW] 派生，查表键统一走 [keyOf]，不再维护两份硬编码。 */
    private val BUILT_IN: Map<String, List<String>> =
        BUILT_IN_RAW.mapKeys { keyOf(it.key) }

    /**
     * 查表键：归一化后的播报歌手名。
     *
     * 必须与 [LyricRepository.searchVariants] 用同一个 [TextMatch.normalize]，
     * 否则「表里有、查不到」。
     */
    private fun keyOf(artist: String): String = TextMatch.normalize(artist, isArtist = true)

    /**
     * v1.20.5：一个「别名命中」结果。
     *
     * @property alias 用于打分护栏核对的别名（用户填的/内置的原始别名，已 trim）。
     * @property artist 用于检索的**替换后歌手串**：
     *   - 整串命中：等于 alias（v1.15.0 起的行为）；
     *   - 多艺人逐段命中：只替换命中的那一段，其余歌手与分隔符保留，
     *     如「周兴哲/张三」→「Eric周兴哲/张三」。
     */
    internal data class AliasVariant(val alias: String, val artist: String)

    /**
     * v1.20.5：多艺人 / feat. 的分隔符。
     *
     * 覆盖 `[、,，/&]` 与 `feat.` / `feat` / `featuring`（大小写不敏感）。
     * 不把空格当分隔符：英文名（Jay Chou）本身带空格；也不拆单独的 `with`
     * （乐队名 With Confidence 之类会被误拆）。
     *
     * 注意：`\bfeat(?:uring)?\b\.?` 中 \b 必须在 `feat` 后、可选点前判 ——
     * 若写成 `feat\.?\b`，「.」与后面的空格都是非单词字符，\b 不成立。
     */
    private val ARTIST_SEP = Regex(
        """\s*(?:[/、,，&]|\bfeat(?:uring)?\b\.?)\s*""",
        RegexOption.IGNORE_CASE,
    )

    /** 一个拆分出的歌手段：raw 为去首尾空白后的文本，范围用于原位替换。 */
    private data class ArtistPart(val raw: String, val start: Int, val endExclusive: Int)

    private fun artistParts(artist: String): List<ArtistPart> {
        val out = ArrayList<ArtistPart>()
        var cursor = 0
        fun addRange(from: Int, to: Int) {
            var s = from
            var e = to
            while (s < e && artist[s].isWhitespace()) s++
            while (e > s && artist[e - 1].isWhitespace()) e--
            if (e > s) out += ArtistPart(artist.substring(s, e), s, e)
        }
        for (m in ARTIST_SEP.findAll(artist)) {
            addRange(cursor, m.range.first)
            cursor = m.range.last + 1
        }
        addRange(cursor, artist.length)
        return out
    }

    /**
     * v1.20.5：把多艺人歌手串拆成各段（原样、未归一化）。
     *
     * 单艺人返回 1 个元素；全空白返回空列表。供 [CandidateMatcher.aliasGuardMatches]
     * 判断「候选歌手的任一段与别名吻合」。
     */
    internal fun artistSegments(artist: String): List<String> =
        artistParts(artist).map { it.raw }

    /** 查某张表（整串 key）的全部别名：用户表在前、内置表在后。 */
    private fun lookupAliases(key: String, userAliases: Map<String, List<String>>): List<String> {
        if (key.isBlank()) return emptyList()
        val out = ArrayList<String>()
        val direct = userAliases[key]
        if (direct != null) {
            out += direct
        } else if (userAliases.isNotEmpty()) {
            // v1.20.5：兼容旧版归一化存下的用户键（如含「·」未折叠的旧键，
            // 或手改 settings.json 的未归一化键）——按现行 keyOf 重比一次。
            for ((k, v) in userAliases) {
                if (k != key && keyOf(k) == key) out += v
            }
        }
        out += BUILT_IN[key].orEmpty()
        return out
    }

    /**
     * v1.20.5：把 [artist] 解析成别名命中列表。
     *
     * 1. **整串**查表（v1.15.0 行为不变）：别名替换整个歌手串，`artist == alias`。
     * 2. 若拆出多段，逐段查表：命中某段只替换该段，其余歌手与分隔符保留；
     *    `alias` 仍是该段的别名，用于护栏核对。
     *
     * 顺序：整串优先，其次按段在原文中的出现顺序；同一段的多个别名保持
     * 用户在前、内置在后。按 `(alias, artist)` 去重；替换后与原名相同的条目剔除。
     */
    internal fun variantsWithAlias(
        artist: String,
        userAliases: Map<String, List<String>>,
    ): List<AliasVariant> {
        if (artist.isBlank()) return emptyList()
        val out = LinkedHashSet<AliasVariant>()
        fun add(aliasRaw: String, replaced: String) {
            val a = aliasRaw.trim()
            if (a.isNotEmpty() && replaced != artist) out += AliasVariant(a, replaced)
        }
        // 1) 整串命中
        for (alias in lookupAliases(keyOf(artist), userAliases)) {
            add(alias, alias.trim())
        }
        // 2) 多艺人逐段命中（单段时跳过，避免与整串重复）
        val parts = artistParts(artist)
        if (parts.size > 1) {
            // 同一段名出现多次（「周兴哲/周兴哲」）只按第一次替换，避免同一别名生成
            // 多条只差位置的重复变体。
            val seenSegments = HashSet<String>()
            for (part in parts) {
                if (!seenSegments.add(part.raw)) continue
                val key = keyOf(part.raw)
                for (alias in lookupAliases(key, userAliases)) {
                    val a = alias.trim()
                    if (a.isEmpty()) continue
                    val replaced = artist.substring(0, part.start) + a + artist.substring(part.endExclusive)
                    add(a, replaced)
                }
            }
        }
        return out.toList()
    }

    /**
     * 取某个播报歌手的全部别名（用户 + 内置，取并集，用户在前）。
     *
     * v1.20.5：支持多艺人 / feat. 的逐段查找，返回值是命中的别名串
     * （不含替换后的歌手串；检索变体请用 [variantsWithAlias]）。
     *
     * ## 为什么不按「用户覆盖内置」处理
     *
     * 一开始想的是「两边都有同一个播报名时以用户为准」，
     * 实测下来那个语义有害：内置表里的「Eric周兴哲」是我们**确实观察到**
     * 存在的写法，用户未必知道它的存在。丢掉它等于让功能退化回今天的样子。
     *
     * 反过来，用户填的也绝不该丢——他可能知道我们没收录的第三个平台。
     * 所以取并集：用户填的排在前面（那是用户最确定的），
     * 内置的补在后面。重复的用 [LinkedHashSet] 去重。
     *
     * ## 去重
     *
     * 三层：
     *  - 剔除原名本身（它本来就是检索词之一，重复只会多发一次请求）
     *  - 剔除空白项（用户很容易在逗号前后留下空格）
     *  - 整体去重（用户可能把内置的别名又填了一遍）
     */
    fun aliasesFor(artist: String): List<String> =
        aliasesFor(artist, SettingsStore.current().artistAliases)

    internal fun aliasesFor(
        artist: String,
        userAliases: Map<String, List<String>>,
    ): List<String> =
        variantsWithAlias(artist, userAliases).map { it.alias }.distinct()

    /**
     * 内置表的只读快照，供设置页展示。
     *
     * 返回归一化前的原始写法（便于用户看懂），
     * 所以这里反查回显示用的键。
     */
    fun builtInForDisplay(): Map<String, List<String>> = BUILT_IN_RAW

    /*
     * v1.19.192：`hasAlias(artist)` 已删除。
     *
     * 它等价于 `aliasesFor(artist).isNotEmpty()`，全仓库零调用。
     * 调用方（`LyricRepository` 生成检索变体那条路）直接遍历
     * `aliasesFor()` 的结果 —— 拿到空列表自然就不生成变体，
     * 不需要先问一句"有没有"。
     *
     * ⚠️ `LyricRepository` 的注释里曾引用这个函数（说是 O(1) 查表、
     * 不遍历整张表），那处引用已一并清理。别照着注释去找一个不存在的函数。
     */

    /**
     * 生成用于检索的 TrackInfo 变体：把 [track] 的歌手替换为 [artist]。
     *
     * v1.20.5：参数是 [variantsWithAlias] 产出的 `hit.artist` —— 整串命中时
     * 是别名本身；多艺人逐段命中时是「只替换命中段」后的歌手串。
     *
     * 保留原歌名与时长 —— 别名只解决「歌手名写法不同」，
     * 歌名/时长对不上是另一个问题，不该在这里混进来。
     */
    fun variantOf(track: TrackInfo, artist: String): TrackInfo =
        track.copy(artist = artist)
}
