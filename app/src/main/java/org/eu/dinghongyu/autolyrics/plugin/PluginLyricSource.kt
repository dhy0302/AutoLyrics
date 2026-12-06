/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.eu.dinghongyu.autolyrics.lyric.Candidate
import org.eu.dinghongyu.autolyrics.lyric.FetchOutcome
import org.eu.dinghongyu.autolyrics.lyric.LyricSource
import org.eu.dinghongyu.autolyrics.lyric.RawFormat
import org.eu.dinghongyu.autolyrics.lyric.RawLyric
import org.eu.dinghongyu.autolyrics.lyric.SearchOutcome
import org.json.JSONArray
import org.json.JSONObject

/**
 * 把一个已安装的插件包装成普通的 [LyricSource]。
 *
 * ## 为什么中间要绕回文本
 *
 * 插件给的是**结构化**歌词：每行 `[起始, 结束, 内容]`，内容要么是字符串
 * （整行），要么是 `[字起, 字止, 文字]` 的数组（逐字）。
 * 本可以绕过解析器直接构造 `Lyric`，但那要动三处：`FetchOutcome` 加字段、
 * `LyricRepository` 两个取词分支、以及磁盘缓存的序列化 —— 缓存存的是**文本**，
 * 结构化结果没法原样落盘，等于插件源天生不带缓存。
 *
 * 而项目本来就有 YRC 解析器，它的格式恰好是这个形状：
 * 每行一个 JSON，`t` 是行起始，`c` 里每个字的 `t` 是**时长**。
 * 于是把结构化载荷写成 YRC 文本，下游解析、缓存、偏移、去重全部照旧，
 * 核心代码一行不用改。
 *
 * 代价是一次序列化 + 一次解析。相比一次网络往返，这点开销可以忽略。
 *
 * ## 失败必须说「没查成」
 *
 * 脚本报错、超时、返回结构异常，一律走 `failed()`，**绝不能**返回空结果。
 * 否则上层会把「插件崩了」记成「这首歌没有歌词」并写进 3 天负缓存，
 * 用户点重取也救不回来 —— 这是 v1.12.7 已经踩过一次的坑。
 */
