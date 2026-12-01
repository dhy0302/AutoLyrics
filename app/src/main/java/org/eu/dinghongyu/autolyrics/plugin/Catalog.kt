/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import org.json.JSONArray
import org.json.JSONObject

/**
 * 订阅目录里的一条插件记录。
 *
 * ## 为什么 `downloadUrl` 与 `asset` 都是可空的
 *
 * 上游前后两代产物的字段不同：
 *
 *  - 新脚本（`package-release.mjs`）产出 `catalog.json`，`schemaVersion: 1`，
 *    每条带完整的 `downloadUrl`、`sha256`、`size`。
 *  - 旧版本发布里挂的是 `release-manifest.json`，只有 `root` 与 `asset`
 *    （纯文件名，形如 `com.lrcshare.source-1.6.2.zip`），下载地址要靠
 *    目录地址自己拼。
 *
 * 两种都得认，所以这里不假设哪一个一定存在，由 [PluginCatalog.downloadUrlOf]
 * 统一决定最终地址。
 */
data class CatalogPlugin(
    val id: String,
    val name: String,
    val versionCode: Int,
    val versionName: String,
    val apiVersion: Int,
    val minHostApiVersion: Int,
    /** 新格式给的完整下载地址。 */
    val downloadUrl: String?,
    /** 旧格式给的包文件名，相对目录地址解析。 */
    val asset: String?,
    /** 小写十六进制的 SHA-256；旧格式没有，为 null。 */
    val sha256: String?,
    /** 包大小（字节），未知为 0。 */
    val size: Long,
    /** 版本说明全文，可能很长；界面不要直接整段塞进列表。 */
    val changelog: String,
) {

    /**
     * 装不了的原因；能装返回 null。消息直接给用户看，所以要写清「要多少、本机有多少」。
     *
     * 这只是**第一道**筛子：能挡掉「明确声明要宿主 API 6」的包，省一次下载。
     * 而 Rhino 解释不了某些语法（块级作用域的 `const` 遮蔽）这类引擎层面的
     * 不兼容，目录里看不出来，只能等运行时预检（任务 #20）。
     */
    fun incompatibleReason(): String? = when {
        apiVersion !in 1..5 -> "插件协议版本 $apiVersion 不受支持（本应用支持 1..5）"
        minHostApiVersion > PluginManifest.HOST_API_VERSION ->
            "要求宿主 API $minHostApiVersion，本应用只到 ${PluginManifest.HOST_API_VERSION}"
        else -> null
    }

    fun isCompatibleWithHost(): Boolean = incompatibleReason() == null
}

/**
 * 一份解析完成的目录。
 *
 * [url] 是**实际生效**的地址，可能是 [CatalogFetcher] 回退后换成的另一个文件名 ——
 * 解析相对下载地址时必须以它为准，否则拼出来的链接会指向不存在的资源。
 *
 * [raw] 是拿到的原文，原样存进订阅缓存：缓存存原文而不是解析结果，
 * 将来解析规则改了老缓存仍能读，失败时也还能继续展示上次的列表。
 */
data class PluginCatalog(
    val url: String,
    val plugins: List<CatalogPlugin>,
    val raw: String = "",
) {

    fun find(id: String): CatalogPlugin? = plugins.firstOrNull { it.id == id }

    /** 解析出这条记录的下载地址；两个字段都没有则返回 null。 */
    fun downloadUrlOf(plugin: CatalogPlugin): String? {
        plugin.downloadUrl?.let { return it }
        val asset = plugin.asset ?: return null
        return joinAsset(url, asset)
    }

    companion object {

        /**
         * 把包文件名拼到目录地址所在目录下。
         *
         * 上游生成时用的是 `new URL(encodeURIComponent(asset), downloadBase)`，
         * 这里做同一件事：取目录地址去掉文件名后的前缀，再拼上编码过的文件名。
         *
         * 注意**不能**直接用 `Http.enc`（`URLEncoder`）—— 它把空格编成 `+`，
         * 那是查询串的规则；路径里的空格必须是 `%20`，否则服务器收到的
         * 文件名会带一个字面加号，直接 404。
         */
        fun joinAsset(catalogUrl: String, asset: String): String {
            val clean = asset.trim()
            if (clean.isEmpty()) throw PluginFormatException("目录里的包文件名为空")
            if (clean.contains("://")) {
                throw PluginFormatException("包文件名不应该是完整地址：$clean")
            }
            if (clean.startsWith("/")) throw PluginFormatException("包文件名不允许以斜杠开头：$clean")
            if (clean.contains("..")) throw PluginFormatException("包文件名不允许目录穿越：$clean")

            val base = catalogUrl.substringBefore('?').substringBefore('#')
            val dir = base.substringBeforeLast('/', missingDelimiterValue = "")
            if (dir.isEmpty()) throw PluginFormatException("无法从目录地址推出下载前缀：$catalogUrl")
            return "$dir/${encodeSegment(clean)}"
        }

        /** 只编码路径段里必须编码的字符，保留字母数字与 `-._~`。 */
        private fun encodeSegment(s: String): String {
            val sb = StringBuilder(s.length)
            for (ch in s) {
                val plain = (ch.code < 128) &&
                    (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' ||
                        ch == '-' || ch == '.' || ch == '_' || ch == '~')
                if (plain) {
                    sb.append(ch)
                } else {
                    val bytes = ch.toString().toByteArray(Charsets.UTF_8)
                    for (b in bytes) {
                        sb.append('%')
                        sb.append(HEX[(b.toInt() shr 4) and 0x0F])
                        sb.append(HEX[b.toInt() and 0x0F])
                    }
                }
            }
            return sb.toString()
        }

        private const val HEX = "0123456789ABCDEF"
    }
}

