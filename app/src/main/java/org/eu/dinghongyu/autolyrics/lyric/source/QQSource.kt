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
 * QQ 匿名网关曾在 v1.6.0 因 IP 级限流被移除。本源**现在排在默认顺序首位**
 *（`SettingsStore.DEFAULT_ORDER`，v1.18.18 接回时定的），不是最末。
 *
 * 那样安全的原因在于回退链的语义：它**不是「按顺序逐个试」**，而是
 * 「所有启用的源各检索一次，再走八档递降阈值，取全局最高分，同分才比顺序」
 *（见 `LyricRepository.SCORE_LADDER`）。所以本源失败不会挡住其它源 ——
 * 它们在同一轮里照常贡献候选。
 *
 * 失败一律报 `failed()`，绝不伪装成「没歌词」写进 3 天负缓存。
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

    /**
     * 取词：先试逐字通道，再退明文通道。
     *
     * ## ⭐ v1.20.2（第八轮 P0）：双通道的**语义合并**
     *
     * 修复前：
     * ```kotlin
     * val qrc = fetchQrc(candidate)      // 返回 FetchOutcome?（null 表示"没走通"）
     * if (qrc != null) return qrc
     * fetchPlain(candidate)              // ← 明文结果**完全覆盖** qrc 的失败信号
     * ```
     *
     * `fetchQrc` 内部 5 处 `return null`，把**五件不同的事**抹成同一个 `null`：
     * 网络失败、JSON 结构异常、确实没有 QRC、解密失败、解密内容不是 QRC。
     *
     * 后果：QRC 通道被风控（应重试、不写负缓存）+ 明文通道恰好返回 none →
     * 上层结论是"确实没有歌词" → **写 3 天负缓存** → 三天内不再试逐字通道。
     * 用户看到的是"这首歌的逐字没了，而且怎么重取都没用"。
     *
     * ## 现在的合并规则
     *
     * | QRC | 明文 | 结果 |
     * | --- | --- | --- |
     * | 成功 | 不执行 | 成功 |
     * | failed | 成功 | **成功**（降级生效） |
     * | none | 成功 | **成功** |
     * | failed | none | **failed**（不写负缓存，可重试） |
     * | none | none | none |
     * | failed/none | failed | failed |
     *
     * 也就是：**任何通道拿到歌词就算成功；全部确认没有才算 none；
     * 没有成功且至少一个 failed 就算 failed。**
     *
     * 这与 `LyricSource` 里 `FetchOutcome` 的契约一致 ——
     * "失败 ≠ 没找到"，两件事在类型层面本就该分开。
     */
    override suspend fun fetch(candidate: Candidate): FetchOutcome = withContext(Dispatchers.IO) {
        // 先走逐字通道：crypt=1&qrc=1 返回 3DES+zlib 的 QRC
        val qrc = fetchQrc(candidate)

        // QRC 成功 → 不必再发明文请求（省一次网络）
        if (qrc.lyric != null) return@withContext qrc

        // QRC 确认没有或失败 → 都退明文（失败时也值得试，明文通道可能仍可用）
        val plain = fetchPlain(candidate)

        mergeDualChannel(qrc, plain)
    }

    /**
     * QRC 逐字通道。
     *
     * ## 返回 `FetchOutcome`（不再是 nullable）—— v1.20.2 的关键改动
     *
     * 每个原本 `return null` 的分支都按**真实语义**重新归类，逐条说明：
     *
     * | 分支 | 旧行为 | 新语义 | 理由 |
     * | --- | --- | --- | --- |
     * | `postJsonOrNull` = null | `null` | **failed** | 网络/HTTP 失败，属"没查成" |
     * | JSON 解析失败 | `null` | **failed** | 响应结构异常（风控页、接口变更） |
     * | `hex.isBlank()` | `null` | **none** | 请求成功且该字段为空 = 这首歌确实没有逐字歌词 |
     * | `decryptHex` = null | `null` | **failed** | 解密失败 → 可能是密钥/算法变化或被拦截，**不可断言没有** |
     * | 不含 `LyricContent` | `null` | **failed** | 解密出的内容不是预期格式，属"没查成"而非"没有" |
     *
     * ⚠️ 第 3 条是唯一该报 `none` 的：字段为空是服务端的**明确答复**，
     * 而其余四条都是"我们没成功拿到并用上数据"。
     *
     * 误把 failed 写成 none 会让用户被负缓存锁死三天；
     * 误把 none 写成 failed 只会多一次重试。**两种错误的代价不对称**，
     * 所以除了 `hex.isBlank()` 之外一律保守报 failed。
     */
    private suspend fun fetchQrc(candidate: Candidate): FetchOutcome {
        val body = Http.postJsonOrNull(
            LYRIC_URL,
            buildPayload(candidate, crypt = 1, qrc = 1),
            HEADERS,
        ) ?: return FetchOutcome.failed()   // 网络/HTTP 失败

        // ⚠️ 不用 `runCatching{}.getOrNull()`：它会**吞掉 CancellationException**。
        // 协程被取消时本该向上传播，被吞掉就变成"网络失败"——取消语义丢失，
        // 且上层会把这次取消当成可重试的失败。
        val data = try {
            JSONObject(body).optJSONObject("req_0")?.optJSONObject("data")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        } ?: return FetchOutcome.failed()   // 响应结构异常

        val hex = data.optString("lyric")
        // ⭐ 唯一该报 none 的分支：请求成功、字段为空 ⇒ 这首歌确实没有逐字
        if (hex.isBlank()) return FetchOutcome.none()

        // 解密失败 ⇒ 通道不可用（可能密钥变更/被拦截），交给明文回退；
        // 但**不能**记成"没歌词"，否则负缓存会把用户锁死。
        val xml = QqQrcCodec.decryptHex(hex) ?: return FetchOutcome.failed()
        // 解密出了内容但不是 QRC 结构：格式变了或被替换，仍属"没查成"
        if (!xml.contains("LyricContent")) return FetchOutcome.failed()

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

    /**
     * 合并两条取词通道的结果（**纯函数**，v1.20.2 抽取）。
     *
     * 抽出来是为了**可测**：`QQSource` 是 object、`Http` 也是 object，
     * 没有注入点。而合并语义恰恰是最需要被钉死的部分 ——
     * 修复前正是这里把"逐字通道被风控"变成了"这首歌没有歌词"。
     *
     * 生产代码（[fetch]）调的就是这个函数，测试也调它 —— **同一份逻辑**。
     *
     * ## 真值表
     *
     * | qrc | plain | 返回 |
     * | --- | --- | --- |
     * | 有歌词 | 任意 | **qrc**（成功） |
     * | 无 | 有歌词 | **plain**（成功，降级生效） |
     * | 无 + failed | 无 | **failed** |
     * | 无 | 无 + failed | **failed** |
     * | 无 + failed | 无 + failed | **failed** |
     * | 无（none） | 无（none） | **none** |
     *
     * 注意第一行：qrc 有歌词时**完全不看** plain —— 调用方也不会去取 plain
     *（见 [fetch]，省一次网络请求）。这个重载形态让函数在两种调用方式下都正确。
     */
    internal fun mergeDualChannel(qrc: FetchOutcome, plain: FetchOutcome): FetchOutcome {
        // 任一通道拿到歌词 → 成功
        qrc.lyric?.let { return FetchOutcome.of(it) }
        plain.lyric?.let { return FetchOutcome.of(it) }

        // 都没歌词：只要有一个"没查成"，就不能断言"确实没有"
        return if (qrc.failed || plain.failed) FetchOutcome.failed() else FetchOutcome.none()
    }

    /**
     * 明文 LRC 回退通道。
     *
     * ## ⭐ v1.20.5（第九轮 P1-2）：失败语义与 [fetchQrc] **对齐**
     *
     * 修复前：
     *
     * ```kotlin
     * val data = JSONObject(body).optJSONObject("req_0")?.optJSONObject("data")
     *     ?: return FetchOutcome.none()      // ← 结构异常被判成「确实没有歌词」
     * val encoded = data.optString("lyric")
     * if (encoded.isBlank()) return FetchOutcome.none()
     * ```
     *
     * `fetchQrc` 对同类结构异常报 `failed`，这里却报 `none` ——
     * **同一个源的两条通道用了两套语义**。
     *
     * 后果：接口结构变化（`req_0` 改名、`data` 变成别的类型）会被记成
     * "这首歌没有歌词" → 写负缓存 → 用户三天内看不到这首歌的歌词，
     * 而真实原因是我们的解析过时了。
     *
     * ## 现在的判据
     *
     * | 情况 | 结论 | 理由 |
     * | --- | --- | --- |
     * | HTTP 失败 | `failed` | 没查成 |
     * | JSON 解析失败 | `failed` | 响应不是 JSON |
     * | **缺 `req_0` 或 `data`** | **`failed`** | 结构异常，**不能**当成"没有" |
     * | `req_0.code` 非 0 且无 lyric | `none` | 服务端明确拒绝/无内容 |
     * | `lyric` 字段为空字符串 | `none` | **唯一**该报 none：服务端明确答复无歌词 |
     * | Base64 解码失败 | `failed` | 载荷损坏，不可断言没有 |
     * | 解出来全是空白 | `none` | 内容确实为空 |
     *
     * ⚠️ 与 `fetchQrc` 唯一的有意差异：QRC 通道多一个"解密失败 → failed"，
     * 这里多一个"Base64 失败 → failed"。两者都是"我们没成功拿到数据"。
     */
    /**
     * 解析明文通道的响应体（**纯函数**，v1.20.5）。
     *
     * 抽出来是为了让那 10 种样本可测：`QQSource` 是 object、`Http` 也是 object，
     * 端到端测必须打真实网络。而这里要钉死的恰恰是**结构判据**。
     *
     * 生产代码（[fetchPlain]）调的就是这个函数，测试也调它 —— 同一份逻辑。
     *
     * ## 判据（与 KDoc 里的表一致）
     *
     * - body 不是 JSON → `failed`
     * - 缺 `req_0` / `data` → `failed`
     * - `lyric` 为空 → `none`
     * - Base64 无效 → `failed`
     * - 解出空白 → `none`
     * - 正常 → `of(...)`（译文失败降级为 null，不影响主歌词）
     *
     * ⚠️ 本函数**不抛异常**（除了 CancellationException 会透传，
     * 但这里没有 suspend 调用，实际不会发生）。调用方只需看返回值。
     */
    internal fun parsePlainBody(body: String): FetchOutcome {
        val data: JSONObject
        try {
            data = JSONObject(body).optJSONObject("req_0")?.optJSONObject("data")
                // 缺 req_0 或 data ⇒ 结构异常，不是"没有歌词"
                ?: return FetchOutcome.failed()
        } catch (_: Throwable) {
            return FetchOutcome.failed()
        }

        val encoded = data.optString("lyric")
        if (encoded.isBlank()) return FetchOutcome.none()

        val lyric = try {
            String(Base64.getDecoder().decode(encoded), Charsets.UTF_8)
        } catch (_: Throwable) {
            return FetchOutcome.failed()
        }

        if (lyric.isBlank()) return FetchOutcome.none()

        // 译文是可选增强：解不出来只是少译文，主歌词仍然可用
        val translation = try {
            data.optString("trans").takeIf { it.isNotBlank() }
                ?.let { String(Base64.getDecoder().decode(it), Charsets.UTF_8) }
                ?.let(::normalizeTranslation)
        } catch (_: Throwable) {
            null
        }

        return FetchOutcome.of(RawLyric(lyric, translation))
    }

    private suspend fun fetchPlain(candidate: Candidate): FetchOutcome {
        val body = Http.postJsonOrNull(
            LYRIC_URL,
            buildPayload(candidate, crypt = 0, qrc = 0),
            HEADERS,
        ) ?: return FetchOutcome.failed()

        return parsePlainBody(body)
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
