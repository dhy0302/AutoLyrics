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

package org.eu.dinghongyu.autolyrics.lyric

import org.eu.dinghongyu.autolyrics.i18n.tr

import android.content.Context
import org.eu.dinghongyu.autolyrics.data.Lyric
import org.eu.dinghongyu.autolyrics.data.TrackInfo
import org.eu.dinghongyu.autolyrics.lyric.parser.KrcParser
import org.eu.dinghongyu.autolyrics.lyric.parser.LyricParser
import org.eu.dinghongyu.autolyrics.lyric.parser.QrcParser
import org.eu.dinghongyu.autolyrics.lyric.parser.YrcParser
import org.eu.dinghongyu.autolyrics.lyric.source.KuwoSource
import org.eu.dinghongyu.autolyrics.lyric.source.QQSource
import org.eu.dinghongyu.autolyrics.lyric.source.KugouSource
import org.eu.dinghongyu.autolyrics.lyric.source.LrclibSource
import org.eu.dinghongyu.autolyrics.lyric.source.NeteaseSource
import org.eu.dinghongyu.autolyrics.util.AppScope
import org.eu.dinghongyu.autolyrics.util.ChineseConverter
import org.eu.dinghongyu.autolyrics.util.LyricPerfTrace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class LyricResult(
    val lyric: Lyric?,
    val fromSourceId: String?,
    val attempts: List<SourceAttempt> = emptyList(),
    /**
     * 本次取词是否**因网络/接口异常而未能完成**，而不是「确实没有这首歌的歌词」。
     *
     * ## 为什么必须区分这两者
     *
     * 熄屏或App 在后台时，Android 会限制网络访问，于是每个源都搜索失败。
     * 旧版把这两种情况一律当作「没找到」→ 结果被写进**负缓存**（TTL 3 天）。
     *
     * 用户看到的现象就是：锁屏期间切歌 → 亮屏后歌词页显示
     * 「没找到歌词，去歌词源页可手动排查」，悬浮窗也跟着空掉；
     * 而手动点「重取」立刻又能拿到——因为重取会绕过缓存重新联网。
     *
     * ⇒ 网络失败**不能写负缓存**，否则一次熄屏就把这首歌锁死 3 天。
     */
    val networkFailed: Boolean = false,
)

/**
 * 多源聚合 + 自动回退 + 本地缓存。
 *
 * 单个源的流程：search → 打分选最佳候选 → fetch → 按 [RawFormat] 选解析器 → 校验。
 * 只有「有时间轴且 ≥2 行」才算命中，否则继续下一个源（在 [sourceOrder] 里往后走）。
 *
 * 缓存策略：
 *  - 命中：写本地 JSON，30 天有效
 *  - 未命中（负缓存）：只记时间戳，3 天有效，避免同一首歌反复打网络
 */
object LyricRepository {

    /**
     * v1.19.69：取词选择逻辑已抽到 [LyricResultSelector]。
     *
     * 抽出动机是**可测试性**而非文件行数：`SourcePool` 原来是 private，
     * 测试构造不出候选池，八轮递降、占位过滤这些核心行为完全没法验证。
     * 现在它们都是 internal 可测的。
     */
    private val resultSelector = LyricResultSelector(::isPlaceholder)

    /** 顺序即默认回退顺序；实际顺序由用户在设置里调整。 */
    // 顺序与 Settings.DEFAULT_ORDER 保持一致（QQ → 网易云 → 酷狗 → 酷我 → Lrclib）：
    // 调试页的源按钮、sourceName 查找都直接读这个列表，两边顺序不一致会让人对不上号。
    val allSources: List<LyricSource> = listOf(
        QQSource, NeteaseSource, KugouSource, KuwoSource, LrclibSource,
    )

    /**
     * v1.13.8：八轮递降阈值，取代原先单一的 [MIN_ACCEPT_SCORE]。
     *
     * 每轮都按 `sourceOrder` 从头扫一遍全部启用的源，任一轮命中即返回。
     * 所以规则是「**全局最高分优先，同分时靠前的源优先**」，而不是
     * 原先那种「源优先级绝对」——原先酷狗有 0.60 的结果就直接用，
     * 网易云有 0.99 的结果根本不看。
     *
     * 1.00 / 0.97 这两档在真实场景里极少命中（时长项差5 秒就掉到 0.85，
     * 满分要求歌名、歌手、时长三项全对），但**留着它们是对的**：
     * 一旦日后调过[score] 的权重让满分变得可达，这里无需再改结构。
     * 而且因为候选只检索一次（见 [fetchFromNetwork]），
     * 空转一轮的代价只是几次内存比对，不产生任何网络请求。
     */
    private val SCORE_LADDER: List<Double> get() = CandidateMatcher.SCORE_LADDER

    /**
     * 低于该得分认为匹配不可信。
     *
     * 注意它不是「八轮都试完仍无果」的兜底 —— 那个兜底由
     * [SCORE_LADDER] 最后一项 0.70 承担。此常量只用于**筛选候选池**：
     * 低于它的候选连进池都不进，省得在八轮里被反复比对。
     */
    private val MIN_ACCEPT_SCORE: Double get() = CandidateMatcher.MIN_ACCEPT_SCORE

    /**
     * 八轮阈值与候选池底线，供 UI（调试页）展示，避免文案里再硬编码一份数字。
     *
     * 将来调整 [SCORE_LADDER] 或 [MIN_ACCEPT_SCORE] 时，调试页的
     * 说明文案与候选高亮门槛会自动跟着变，不会出现「逻辑改了、
     * 文案还写着旧阈值」这种误导排查的情况。
     */
    val scoreLadder: List<Double> get() = SCORE_LADDER

    /** 候选池准入底线（= [SCORE_LADDER] 最后一项）。 */
    val minAcceptScore: Double get() = MIN_ACCEPT_SCORE

    /** 少于该行数视为无效歌词（多为「纯音乐，请欣赏」占位）。 */
    private const val MIN_VALID_LINES = 2