class PluginLyricSource(
    private val plugin: InstalledPlugin,
    /** 用户在设置页覆盖过的配置项；空表示全用 manifest 默认值。 */
    private val userConfig: Map<String, String> = emptyMap(),
) : LyricSource {

    override val id: String = plugin.id

    override val displayName: String =
        I18n.resolveRef(plugin, plugin.manifest.name).ifBlank { plugin.id }

    /** 搜索只取候选，拿不到候选就没有后续，所以用较短的上限。 */
    private val searchTimeoutMs = 15_000L

    /** 取词可能要连拉两次详情（先结构化、再补 TTML），给宽一点。 */
    private val fetchTimeoutMs = 20_000L

    override suspend fun search(track: TrackInfo): SearchOutcome = withContext(Dispatchers.IO) {
        if (track.isBlank()) return@withContext SearchOutcome.empty()

        val request = JSONObject().apply {
            put("keyword", joinKeyword(track))
            put("title", track.title)
            put("artist", track.artist)
            put("page", 1)
            // 候选太多没有意义：上层按标题/艺术家打分挑最优，
            // 而我们每多要一首，LrcShare 这类插件就多打一次详情请求。
            put("pageSize", SEARCH_PAGE_SIZE)
            put("separator", "/")
            put("config", JSONObject(searchConfig()))
        }

        val raw = try {
            PluginRuntime.call(plugin, "searchSongs", request.toString(), searchTimeoutMs)
        } catch (_: PluginRuntimeException) {
            return@withContext SearchOutcome.failed()
        }

        val songs = runCatching { JSONArray(raw) }.getOrNull()
            ?: return@withContext SearchOutcome.failed()

        val list = ArrayList<Candidate>(songs.length())
        for (i in 0 until songs.length()) {
            val o = songs.optJSONObject(i) ?: continue
            val songId = o.optString("id").trim()
            val title = o.optString("title").trim()
            if (songId.isEmpty() || title.isEmpty()) continue
            list += Candidate(
                sourceId = id,
                id = songId,
                title = title,
                artist = o.optString("artist").trim(),
                durationMs = o.optLong("duration", 0L),
                album = o.optString("album").trim(),
                // 整个 song 对象原样带回去：取词阶段要把它当作 request.song 还给插件，
                // 里面还有 fields / internal 这些我们不该解释的私有状态。
                extra = mapOf(EXTRA_SONG to o.toString()),
            )
        }
        SearchOutcome.of(list)
    }

    override suspend fun fetch(candidate: Candidate): FetchOutcome = withContext(Dispatchers.IO) {
        val songJson = candidate.extra[EXTRA_SONG]
            ?: return@withContext FetchOutcome.failed()

        val song = runCatching { JSONObject(songJson) }.getOrNull()
            ?: return@withContext FetchOutcome.failed()

        val request = JSONObject().apply {
            put("song", song)
            put("page", 1)
            put("pageSize", SEARCH_PAGE_SIZE)
            put("config", JSONObject(configMap()))
        }

        val raw = try {
            PluginRuntime.call(plugin, "getLyrics", request.toString(), fetchTimeoutMs)
        } catch (_: PluginRuntimeException) {
            return@withContext FetchOutcome.failed()
        }

        val arr = runCatching { JSONArray(raw) }.getOrNull()
            ?: return@withContext FetchOutcome.failed()

        // 插件按「一首歌一个结果」返回数组；取第一个真能解析出时间轴的。
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val raw2 = runCatching { PluginLyricCodec.toRawLyric(obj) }.getOrNull()
            if (raw2 != null && raw2.main.isNotBlank()) {
                return@withContext FetchOutcome.of(raw2)
            }
        }
        // 脚本跑完了，只是这首歌没有可用歌词 —— 这是「确实没有」，不是「没查成」
        FetchOutcome.none()
    }

    /** `标题 艺术家`；艺术家缺失时只给标题，免得留个尾随空格。 */
    private fun joinKeyword(track: TrackInfo): String =
        listOf(track.title.trim(), track.artist.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" ")

    /**
     * 搜索阶段关掉详情补全。
     *
     * 插件在**取词**时才需要那些元数据；搜索阶段上层只用标题/艺术家打分，
     * 每多补一首就多一次 HTTP 往返（默认候选 5 首 = 5 次）。
     * 上游自己在封面搜索里也是这么做的（"只需摘要，跳过详情补全"）。
     */
    private fun searchConfig(): Map<String, String> =
        configMap() + mapOf("enrich" to "false")

    private fun configMap(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        plugin.manifest.configFields.forEach { field ->
            out[field.key] = userConfig[field.key] ?: field.defaultValue
        }
        out.putAll(userConfig)
        return out
    }

    companion object {
        /** 搜索时带回来的 song 对象在 [Candidate.extra] 里的键。 */
        const val EXTRA_SONG = "pluginSong"

        private const val SEARCH_PAGE_SIZE = 5
    }
}

/**
 * 插件歌词载荷 → 可直接喂给现有解析器的文本。
 *
 * 单独拎出来是为了能脱离安卓设备做单元测试：这是整条链路里
 * 唯一「纯数据变换」的环节，也最容易在时间单位、字段名上出错。
 */
object PluginLyricCodec {

    /**
     * @param payload 插件 `getLyrics` 返回数组里的一项
     * @return 可直接解析的 [RawLyric]；结构不认识时返回只有空文本的结果
     */
    fun toRawLyric(payload: JSONObject): RawLyric {
        val original = payload.optJSONArray("original")
            ?: return RawLyric(main = "")

        val lines = ArrayList<PayloadLine>(original.length())
        for (i in 0 until original.length()) {
            val item = original.optJSONArray(i) ?: continue
            val start = item.optLong(0, -1L)
            if (start < 0) continue
            val end = item.optLong(1, -1L)
            when (val body = item.opt(2)) {
                is String -> if (body.isNotEmpty()) {
                    lines += PayloadLine(start, end, body, emptyList())
                }
                is JSONArray -> {
                    val words = readWords(body)
                    if (words.isNotEmpty()) {
                        lines += PayloadLine(start, end, words.joinToString("") { it.text }, words)
                    }
                }
                else -> Unit
            }
        }
        if (lines.isEmpty()) return RawLyric(main = "")

        lines.sortBy { it.startMs }
        val translation = toLrc(payload.optJSONArray("translated"))
        val endMs = lines.maxOf { if (it.endMs > it.startMs) it.endMs else it.startMs }
        val durationMs = endMs.coerceAtLeast(0L)

        return if (lines.any { it.words.isNotEmpty() }) {
            RawLyric(
                main = toYrc(lines),
                translation = translation,
                format = RawFormat.YRC,
                durationMs = durationMs,
            )
        } else {
            RawLyric(
                main = toLrcFromLines(lines),
                translation = translation,
                format = RawFormat.LRC,
                durationMs = durationMs,
            )
        }
    }

