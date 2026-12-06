/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric.source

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
import org.json.JSONObject
import java.util.Base64

/**
 * QQ 音乐（内置源，v1.18.18 新增）。
 *
 * ## 为什么不照搬上游插件的 QRC 解密
 *
 * 上游脚本走 `crypt=1&qrc=1`，拿到的是 3DES + zlib 加密的 QRC，
 * 解密要移植一整套位运算 DES 表格。本项目**不做这件事**：
 * 那是以高复杂度换逐字歌词，而接口一变就会静默失效。
 *
 * 实测公开网关在 `crypt=0&qrc=0` 下返回 **base64 的明文 LRC**，
 * 解码后是标准 `[mm:ss.xx]text`，直接喂给既有 `LyricParser`。
 * 所以本源产出整行歌词（不逐字），定位为兜底源。
 *
 * ## 风控
 *
 * QQ 匿名网关曾在 v1.6.0 因 IP 级限流被移除。本源放在默认顺序最末尾：
 * 失败即回退到其它源，不会拖垮主链路；失败一律报 `failed()`，
 * 绝不伪装成「没歌词」写进 3 天负缓存。
 */
object QQSource : LyricSource {

    override val id = "qq"
    override val displayName = "QQ 音乐"

    private const val SEARCH_URL = "https://c.y.qq.com/soso/fcgi-bin/search_for_qq_cp"
    private const val LYRIC_URL = "https://shu6.y.qq.com/cgi-bin/musicu.fcg"

    private val HEADERS = mapOf("Referer" to "https://y.qq.com/")

    private const val MAX_RESULTS = 10

    override suspend fun search(track: TrackInfo): SearchOutcome = withContext(Dispatchers.IO) {
        val keyword = listOf(track.title.trim(), track.artist.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" ")
        if (keyword.isEmpty()) return@withContext SearchOutcome.empty()

        val url = SEARCH_URL + "?format=json&aggr=1&w=${Http.enc(keyword)}&p=1&n=$MAX_RESULTS"
        val body = Http.getOrNull(url, HEADERS)
            ?: return@withContext SearchOutcome.failed()

        val out = try {
            val root = parseJsonp(body) ?: return@withContext SearchOutcome.failed()
            val arr = root.optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list")
                ?: return@withContext SearchOutcome.failed()
            val list = ArrayList<Candidate>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val songId = o.optString("songid").ifBlank { o.optString("songId") }
                val title = o.optString("songname").trim()
                if (songId.isEmpty() || title.isEmpty()) continue
                val singers = ArrayList<String>()
                o.optJSONArray("singer")?.let { sa ->
                    for (j in 0 until sa.length()) {
                        sa.optJSONObject(j)?.optString("name")?.takeIf { it.isNotBlank() }?.let { singers += it }
                    }
                }
                list += Candidate(
                    sourceId = id,
                    id = songId,
                    title = title,
                    artist = singers.joinToString("/"),
                    album = o.optJSONObject("album")?.optString("name")?.trim() ?: "",
                    durationMs = runCatching { o.optLong("interval") * 1000L }.getOrDefault(0L),
                )
            }
            list
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return@withContext SearchOutcome.failed()
        }
        SearchOutcome.of(out)
    }

    override suspend fun fetch(candidate: Candidate): FetchOutcome = withContext(Dispatchers.IO) {
        val intervalSec = (candidate.durationMs / 1000).coerceAtLeast(0L)
        val payload = JSONObject().apply {
            put("comm", JSONObject().apply {
                put("ct", "19")
                put("cv", "1873")
                put("uin", "0")
            })
            put("req_0", JSONObject().apply {
                put("module", "music.musichallSong.PlayLyricInfo")
                put("method", "GetPlayLyricInfo")
                put("param", JSONObject().apply {
                    put("songID", runCatching { candidate.id.toLong() }.getOrDefault(0L))
                    put("songName", b64(candidate.title))
                    put("albumName", b64(candidate.album))
                    put("singerName", b64(candidate.artist))
                    // 明文 LRC：这是不引入 3DES 的关键
                    put("crypt", 0)
                    put("qrc", 0)
                    put("trans", 0)
                    put("roma", 0)
                    put("cv", 2111)
                    put("ct", 19)
                    put("lrc_t", 1)
                    put("qrc_t", 0)
                    put("roma_t", 0)
                    put("trans_t", 0)
                    put("type", 0)
                    put("interval", intervalSec)
                })
            })
        }.toString()

        val body = Http.postJsonOrNull(LYRIC_URL, payload, HEADERS)
            ?: return@withContext FetchOutcome.failed()

        val lyric = try {
            val root = JSONObject(body)
            val data = root.optJSONObject("req_0")?.optJSONObject("data")
                ?: return@withContext FetchOutcome.none()
            val encoded = data.optString("lyric")
            if (encoded.isBlank()) return@withContext FetchOutcome.none()
            String(Base64.getDecoder().decode(encoded), Charsets.UTF_8)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // 若上游哪天改回只给加密 QRC，这里会解码失败 —— 报「没查成」而不是「没歌词」
            return@withContext FetchOutcome.failed()
        }
        if (lyric.isBlank()) FetchOutcome.none() else FetchOutcome.of(RawLyric(lyric))
    }

    /** 搜索接口有时套 `callback(...)`，有时直接是 JSON。 */
    private fun parseJsonp(text: String): JSONObject? {
        val raw = text.trim()
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull()
    }

    private fun b64(text: String): String =
        Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))
}
