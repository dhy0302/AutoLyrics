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
import org.eu.dinghongyu.autolyrics.lyric.RawFormat
import org.eu.dinghongyu.autolyrics.lyric.RawLyric
import org.eu.dinghongyu.autolyrics.lyric.SearchOutcome
import org.eu.dinghongyu.autolyrics.util.Http
import org.json.JSONObject
import java.util.Base64

/**
 * QQ 音乐（内置源，v1.18.18 新增；v1.18.19 起支持逐字）。
 *
 * ## 两条通道
 *
 * 1. **逐字（首选）**：`crypt=1&qrc=1` 返回 3DES+zlib 加密的 QRC。
 *    解密由 [QqQrcCodec] 完成（忠实移植上游位运算 DES —— 不能用 Java 的
 *    `DESede`，因为上游 SBOX 有一格与标准 DES 不同，标准库解出来是乱码）。
 *    解出的 QRC XML 直接交给既有 `QrcParser`，**不新增格式解析**。
 * 2. **整行（回退）**：`crypt=0&qrc=0` 返回 base64 明文 LRC。
 *    逐字通道没走通时用它，至少保证「有歌词」。
 *
 * ## 风控
 *
 * QQ 匿名网关曾在 v1.6.0 因 IP 级限流被移除。本源放在默认顺序最末尾：
 * 失败即回退到其它源，不会拖垮主链路；失败一律报 `failed()`，
 * 绝不伪装成「没歌词」写进 3 天负缓存。
 */
object QQSource : LyricSource {

    override val id = "qq"
    override val displayName: String
        get() = tr("QQ 音乐", "QQ Music", "QQ 音樂")

    private const val SEARCH_URL = "https://c.y.qq.com/soso/fcgi-bin/search_for_qq_cp"
    private const val LYRIC_URL = "https://shu6.y.qq.com/cgi-bin/musicu.fcg"

    private val HEADERS = mapOf("Referer" to "https://y.qq.com/")

    private const val MAX_RESULTS = 10

    private val LYRIC_CONTENT = Regex("LyricContent\\s*=\\s*\"([^\"]*)\"")
    private val QRC_LINE = Regex("""^\[(\d+),(\d+)](.*)$""")
    private val WORD_TAG = Regex("""<[^>]*>""")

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
        // 先走逐字通道：crypt=1&qrc=1 返回 3DES+zlib 的 QRC
        val qrc = fetchQrc(candidate)
        if (qrc != null) return@withContext qrc

