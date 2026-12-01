/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import kotlinx.coroutines.CancellationException
import org.eu.dinghongyu.autolyrics.util.Http

/** 订阅目录取不下来。消息直接给用户看。 */
class CatalogException(message: String) : Exception(message)

/**
 * 抓取并解析订阅目录。
 *
 * ## 为什么要做「同目录换文件名重试」
 *
 * 上游 README 里的订阅链接是
 * `.../releases/latest/download/catalog.json`，
 * 而 v0.5.0 及之前的发布里**根本没有这个文件** —— 实际挂的是
 * `release-manifest.json`（旧脚本产物）。目录里写的是新名字，
 * 发布产物是旧名字，中间这一段脱节不是用户能解决的。
 *
 * 所以：用户粘 README 的链接时，一次 404 之后自动试同目录的另一个名字。
 * 这不是猜测内容格式，只是换一个文件名 —— 换到的是上游真实存在的产物，
 * 并且 [PluginCatalog.url] 会记下**实际生效**的那个地址，
 * 后续拼相对下载链接才不会拼到 404 上去。
 */
object CatalogFetcher {

    /** 目录文本上限。正常的 catalog 只有几 KB，给到 512KB 已经很宽。 */
    const val MAX_CATALOG_BYTES = 512 * 1024

    /** 已知的两个产物文件名，顺序即尝试顺序。 */
    private val KNOWN_NAMES = listOf("catalog.json", "release-manifest.json")

    /**
     * @param loader 注入点：默认走 [Http]，单测里换成假实现即可覆盖回退逻辑。
     * @throws CatalogException 全部候选地址都失败
     */
    suspend fun load(
        url: String,
        loader: suspend (String) -> String = { Http.get(it) },
    ): PluginCatalog {
        val first = CatalogParser.normalizeUrl(url)
        val candidates = listOf(first) + fallbackOf(first)

        var firstError: String? = null
        for (candidate in candidates) {
            try {
                val text = loader(candidate)
                if (text.length > MAX_CATALOG_BYTES) {
                    throw CatalogException("目录文件过大（${text.length / 1024} KB）")
                }
                return CatalogParser.parse(candidate, text)
            } catch (e: CancellationException) {
                // 取消不是「取不下来」，必须放出去
                throw e
            } catch (e: Throwable) {
                if (firstError == null) firstError = describe(e)
            }
        }

        throw CatalogException(buildMessage(firstError, candidates))
    }

    /** 同目录下的另一个已知文件名；原地址文件名不在这两个里面时不做替换。 */
    private fun fallbackOf(url: String): List<String> {
        val base = url.substringBefore('?').substringBefore('#')
        val name = base.substringAfterLast('/')
        if (name.isEmpty()) return emptyList()
        val other = KNOWN_NAMES.filter { it != name }
        if (name !in KNOWN_NAMES) return emptyList()
        val dir = base.substringBeforeLast('/', missingDelimiterValue = "")
        if (dir.isEmpty()) return emptyList()
        val suffix = url.removePrefix(base)
        return other.map { "$dir/$it$suffix" }
    }

    private fun describe(e: Throwable): String {
        val msg = e.message?.trim().orEmpty()
        return when {
            msg.isEmpty() -> e.javaClass.simpleName
            else -> msg
        }
    }

    private fun buildMessage(firstError: String?, tried: List<String>): String {
        val head = firstError ?: "未知错误"
        val sb = StringBuilder(head)
        if (tried.size > 1) {
            sb.append("（已尝试同目录的 ").append(tried.size).append(" 个文件名）")
        }
        if (head.contains("404")) {
            sb.append("。目录地址返回 404：上游目前的发布里可能只有 release-manifest.json，")
            sb.append("把链接末尾的 catalog.json 换成 release-manifest.json 再试")
        }
        return sb.toString()
    }
}
