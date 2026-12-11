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

package org.eu.dinghongyu.autolyrics.lyric.source

import org.eu.dinghongyu.autolyrics.i18n.tr

import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.eu.dinghongyu.autolyrics.lyric.Candidate
import org.eu.dinghongyu.autolyrics.lyric.FetchOutcome
import org.eu.dinghongyu.autolyrics.lyric.LyricSource
import org.eu.dinghongyu.autolyrics.lyric.RawLyric
import org.eu.dinghongyu.autolyrics.lyric.SearchOutcome
import org.eu.dinghongyu.autolyrics.util.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lrclib（海外公开歌词库，无需登录）。
 *
 * 放在最后做兜底：在日本/海外网络下国内接口可能不通，它能保证「至少有词」。
 * 中文歌覆盖率低于 QQ / 网易。
 */
object LrclibSource : LyricSource {

    override val id = "lrclib"
    override val displayName: String
        get() = tr("Lrclib（海外兜底）", "Lrclib (overseas fallback)", "Lrclib（海外備援）")

    private const val MAX_RESULTS = 10

    private val HEADERS = mapOf(
        "User-Agent" to Http.UA_BOT,
        "Accept" to "application/json",
    )

    /**
     * v1.12.7：异常不再吞成空列表。
     *
     * 旧版 `getOrNull(...) ?: return emptyList()` 把「请求失败」与
     * 「库里没有」混成同一个结果 —— 熄屏切歌时断网会被上层当成
     * 「没歌词」写进负缓存（3 天），亮屏后一直显示「没找到歌词」。
     */
    override suspend fun search(track: TrackInfo): SearchOutcome = withContext(Dispatchers.IO) {
        // 1) 精确接口：歌名 + 歌手 + 时长全对上才返回，命中即最可信
        val durationSec = (track.durationMs / 1000).coerceAtLeast(0)
        val exactUrl = "https://lrclib.net/api/get?track_name=${Http.enc(track.title)}" +
                "&artist_name=${Http.enc(track.artist)}&duration=$durationSec"
        val exactBody = Http.getOrNull(exactUrl, HEADERS)
        if (exactBody != null) {
            parseOne(exactBody)?.let { return@withContext SearchOutcome.of(listOf(it)) }
        }

        // 2) 退化为模糊搜索
        val keyword = if (track.artist.isBlank()) track.title else "${track.title} ${track.artist}"
        val body = Http.getOrNull("https://lrclib.net/api/search?q=${Http.enc(keyword)}", HEADERS)
        // 两个接口都没打通 ⇒ 请求问题，不是「库里没有」
        if (exactBody == null && body == null) return@withContext SearchOutcome.failed()
        if (body == null) return@withContext SearchOutcome.empty()
        return@withContext try {
            val arr = JSONArray(body)
            val out = ArrayList<Candidate>()
            for (i in 0 until minOf(arr.length(), MAX_RESULTS)) {
                parseOne(arr.optJSONObject(i)?.toString() ?: continue)?.let { out += it }
            }
            SearchOutcome.of(out)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // 有响应但解析不了（结构变了 / 返回了 HTML）⇒ 没查成
            SearchOutcome.failed()
        }
    }

    /**
     * 搜索结果里通常已带歌词正文，直接复用可省一次请求；
     * 没有则按id 再取一次。
     *
     * v1.18.0：改返回 [FetchOutcome]。旧实现的 `?: return null` 把
     * 「请求失败/解析失败」与「这首确实没歌词」混成同一个 null，
     * 上层会写负缓存。lrclib 是海外兜底源，风控相对少，
     * 但同样的坑留着迟早复发。
     */
    override suspend fun fetch(candidate: Candidate): FetchOutcome {
        candidate.extra["synced"]?.takeIf { it.isNotBlank() }?.let { return FetchOutcome.of(RawLyric(it)) }
        candidate.extra["plain"]?.takeIf { it.isNotBlank() }?.let { return FetchOutcome.of(RawLyric(it)) }

        val body = Http.getOrNull("https://lrclib.net/api/get/${candidate.id}", HEADERS)
            ?: return FetchOutcome.failed()
        val jo = runCatching { JSONObject(body) }.getOrNull()
            ?: return FetchOutcome.failed()
        val synced = jo.optString("syncedLyrics")
        val plain = jo.optString("plainLyrics")
        return when {
            synced.isNotBlank() -> FetchOutcome.of(RawLyric(synced))
            plain.isNotBlank() -> FetchOutcome.of(RawLyric(plain))
            else -> FetchOutcome.none()
        }
    }

    private fun parseOne(json: String): Candidate? {
        if (json.isBlank()) return null
        val jo = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val rawId = jo.optLong("id", -1L).takeIf { it > 0 }?.toString()
            ?: jo.optString("id").takeIf { it.isNotBlank() }
            ?: return null
        return Candidate(
            sourceId = id,
            id = rawId,
            title = jo.optString("trackName"),
            artist = jo.optString("artistName"),
            durationMs = (jo.optDouble("duration", 0.0) * 1000).toLong(),
            album = jo.optString("albumName"),
            extra = mapOf(
                "synced" to jo.optString("syncedLyrics"),
                "plain" to jo.optString("plainLyrics"),
            ),
        )
    }
}