    /** 一行歌词；[words] 非空表示逐字。 */
    private class PayloadLine(
        val startMs: Long,
        val endMs: Long,
        val text: String,
        val words: List<WordSpan>,
    )

    /** 一个字的时间片。用具名类而不是 Triple：解构写法在本项目里被禁（见 check_kotlin.py）。 */
    private class WordSpan(val startMs: Long, val endMs: Long, val text: String)

    private fun readWords(arr: JSONArray): List<WordSpan> {
        val out = ArrayList<WordSpan>(arr.length())
        for (i in 0 until arr.length()) {
            val w = arr.optJSONArray(i) ?: continue
            val start = w.optLong(0, -1L)
            val end = w.optLong(1, -1L)
            val text = w.optString(2)
            if (start < 0 || text.isEmpty()) continue
            out += WordSpan(start, end, text)
        }
        return out
    }

    /**
     * 逐字行序列化成 YRC。
     *
     * YRC 里字的 `t` 是**时长**，解析器从行首一路累加还原绝对位置。
     * 所以这里不能直接写 `结束 - 起始`：插件给的字之间可能有停顿，
     * 累加会把停顿丢掉，越往后越偏。
     * 改成「用下一个字的起点减本字起点」，停顿就并进了本字的持续时间内 ——
     * 视觉上就是上一个字一直亮到下一个字开口，这正是卡拉 OK 的常见行为，
     * 而绝对位置分毫不差。
     */
    private fun toYrc(lines: List<PayloadLine>): String {
        val sb = StringBuilder(lines.size * 64)
        lines.forEach { line ->
            val words = if (line.words.isNotEmpty()) {
                line.words
            } else {
                // 整行当一个字，混在逐字歌词里也不至于丢内容
                val end = if (line.endMs > line.startMs) line.endMs else line.startMs + 1000
                listOf(WordSpan(line.startMs, end, line.text))
            }
            sb.append("{\"t\":").append(line.startMs).append(",\"c\":[")
            words.forEachIndexed { index, word ->
                val nextStart = words.getOrNull(index + 1)?.startMs ?: word.endMs
                val duration = (nextStart - word.startMs).coerceAtLeast(0L)
                if (index > 0) sb.append(',')
                sb.append("{\"t\":").append(duration).append(",\"c\":\"")
                    .append(escape(word.text)).append("\"}")
            }
            sb.append("]}\n")
        }
        return sb.toString()
    }

    private fun toLrcFromLines(lines: List<PayloadLine>): String {
        val sb = StringBuilder(lines.size * 32)
        lines.forEach { line ->
            sb.append('[').append(formatTime(line.startMs)).append(']')
                .append(line.text).append('\n')
        }
        return sb.toString()
    }

    /** 插件给的译文是 `[起始, 结束, 文字]`，转成解析器认识的 LRC。 */
    private fun toLrc(translated: JSONArray?): String? {
        if (translated == null) return null
        val sb = StringBuilder()
        for (i in 0 until translated.length()) {
            val item = translated.optJSONArray(i) ?: continue
            val start = item.optLong(0, -1L)
            val text = item.optString(2)
            if (start < 0 || text.isEmpty()) continue
            sb.append('[').append(formatTime(start)).append(']').append(text).append('\n')
        }
        return sb.toString().ifBlank { null }
    }

    /** `[mm:ss.xx]`，与 LRC 惯例一致。 */
    private fun formatTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val minutes = safe / 60_000
        val seconds = (safe % 60_000) / 1000
        val centis = (safe % 1000) / 10
        return buildString {
            append(minutes.toString().padStart(2, '0')).append(':')
            append(seconds.toString().padStart(2, '0')).append('.')
            append(centis.toString().padStart(2, '0'))
        }
    }

    private fun escape(text: String): String {
        val sb = StringBuilder(text.length + 8)
        text.forEach { ch ->
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> Unit
                else -> if (ch < ' ') sb.append(' ') else sb.append(ch)
            }
        }
        return sb.toString()
    }
}
