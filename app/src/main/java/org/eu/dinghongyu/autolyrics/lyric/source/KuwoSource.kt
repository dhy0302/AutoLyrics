/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric.source

import org.eu.dinghongyu.autolyrics.i18n.tr

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.eu.dinghongyu.autolyrics.lyric.Candidate
import org.eu.dinghongyu.autolyrics.lyric.FetchOutcome
import org.eu.dinghongyu.autolyrics.lyric.LyricSource
import org.eu.dinghongyu.autolyrics.lyric.RawLyric
import org.eu.dinghongyu.autolyrics.lyric.SearchOutcome
import org.eu.dinghongyu.autolyrics.util.Http
import org.json.JSONArray
import org.json.JSONObject

/**
 * 酷我音乐（内置源，v1.18.18 新增）。
 *
 * ## 为什么走移动端明文接口
 *
 * 酷我的 `newlyric.kuwo.cn/newlyric.lrc` 返回的是加密载荷
 * （rid 做 XOR+base64，响应 deflate+base64+XOR+GB18030）。
 * 本项目**不照搬上游脚本的解密实现** —— 那套 DES 表格移植到 Kotlin
 * 风险高、且接口一变就失效。
 *
 * 改用公开移动端接口 `m.kuwo.cn/newh5/singles/songinfoandlrc`：
 * 返回 standard JSON，`data.lrclist` 里是 `[time, lineLyric]` 明文逐行歌词。
 * 代价是**没有逐字时间**（逐字只在加密通道里），所以这里产出整行 LRC，
 * 与 Lrclib 同一档，定位为兜底源。
 *
 * ## 失败语义
 *
 * 与其余内置源一致：网络/解析异常走 `failed()`，绝不返回空列表伪装成
 * 「没歌词」，否则会被写进 3 天负缓存（见 LyricSource 的说明）。
 */
object KuwoSource : LyricSource {

    override val id = "kuwo"
    override val displayName: String
        get() = tr("酷我音乐", "Kuwo Music", "酷我音樂")

    private const val SEARCH_URL = "https://search.kuwo.cn/r.s"
    private const val LYRIC_URL = "https://m.kuwo.cn/newh5/singles/songinfoandlrc"

    private val HEADERS = mapOf(
        "Accept" to "application/json",
        "Referer" to "https://www.kuwo.cn/",
    )

    private const val MAX_RESULTS = 10

    override suspend fun search(track: TrackInfo): SearchOutcome = withContext(Dispatchers.IO) {
        val keyword = listOf(track.title.trim(), track.artist.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        if (keyword.isEmpty()) return@withContext SearchOutcome.empty()

        val url = SEARCH_URL + "?" +
            "all=${Http.enc(keyword)}" +
            "&ft=music&rformat=json&encoding=utf8" +
            "&vipver=MUSIC_9.4.0.0_W1&pcjson=1" +
            "&rn=$MAX_RESULTS&pn=0"

        val body = Http.getOrNull(url, HEADERS)
            ?: return@withContext SearchOutcome.failed()

        val out = try {
            parseSearchCandidates(body)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // 有响应但结构变了（例如接口改回单引号伪 JSON）⇒ 没查成
            return@withContext SearchOutcome.failed()
        }
        SearchOutcome.of(out)
    }

    /**
     * 把 `search.kuwo.cn/r.s` 的 `abslist` 解成候选；结构异常抛错，由 [search] 判为失败。
     *
     * ⚠️ `DURATION` 是**秒**（例如夜曲 226 = 3 分 46 秒），必须乘 1000 才符合
     * [Candidate.durationMs] 的毫秒口径（与 QQ 的 `interval`、酷狗的 `Duration` 一致）。
     * 漏乘时酷我候选时长恒为 0~几百毫秒：调试页显示「时长 0s」、时长打分 20% 恒丢、
     * 别名护栏的双边时长判定因差值远超 2 秒而一律拒掉酷我候选。
     */
    internal fun parseSearchCandidates(body: String): List<Candidate> {
        val arr = JSONObject(body).optJSONArray("abslist") ?: error("missing abslist")
        val list = ArrayList<Candidate>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            // DC_TARGETID 与 MUSICRID 都出现过；只取数字，歌词接口要纯数字 id
            val rawId = o.optString("DC_TARGETID").ifBlank { o.optString("MUSICRID") }
            val musicId = rawId.filter { it.isDigit() }
            val title = o.optString("SONGNAME").ifBlank { o.optString("NAME") }.trim()
            if (musicId.isEmpty() || title.isEmpty()) continue
            list += Candidate(
                sourceId = id,
                id = musicId,
                title = title,
                artist = o.optString("ARTIST").replace('&', '/').trim(),
                album = o.optString("ALBUM").trim(),
                durationMs = runCatching { o.optLong("DURATION", 0L) * 1000L }.getOrDefault(0L),
            )
        }
        return list
    }

