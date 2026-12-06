/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric.source

import org.eu.dinghongyu.autolyrics.lyric.RawFormat
import org.eu.dinghongyu.autolyrics.lyric.RawLyric
import org.eu.dinghongyu.autolyrics.util.Http
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.Base64
import java.util.zip.Inflater

/**
 * 酷我加密歌词通道的解码与逐字解析。
 *
 * ## 接口形态
 *
 * `newlyric.kuwo.cn/newlyric.lrc?<params>`，POST 空 body：
 *  1. 参数是 `rid` 明文串按 `"yeelion"` 做 XOR 后 base64；
 *  2. 响应是「文本头 + CRLFCRLF + 二进制」，
 *     头必须是 `tp=content`，否则说明被拒（返回 HTML 或空）；
 *  3. 二进制部分：zlib 解压 → 得到 base64 文本 → 解码 → 再 XOR → GB18030。
 *
 * ## 逐字换算
 *
 * 解密后的文本长这样：
 * ```
 * [kuwo:1120]
 * [00:12.34]<0,300>一<300,320>群<620,280>嗜血的蚂蚁
 * ```
 * `<p1,p2>` 不是时间，要按 `[kuwo:xxx]`（**八进制**）换算：
 * - `first = xxx / 10`，`second = xxx % 10`
 * - 字起点 = 行起点 + |(p1 + p2) / (first * 2)|
 * - 字时长 = |(p1 - p2) / (second * 2)|
 *
 * 换算完写成 KRC 文本（`[行起,行长]<字起,字长,0>字`），
 * 交给既有 `KrcParser`，缓存与逐字染色全部复用。
 */
object KuwoLyricCodec {

    private const val LYRIC_URL = "https://newlyric.kuwo.cn/newlyric.lrc"

    /** 上游固定常量，等价 ASCII "yeelion"。 */
    private val KEY = intArrayOf(121, 101, 101, 108, 105, 111, 110)

    private val TAG_LINE = Regex("""^\[([A-Za-z]+):([^\]]*)]$""")
    private val TIME_LINE = Regex("""^\[(\d{2}):(\d{2})\.(\d{2,3})](.*)$""")
    private val WORD = Regex("""<(-?\d+),(-?\d+)>([^<]*)""")
    private val KUWO_SCALE = Regex("""\[kuwo:(\d+)]""")
    private val ANY_TAG = Regex("""<[^>]*>""")
    private val CHINESE = Regex("""[\u4E00-\u9FA5]""")

    /**
     * 取加密通道的明文歌词；失败返回 null。
     *
     * 返回 null 的含义是**这条通道没走通**，调用方应回退移动端明文接口，
     * 而不是当作「这首歌没有歌词」。
     */
    suspend fun fetchEncrypted(musicId: String): String? {
        val params = buildParams(musicId)
        val url = "$LYRIC_URL?${Http.enc(params)}"
        val bytes = Http.postBytesOrNull(
            url,
            mapOf(
                "Accept" to "*/*",
                "Referer" to "https://www.kuwo.cn/",
            ),
        ) ?: return null
        if (bytes.size < 30) return null

        // 头部必须是 tp=content，否则是被拒的响应
        val head = String(bytes, 0, minOf(10, bytes.size), Charsets.US_ASCII)
        if (!head.equals("tp=content", ignoreCase = true)) return null

        var headerEnd = -1
        for (j in 0 until bytes.size - 3) {
            if (bytes[j] == 13.toByte() && bytes[j + 1] == 10.toByte() &&
                bytes[j + 2] == 13.toByte() && bytes[j + 3] == 10.toByte()
            ) {
                headerEnd = j + 4
                break
            }
        }
        if (headerEnd < 0) return null

        val inflated = runCatching { inflate(bytes.copyOfRange(headerEnd, bytes.size)) }
            .getOrNull() ?: return null
        if (inflated.isEmpty()) return null

        val base64Text = String(inflated, Charsets.US_ASCII).trim()
        val payload = runCatching {
            Base64.getMimeDecoder().decode(base64Text)
        }.getOrNull() ?: return null

        val plain = ByteArray(payload.size)
        for (k in payload.indices) {
            plain[k] = (payload[k].toInt() xor KEY[k % KEY.size]).toByte()
        }
        return runCatching { String(plain, Charset.forName("GB18030")) }.getOrNull()
    }

    /** `rid` 明文按 `"yeelion"` XOR 再 base64。 */
    private fun buildParams(musicId: String): String {
        val plain = "user=12345,web,web,web&requester=localhost&req=1" +
            "&rid=MUSIC_$musicId&lrcx=1"
        val bytes = ByteArray(plain.length) { i ->
            ((plain[i].code and 0xFF) xor KEY[i % KEY.size]).toByte()
        }
        return Base64.getEncoder().encodeToString(bytes)
    }

