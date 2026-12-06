/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eu.dinghongyu.autolyrics.util.Http
import java.io.File

/** 一条可选版本相对「本机已装」处于什么位置。 */
enum class OfferState {
    /** 本机没装过。 */
    NEW,

    /** 目录版本更高。 */
    UPGRADE,

    /** 目录版本更低 —— 仍然允许装，界面上要明确标「降级」。 */
    DOWNGRADE,

    /** 版本号相同，不必动。 */
    SAME,

    /** 目录声明的要求超出本机能力，装上也跑不起来。 */
    INCOMPATIBLE,
}

/**
 * 目录里提供的一个版本，已经和本机已装版本比对过。
 *
 * [sourceUrl] 是它来自哪个订阅，[downloadUrl] 是解析后的真实下载地址 ——
 * 两者都留着：装完之后要告诉用户「这个包是从哪个源来的」，
 * 出了问题和「我订的是哪个目录」能对上号。
 */
data class PluginOffer(
    val id: String,
    val name: String,
    val versionCode: Int,
    val versionName: String,
    val downloadUrl: String,
    val sha256: String?,
    val size: Long,
    val sourceUrl: String,
    /** null 表示本机没装过。 */
    val installedVersionCode: Int?,
    /** 装不了的原因；能装为 null。 */
    val incompatibleReason: String?,
) {

    val state: OfferState
        get() {
            if (incompatibleReason != null) return OfferState.INCOMPATIBLE
            val installed = installedVersionCode ?: return OfferState.NEW
            return when {
                versionCode > installed -> OfferState.UPGRADE
                versionCode < installed -> OfferState.DOWNGRADE
                else -> OfferState.SAME
            }
        }

    /** 是否需要下载安装。 */
    val actionable: Boolean
        get() = state == OfferState.NEW || state == OfferState.UPGRADE || state == OfferState.DOWNGRADE
}

/** 一轮刷新的结果。界面用它决定提示「已是最新」还是「有 3 个源取不下来」。 */
data class RefreshReport(
    val checked: Int,
    val failed: Int,
    val errors: List<String>,
) {
    val ok: Boolean get() = failed == 0
}

/**
 * 订阅目录的刷新、比对与安装。
 *
 * ## 和「检查更新」的区别
 *
 * 这里只负责「把目录取下来、算出哪几条能装」以及「装这一个」。
 * 什么时候刷新、要不要提示、装完要不要自动启用，都是界面层的事 ——
 * 那部分在任务 #19 里做。这样切的好处是这一层全是可单测的纯逻辑
 * （除了 [install] 那一段必然要碰文件和网络）。
 */
object PluginUpdates {

    /** 目录缓存有效期。五分钟是上游的做法：够短，能及时发现新版本；够长，不会来回刷。 */
    const val CATALOG_TTL_MS = 5 * 60 * 1000L