        // 逐字拿不到再退明文 LRC（crypt=0&qrc=0 → base64 LRC）
        fetchPlain(candidate)
    }

    /** QRC 逐字通道。返回 null 表示这条通道没走通，应继续回退。 */
    private suspend fun fetchQrc(candidate: Candidate): FetchOutcome? {
        val body = Http.postJsonOrNull(
            LYRIC_URL,
            buildPayload(candidate, crypt = 1, qrc = 1),
            HEADERS,
        ) ?: return null

        val data = runCatching {
            JSONObject(body).optJSONObject("req_0")?.optJSONObject("data")
        }.getOrNull() ?: return null

        val hex = data.optString("lyric")
        if (hex.isBlank()) return null

        // 解密失败 ⇒ 这条通道不可用，交给明文回退；不要误报「没歌词」
        val xml = QqQrcCodec.decryptHex(hex) ?: return null
        if (!xml.contains("LyricContent")) return null

        // v1.19.44：trans 解密后是**现成的 LRC**（`[mm:ss.xx]译文`），不是 QRC！
        // 之前一律塞进 qrcToLrc（只认 `[数字,数字]` 行），一行都匹配不上 →
        // 返回 null → 译文被静默丢弃。实测（scripts/qq_qrc_probe.py）：
        // Lemon 米津玄師 → trans 解密出 20+ 行中文 LRC，qrcToLrc 得 0 行。
        // 另注：中文歌接口根本不返回 trans（晴天实测），那是源头没有，不是 bug。
        val translation = data.optString("trans").takeIf { it.isNotBlank() }
            ?.let { QqQrcCodec.decryptHex(it) }
            ?.let(::normalizeTranslation)

        return FetchOutcome.of(
            RawLyric(
                main = xml,
                translation = translation,
                format = RawFormat.QRC,
            ),
        )
    }

    /** 明文 LRC 回退通道。 */
    private suspend fun fetchPlain(candidate: Candidate): FetchOutcome {
        val body = Http.postJsonOrNull(
            LYRIC_URL,
            buildPayload(candidate, crypt = 0, qrc = 0),
            HEADERS,
        ) ?: return FetchOutcome.failed()

        val lyric = try {
            val data = JSONObject(body).optJSONObject("req_0")?.optJSONObject("data")
                ?: return FetchOutcome.none()
            val encoded = data.optString("lyric")
            if (encoded.isBlank()) return FetchOutcome.none()
            String(Base64.getDecoder().decode(encoded), Charsets.UTF_8)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return FetchOutcome.failed()
        }
        // v1.19.44：明文通道的译文也是 base64 LRC，之前一直没取 —— 顺手补上
        val translation = try {
            val data = JSONObject(body).optJSONObject("req_0")?.optJSONObject("data")
            data?.optString("trans")?.takeIf { it.isNotBlank() }
                ?.let { String(Base64.getDecoder().decode(it), Charsets.UTF_8) }
                ?.let(::normalizeTranslation)
        } catch (_: Throwable) {
            null
        }
        return if (lyric.isBlank()) FetchOutcome.none()
        else FetchOutcome.of(RawLyric(lyric, translation))
    }

    /**
     * v1.19.44：译文字段按实际形态分流。
     *
     * 实测 QQ 的 trans 有两种形态：
     *  - 逐字请求下解密出来是**现成 LRC**（绝大多数情况，见 [fetchQrc] 注释）；
     *  - 含 `LyricContent` 的 QRC XML（防御性保留，万一某天变回来）。
     *
     * LRC 里开头几秒常有 `//` 占位行（QQ 表示“这里没词”），滤掉，
     * 否则第一句原文可能在 ±300ms 容差内配上一条「//」当译文。
     */
    private fun normalizeTranslation(decoded: String): String? {
        if (decoded.contains("LyricContent")) return qrcToLrc(decoded)
        val lines = decoded.replace("\r\n", "\n").lines()
            .filter { !PLACEHOLDER_LINE.matches(it.trim()) }
        val body = lines.joinToString("\n").trim()
        return body.ifBlank { null }
    }

    /** `[00:00.53]//` 这类占位行：时间戳后只有斜杠没有正文。 */
    private val PLACEHOLDER_LINE = Regex("""^(?:\[[^\]]*])+/*\s*$""")

    private fun buildPayload(candidate: Candidate, crypt: Int, qrc: Int): String {
        val intervalSec = (candidate.durationMs / 1000).coerceAtLeast(0L)
        return JSONObject().apply {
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
                    put("crypt", crypt)
                    put("qrc", qrc)
                    put("trans", 1)
                    put("roma", 0)
                    put("cv", 2111)
                    put("ct", 19)
                    put("lrc_t", if (crypt == 0) 1 else 0)
                    put("qrc_t", 0)
                    put("roma_t", 0)
                    put("trans_t", 0)
                    put("type", 0)
                    put("interval", intervalSec)
                })
            })
        }.toString()
    }

    /**
     * QRC 译文 → LRC 译文。
     *
     * 译文体和原文同构（`[行起,行长]<字起,字长,0>字`），
     * 而翻译索引只认 `[mm:ss.xx]文本`，所以这里取每行的纯文本重排一次。
     */
    private fun qrcToLrc(xml: String): String? {
        val content = LYRIC_CONTENT.find(xml)?.groupValues?.get(1) ?: xml
        val text = content
            .replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
            .replace("\\n", "\n")
        val sb = StringBuilder()
        text.replace("\r\n", "\n").lines().forEach { line ->
            val m = QRC_LINE.find(line.trim()) ?: return@forEach
            val start = m.groupValues[1].toLongOrNull() ?: return@forEach
            val plain = m.groupValues[3].replace(WORD_TAG, "").trim()
            if (plain.isEmpty()) return@forEach
            sb.append('[').append(fmt(start)).append(']').append(plain).append('\n')
        }
        return sb.toString().ifBlank { null }
    }

    private fun fmt(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val m = safe / 60_000
        val s = (safe % 60_000) / 1000
        val c = (safe % 1000) / 10
        return buildString {
            append(m.toString().padStart(2, '0')).append(':')
            append(s.toString().padStart(2, '0')).append('.')
            append(c.toString().padStart(2, '0'))
        }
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