    override suspend fun fetch(candidate: Candidate): FetchOutcome = withContext(Dispatchers.IO) {
        // 先走加密通道：它带逐字时间
        val encrypted = KuwoLyricCodec.fetchEncrypted(candidate.id)
        if (encrypted != null && encrypted.isNotBlank()) {
            val raw = KuwoLyricCodec.toRawLyric(encrypted)
            if (raw.main.isNotBlank()) return@withContext FetchOutcome.of(raw)
        }
        // 加密通道没走通或没有可用内容 ⇒ 回退移动端明文（整行）
        fetchPlain(candidate)
    }

    /**
     * 移动端明文接口：`data.lrclist` 是逐行 JSON，没有逐字。
     *
     * 它是兜底，只有加密通道拿不到东西时才走这里 ——
     * 例如部分歌曲在加密通道里确实没有歌词（纯音乐、无版权）。
     */
    private suspend fun fetchPlain(candidate: Candidate): FetchOutcome {
        val body = Http.getOrNull("$LYRIC_URL?musicId=${candidate.id}", HEADERS)
            ?: return FetchOutcome.failed()

        val lyric = try {
            val root = JSONObject(body)
            val arr = root.optJSONObject("data")?.optJSONArray("lrclist")
                ?: return FetchOutcome.none()
            buildLrc(arr)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return FetchOutcome.failed()
        }
        return if (lyric.isBlank()) FetchOutcome.none() else FetchOutcome.of(RawLyric(lyric))
    }

    /**
     * `lrclist` 的每一项是 `{"time":"秒.小数", "lineLyric":"歌词文本"}`。
     *
     * 拼成标准 LRC 文本交给既有 `LyricParser`，不引入新格式 ——
     * 这样缓存、偏移、译文合并全部复用。
     */
    private fun buildLrc(arr: JSONArray): String {
        val sb = StringBuilder()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val seconds = runCatching { o.optString("time").toDouble() }.getOrDefault(-1.0)
            val text = stripTags(o.optString("lineLyric").ifBlank { o.optString("lyric") }).trim()
            if (seconds < 0 || text.isEmpty()) continue
            sb.append('[').append(formatTime((seconds * 1000).toLong())).append(']')
                .append(text).append('\n')
        }
        return sb.toString()
    }

    /** 酷我部分行带 `[00:12.34]` 或 `<xx:xx>` 内联时间，LRC 解析器只认行首标签。 */
    private fun stripTags(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            if (text[i] == '<') {
                val end = text.indexOf('>', i + 1)
                if (end >= 0) {
                    i = end + 1
                    continue
                }
            }
            if (text[i] == '[') {
                val end = text.indexOf(']', i + 1)
                if (end >= 0 && end - i <= 12) {
                    i = end + 1
                    continue
                }
            }
            sb.append(text[i])
            i++
        }
        return sb.toString()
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
}