    /** 单个源最多尝试的候选数（按匹配度降序），兼顾命中率与请求量。 */
    private val MAX_CANDIDATES_PER_SOURCE: Int get() = CandidateMatcher.MAX_CANDIDATES_PER_SOURCE

    /**
     * 内存缓存容量。
     *
     * v1.19.56：磁盘缓存的 TTL（CACHE_TTL_MS / NEGATIVE_TTL_MS）与容量上限
     * （DISK_CACHE_MAX_*）已随实现移入 [LyricDiskCache]，这里不再保留。
     * 本常量管的是**内存**层（进程内的最近结果），与磁盘策略无关。
     */
    private const val MEMORY_CACHE_SIZE = 64

    fun sourceName(id: String): String = allSources.firstOrNull { it.id == id }?.displayName ?: id

    private lateinit var app: Context

    /**
     * v1.19.57：取词所需的设置来源。
     *
     * 默认就是读全局 SettingsStore（行为与之前完全一致）；
     * 测试或多配置场景可以换成固定快照。
     * 用 `var` 而不是 `val` 就是为了留这个替换点——
     * 这也正是引入 [LyricRequestSettings] 接口的目的。
     */
    internal var requestSettings: LyricRequestSettings = GlobalLyricRequestSettings

    /** 内存缓存：切歌来回切换时不重复读文件。 */
    private val memory = object : LinkedHashMap<String, LyricResult>(MEMORY_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LyricResult>?): Boolean =
            size > MEMORY_CACHE_SIZE
    }

    /**
     * v1.12.1：专用于保护 [memory] 的锁。
     *
     * ## 为什么它原先是安全的、现在不安全
     *
     * 旧版一把进程级大锁把`memory` 的读写全圈住了，所以它裸着也没事。
     * v1.12.1 把锁改成按歌曲 key 粒度后，`memory[key] = result`（锁内）
     * 与 `memory[key]?.let { return it }`（**锁外**）就可能并发了。
     *
     * 而这个 `LinkedHashMap` 是 **accessOrder = true** 的，
     * 每次 `get` 都会把命中的节点挪到链表末尾 —— 也就是**读操作会改结构**。
     * 并发 get + put 时可能把链指成环（死循环）或抛
     * ConcurrentModificationException，属于最难复现的那类故障。
     *
     * 刻意用**独立的第二把锁**而不是复用 [locks]：
     * 两把锁若混用会出现「先持 A 再等 B」的顺序问题，
     * 而这里只需要一把极短的锁（纯内存读写，微秒级）。
     */
    private val memoryLock = Any()

    /** 读内存缓存。[memoryLock] 只在纯内存操作期间持有，不含任何 IO。 */
    private fun memoryGet(key: String): LyricResult? =
        synchronized(memoryLock) { memory[key] }

    /** 写内存缓存。 */
    /** 从内存缓存移除（v1.19.72：pin 失败时清掉，避免同 session 内错误命中）。 */
    private fun memoryRemove(key: String) {
        synchronized(memoryLock) { memory.remove(key) }
    }

    private fun memoryPut(key: String, value: LyricResult) {
        synchronized(memoryLock) { memory[key] = value }
    }

    /**
     * v1.13.10：清空内存歌词缓存，由 [onTrimMemory] 在内存吃紧时调用。
     *
     * ## 为什么需要它
     *
     * 全项目原先没有任何 [ComponentCallbacks2] 注册（已grep 确认零命中），
     * 歌词 LRU 完全靠自然 GC 释放 —— 而 GC 只在系统觉得必要时才跑。
     * 于是在 2~3GB 的低端机上，进程会一路涨到被 LMK（Low Memory Killer）杀掉，
     * 表现为「切到后台一会儿回来，App 被重启了」。
     *
     * 主动让出比被杀掉好：缓存丢了最多是下次切歌重新联网一次。
     *
     * ## 只清内存，不动磁盘
     *
     * 磁盘缓存是「重新联网的成本」，内存缓存只是「省一次读文件」，
     * 内存吃紧时该舍弃的显然是后者。
     */
    fun trimMemoryCache() {
        synchronized(memoryLock) { memory.clear() }
    }

    /**
     * v1.12.1：防止同一首歌被并发重复取词，**按歌曲 key 加锁**。
     *
     * ## 为什么要改成按 key
     *
     * 旧版是一把**进程级** `Mutex()`，锁内是整个多源回退链
     * （最多 3 个源 × 2 个繁简变体 × 3 个候选 ≈ **18 次串行 HTTP**）加磁盘写。
     * 一次最坏情况能跑十几秒，而**这首歌的网络请求期间，这把锁就一直被占着**。
     *
     * 于是快速切歌时：新歌要等旧歌查完才能开始。
     * 旧歌那条链一旦进了慢源（网易云/酷狗接口偶尔要好几秒），
     * 新歌就干等到超时 —— 表现就是「连点切歌，歌词半天不出来」。
     *
     * 现在改成 `key → Mutex` 的映射，锁的粒度是「一首歌」：
     * 查 A 歌不会挡住查 B 歌，同一首歌的并发请求仍会被正确合并
     * （第二个进来时会命中 memory 缓存或等第一个的结果）。
     */
    private val locks = ConcurrentHashMap<String, Mutex>()

    /**
     * 取这首歌对应的锁；用完**不删除**，避免「删了锁但别人正等着」导致并发保护失效。
     *
     * ## 为什么用 computeIfAbsent 而不是 getOrPut
     *
     * `getOrPut` 是「先 get，为 null 再 put」两步，**中间有竞态窗口**：
     * 两个线程同时请求同一首歌时可能各自new 出一个 Mutex，后写的覆盖先写的，
     * 于是两个协程各自持有**不同的锁** —— 恰好就是本次改动要防的那个场景失效了。
     * 而且这种 bug「平时不出事，出事就是并发保护完全没了」，最难查。
     *
     * `computeIfAbsent` 是 ConcurrentHashMap 的原子操作，直接返回唯一那把锁。
     */
    private fun lockFor(key: String): Mutex = locks.computeIfAbsent(key) { Mutex() }

    fun init(context: Context) {
        val appCtx = context.applicationContext
        app = appCtx
        // v1.12.1：建目录是磁盘 IO，从主线程挪走。
        //
        // 原来这里是冷启动主线程上的三件事：
        //   mkdirs()               磁盘 IO
        //   ChineseConverter.init  读 34KB raw 建 4200 项词表（30~80ms 的主要来源）
        //   —— 现在两件都丢给后台，冷启动不再为它们付出等待。
        //
        // 目录本身是「首次写缓存时才需要」，而首次写缓存必然发生在
        // 取词流程里（已在 IO 线程），所以不必在启动时急着建。
        AppScope.io.launch {
            runCatching { File(appCtx.cacheDir, "lyrics").mkdirs() }
            // v1.13.10：启动时顺手做一次磁盘缓存瘦身（原先只写不删）。
            runCatching { pruneDiskCache() }
            ChineseConverter.initAsync(appCtx)
        }
    }

    suspend fun load(track: TrackInfo, order: List<String>, forceRefresh: Boolean = false): LyricResult {
        if (track.isBlank()) return LyricResult(null, null)

        // v1.19.69（P2-7）：耗时观测。只记录，不改变任何控制流。
        // 放在最外层是为了把「等词表 + 缓存查找 + 网络 + 解析」全部算进去——
        // 用户在意的正是「切歌后多久看到歌词」这个端到端时间。
        val startedAt = android.os.SystemClock.elapsedRealtime()
        var stage = LyricPerfTrace.Stage.UNKNOWN
        try {

        // v1.12.1：等繁简词表就绪再干活。
        //
        // 词表现在是后台加载的（见 ChineseConverter.initAsync），
        // 而 toSimplified 在 map 为空时会**静默返回原串**。
        // 不等的话，词表没加载完就取词 ⇒ 繁体歌名不转换 ⇒ 检索扑空。
        // 这个问题的表现是「偶尔搜不到某首歌」，极难复现，
        // 所以宁可在这里等一下（正常情况下只等几毫秒）。
        ChineseConverter.awaitReady()

        val key = track.key()

        // 手动锁定来源：跳过缓存与自动回退，直接按指定源/候选取词
        //
        // v1.19.57：改为从 [requestSettings] 取**一次**快照，而不是连调三次
        // SettingsStore.current()。三次读之间若有设置变更（用户刚好点了
        // 「锁定来源」），会读到一半新一半旧的状态，出现
        // 「候选属于 A 源、但 A 源已不在启用列表」这种自相矛盾的组合。
        // 同时 Repository 不再直接依赖全局 SettingsStore 单例。
        val snap = requestSettings.snapshot()
        val ovSource = snap.sourceOverride[key]
        val ovCand = snap.sourceOverrideCandidate[key]
        if (ovSource != null && ovSource in snap.enabledSources) {
            stage = LyricPerfTrace.Stage.FORCED
            val result = fetchForced(track, ovSource, ovCand)
            memoryPut(key, result)
            // ⭐ v1.19.72（P0-5 修复）：**强制来源的失败结果不进磁盘缓存**。
            //
            // ## 修复前的污染路径
            //
            // 用户 pin 了「酷狗」。酷狗对这个候选返回「无搜索结果」或「无歌词」
            // —— `networkFailed=false`（不是网络问题，是真的没有）。
            // 旧代码照样 `writeCache(key, result)` → 写进**负缓存（默认 3 天）**。
            //
            // 然后用户取消 pin → 走自动多源搜索 → `readCache(key)` 命中那条负缓存
            // → 直接返回「没有歌词」，**根本不去联网**。
            // 用户看到：取消 pin 后反而彻底没歌词了，只能等 3 天或清缓存。
            //
            // ## 为什么只拦"失败"不拦"成功"
            //
            // pin 成功命中的歌词是正常的、应当缓存（下次同一首直接命中，省流量）。
            // 只有"这次 pin 没拿到"才不该被记住——因为它只代表**那一个源**
            // 在这次没给，不代表其他源也没有。
            //
            // `networkFailed` 的情况本来就被 writeCache 拦掉了；
            // 这里补上「success 以外的一切」（空结果 + 纯占位）。
            if (result.lyric != null) {
                // v1.12.1：磁盘写挪到锁外（纯 IO，不必让同歌的第二个请求陪着等）
                writeCache(key, result)
            } else {
                // 不写盘，但也不留内存——否则 same-session 内切回这首歌
                // 会命中这个"pin 失败"的内存结果。
                memoryRemove(key)
            }
            return result
        }

        if (!forceRefresh) {
            memoryGet(key)?.let {
                stage = LyricPerfTrace.Stage.MEMORY_CACHE
                return it
            }
            readCache(key)?.let {
                memoryPut(key, it)
                stage = LyricPerfTrace.Stage.DISK_CACHE
                return it
            }
        }

        stage = LyricPerfTrace.Stage.NETWORK

        // v1.12.1：锁只罩住「网络取词 + 填内存缓存」，
        // 且按歌曲 key 粒度 —— 查这首歌不会挡住查别的歌。
        val result = lockFor(key).withLock {
            memoryGet(key)?.takeIf { !forceRefresh }?.let { return@withLock it }
            val r = fetchFromNetwork(track, order)
            // 网络失败**不进内存缓存**：否则这次「查不成」会在内存里钉死，
            // 下次切回这首歌时 memoryGet 直接命中，再也不会重试。
            // ⭐ v1.19.72 第三轮（第 2 项配套）：**纯文本不写内存缓存**。
            //
            // 与 writeCache 同一理由：内存命中同样会让"下次切回这首歌"
            // 直接拿到纯文本、不再尝试找时间轴歌词。
            // 写入时机见下方 writeCache 的注释。
            val rLyric = r.lyric
            val isPlain = rLyric != null && isPlainTextFallback(rLyric)
            if (!r.networkFailed && !isPlain) memoryPut(key, r)
            r
        }
        // 磁盘写必须在锁外：writeCache 是文件 IO，
        // 放在锁内会让「同歌并发」白等一次落盘。
        writeCache(key, result)
        return result
        } finally {
            // v1.19.69（P2-7）：无论成功、失败还是取消，都把耗时记下来。
            // 异常路径尤其重要——「取词很慢然后失败了」和「立刻失败」
            // 是完全不同的问题，只看成功样本会漏掉前者。
            LyricPerfTrace.recordLoad(
                android.os.SystemClock.elapsedRealtime() - startedAt,
                stage,
            )
        }
    }

    /**
     * 手动锁定来源时的取词：只用 [sourceId]，若给了 [candidateId] 则直接取该候选，
     * 否则在该源按匹配度选最佳候选。失败返回带原因的 LyricResult（不回退其它源）。
     */
    private suspend fun fetchForced(track: TrackInfo, sourceId: String, candidateId: String?): LyricResult {
        val source = allSources.firstOrNull { it.id == sourceId } ?: return LyricResult(null, null)
        val attempts = ArrayList<SourceAttempt>()
        val outcome = try {
            source.searchMerged(track)
        } catch (t: Throwable) {
            // v1.12.1：取消放行（见 fetchFromNetwork 里同一注释）
            if (t is CancellationException) throw t
            attempts += failed(source, tr("搜索失败：${t.message}", "Search failed: ${t.message}", "搜尋失敗：${t.message}"))
            // 同 fetchFromNetwork：异常属「没查成」，不能当「没歌词」写负缓存
            return LyricResult(null, null, attempts, networkFailed = true)
        }
        // 源自己报告「没查成」
        if (outcome.failed) {
            attempts += failed(source, tr("网络或接口异常", "Network or API error", "網路或介面異常"))
            return LyricResult(null, null, attempts, networkFailed = true)
        }
        val candidates = outcome.candidates
        val cand = if (candidateId != null) candidates.firstOrNull { it.id == candidateId }
        else candidates.maxByOrNull { scoreMerged(track, it) }
        if (cand == null) {
            attempts += failed(source, tr("无搜索结果", "No search results", "無搜尋結果"))
            return LyricResult(null, null, attempts)
        }
        val fetched = try {
            source.fetch(cand)
        } catch (t: Throwable) {
            // v1.12.1：取消放行（见 fetchFromNetwork 里同一注释）
            if (t is CancellationException) throw t
            attempts += failed(source, tr("取词失败：${t.message}", "Fetch failed: ${t.message}", "取詞失敗：${t.message}"))
            return LyricResult(null, null, attempts, networkFailed = true)
        }
        // v1.18.0：源自己报告「没查成」⇒ 不写负缓存，安排退避重试。
        // 旧代码这里把 failed 与 none 一起记成「无歌词」，
        // 于是用户点重取 → 写负缓存 → 再点还是命中缓存 → 什么都不显示。
        if (fetched.failed) {
            attempts += failed(source, tr("《${cand.title}》取词请求失败", "Fetch request failed for ${cand.title}", "《${cand.title}》取詞要求失敗"))
            return LyricResult(null, null, attempts, networkFailed = true)
        }
        val raw = fetched.lyric
        if (raw == null) {
            attempts += failed(source, tr("《${cand.title}》无歌词", "No lyrics for ${cand.title}", "《${cand.title}》無歌詞"))
            return LyricResult(null, null, attempts)
        }
        val lyric = when (raw.format) {
            RawFormat.QRC -> QrcParser.parse(raw.main, raw.translation, source.id)
            RawFormat.YRC -> YrcParser.parse(raw.main, raw.translation, source.id)
            RawFormat.KRC -> KrcParser.parse(raw.main, raw.translation, source.id)
            RawFormat.LRC -> LyricParser.parse(raw.main, raw.translation, source.id)
        }
        // ⭐ v1.19.72 第三轮（第 3 项）：**纯文本在这里必须能作为降级返回**。
        //
        // ## 修复前后的差异
        //
        // 上一版把 `isPlaceholder` 改成"有纯文本 ⇒ 返回 true"（为了让它不阻断
        // 自动搜索的后续源）。副作用是：**强制来源路径也复用了同一个判据**，
        // 于是用户 pin 了某个源、该源只给纯文本时，这里判 true → 直接返回空
        // → 用户什么都看不到。
        //
        // 自动路径与强制路径的真实需求不同：
        //   · 自动：纯文本不该拦住"去别的源找更好的"
        //   · 强制：用户明确指定了这个源，它给什么就该给用户什么（哪怕不能滚）
        //
        // 现在判据拆开了：`isPlaceholder` 只判"真占位"（空 / 暂无歌词 / 纯音乐），
        // 纯文本**不是**占位，所以这里自然放行。不需要额外的分支。
        if (isPlaceholder(lyric)) {
            attempts += failed(source, tr("《${cand.title}》仅占位歌词", "${cand.title} only has placeholder lyrics", "《${cand.title}》僅有佔位歌詞"))
            return LyricResult(null, null, attempts)
        }
        if (isPlainTextFallback(lyric)) {
            // 记录下来，便于诊断页显示"该源只提供了纯文本"
            attempts += SourceAttempt(
                sourceId = source.id,
                displayName = source.displayName,
                ok = true,
                note = tr(
                    "强制来源仅纯文本(无时间轴)，作为降级返回",
                    "Forced source returned plain text only (no timeline), used as fallback",
                    "強制來源僅純文字(無時間軸)，作為降級返回",
                ),
            )
        }
        attempts += SourceAttempt(
            sourceId = source.id,
            displayName = source.displayName,
            ok = true,
            note = tr("锁定来源 · 《${cand.title}》", "Pinned source · ${cand.title}", "鎖定來源 · 《${cand.title}》"),
        )
        return LyricResult(lyric, source.id, attempts)
    }

    /** 调试页用：列出某个源的候选与得分（同时用繁体原词与简体变体检索）。 */
    suspend fun debugSearch(track: TrackInfo, sourceId: String): List<Pair<Candidate, Double>> {
        val source = allSources.firstOrNull { it.id == sourceId } ?: return emptyList()
        return withContext(Dispatchers.IO) {
            try {
                source.searchMerged(track).candidates
                    .map { it to scoreMerged(track, it) }
                    .sortedByDescending { it.second }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }

    /**
     * 按检索变体逐个检索后**合并**成一个结果。
     *
     * v1.12.7：抽出来是因为三处调用（主取词 / 锁定来源 / 调试页）都要做同一件事，
     * 各写一份很容易漏掉 `source.search()` 那一步或漏合并 `failed`。
     *
     * 合并规则：候选累加去重；**任一变体失败即整体算失败** ——
     * 因为只要有一次请求没打通，就不能断定「这首歌没有歌词」。
     *
     * v1.13.9：变体之间改为**并发**。
     *
     * 原来串行是为了省流量，但代价是时间翻倍：只要歌名含一个繁体字
     * （绝大多数中文歌名都含），检索量与耗时都会 ×2。而三个源本身
     * 也是串行的，于是最坏情形是「繁简 × 三源」= 六段等待相加。
     *
     * 改成并发后总耗时取「最长的一段」而非「之和」。
     * 注意 [awaitAll] 不会因为某个协程失败而取消其余协程 ——
     * 异常已在下面各自的 try里消化掉，这里拿到的都是正常返回值。
     */
    private suspend fun LyricSource.searchMerged(track: TrackInfo): SearchOutcome {
        val variants = searchVariants(track, this)
        // 单变体（歌名本就是简体 / 纯英文）时不必付coroutineScope 的开销，
        // 直接走原路径，行为与并发版完全一致。
        if (variants.size == 1) {
            val o = search(variants[0])
            return SearchOutcome(o.candidates, o.failed)
        }
        val outcomes = coroutineScope {
            variants.map { v -> async { search(v) } }.awaitAll()
        }
        val acc = ArrayList<Candidate>()
        var anyFailed = false
        for (o in outcomes) {
            anyFailed = anyFailed || o.failed
            acc += o.candidates
        }
        val merged = acc.distinctBy { it.sourceId + ":" + it.id }
        return SearchOutcome(merged, anyFailed)
    }

    /**
     * 综合匹配度：标题权重最高，歌手次之，时长做校验。
     *
     * v1.19.61：实现移到 [CandidateMatcher]（纯函数，便于单独验证），
     * 这里保留公开入口，调试页与既有调用方不用改。
     */
    fun score(track: TrackInfo, c: Candidate): Double = CandidateMatcher.score(track, c)

    /**
     * 检索变体：现在有两类。
     *
     * 1. **繁简变体**（原有）：歌名/歌手含繁体时额外生成一份简体副本，
     *    避免 Spotify 广播态里的繁体歌名在网易云 / 酷狗扑空
     *    （这两个源里的中文歌名基本都是简体）。
     * 2. **歌手别名变体**（v1.15.0 新增）：同一个歌手在不同平台名字不同
     *    （如酷狗叫「Eric周兴哲」而播报方叫「周兴哲」），
     *    见 [ArtistAliases]。
     *
     * ## 变体会相乘，必须严格控制
     *
     * 每个变体都要向三个源各发一次搜索。变体数是**乘性**的：
     * 0 个别名 → 繁简最多 2 变体 → 6 次搜索；
     * 1 个别名 → 最多 3 变体 → 9 次搜索；
     * 2 个别名 → 最多 4 变体 → 12 次搜索。
     * 耗时因为并发仍是「最长的一段」，但**请求数是实打实的**。
     *
     * 因此别名变体只在 **确实命中别名表** 时才生成 ——
     * 没有别名的普通歌曲，请求数与改动前完全一致，一分钱不多花。
     * （[ArtistAliases.hasAlias] 是 O(1) 查表，不遍历整张表。）
     *
     * ## 去重
     *
     * 别名可能与原名相同、或多个别名归一化后相同（如「JJ Lin」与「JJLin」），
     * 这里按归一化结果去重，避免白发重复请求。
     *
     * ## v1.18.0：按源区分「要不要发繁体」
     *
     * 原来的 [searchVariants] 对所有源统一发「原词 + 简体」，于是每个源
     * 都收到了两个变体。但**国内源的曲库本身就是简体**（网易云/酷狗的
     * 中文条目由平台统一维护，不存在繁体版本），发繁体过去必然扑空，
     * 纯属浪费一次请求，还平白拉长并发等待。
     *
     * 现在的分派：
     *  - [DOMESTIC_SOURCE_IDS]（网易云、酷狗）：**只发简体**。
     *  - 其他（lrclib 等海外兜底）：**保持原样**，繁简都发 ——
     *    海外库确实存在繁体条目，转简反而可能漏。
     *
     * 实测（Python 复刻，`.workbuddy/tmp_domestic_simp.py`）：
     * 繁体歌名 + 有别名时，国内源变体数 4 → 2，海外兜底 4 → 4 完全不变。
     *
     * ⚠️ 别名必须只挂在**实际会发出的 base** 上（见代码里的 bases）。
     * 别名会跟着 base 一起变简繁，若国内源也挂繁体 base，
     * 会造出「這個世界|Eric周興哲」这种永远不发的组合 —— 白占位。
     * 这个 bug 是验证脚本的断言打回来的，读代码时看不出来。
     */
    private fun searchVariants(track: TrackInfo, source: LyricSource): List<TrackInfo> {
        val out = LinkedHashSet<TrackInfo>()

        // 1) 原词 + 简体变体。国内源只发简体。
        val simp = ChineseConverter.simplify(track)
        val domestic = source.id in DOMESTIC_SOURCE_IDS
        // **实际会发出去的 base 列表** —— 别名只挂在这些 base 上。
        //
        // 别名与繁简无关（它是歌手名），但它会**跟着 base 一起变成繁体/简体**，
        // 所以国内源必须只挂简体 base：挂繁体 base 会造出
        // 「這個世界|Eric周興哲」这种国内源永远不发的组合 ——
        // 白占位（还可能被误算进请求数），纯浪费。
        val bases = if (domestic) listOf(simp) else listOf(track, simp)
        for (b in bases) out += b

        // 2) 歌手别名变体
        for (base in bases) {
            for (alias in ArtistAliases.aliasesFor(base.artist)) {
                val v = ArtistAliases.variantOf(base, alias)
                // 按 key 去重：不同别名可能指向同一首歌（SongKey 含歌名+歌手）
                if (out.none { it.key() == v.key() }) out += v
            }
        }
        return out.toList()
    }

    /**
     * v1.18.0：曲库为简体的国内源，检索时**只发简体变体**。
     *
     * 网易云与酷狗的中文条目由平台自己维护（不存在繁体版本），
     * 所以拿繁体去搜必然扑空。海外兜底（lrclib）不在此列 ——
     * 它的库里确实有繁体条目，转简可能反而漏掉。
     *
     * 取值必须与各Source 的 `override val id` **逐字一致**：
     * netease / kugou / lrclib。
     */
    private val DOMESTIC_SOURCE_IDS = setOf("netease", "kugou")

    /**
     * 同时按繁体原词与简体变体打分取较优者，兼容「源返回简体候选 / 源返回繁体候选」。
     *
     * ## v1.15.0：这里**必须**永远收播报原名，不能收别名变体
     *
     * [searchVariants] 会为歌手别名生成额外的 `TrackInfo` 变体去检索，
     * 那些变体的 `artist` 是别名（如「Eric周兴哲」）。
     * 打分时**绝不能**用它们——一旦用上，别名就参与了「认定同一人」：
     * 一次错误映射会让别的歌手的候选被判为同一个人。
     *
     * 拿错歌词远比取不到歌词糟糕，所以别名只负责「多搜几遍」，
     * 认定始终交给这里的原名比对。
     */
    private fun scoreMerged(track: TrackInfo, c: Candidate): Double =
        CandidateMatcher.scoreMerged(track, c)


    /**
     * v1.13.8：多源聚合改为「**检索一次 + 八轮递降比对**」。
     *
     * ## 两阶段
     *
     * 1. **检索阶段**：按 [order] 把每个启用的源各搜一次，候选连同得分
     *    存进 [SourcePool]。繁简双路合并、打分、排序都在这里做完。
     * 2. **比对阶段**：按 [SCORE_LADDER] 从 1.00 降到 0.70 逐轮放宽，
     *    每轮都从 `order` 的第一个源重新扫，任一轮取到有效歌词即返回。
     *
     * ## 为什么必须先全部检索、而不是每轮现搜
     *
     * 用户的原始要求：候选只获取一次，后续各轮拿缓存比对，
     * 以免重复占用网络与性能。这不只是省流量 —— 酷狗一次检索要走
     * 「歌曲库 → 补 hash → 取 krcs元」三跳网络，八轮各搜一次是二十四跳。
     *
     * 候选池是方法内的局部变量，返回时即释放，不跨歌、不占常驻内存。
     *
     * ## 为什么每轮都要从头扫
     *
     * 若第一轮就把三个源扫完再降档，退化成「源优先级绝对」：
     * 酷狗有 0.75 就直接用，网易云有 0.99 根本不看。
     * 现在的规则是「全局最高分优先，同分时靠前的源优先」。
     */
    private suspend fun fetchFromNetwork(track: TrackInfo, order: List<String>): LyricResult {
        val attempts = ArrayList<SourceAttempt>()
        val sources = order.mapNotNull { id -> allSources.firstOrNull { it.id == id } }

        // ---------- 阶段一：各源**并发**检索一次，候选留池 ----------
        //
        // v1.13.9：三个源原本是一个搜完再搜下一个，而它们互不依赖。
        // 最坏情形（繁体歌名 + 网易云首个 host 不通）是
        // 「繁简 × 三源」六段等待**相加**；改成并发后取「最长的一段」。
        //
        // 源之间并发、源内部串行（酷狗那 3 次 hash 仍逐个查）：
        // 后者是刻意保留的—— 网易云未认证接口有 IP 级限流，
        // 把总并发数压到「同一时刻 1~2 个请求」换取稳定性。
        // 真正的大头是「等三个源」而不是「源内多跳」。
        val searched = coroutineScope {
            sources.map { source ->
                async {
                    // 异常在这里就地消化成 failed 标记，不让协程整体崩掉 ——
                    // 一个源挂掉不该影响另外两个的结果。
                    // v1.12.1：取消必须放出去，否则用户切歌后旧歌仍在占着 IO 线程。
                    val outcome = try {
                        source.searchMerged(track)
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        null
                    }
                    source to outcome
                }
            }.awaitAll()
        }

        // v1.13.9：网络失败判定由「任一源失败」改为「**全部源失败**」。
        //
        // 串行时代那条「任一失败即失败」碰巧是对的 —— 因为只要有一个源
        // 成功给出结果就会直接 return，那标记根本用不上；真正会走到
        // 「三个源都没结果」时，任一源成功查完就足以证明网络是通的。
        //
        // 并发后必须改：假设酷狗与 Lrclib 正常返回「没有」而网易云超时，
        // 旧判定会给这次结果打上 networkFailed，于是**不写负缓存** ——
        // 明明网络大体可用，却让这首歌每次切歌都重新联网三源，
        // 白白浪费流量。改成「全部失败」后，这种情况能正常写负缓存。
        //
        // 极端情况（全部源都失败）时行为与旧版一致：仍然不写负缓存，
        // 下次重试，不会把「没查成」固化成「没有歌词」。
        val allSearchFailed = searched.all { (_, outcome) -> outcome == null || outcome.failed }
        var networkFailed = allSearchFailed

        val pools = ArrayList<SourcePool>(sources.size)
        for ((source, outcome) in searched) {
            if (outcome == null) {
                attempts += failed(source, tr("搜索失败", "Search failed", "搜尋失敗"))
                continue
            }
            // 源自己报告「没查成」（网络/风控/结构异常）
            if (outcome.failed) {
                attempts += failed(source, tr("网络或接口异常", "Network or API error", "網路或介面異常"))
                continue
            }
            val candidates = outcome.candidates
            if (candidates.isEmpty()) {
                attempts += failed(source, tr("无搜索结果", "No search results", "無搜尋結果"))
                continue
            }

            // 打分、降序、截断 —— 全部在检索阶段做完，八轮里不再重算。
            val ranked = candidates.map { it to scoreMerged(track, it) }
                .sortedByDescending { it.second }
                .take(MAX_CANDIDATES_PER_SOURCE)
            // 低于门槛的候选连池都不进：它在八轮里一次都不会被命中。
            val usable = ranked.filter { it.second >= MIN_ACCEPT_SCORE }
            if (usable.isEmpty()) {
                attempts += failed(
                    source,
                    tr("最佳匹配 %.2f < %.2f", "Best match %.2f < %.2f", "最佳匹配 %.2f < %.2f").format(ranked.first().second, MIN_ACCEPT_SCORE),
                )
                continue
            }

            pools += SourcePool(source, usable)
        }

        // ---------- 阶段二：按阈值从高到低逐轮放宽，每轮从头扫 ----------
        //
        // 取词阶段的网络异常同样影响负缓存判定（见 [LyricResultSelector.select] 内注释），
        // 所以用回调把结果带回，而不是让阶段二自己处理缓存 —— 它不碰缓存。
        var networkFailedByFetch = false
        // ⭐ v1.19.72 第三轮修复：纯文本降级的暂存位提到**八轮之外**。
        //
        // ## 修复前的缺陷（跨轮短路）
        //
        // 原来纯文本 fallback 是 `select()` 的**局部变量**，每次调用都重置：
        //
        //     for ((index, threshold) in SCORE_LADDER.withIndex()) {
        //         val hit = select(pools, threshold, ...)   // 内部 return fallback
        //         if (hit != null) return hit               // ← 第 1 轮就返回纯文本
        //     }
        //
        // 第 1 轮（阈值 1.00）若只有纯文本，select 把它当降级返回，
        // 调用方看到非 null 立刻 return —— **0.97/0.95/0.90… 七轮全部跳过**。
        // 时间轴歌词哪怕只差 0.10 分（0.90 档）也永远没机会被尝试。
        //
        // 用户表现：明明其他源有可滚动的时间轴歌词，却只拿到不滚动的纯文本。
        //
        // ## 修复后
        //
        // `selectWithFallback` 把 hit 与 fallback 分开返回：
        //   · hit 非空 → 真要的歌词，立即返回
        //   · hit 为空、fallback 非空 → **只暂存，继续下一轮**
        //   · 八轮全部走完仍无 hit → 才返回暂存的 fallback
        //
        // ⚠️ 这个循环结构与 `ScoreLadderFallbackTest.runEightRounds` 必须保持同构，
        // 改了这里请同步改测试（或反过来）。
        var plainTextFallback: LyricResult? = null
        for ((index, threshold) in SCORE_LADDER.withIndex()) {
            val outcome = resultSelector.selectWithFallback(
                pools = pools,
                threshold = threshold,
                roundNo = index + 1,
                attempts = attempts,
                onFetchFailed = { networkFailedByFetch = true },
            )
            if (outcome.hit != null) return outcome.hit
            if (plainTextFallback == null && outcome.fallback != null) {
                plainTextFallback = outcome.fallback
            }
        }
        if (networkFailedByFetch) networkFailed = true

        // 八轮都没有时间轴歌词：有纯文本就降级返回，否则真没有。
        if (plainTextFallback != null) return plainTextFallback

        return LyricResult(null, null, attempts, networkFailed)
    }

    /**
     * 构造一条「该源失败」的尝试记录。
     *
     * ## v1.19.69 补记
     *
     * 抽取 [LyricResultSelector] 时，我把这个函数连同 `pickFromPools` 一起
     * 删掉了，但 `fetchFromNetwork` 里还有 11 处在用它 —— CI 直接报了
     * 11 个 `Unresolved reference 'failed'`。
     *
     * 教训：`failed()` 是**检索阶段与选择阶段共用**的小工具，
     * 不该跟着某一个函数一起搬。它留在 Repository 里，
     * [LyricResultSelector] 内部另有一份同签名的私有实现（两处都只做
     * 一行数据组装，重复的成本远低于强行共享一个 internal 工具类）。
     */
    private fun failed(source: LyricSource, reason: String) =
        SourceAttempt(source.id, source.displayName, false, reason)

    /**
     * **真占位**：完全没有可用内容。
     *
     * v1.19.72 第三轮整改：从原来"什么都判"的单一大函数拆成三个明确判据之一。
     *
     * | 判据 | 含义 | 调用方处置 |
     * | --- | --- | --- |
     * | [isPlaceholder] | 无任何可用内容（空 / "暂无歌词" / "纯音乐"） | 丢弃 |
     * | [isPlainTextFallback] | 有内容但无时间轴 | 暂存为降级 |
     * | [isValidTimelineLyric] | 有时间轴且行数达标 | 命中，可写正缓存 |
     *
     * **纯文本不属于占位**——它有内容，只是不能滚动。所以这里对纯文本返回 false。
     */
    private fun isPlaceholder(lyric: Lyric): Boolean {
        // 有纯文本 ⇒ 有内容 ⇒ 不是占位（但不等于"命中"，见 isPlainTextFallback）
        if (!lyric.plainText.isNullOrBlank()) return false
        if (lyric.lines.isEmpty()) return true
        if (lyric.lines.size < MIN_VALID_LINES) {
            val txt = lyric.lines.firstOrNull()?.text.orEmpty()
            // 这是内容识别标记（歌词正文里就写「暂无歌词」），不是界面文案
            return txt.contains("暂无歌词") || txt.contains("纯音乐") ||  // I18N_DATA
                txt.contains("instrumental")
        }
        return false
    }

    /**
     * **纯文本降级**：有文本内容但没有时间轴。
     *
     * 用于区分"能看但不能滚"与"真占位"。
     * 这类结果：
     *  - **可以**作为最后的降级返回给用户（总比空白好）
     *  - **不可以**进入普通的 30 天时间轴正缓存（见 [writeCache]）
     */
    private fun isPlainTextFallback(lyric: Lyric): Boolean =
        !lyric.plainText.isNullOrBlank() && lyric.lines.isEmpty()

    /**
     * **有效时间轴歌词**：可以正常显示并滚动。
     *
     * 这是唯一允许写进普通正缓存的形态（v1.19.72 第 2 项：真正接入 [writeCache]）。
     *
     * 条件：无 plainText、有行、行数达标、非占位。
     */
    private fun isValidTimelineLyric(lyric: Lyric): Boolean =
        lyric.plainText.isNullOrBlank() &&
            lyric.lines.isNotEmpty() &&
            !isPlaceholder(lyric)

    // ---------------- 本地缓存 ----------------
    //
    // v1.19.56：磁盘缓存的全部实现已拆到 LyricDiskCache.kt。
    // 这里只留一行委托 + 业务侧的「网络失败不落盘」判断。
    //
    // 拆分理由：缓存读写/淘汰与「取词编排」无关，混在一起时
    // 改 TTL 或淘汰策略要在 900 行里翻找，风险高且无法单独替换。
    // v1.19.72：LyricDiskCache 改为接收 cacheDir（原为 Context），
    // 生产行为不变，但该类现在可在 JVM 单测里用临时目录构造。
    private val diskCache: LyricDiskCache by lazy { LyricDiskCache(app.cacheDir) }

    private fun readCache(key: String): LyricResult? = diskCache.read(key)

    private fun writeCache(key: String, result: LyricResult) {
        // 网络失败不落盘：若是把「没查成」写成负缓存，
        // 熄屏切歌时的一次网络抖动就会把这首歌锁死 3 天，
        // 表现为亮屏后一直「没找到歌词」而手动重取却能拿到。
        if (result.networkFailed) return

        // ⭐ v1.19.72 第三轮（第 2 项）：**纯文本降级不进普通正缓存**。
        //
        // ## 修复前的问题
        //
        // 上一版加了 `isValidTimelineLyric`，但**从未被调用**——是个死函数。
        // 于是纯文本降级结果照样走 `diskCache.write(key, result)`，
        // 写进普通的 30 天时间轴正缓存。后果：
        //
        //   · 下次同一首歌直接命中这条纯文本缓存 → 不再联网找时间轴歌词
        //   · 用户看到"歌词又不滚动了"，且重取无效（缓存命中）
        //   · 要等 30 天或手动清缓存
        //
        // ## 现在的策略
        //
        // 按结果形态分三类处置：
        //
        // | 形态 | 普通正缓存（30天） | 说明 |
        // | --- | --- | --- |
        // | 时间轴歌词 | ✅ 写 | 这是要的形态 |
        // | 纯文本降级 | ❌ 不写 | 见下方独立策略 |
        // | 空结果 | ✅ 写（负缓存 3 天） | 避免反复打网络 |
        //
        // ## 纯文本的独立缓存策略
        //
        // **不缓存**。理由：
        //
        // 1. 纯文本是"次优结果"，它的价值恰恰在于"别的源也可能有更好的"。
        //    一旦缓存，就永久性地剥夺了后续找时间轴歌词的机会。
        // 2. 它的获取成本不高（一次 fetch），而错误缓存的代价是 30 天错误。
        // 3. 没有独立的 TTL 语义需要维护 —— 少一个可能出错的地方。
        //
        // 代价：同一首歌如果只有纯文本，每次播放都要重新联网取一次。
        // 这个代价是可接受的：真出现这种情况说明该歌的歌词生态本身很差，
        // 而"反复尝试可能拿到更好的"正是我们想要的行为。
        if (!shouldCacheToTimelineSlot(result)) {
            // 纯文本：不写盘，也不写内存（避免同 session 内命中而不再尝试）
            return
        }

        diskCache.write(key, result)
    }

    /**
     * 缓存准入判定：这条结果能否进入**普通时间轴正缓存**。
     *
     * ## 为什么抽成独立函数
     *
     * 这是"纯文本不污染正缓存"这条规则的**唯一落点**。
     * 内联在 [writeCache] 里无法单测（`writeCache` 需要 `Context` + 磁盘）。
     * 抽成纯函数后，`CacheAdmissionTest` 可以精确断言各种形态的准入结果。
     *
     * ## 规则
     *
     * | 结果形态 | 准入 | 理由 |
     * | --- | --- | --- |
     * | 网络失败 | ❌ | 一次熄屏抖动会锁死 3 天 |
     * | 有时间轴歌词 | ✅ | 正常命中 |
     * | 纯文本降级 | ❌ | 会让"去别的源找更好的"永久失效 |
     * | 空结果 | ✅ | 负缓存，避免反复打网络 |
     *
     * 注意最后一行的反直觉之处：**空结果要缓存，纯文本不要**。
     * 因为空结果代表"确实没有"，而纯文本代表"有但不够好"——
     * 后者的正确处置是"继续找"，而不是"记住它"。
     */
    internal fun shouldCacheToTimelineSlot(result: LyricResult): Boolean {
        if (result.networkFailed) return false
        val lyric = result.lyric ?: return true   // 空结果 → 负缓存
        return !isPlainTextFallback(lyric)
    }

    private fun pruneDiskCache() = diskCache.prune()
}