/**
 * 目录解析器。
 *
 * 只做「文本 → 模型」这一件事，不碰网络 —— 这样它能被单测完全覆盖，
 * 而上游两种格式的差异恰好全在这一层。
 */
object CatalogParser {

    /**
     * @param url 实际拿到 [json] 的地址，用于解析相对下载链接
     * @throws PluginFormatException 不是 JSON、没有插件数组、一条可用的都没有
     */
    fun parse(url: String, json: String): PluginCatalog {
        val trimmed = json.trim()
        if (trimmed.isEmpty()) throw PluginFormatException("目录内容为空")

        // 少数镜像会把顶层写成裸数组，两个都认
        val entries: JSONArray = if (trimmed.startsWith("[")) {
            try {
                JSONArray(trimmed)
            } catch (_: Exception) {
                throw PluginFormatException("目录不是合法 JSON")
            }
        } else {
            val root = try {
                JSONObject(trimmed)
            } catch (_: Exception) {
                throw PluginFormatException("目录不是合法 JSON")
            }
            root.optJSONArray("plugins") ?: throw PluginFormatException(
                "目录里没有 plugins 数组 —— 这个地址看起来不是插件目录"
            )
        }

        if (entries.length() == 0) throw PluginFormatException("目录里没有任何插件")

        val plugins = ArrayList<CatalogPlugin>(entries.length())
        var rejected = 0
        for (i in 0 until entries.length()) {
            val o = entries.optJSONObject(i)
            if (o == null) {
                rejected++
                continue
            }
            val one = readOne(o)
            if (one == null) rejected++ else plugins += one
        }

        if (plugins.isEmpty()) {
            throw PluginFormatException(
                "目录里的 $rejected 条记录都不完整（缺 id、版本号或下载地址）"
            )
        }
        // 同 id 只留版本号最大的一条：目录里重复列出同一插件是允许的
        val deduped = plugins
            .groupBy { it.id }
            .map { group -> group.value.maxByOrNull { it.versionCode } ?: group.value.first() }
            .sortedBy { it.id }

        return PluginCatalog(url, deduped, trimmed)
    }

    /** 单条记录；缺关键字段返回 null（跳过而不是整份失败）。 */
    private fun readOne(o: JSONObject): CatalogPlugin? {
        val id = o.optString("id").trim()
        if (!PluginManifest.isValidId(id)) return null

        val versionCode = o.optInt("versionCode", 0)
        if (versionCode <= 0) return null

        val downloadUrl = o.optString("downloadUrl").trim().takeIf { it.isNotEmpty() }
        val asset = o.optString("asset").trim().takeIf { it.isNotEmpty() }
        if (downloadUrl == null && asset == null) return null

        // 下载地址只允许 http 与 https：插件包装完要交给安装器解压，
        // 若允许 file 或 content 之类的 scheme，一个恶意目录就能指向本机文件。
        if (downloadUrl != null && !isHttpUrl(downloadUrl)) return null

        val sha = o.optString("sha256").trim().lowercase()
        val sha256 = if (sha.length == 64 && sha.all { it in '0'..'9' || it in 'a'..'f' }) sha else null

        return CatalogPlugin(
            id = id,
            name = o.optString("name").trim().ifEmpty { id },
            versionCode = versionCode,
            versionName = o.optString("versionName").trim().ifEmpty { versionCode.toString() },
            apiVersion = o.optInt("apiVersion", 1),
            minHostApiVersion = o.optInt("minHostApiVersion", 1),
            downloadUrl = downloadUrl,
            asset = asset,
            sha256 = sha256,
            size = o.optLong("size", 0L).coerceAtLeast(0L),
            changelog = o.optString("changelog"),
        )
    }

    fun isHttpUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.startsWith("https://") || lower.startsWith("http://")
    }

    /**
     * 把用户粘贴的地址规整成可请求的形式。
     *
     * 只说 `github.com/xxx` 的人不少，替它补上 `https://` 比让他自己回去补更友好；
     * 但**绝不**接受 `file:` 之类 —— 那会绕过网络层直接读本机。
     */
    fun normalizeUrl(input: String): String {
        val raw = input.trim()
        if (raw.isEmpty()) throw PluginFormatException("订阅地址不能为空")
        if (raw.contains(' ') && !raw.contains("://")) {
            throw PluginFormatException("订阅地址里不能有空格")
        }
        val withScheme = if (raw.contains("://")) raw else "https://$raw"
        if (!isHttpUrl(withScheme)) throw PluginFormatException("订阅地址只能是 http 或 https：$raw")
        return withScheme
    }
}
