/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * 一条订阅。
 *
 * [cachedJson] 是上次成功拿到的目录原文，不是解析结果 ——
 * 存原文有两个好处：解析规则将来改了不用让用户重新联网；
 * 而且失败时能继续展示上次的列表（上游也是这个行为）。
 */
data class PluginSubscription(
    val url: String,
    /**
     * 上次实际取到目录的地址。为空表示没走过回退。
     *
     * 必须单独存：用户填的是 `catalog.json`，而上游可能只发了
     * `release-manifest.json`，回退后拼相对下载链接得用后者作前缀。
     */
    val effectiveUrl: String,
    val name: String,
    val enabled: Boolean,
    /** 上次成功刷新的时间戳（毫秒），0 表示从未成功过。 */
    val fetchedAt: Long,
    val cachedJson: String,
    /** 最近一次刷新的错误；空串表示上次是成功的。只在内存里，不落盘。 */
    val lastError: String = "",
) {

    val displayName: String get() = name.ifBlank { url }

    /** 解析缓存里的目录；缓存坏了返回 null（此时应当重新刷新）。 */
    fun catalog(): PluginCatalog? {
        if (cachedJson.isBlank()) return null
        val base = effectiveUrl.ifBlank { url }
        return runCatching { CatalogParser.parse(base, cachedJson) }.getOrNull()
    }

    fun isFresh(now: Long, ttlMs: Long): Boolean =
        cachedJson.isNotBlank() && fetchedAt > 0 && now - fetchedAt in 0 until ttlMs
}

/**
 * 订阅列表的持久化与观察入口。
 *
 * ## 为什么不放进 SettingsStore
 *
 * [org.eu.dinghongyu.autolyrics.util.SettingsStore] 的每个字段都会在
 * **每次保存时全量序列化**，而拖动校准滑块一次就能触发几十次保存。
 * 目录缓存是几 KB 级别的文本，挂上去等于让拖滑块顺带重写几十 KB 的 JSON。
 *
 * 所以这里用独立的 SharedPreferences 文件。改动频率低（加/删/刷新订阅），
 * 不需要防抖，直接落盘。
 */
object SubscriptionStore {

    private const val PREF = "plugin_subscriptions"
    private const val KEY_LIST = "list"

    /**
     * 上游官方目录。
     *
     * 从 v0.6.0 起这个地址才是真的 —— 之前的版本 README 写着它，
     * 但 release 里从来没有 catalog.json（一直 404）。
     */
    const val OFFICIAL_CATALOG =
        "https://github.com/Replica0110/Lyrico-Plugins/releases/latest/download/catalog.json"

    private const val OFFICIAL_NAME = "Lyrico 官方源"

    /** 订阅数量上限。挡住「粘贴 500 个地址」把设置文件撑爆。 */
    const val MAX_SUBSCRIPTIONS = 20

    /** 单份目录缓存上限，超过则只记时间不存内容（下次重新抓）。 */
    const val MAX_CACHED_BYTES = 256 * 1024

    private val _subscriptions = MutableStateFlow<List<PluginSubscription>>(emptyList())
    val subscriptions: StateFlow<List<PluginSubscription>> = _subscriptions.asStateFlow()

    private var prefs: android.content.SharedPreferences? = null

    /**
     * 初始化。
     *
     * ## 首次运行预置官方目录
     *
     * 判断依据是「有没有写过这个键」，而不是「列表是不是空的」——
     * 用户如果把订阅全删了，`commit(emptyList())` 会写入 `[]`，
     * 下次启动就不会再冒出来一个他刚删掉的东西。
     *
     * 预置的只是**目录**，不装任何插件：不点刷新就不会产生网络请求，
     * 点进去看到的是 7 个源可选。这符合「插件默认关闭」的约定。
     */
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        prefs = p