    /**
     * 明文歌词 → [RawLyric]。
     *
     * 有逐字标签时产出 KRC 文本（`RawFormat.KRC`），否则退化为 LRC。
     * 译文行是上游特有的 `<0,0>` 开头且含中文，单独收集成 LRC 译文。
     */
    fun toRawLyric(text: String): RawLyric {
        val scale = parseScale(text)
        val originals = ArrayList<KuwoLine>()
        val translations = ArrayList<Pair<Long, String>>()

        text.replace("\r\n", "\n").replace('\r', '\n').lines().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach
            if (TAG_LINE.matches(line)) return@forEach

            val m = TIME_LINE.find(line) ?: return@forEach
            val minutes = m.groupValues[1].toLongOrNull() ?: return@forEach
            val seconds = m.groupValues[2].toLongOrNull() ?: return@forEach
            val fraction = m.groupValues[3]
            val millis = if (fraction.length == 2) fraction.toLong() * 10 else fraction.toLong()
            val start = minutes * 60_000 + seconds * 1_000 + millis
            val content = m.groupValues[4]
            val plain = ANY_TAG.replace(content, "").trim()
            if (plain.isEmpty()) return@forEach

            // 译文行：<0,0> 开头且含中文
            if (content.startsWith("<0,0>") && CHINESE.containsMatchIn(content)) {
                translations += start to plain
                return@forEach
            }

            val words = ArrayList<KuwoWord>()
            WORD.findAll(content).forEach { w ->
                val p1 = w.groupValues[1].toLongOrNull() ?: return@forEach
                val p2 = w.groupValues[2].toLongOrNull() ?: return@forEach
                val body = w.groupValues[3]
                if (body.isEmpty()) return@forEach
                val ws = start + kotlin.math.abs((p1 + p2) / (scale.first * 2))
                var we = ws + kotlin.math.abs((p1 - p2) / (scale.second * 2))
                if (we <= ws) we = ws + 80
                words += KuwoWord(ws, we, body)
            }
            originals += KuwoLine(start, plain, words)
        }

        if (originals.isEmpty()) return RawLyric(main = "")

        originals.sortBy { it.start }
        val translation = if (translations.isEmpty()) {
            null
        } else {
            buildString {
                translations.sortedBy { it.first }.forEach {
                    append('[').append(formatTime(it.first)).append(']').append(it.second).append('\n')
                }
            }.ifBlank { null }
        }

        val hasWords = originals.any { it.words.isNotEmpty() }
        val endMs = originals.maxOf { line ->
            if (line.words.isNotEmpty()) line.words.maxOf { it.endMs } else line.start + 3000
        }

        return if (hasWords) {
            RawLyric(
                main = toKrc(originals),
                translation = translation,
                format = RawFormat.KRC,
                durationMs = endMs.coerceAtLeast(0L),
            )
        } else {
            RawLyric(
                main = toLrc(originals),
                translation = translation,
                format = RawFormat.LRC,
                durationMs = endMs.coerceAtLeast(0L),
            )
        }
    }

    private class KuwoLine(val start: Long, val text: String, val words: List<KuwoWord>)
    private class KuwoWord(val startMs: Long, val endMs: Long, val text: String)

    /** `[kuwo:xxx]` 是八进制；缺省按 1/1 处理。 */
    private fun parseScale(text: String): Pair<Long, Long> {
        val m = KUWO_SCALE.find(text) ?: return 1L to 1L
        val value = m.groupValues[1].toLongOrNull(8) ?: return 1L to 1L
        val first = value / 10
        val second = value % 10
        return if (first <= 0 || second <= 0) 1L to 1L else first to second
    }

    /**
     * 写成 KRC 文本。
     *
     * 字的起始必须是**相对行首**的毫秒 —— 这是 KRC 与 QRC 的差别，
     * `KrcParser` 会做 `行首 + 起始`，写成绝对值会让整行字全部错位。
     */
    private fun toKrc(lines: List<KuwoLine>): String {
        val sb = StringBuilder(lines.size * 80)
        lines.forEach { line ->
            val words = if (line.words.isNotEmpty()) {
                line.words
            } else {
                listOf(KuwoWord(line.start, line.start + 3000, line.text))
            }
            val lineEnd = words.maxOf { it.endMs }
            val lineDuration = (lineEnd - line.start).coerceAtLeast(500L)
            sb.append('[').append(line.start).append(',').append(lineDuration).append(']')
            words.forEach { w ->
                sb.append('<').append(w.startMs - line.start).append(',')
                    .append((w.endMs - w.startMs).coerceAtLeast(80L)).append(",0>")
                    .append(w.text.replace('<', ' ').replace('>', ' '))
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    private fun toLrc(lines: List<KuwoLine>): String {
        val sb = StringBuilder(lines.size * 40)
        lines.forEach { line ->
            sb.append('[').append(formatTime(line.start)).append(']')
                .append(line.text).append('\n')
        }
        return sb.toString()
    }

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

    private fun inflate(data: ByteArray): ByteArray {
        val inflater = Inflater()
        try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream(data.size * 4)
            val buf = ByteArray(8192)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    out.write(buf, 0, n)
                }
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }
}