    /**
     * 刷新所有已启用的订阅。
     *
     * 单条失败不影响其它条，也不清空它上次成功的缓存 ——
     * 网络抖一下就让用户看到空列表，比报个错更让人困惑。
     *
     * @param force 忽略缓存有效期（用户点了「刷新」）
     * @param loader 注入点，单测里换成假实现
     */
    suspend fun refresh(
        force: Boolean = false,
        now: Long = System.currentTimeMillis(),
        loader: suspend (String) -> String = { Http.get(it) },
    ): RefreshReport {
        var checked = 0
        var failed = 0
        val errors = mutableListOf<String>()

        for (sub in SubscriptionStore.list()) {
            if (!sub.enabled) continue
            checked++
            if (!force && sub.isFresh(now, CATALOG_TTL_MS)) continue

            try {
                val catalog = CatalogFetcher.load(sub.url, loader)
                SubscriptionStore.saveCatalog(sub.url, catalog.url, catalog.raw, now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failed++
                val msg = e.message?.trim().orEmpty().ifEmpty { e.javaClass.simpleName }
                SubscriptionStore.markError(sub.url, msg)
                errors += "${sub.displayName}：$msg"
            }
        }
        return RefreshReport(checked, failed, errors)
    }

    /**
     * 把「各订阅目录」与「本机已装」合成一张候选表。
     *
     * 同一条插件可能出现在多个订阅里，这里**全部返回**，由 [best] 去挑 ——
     * 上游在「最高版本有多个不同哈希」时会让用户选来源，
     * 那条路要保留下来，列表层不能提前把信息压掉。
     */
    fun offers(
        installed: List<InstalledPlugin>,
        subscriptions: List<PluginSubscription> = SubscriptionStore.list(),
    ): List<PluginOffer> {
        val installedVersions = HashMap<String, Int>(installed.size)
        installed.forEach { installedVersions[it.id] = it.manifest.versionCode }

        val out = mutableListOf<PluginOffer>()
        for (sub in subscriptions) {
            if (!sub.enabled) continue
            val catalog = sub.catalog() ?: continue
            for (p in catalog.plugins) {
                // 相对地址在这里才拼成绝对地址；拼不出来（字段缺失、名字越界）就跳过
                val download = runCatching { catalog.downloadUrlOf(p) }.getOrNull() ?: continue
                out += PluginOffer(
                    id = p.id,
                    name = p.name,
                    versionCode = p.versionCode,
                    versionName = p.versionName,
                    downloadUrl = download,
                    sha256 = p.sha256,
                    size = p.size,
                    sourceUrl = sub.url,
                    installedVersionCode = installedVersions[p.id],
                    incompatibleReason = p.incompatibleReason(),
                )
            }
        }
        return out
    }

    /**
     * 每个插件挑一条给用户看。
     *
     * 优先能装的版本里版本号最大的；都装不了时仍然返回一条 ——
     * 让界面显示「要求宿主 API 6」比让插件凭空消失更说得清楚。
     * 同版本多个来源时优先带 SHA-256 的那个（能校验，也更像正式产物）。
     */
    fun best(offers: List<PluginOffer>): List<PluginOffer> =
        offers.groupBy { it.id }
            .values
            .mapNotNull { group ->
                val usable = group.filter { it.state != OfferState.INCOMPATIBLE }
                if (usable.isEmpty()) {
                    group.maxByOrNull { it.versionCode }
                } else {
                    usable.sortedWith(compareBy<PluginOffer>({ it.versionCode }, { it.sha256 != null })).last()
                }
            }
            .sortedBy { it.name }

    /**
     * 下载、校验、安装。
     *
     * 顺序不能换：**先校验再安装**。安装器一旦把文件铺进插件目录，
     * 一个被替换过的包就已经落到磁盘上了；哪怕之后发现哈希不对再删，
     * 那段时间里它已经能被运行时加载。
     *
     * 大小只用来提示，不做强校验：目录里的 `size` 是压缩包大小，
     * 个别 CDN 会重新压缩，字节数可能差几个；SHA-256 才是强证据。
     *
     * @return 装好的插件（调用方负责把它接进回退链）
     * @throws PluginFormatException 下载失败、校验失败、包里没有这个 id
     */
    suspend fun install(context: Context, offer: PluginOffer): InstalledPlugin =
        withContext(Dispatchers.IO) {
            val root = PluginSources.root(context)
            val cacheDir = File(context.cacheDir, "plugin-dl")
            cacheDir.mkdirs()

            val zip = File(cacheDir, "${offer.id}-${offer.versionCode}.zip")
            zip.delete()
            try {
                Http.downloadTo(offer.downloadUrl, zip, PluginInstaller.MAX_ARCHIVE_BYTES)

                offer.sha256?.let { expected ->
                    val actual = Checksums.sha256Hex(zip)
                    if (!actual.equals(expected, ignoreCase = true)) {
                        throw PluginFormatException(
                            "安装包校验失败：SHA-256 对不上（下载可能被替换或中断），已丢弃"
                        )
                    }
                }

                val outcome = PluginInstaller.install(zip, root)
                val hit = outcome.installed.firstOrNull { it.id == offer.id }
                if (hit == null) {
                    val got = outcome.installed.joinToString(", ") { it.id }
                    throw PluginFormatException("安装包里没有 ${offer.id}，只有 $got")
                }
                hit
            } finally {
                zip.delete()
            }
        }
}