        val existing = p.getString(KEY_LIST, null)
        if (existing == null) {
            val seeded = PluginSubscription(
                url = OFFICIAL_CATALOG,
                effectiveUrl = "",
                name = OFFICIAL_NAME,
                enabled = true,
                fetchedAt = 0L,
                cachedJson = "",
            )
            _subscriptions.value = listOf(seeded)
            p.edit().putString(KEY_LIST, SubscriptionCodec.encode(_subscriptions.value)).apply()
        } else {
            _subscriptions.value = SubscriptionCodec.decode(existing)
        }
    }

    fun list(): List<PluginSubscription> = _subscriptions.value

    fun find(url: String): PluginSubscription? = _subscriptions.value.firstOrNull { it.url == url }

    /**
     * 添加一条订阅。
     *
     * @throws PluginFormatException 地址不合法，或已有同地址订阅
     */
    fun add(url: String, name: String): PluginSubscription {
        val normalized = CatalogParser.normalizeUrl(url)
        if (_subscriptions.value.any { it.url == normalized }) {
            throw PluginFormatException("这个地址已经订阅过了")
        }
        if (_subscriptions.value.size >= MAX_SUBSCRIPTIONS) {
            throw PluginFormatException("最多只能添加 $MAX_SUBSCRIPTIONS 个订阅")
        }
        val sub = PluginSubscription(
            url = normalized,
            effectiveUrl = "",
            name = name.trim(),
            enabled = true,
            fetchedAt = 0L,
            cachedJson = "",
        )
        commit(_subscriptions.value + sub)
        return sub
    }

    fun rename(url: String, name: String) {
        commit(_subscriptions.value.map { if (it.url == url) it.copy(name = name.trim()) else it })
    }

    fun setEnabled(url: String, enabled: Boolean) {
        commit(_subscriptions.value.map { if (it.url == url) it.copy(enabled = enabled) else it })
    }

    /** 删除订阅。**不**卸载插件 —— 两者是独立的，卸载由插件列表自己负责。 */
    fun remove(url: String) {
        commit(_subscriptions.value.filterNot { it.url == url })
    }

    /**
     * 刷新成功：替换缓存与时间戳，并清掉错误。
     *
     * @param effectiveUrl 实际取到内容的地址（回退后可能不是 [url] 本身）
     */
    fun saveCatalog(url: String, effectiveUrl: String, json: String, fetchedAt: Long) {
        val keep = if (json.length <= MAX_CACHED_BYTES) json else ""
        commit(
            _subscriptions.value.map {
                if (it.url == url) {
                    it.copy(
                        effectiveUrl = effectiveUrl,
                        cachedJson = keep,
                        fetchedAt = fetchedAt,
                        lastError = "",
                    )
                } else {
                    it
                }
            }
        )
    }

    /**
     * 刷新失败：**保留上次成功的缓存**，只记一条错误。
     *
     * 上游也是这样：网络抖一下就让用户看到空列表，比报个错更让人困惑。
     */
    fun markError(url: String, message: String) {
        commit(_subscriptions.value.map { if (it.url == url) it.copy(lastError = message) else it })
    }

    private fun commit(next: List<PluginSubscription>) {
        _subscriptions.value = next
        prefs?.edit()?.putString(KEY_LIST, SubscriptionCodec.encode(next))?.apply()
    }

    /** 仅供测试与「重置」用。 */
    fun clear() {
        _subscriptions.value = emptyList()
        prefs?.edit()?.remove(KEY_LIST)?.apply()
    }
}

/**
 * 订阅列表的序列化。
 *
 * 单独拎出来是为了能脱离 SharedPreferences 单测 —— 存量数据是用户
 * 手粘的地址，一旦解坏了，用户看到的是「订阅凭空消失」，
 * 而这类问题只会在升级后出现一次，最难复现。
 */
object SubscriptionCodec {

    fun encode(list: List<PluginSubscription>): String {
        val arr = JSONArray()
        list.forEach { sub ->
            arr.put(
                JSONObject()
                    .put("url", sub.url)
                    .put("effectiveUrl", sub.effectiveUrl)
                    .put("name", sub.name)
                    .put("enabled", sub.enabled)
                    .put("fetchedAt", sub.fetchedAt)
                    .put("cachedJson", sub.cachedJson)
            )
        }
        return arr.toString()
    }

    /** 坏数据逐条跳过，不让一条脏记录带走整份列表。 */
    fun decode(text: String): List<PluginSubscription> {
        if (text.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val out = ArrayList<PluginSubscription>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url").trim()
            if (url.isEmpty() || !CatalogParser.isHttpUrl(url)) continue
            if (out.any { it.url == url }) continue
            val cached = o.optString("cachedJson")
            val effective = o.optString("effectiveUrl").trim()
            out += PluginSubscription(
                url = url,
                effectiveUrl = if (CatalogParser.isHttpUrl(effective)) effective else "",
                name = o.optString("name").trim(),
                enabled = o.optBoolean("enabled", true),
                fetchedAt = o.optLong("fetchedAt", 0L),
                cachedJson = if (cached.length <= SubscriptionStore.MAX_CACHED_BYTES) cached else "",
            )
            if (out.size >= SubscriptionStore.MAX_SUBSCRIPTIONS) break
        }
        return out
    }
}
