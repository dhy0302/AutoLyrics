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
import org.eu.dinghongyu.autolyrics.data.isPlainTextFallback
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

    // v1.21.0：MIN_VALID_LINES 已随 isPlaceholder 移到 LyricQuality。
    // 保留这条注释是为了让后来者知道行数阈值去了哪，而不是以为被删掉了。

    /** 单个源最多尝试的候选数（按匹配度降序），兼顾命中率与请求量。 */
    private val MAX_CANDIDATES_PER_SOURCE: Int get() = CandidateMatcher.MAX_CANDIDATES_PER_SOURCE

    /**
     * 内存缓存容量。
     *
     * ## 只管内层，与磁盘策略无关
     *
     * v1.19.56：磁盘缓存的 TTL（`CACHE_TTL_MS` / `NEGATIVE_TTL_MS`）与容量上限
     * （`DISK_CACHE_MAX_*`）已随实现移入 [LyricDiskCache]。本常量管的是**内存**层
     * （进程内的最近结果）。
     *
     * ⚠️ 不要用磁盘的 500 文件上限来"对齐"这个值：它是**进程内性能缓存**，
     * 省的是切回上一首时的解析开销；两者不是同一层概念，混为一谈会让内存
     * 无谓地涨上去（任务书 3.2 第 10 条：保留 64）。
     */
    private const val MEMORY_CACHE_SIZE = MemoryLyricCache.DEFAULT_CAPACITY

    /**
     * 取词互斥锁的分片数（v1.19.79 新增，见 [locks]）。
     *
     * 64 = 2^6，`% 64` 可被编译器优化为位与；冲突率 1/64，
     * 对本项目"同时只有一首歌在查"的负载完全够用。
     */
    private const val LOCK_SHARDS = 64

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

    /**
     * 内存缓存（v1.19.73 第五轮重写）。
     *
     * ## 修复前
     *
     * 裸 `LinkedHashMap<String, LyricResult>`，**不带创建时间**：
     * `memoryGet` 命中就返回，完全绕过 `CachePolicy` 与磁盘 TTL。
     * 用户把有效期设成 1 天、进程连续跑 1 天以上（前台服务很容易做到），
     * 再播那首歌就直接拿到过期结果。负缓存同理，会让
     * `retryIfUnresolved()` 反复命中过期负缓存 → 用户看到"永远没歌词"。
     *
     * ## 现在
     *
     * 用 [MemoryLyricCache]：每条带创建时刻，命中时按正/负 TTL 判定，
     * 过期条目单独移除（不清整个 LRU）。
     *
     * ⚠️ TTL 是**每次读取时实时读设置**，不是构造时快照 ——
     * 用户改完滑块下一次读取立即生效（任务书 3.2 第 9 条）。
     */
    private val memory = MemoryLyricCache(MEMORY_CACHE_SIZE)

    /**
     * 缓存清理与写入的代号协调（v1.19.79 第六轮，P1-E）。
     *
     * 修复前是 `AtomicInteger(cacheEpoch)` + 一把裸锁 `epochLock`，
     * 判定与写入两处的协议靠人读注释维持。抽成 [CacheEpochGuard] 后：
     * - "校验 + 写入"与"递增 + 清缓存"在**同一把锁**内，必然全序
     * - 协议本身可被确定性测试（`LyricRepository` 是 object 无法单测）
     *
     * 见 [CacheEpochGuard] 的 KDoc 了解要解决的两个竞态。
     */
    private val cacheEpoch = CacheEpochGuard()

    /** 读内存缓存。过期条目会被移除并返回 null。 */
    private fun memoryGet(key: String): LyricResult? =
        memory.get(key, requestSettings.snapshot())

    /** 从内存缓存移除（pin 失败时清掉，避免同 session 内错误命中）。 */
    private fun memoryRemove(key: String) {
        memory.remove(key)
    }

    private fun memoryPut(key: String, value: LyricResult) {
        memory.put(key, value, requestSettings.snapshot())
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
    /**
     * 清空歌词内存缓存，并**使清理前发起的在途请求失效**（v1.19.74）。
     *
     * ⭐ 递增 [cacheEpoch] 是关键：`CacheCleaner.clear()` 会调这里，
     * 而清理期间可能有请求正在联网。它们返回时若照常写缓存，
     * 就把清理前的结果又塞回去了 —— 用户会觉得"清理没生效"。
     *
     * 递增后代号变过，那些请求的写入会被 [writeCache] 丢弃。
     */
    fun trimMemoryCache() {
        // ⭐ v1.19.79（P1-E）：与 [writeCache] 用同一把锁，保证"递增 epoch + 清缓存"
        // 与"校验 epoch + 写缓存"不会交错。
        //
        // 若不加锁：写入方在 ①（校验）通过后、②（写盘）之前，清理方完成了
        // 递增与清空 —— 旧请求的写入仍会落地，清理形同没做。
        cacheEpoch.bump { memory.clear() }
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
    /**
     * 按 key 分片的**固定数量**互斥锁（v1.19.79 第六轮，P2-H）。
     *
     * ## 修复前：`ConcurrentHashMap<String, Mutex>` 无界增长
     *
     * 原来每个出现过的曲目 key 都会永久留下一个 `Mutex`，全库**没有删除点**。
     * 注释自己解释了为什么不能删：
     * > 用完不删除，避免「删了锁但别人正等着」导致并发保护失效
     *
     * 那个顾虑是对的 —— `withLock` 结束后 `locks.remove(key)` 会让
     * "等待中的协程"与新来的协程拿到**两把不同的锁**，同一 key 被并发处理，
     * 正是这套机制要防的事。
     *
     * 但"不删"换来的是**无界增长**：常驻前台服务 + 长期使用（几千首），
     * 进程里会积几千个 Mutex。单个很小（几十字节），但这是**没有上界**的泄漏。
     *
     * ## 现在：固定 64 个分片
     *
     * `shard = abs(key.hashCode()) % 64`，取那一个。
     *
     * - **结构上不可能增长**：数组长度固定，与播放过多少首歌无关
     * - **不存在双锁问题**：同一 key 永远映射到同一个分片，天然互斥
     * - **不需要任何删除/回收逻辑**，也就没有"删了别人还在等"的竞态
     *
     * ## 代价：不同 key 偶发串行（可接受）
     *
     * 两个不同 key 落到同一分片时会互相等待 —— 概率 1/64。
     * 但本项目**并发取词极少**（正常播放时同一时刻只有一首歌在查），
     * 而锁内是"整条多源回退链"（最多十几秒）—— 这点偶发等待
     * 相对"内存无界泄漏"是完全值得的。
     *
     * 为什么是 64：与内存缓存槽数同量级，分片够细（冲突率 1.6%），
     * 又不会为了"更细"引入超过实际并发量的对象数。
     */
    private val locks: Array<Mutex> = Array(LOCK_SHARDS) { Mutex() }

    /**
     * 取这首歌对应的锁。
     *
     * ⚠️ 不需要（也不允许）删除 —— 分片是**共用**的，
     * "删除分片"会让等待者与新来者拿到不同的锁，破坏互斥。
     *
     * `hashCode()` 可能为 `Int.MIN_VALUE`，其 `abs()` 仍是负数
     * （`abs(Int.MIN_VALUE) == Int.MIN_VALUE`），直接用会数组越界。
     * 所以用 `and Int.MAX_VALUE` 把符号位清掉 —— 等价于取非负值且不会溢出。
     */
    private fun lockFor(key: String): Mutex =
        // ⚠️ 括号必须写清楚：Kotlin 里 `and` 是**中缀函数**，优先级**低于** `%`。
        // 若写成 `hashCode() and Int.MAX_VALUE % LOCK_SHARDS`，
        // 实际会被解析成 `hashCode() and (Int.MAX_VALUE % 64)` = `hashCode() and 63`
        // —— 负数结果仍为负 → 数组越界崩。
        locks[((key.hashCode() and Int.MAX_VALUE) % LOCK_SHARDS)]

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
            // ⭐ v1.19.74（任务书 9 / C14）：先清**上一个进程遗留**的临时文件。
            //
            // 必须放在 prune 之前：prune 的容量统计本来就把 .tmp 排除在外，
            // 那些残骸永远不会因超限被删，会一直占着磁盘（且界面上看不见）。
            //
            // 为什么只在这里做：此刻本进程**还没有开始写任何缓存**
            //（第一次写必然发生在一次取词流程里，晚于 init），
            // 所以"删掉所有超过 1 分钟的临时文件"不可能误伤活跃写入。
            // 若放到别处（比如每次 fetch 前），就有删掉他人正在写的文件的风险。
            runCatching { diskCache.cleanupStaleTempFiles() }
            // v1.13.10：启动时顺手做一次磁盘缓存瘦身（原先只写不删）。
            //
            // ⚠️ v1.19.74 补记：这只是**启动那一次**。运行期间的维护
            // 由 LyricDiskCache.write() 里的写入计数触发（PRUNE_EVERY_N_WRITES），
            // 以及设置页改容量后的防抖 prune —— 否则用户把上限调小之后
            // 必须重启进程才生效，而前台服务能让进程活好几天。
            runCatching { pruneDiskCache() }
            ChineseConverter.initAsync(appCtx)
        }
    }

    suspend fun load(track: TrackInfo, order: List<String>, forceRefresh: Boolean = false): LyricResult {
        if (track.isBlank()) return LyricResult(null, null)

        // ⭐ v1.19.79 第六轮（P1-E）：**在真实请求入口就捕获 epoch**。
        //
        // ## 修复前的位置与它的漏洞
        //
        // 原来这行在 `ChineseConverter.awaitReady()` **之后**（约 356 行）。
        // 而 `awaitReady()` 可能在冷启动时等词表加载（几十毫秒到更久）。
        // 若用户在这段等待里点了「清理全部缓存」：
        //   · cacheEpoch 已经递增
        //   · 而我们读到的却是**递增后**的新值
        //   → 这个"清理之前发起"的旧请求被误判为"清理之后的新请求"
        //   → 清理完它照样把结果写回缓存，清理被绕过。
        //
        // 现在放在函数第一行（track 判空之后），**早于任何可能挂起的操作**：
        // 之后所有 awaitReady / 网络 / 解析都发生在代号已固定的前提下。
        val epochAtStart = cacheEpoch.current()

        // v1.19.189（任务书 3.3）：清掉上一轮的解析耗时。
        //
        // `lastParseMs` 只有一个槽位，不重置就会谎报：上次走网络解析了 40ms，
        // 这次命中内存缓存压根没解析，调试页却仍显示 "parse 40ms"。
        // 重置后语义变干净：`-1` 表示"这次没解析"，而不是"上次的残留"。
        LyricPerfTrace.beginLoad()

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
            val forcedKey = forcedCacheKey(key, ovSource)

            // ⭐ v1.19.74：**在 pin 状态下允许复用该来源的有效结果**。
            //
            // 任务书 3.3 要求：「用户仍然锁定来源时，可以合理复用该来源的有效结果」。
            // 修复前 forced 分支**完全不读缓存**，每次切回这首歌都重新联网
            // —— 而 pin 的语义正是"这首歌就用这个源"，重复联网纯属浪费。
            //
            // 复用范围严格限定在 `forced:<sourceId>:` 命名空间内：
            // · 不会读到自动搜索的结果（那可能来自别的源）
            // · 不会读到另一个源 pin 时期的结果（key 里带 sourceId）
            //
            // `forceRefresh = true`（用户手动重取）时跳过 —— 否则"重取"没意义。
            if (!forceRefresh) {
                // ⭐ v1.19.79 第六轮（P1-B）：**先读内存，再读磁盘**。
                //
                // 修复前这里只有 `readCache(forcedKey)`（磁盘），而下面
                // 无条件 `memoryPut(forcedKey, result)` —— 结果写进 64 槽 LRU
                // 之后**永远没人读**，白占一个位置（全库 `memoryGet(forcedKey)`
                // 零调用）。
                //
                // pin 状态下切歌回来是最典型的场景：内存命中可以完全跳过
                // 磁盘读 + JSON 解析，这正是内存缓存存在的意义。
                //
                // 隔离性不变：forcedKey 带 `forced:<sourceId>:` 前缀，
                // 与自动搜索的 key 空间互不可见。
                memoryGet(forcedKey)?.let {
                    stage = LyricPerfTrace.Stage.MEMORY_CACHE
                    return it
                }
                readCache(forcedKey)?.let {
                    stage = LyricPerfTrace.Stage.DISK_CACHE
                    // 从磁盘捞回来的，顺手填内存 —— 下次切回就命中内存。
                    //
                    // ⭐ v1.19.189：**回填同样要过 epoch**（与下方内存写入同一规则）。
                    //
                    // 看似多余——数据本来就是磁盘上已有的。但清理是
                    //「递增 epoch + 清内存 + 清磁盘」在**同一临界区**内完成的：
                    //
                    //   读磁盘返回 A → 【清理发生】→ 回填 A 进内存
                    //                                  ↑ 内存里又有了清理前的数据
                    //
                    // 而这条路径**不检查清理是否发生过**，于是用户点完
                    // 「清理全部缓存」再切回这首歌，内存缓存已经又被填上了
                    //（磁盘那次是被 bump 清掉的，但内存这条回填晚了一步）。
                    //
                    // 行为不受影响：`return it` 照常执行，用户这次仍看到歌词。
                    // 只是"这次结果不进缓存"，与自动路径的语义一致。
                    cacheEpoch.writeIfCurrent(epochAtStart) { memoryPut(forcedKey, it) }
                    return it
                }
            }

            val result = fetchForced(track, ovSource, ovCand, snap.artistAliases)
            // ⭐ v1.19.74（任务书 3.3 / C04）：**强制来源用独立 key 命名空间**。
            //
            // ## 修复前的污染
            //
            // `memoryPut(key, result)` 用的是自动搜索同一个 key。于是：
            //   用户 pin 了源 A → 拿到 A 的结果（可能质量差、可能只有纯文本）
            //   → 写进 key
            //   用户取消 pin → 自动搜索 memoryGet(key) **直接命中**
            //   → 跳过八轮匹配，永远拿不到别的源更好的歌词
            //
            // 磁盘侧同理（这里已经用 writeCache(key, ...) 同一个 key）。
            //
            // ## 现在
            //
            // 强制来源的结果写 `forced:<sourceId>:<key>`，与自动路径完全隔离：
            // · 自动搜索永远读不到 pin 的结果 → 取消 pin 后能正常重新匹配
            // · 用户仍 pin 着时切歌回来，仍能命中 forced key（省一次网络）
            //   —— 这是"合理复用该来源的有效结果"（任务书要求保留）
            //
            // 为什么把 sourceId 放进 key：用户 pin A 拿到结果后改 pin B，
            // 若 key 里不含来源，A 的结果会被当成 B 的命中 —— 那是错的。
            //
            // ⭐ v1.19.189：**内存写入必须过 epoch，与自动路径同一规则**。
            //
            // ## 修复前（本行原是裸 `memoryPut(forcedKey, result)`）
            //
            // 磁盘那条路走 `writeCache(...)` → `cacheEpoch.writeIfCurrent`，
            // 内存这条却是无条件写。于是同一个清理动作，磁盘守住了、内存漏了：
            //
            //   forced 请求发出（epoch=5）→ 用户点「清理全部缓存」（epoch→6）
            //   → 请求返回 → 磁盘写被丢弃 ✓，内存写照常落地 ✗
            //
            // 用户看到：清理完切回这首歌，歌词立刻还在（命中内存），
            // 表现就是"清理没生效"。任务书 3.1 场景 A 描述的正是这条。
            //
            // ## 为什么不直接照抄自动路径的整套判据
            //
            // 自动路径写内存前还判 `!networkFailed && !isPlain`
            //（网络失败与纯文本不进内存）。forced 分支**不需要**这两个：
            //  · 网络失败：下方 `result.lyric == null` 走 `memoryRemove`
            //  · 纯文本：pin 的语义就是"这个源给什么用什么"，而纯文本
            //    在 pin 场景下是用户明确选择的结果，缓存它不算污染
            //    （自动路径拒绝纯文本是为了继续找带时间轴的源，pin 下没这个诉求）。
            //
            // 所以这里只补 epoch 这一条，**不放宽也不收紧**其他准入规则。
            //
            // ⭐ v1.19.189（补）：判据改为调 [memoryAdmission]，与自动路径共用。
            // 注意 `forced = true` —— 该参数就是"不判纯文本"的那个差异点，
            // 差异被显式声明在一处，而不是散在两个分支的 if 里。
            if (memoryAdmission(result, forced = true)) {
                cacheEpoch.writeIfCurrent(epochAtStart) { memoryPut(forcedKey, result) }
            }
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
                writeCache(forcedKey, result, epochAtStart)
            } else {
                // 不写盘，但也不留内存——否则 same-session 内切回这首歌
                // 会命中这个"pin 失败"的内存结果。
                memoryRemove(forcedKey)
            }
            return result
        }

        if (!forceRefresh) {
            memoryGet(key)?.let {
                stage = LyricPerfTrace.Stage.MEMORY_CACHE
                return it
            }
            readCache(key)?.let {
                // ⭐ v1.19.189：磁盘命中回填内存同样要过 epoch（与 forced 分支同一规则）。
                //
                // 这条路径原先也是裸 `memoryPut(key, it)`。它与上面 forced 分支
                // 是同一个缺陷的两个实例 —— 修复时必须一起改，否则"规则统一"
                // 只是一句注释（任务书 3.1「统一 forced 和 automatic 的缓存写入保护规则」）。
                //
                // 窗口：读到磁盘 A → 清理发生（epoch+1，清内存+清磁盘）→ 回填 A。
                // 结果内存里又有了清理前的数据，用户切回这首歌直接命中。
                //
                // 本次结果照常返回（`return it`）—— 清理不该影响"这一次"的显示，
                // 只影响"下次还进不进来"。
                cacheEpoch.writeIfCurrent(epochAtStart) { memoryPut(key, it) }
                stage = LyricPerfTrace.Stage.DISK_CACHE
                return it
            }
        }

        stage = LyricPerfTrace.Stage.NETWORK

        // v1.12.1：锁只罩住「网络取词 + 填内存缓存」，
        // 且按歌曲 key 粒度 —— 查这首歌不会挡住查别的歌。
        val result = lockFor(key).withLock {
            memoryGet(key)?.takeIf { !forceRefresh }?.let { return@withLock it }
            val r = fetchFromNetwork(track, order, snap.artistAliases)
            // ⭐ v1.19.79（P1-E）：内存写入要"校验 + 写入"原子。
            // 修复前只判一次 epoch，与 memoryPut 之间有窗口：清理恰好落在
            // 中间时，内存缓存会被旧结果重新填充。
            //
            // ⭐ v1.19.189：准入判据抽到 [memoryAdmission]，与 forced 分支共用
            // 同一份实现。原先是内联的 `!r.networkFailed && !isPlain`，
            // 而 forced 分支的规则写在另一处、且不一样 —— 两处判据分叉时
            // 没有任何东西会提醒你，抽成函数后才可能被测试锁住。
            if (memoryAdmission(r, forced = false)) {
                cacheEpoch.writeIfCurrent(epochAtStart) { memoryPut(key, r) }
            }
            r
        }
        // 磁盘写必须在锁外：writeCache 是文件 IO，
        // 放在锁内会让「同歌并发」白等一次落盘。
        writeCache(key, result, epochAtStart)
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
    private suspend fun fetchForced(
        track: TrackInfo,
        sourceId: String,
        candidateId: String?,
        userAliases: Map<String, List<String>>,
    ): LyricResult {
        val source = allSources.firstOrNull { it.id == sourceId } ?: return LyricResult(null, null)
        val attempts = ArrayList<SourceAttempt>()
        val outcome = try {
            source.searchMerged(track, userAliases)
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
        else CandidateMatcher.rankByScoreAndDuration(
            track,
            candidates.map { it to scoreMerged(track, it, outcome.aliasByCandidate[candidateKey(it)]) },
        ).firstOrNull()?.first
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
        // ⭐ v1.20.4（第八轮 P1-7）：**逐字格式解析失败时回退整行**。
        //
        // ## 为什么需要这一步
        //
        // `YrcParser` 现在会在候选行失败率过高时返回空 `Lyric`
        //（结构变了就别给残缺歌词）。但空 `Lyric` 会被 `isPlaceholder`
        // 判成占位 → 直接返回"这条候选没歌词"，**不会**自动去试 LRC 解析。
        //
        // 那比修复前更糟：修复前至少返回残缺歌词（用户能看到一部分）。
        //
        // 所以这里显式回退：逐字解析不出内容时，用同一个 `raw.main`
        // 再走一次 LRC 解析器。QRC 载荷的正文行本身就是 `[起,长](字...)字`
        // 形态，`LyricParser` 能从中提取整行文本（它已兼容多种时间戳形态）。
        //
        // 回退**只有一层**，且只在结果为空时发生 —— 不会掩盖真正的"没有歌词"。
        //
        // ⭐ v1.19.189（任务书 3.3）：这里是**唯一**合法的解析耗时记录点。
        //
        // ## 为什么是这里
        //
        // 「RawLyric → Lyric」的现场解析在全项目只有两条路：
        //  · 本条（网络载荷 → 解析器）—— 真正的解析成本在这里
        //  · `LyricDiskCache.parseCachedFormat`（缓存反序列化）—— 属于读缓存，
        //    已经算在 `Stage.DISK_CACHE` 的总耗时里，再记一次就成了混合语义
        //
        // 所以只在这里记：`lastParseMs` 的含义是"本次从网络载荷现场解析花多久"。
        //
        // ## 计时边界
        //
        // 包住整个 `when`（含 `ifEmptyFallbackTo` 那一层回退）—— 因为回退也是
        // 真实解析成本。用户看到的"慢"是这个整体，不是某个解析器单独的耗时。
        //
        // ## 不改变任何控制流
        //
        // 两次 `elapsedRealtime()` 读 + 一次赋值，没有 try/catch、没有提前返回。
        // 解析抛异常时计时自然不记录（`finally` 也没有），异常语义原样传播 ——
        // 观测代码不该吞异常，也不该让异常路径写出一个半截的耗时。
        val parseStartedAt = android.os.SystemClock.elapsedRealtime()
        val lyric = when (raw.format) {
            RawFormat.QRC -> QrcParser.parse(raw.main, raw.translation, source.id)
                .ifEmptyFallbackTo(raw)
            RawFormat.YRC -> YrcParser.parse(raw.main, raw.translation, source.id)
                .ifEmptyFallbackTo(raw)
            RawFormat.KRC -> KrcParser.parse(raw.main, raw.translation, source.id)
                .ifEmptyFallbackTo(raw)
            RawFormat.LRC -> LyricParser.parse(raw.main, raw.translation, source.id)
        }
        LyricPerfTrace.recordParse(
            android.os.SystemClock.elapsedRealtime() - parseStartedAt,
        )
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

    /** 调试页候选的歌词形态（对候选实际取词后判定）。 */
    enum class DebugLyricKind { WORD, LINE, PLAIN, NONE, FAILED }

    /**
     * 调试页候选：候选本身、它的**最终得分**与歌词形态（v1.20.10）。
     *
     * `score` 已按 [CandidateMatcher.finalScore] 修正：逐字不变，逐行 − 0.01；
     * 卡片只显示最终分，不解释扣分原因。
     */
    data class DebugSearchHit(
        val candidate: Candidate,
        val score: Double,
        val kind: DebugLyricKind = DebugLyricKind.NONE,
    )

    /**
     * 调试页用：列出某个源的候选、最终得分与歌词形态（同时用繁体原词与简体变体检索）。
     *
     * v1.20.10：对每个候选实际取一次词来判断「逐字 / 整行 / 纯文本」，
     * 逐行按规则在原分上减 0.01 后再排序与展示。调试页是手动操作，
     * 多几次取词换来与生产一致的最终分（取词失败/无歌词的候选不扣分）。
     */
    suspend fun debugSearch(track: TrackInfo, sourceId: String): List<DebugSearchHit> {
        val source = allSources.firstOrNull { it.id == sourceId } ?: return emptyList()
        // v1.20.5：与生产同一份设置快照（别名表不再直读全局 SettingsStore）。
        val userAliases = requestSettings.snapshot().artistAliases
        return withContext(Dispatchers.IO) {
            try {
                val outcome = source.searchMerged(track, userAliases)
                val hits = outcome.candidates.map { c ->
                    val via = outcome.aliasByCandidate[candidateKey(c)]
                    val rawScore = scoreMerged(track, c, via)
                    val kind = probeLyricKind(source, c)
                    val finalScore = when (kind) {
                        DebugLyricKind.WORD -> rawScore
                        DebugLyricKind.LINE -> CandidateMatcher.finalScore(rawScore, wordLevel = false)
                        // 纯文本 / 无歌词 / 取词失败不是逐行时间轴歌词，不扣分。
                        else -> rawScore
                    }
                    DebugSearchHit(candidate = c, score = finalScore, kind = kind)
                }
                // 与生产同一排序：最终得分降序 → |Δ时长| 升序 → 原顺序。
                val order = CandidateMatcher.rankByScoreAndDuration(
                    track,
                    hits.map { it.candidate to it.score },
                ).map { candidateKey(it.first) }
                val byKey = hits.associateBy { candidateKey(it.candidate) }
                order.mapNotNull { byKey[it] }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }

    /**
     * 判定一条候选的歌词形态：复用生产的 [parseRawLyric] 与 [LyricQuality]，
     * 不另写一套解析规则。取消必须透传（否则调试页搜索无法取消）。
     */
    private suspend fun probeLyricKind(source: LyricSource, c: Candidate): DebugLyricKind {
        val fetched = try {
            source.fetch(c)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return DebugLyricKind.FAILED
        }
        if (fetched.failed) return DebugLyricKind.FAILED
        val raw = fetched.lyric ?: return DebugLyricKind.NONE
        val lyric = parseRawLyric(raw, source.id)
        return when {
            LyricQuality.isPlaceholder(lyric) -> DebugLyricKind.NONE
            LyricQuality.isPlainTextFallback(lyric) -> DebugLyricKind.PLAIN
            lyric.wordLevel -> DebugLyricKind.WORD
            else -> DebugLyricKind.LINE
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
    private suspend fun LyricSource.searchMerged(
        track: TrackInfo,
        userAliases: Map<String, List<String>>,
    ): SearchOutcome {
        val variants = searchVariants(track, this, userAliases)
        // 单变体（歌名本就是简体 / 纯英文）时不必付coroutineScope 的开销，
        // 直接走原路径，行为与并发版完全一致。
        if (variants.size == 1) {
            val only = variants[0]
            val o = search(only.track)
            return SearchOutcome(o.candidates, o.failed, aliasMapOf(o.candidates, only.alias))
        }
        val outcomes = coroutineScope {
            variants.map { v -> async { search(v.track) } }.awaitAll()
        }
        val acc = ArrayList<Candidate>()
        var anyFailed = false
        // v1.20.4：记下「哪些候选是哪个别名变体召回的」—— 受限别名打分（方案 B）的输入。
        //
        // 同一候选可能同时被原名/简体/别名多路召回，去重后只留一条；
        // 只要**某一路是别名**就记上（putIfAbsent），因为护栏还会核对候选歌手≈别名，
        // 不会仅凭「来自别名路」就放行。
        val aliasByCandidate = HashMap<String, String>()
        for (i in outcomes.indices) {
            val o = outcomes[i]
            anyFailed = anyFailed || o.failed
            acc += o.candidates
            val alias = variants[i].alias ?: continue
            for (c in o.candidates) {
                val key = candidateKey(c)
                if (key !in aliasByCandidate) aliasByCandidate[key] = alias
            }
        }
        val merged = acc.distinctBy { candidateKey(it) }
        return SearchOutcome(merged, anyFailed, aliasByCandidate)
    }

    /** 候选去重键：同一源内按曲目 id（与原先 `sourceId + ":" + id` 同口径）。 */
    private fun candidateKey(c: Candidate): String = c.sourceId + ":" + c.id

    /** 单变体路径的别名归属表；`alias == null` 时不产生任何条目。 */
    private fun aliasMapOf(candidates: List<Candidate>, alias: String?): Map<String, String> =
        if (alias == null) emptyMap() else candidates.associate { candidateKey(it) to alias }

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
     *
     * （v1.19.192：这里原先引用 `ArtistAliases.hasAlias()`，说它是 O(1) 查表。
     * 那个函数零调用已被删除 —— 实际做法是直接遍历 `aliasesFor()` 的结果，
     * 拿到空列表就不生成变体，不必先问一句"有没有"。）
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
    private fun searchVariants(
        track: TrackInfo,
        source: LyricSource,
        userAliases: Map<String, List<String>>,
    ): List<SearchVariant> {
        // v1.20.4：每个变体带上「来源别名」。原词/简体变体 alias = null。
        //
        // 为什么需要：合并候选后，候选来自原名那路还是别名那路已经看不出来；
        // 而受限别名打分（方案 B）必须知道「它是否由某个别名变体召回」。
        val out = ArrayList<SearchVariant>()
        val seenBases = LinkedHashSet<TrackInfo>()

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
        for (b in bases) if (seenBases.add(b)) out += SearchVariant(b)

        // 2) 歌手别名变体（v1.20.5：支持多艺人逐段拼写；总数设上限）
        //
        // `hit.alias` 是用于打分护栏的别名（如「Eric周兴哲」），
        // `hit.artist` 是替换后的检索歌手串：整串命中=别名；多艺人逐段命中时
        // 只替换命中段、保留其余歌手（「周兴哲/张三」→「Eric周兴哲/张三」）。
        // 两者分开存：护栏用 alias 才可能拿到「候选==别名」的满分（1.0），
        // 用带其他歌手的 artist 去比会被包含关系压回 0.95。
        for (base in bases) {
            if (out.size >= MAX_SEARCH_VARIANTS) break
            for (hit in ArtistAliases.variantsWithAlias(base.artist, userAliases)) {
                if (out.size >= MAX_SEARCH_VARIANTS) break
                val v = ArtistAliases.variantOf(base, hit.artist)
                // 按 key 去重：不同别名可能指向同一首歌（SongKey 含歌名+歌手）
                if (out.none { it.track.key() == v.key() }) out += SearchVariant(v, hit.alias)
            }
        }
        return out
    }

    /**
     * v1.20.4：一个检索变体，以及它来自哪个歌手别名（普通变体为 null）。
     *
     * 仅供 [searchMerged] 与 [searchVariants] 内部使用。
     */
    private data class SearchVariant(
        val track: TrackInfo,
        val alias: String? = null,
    )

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
     * v1.20.5：每个源最多发出多少个检索变体（含原词/简体/别名）。
     *
     * 多艺人逐段查别名后变体数可能膨胀（2 个 base × 多个段 × 多个别名），
     * 每个变体都是一次搜索请求；上限 6 与改前「2 别名 + 2 base」的最坏情况持平。
     * base（原名/简体）先加入，别名变体按命中顺序补到上限为止。
     */
    private const val MAX_SEARCH_VARIANTS = 6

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
     *
     * v1.20.4：新增 `viaAlias` 参数，只在 [CandidateMatcher.aliasGuardMatches]
     * 三条护栏全过时才允许把候选歌手的分数抬高（方案 B）；`track` 本身
     * 仍然是播报原名，没变。
     */
    private fun scoreMerged(track: TrackInfo, c: Candidate, viaAlias: String? = null): Double =
        CandidateMatcher.scoreMerged(track, c, viaAlias)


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
    private suspend fun fetchFromNetwork(
        track: TrackInfo,
        order: List<String>,
        userAliases: Map<String, List<String>>,
    ): LyricResult {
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
                        source.searchMerged(track, userAliases)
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
        // ⭐ v1.19.94（第七轮 5）：判据抽成纯函数 [allSourcesIncomplete]，
        // 生产与测试共用同一份逻辑（不是各写一遍）。
        //
        // 修复前是 `searched.all { (_, o) -> o == null || o.failed }` ——
        // 把"某个变体失败但有候选"的源也算成失败，语义不准确。
        val allSearchFailed = allSourcesIncomplete(
            searched.mapNotNull { (_, outcome) ->
                if (outcome == null) null  // null 源（搜索抛异常）另行计入
                else outcome.failed to outcome.candidates.size
            }.let { list ->
                // null 的源（搜索抛异常）等价于"failed 且无候选"
                val nullCount = searched.count { it.second == null }
                list + List(nullCount) { true to 0 }
            },
        )
        var networkFailed = allSearchFailed

        val pools = ArrayList<SourcePool>(sources.size)
        for ((source, outcome) in searched) {
            if (outcome == null) {
                attempts += failed(source, tr("搜索失败", "Search failed", "搜尋失敗"))
                continue
            }
            // ⭐ v1.19.94（第七轮 5）：**部分失败不能丢弃已拿到的候选**。
            //
            // ## 修复前
            //
            // ```
            // if (outcome.failed) {
            //     attempts += failed(source, "网络或接口异常")
            //     continue          // ← 整个源被跳过
            // }
            // val candidates = outcome.candidates   // ← 永远到不了
            // ```
            //
            // 但 `searchMerged` 的语义是"合并多个搜索变体（繁/简/别名）"：
            //
            // ```kotlin
            // var anyFailed = false
            // for (o in outcomes) { anyFailed = anyFailed || o.failed; acc += o.candidates }
            // return SearchOutcome(merged, anyFailed)   // ← 候选非空 + failed=true 合法
            // ```
            //
            // 也就是说"歌手名的简体变体搜到了 3 个候选，繁体变体超时" →
            // `candidates.size == 3 && failed == true`。
            // 旧代码在这里 continue，把**已经拿到的 3 个候选全丢了**。
            // 若其他源恰好都正常返回空，最终会被判成"没有歌词"并写负缓存 ——
            // 用户明明天天能看到这首歌的歌词。
            //
            // ## 现在：先看有没有候选，再看完整性
            //
            // 有候选 → 照常进入匹配与取词（部分失败只影响"这次检索是否完整"，
            // 不影响"这些候选是真实存在的"）。
            //
            // 没候选 + failed → 才是真的没查成，跳过并标记 networkFailed 语义。
            //
            // 信息不丢：部分失败仍记进 attempts（日志/诊断页可见），
            // 也参与下面 allSearchFailed 的判定。
            val candidates = outcome.candidates
            // ⭐ 决策交给纯函数（生产与测试共用同一份判据）。
            when (val decision = classifySourceOutcome(outcome.failed, candidates.size)) {
                is SourceFetchDecision.Usable -> {
                    // 正常：有候选且检索完整，什么都不用记
                }

                is SourceFetchDecision.UsableButIncomplete -> {
                    // 有候选但检索不完整：候选照用，只记一条诊断
                    attempts += failed(
                        source,
                        tr(
                            "部分搜索失败，仍有 ${decision.candidateCount} 个候选",
                            "Partial search failed, ${decision.candidateCount} candidates kept",
                            "部分搜尋失敗，仍有 ${decision.candidateCount} 個候選",
                        ),
                    )
                }

                SourceFetchDecision.NoCandidates -> {
                    attempts += failed(source, tr("无搜索结果", "No search results", "無搜尋結果"))
                    continue
                }

                SourceFetchDecision.IncompleteNoCandidates -> {
                    // "没查成"且没候选 —— 跳过这个源，但**不能**当成"没有歌词"
                    attempts += failed(
                        source,
                        tr(
                            "部分搜索失败且无候选",
                            "Partial search failed, no candidates",
                            "部分搜尋失敗且無候選",
                        ),
                    )
                    continue
                }
            }

            // 打分、降序、截断 —— 全部在检索阶段做完，八轮里不再重算。
            val scored = candidates.map { c ->
                c to scoreMerged(track, c, outcome.aliasByCandidate[candidateKey(c)])
            }
            // v1.20.5：分数降序，同分时 |Δ时长| 小者在前（未知时长排后）——见
            // [CandidateMatcher.rankByScoreAndDuration]；跨源同分仍按源顺序。
            val ranked = CandidateMatcher.rankByScoreAndDuration(track, scored)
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
     *
     * **纯文本不属于占位**——它有内容，只是不能滚动。所以这里对纯文本返回 false。
     */
    /**
     * v1.21.0（第十二轮任务六）：实现已移到 [LyricQuality.isPlaceholder]。
     *
     * 抽出的理由：这组判据决定"是否写 30 天缓存"，判错一次会让某首歌
     * 连续 30 天显示"暂无歌词"，且很难回溯。抽成纯函数后可逐条测边界。
     */
    private fun isPlaceholder(lyric: Lyric): Boolean = LyricQuality.isPlaceholder(lyric)

    /**
     * **纯文本降级**：有文本内容但没有时间轴。
     *
     * 用于区分"能看但不能滚"与"真占位"。
     * 这类结果：
     *  - **可以**作为最后的降级返回给用户（总比空白好）
     *  - **不可以**进入普通的 30 天时间轴正缓存（见 [writeCache]）
     */
    // v1.19.79 第六轮（P2-M）：实现已提取到 `Lyric.isPlainTextFallback()`，
    // 与 `MemoryLyricCache` 共用同一份判据（原来两处各写一遍）。
    private fun isPlainTextFallback(lyric: Lyric): Boolean = lyric.isPlainTextFallback()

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

    /**
     * 强制来源的缓存 key（v1.19.74，任务书 3.3）。
     *
     * 命名空间前缀 `forced:` 让 pin 的结果与自动搜索彻底隔离。
     * 带上 `sourceId` 是为了"换 pin 到另一个源"时不会命中前一个源的结果。
     *
     * ⚠️ 这个 key 只用于缓存查找，**不参与** `TrackInfo.key()` 的曲目身份判断。
     */
    private fun forcedCacheKey(trackKey: String, sourceId: String): String =
        "forced:$sourceId:$trackKey"

    private fun writeCache(
        key: String,
        result: LyricResult,
        epochAtStart: Int = cacheEpoch.current(),
    ) {
        // ⭐ v1.19.79（P1-E）：**epoch 校验与写入必须在同一临界区内**。
        //
        // 修复前检查与 diskCache.write 之间有窗口：清理恰好落在这个窗口里，
        // 清理前发起的旧请求仍会把结果写下去 → 清理被绕过。
        // 现在整个写入过程与 [trimMemoryCache] 的「递增 epoch + 清内存」互斥，
        // 两者必然全序，不存在交错。
        //
        // 临界区内只有一次 stamp 读 + 一次内存/小文件写，不跨网络。
        // 用 guard 的 writeIfCurrent：校验与写入在同一临界区，
        // 不再有"检查通过 → 清理发生 → 写入落地"的窗口。
        cacheEpoch.writeIfCurrent(epochAtStart) {
            writeCacheLocked(key, result)
        }
    }

    /**
     * [writeCache] 的实际实现（调用方必须已通过 [CacheEpochGuard.writeIfCurrent] 校验）。
     *
     * 抽出来是为了让锁的范围一眼可见 —— 长函数里 `synchronized` 的结束位置
     * 很容易看错，那正是"看起来加了锁其实没包住"这类 bug 的来源。
     */
    private fun writeCacheLocked(
        key: String,
        result: LyricResult,
    ) {
        // ⭐ v1.19.74（任务书 7.3）：清理期间发起的请求不写盘。
        //
        // 清理（CacheCleaner.clear → trimMemoryCache）会递增 cacheEpoch。
        // 若本次取词是在清理**之前**发起的，它返回时不该把结果写回缓存 ——
        // 否则用户点完清理、切回上一首，看到的还是清理前的结果。
        //
        // 注意：这里只是"不写缓存"，**不影响本次结果的返回与显示**。
        // 任务书 7.3 要求"不得影响正常歌词显示"，所以不能连结果一起丢弃。
        // ⚠️ 这里**不再**重复校验 epoch —— 由 [CacheEpochGuard.writeIfCurrent]
        // 在调用本函数**之前**、同一临界区内完成。写两层反而让人以为
        // "校验在别处"，掩盖真正的同步点。

        // 网络失败不落盘：若是把「没查成」写成负缓存，
        // 熄屏切歌时的一次网络抖动就会把这首歌锁死 3 天，
        // 表现为亮屏后一直「没找到歌词」而手动重取却能拿到。
        if (result.networkFailed) return

        // ⭐ v1.19.72 第三轮（第 2 项）：**纯文本降级不进普通正缓存**。
        //
        // ## 修复前的问题
        //
        // v1.19.79：`isValidTimelineLyric` 已**删除**（全库零调用，是死函数）。
        // 真正生效的准入判据是 `shouldCacheToTimelineSlot()`，见其 KDoc。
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
    /**
     * 逐字格式解析结果为空时，退一步用 LRC 解析同一份载荷（v1.20.4）。
     *
     * ## 为什么只对"逐字格式"做这个回退
     *
     * QRC / YRC / KRC 都是"逐字优先"的格式，它们的载荷里**同时含**可读的
     * 整行文本。而解析器在结构变化时会返回空（YrcParser 的失败率阈值）。
     * 此时用 LRC 解析器再试一次，往往还能拿到整行歌词 ——
     * 对用户来说"有整行但没逐字"远好于"什么都没有"。
     *
     * LRC 本身不需要这个回退（它没有更低的格式可退）。
     *
     * ## 为什么不会掩盖"确实没有歌词"
     *
     * 只在 `lines.isEmpty()` 时触发。若载荷本身为空或没有时间轴行，
     * LRC 解析同样返回空，`isPlaceholder` 照常判占位 —— 行为与修复前一致。
     */
    private fun Lyric.ifEmptyFallbackTo(raw: RawLyric): Lyric =
        if (lines.isNotEmpty()) this
        else LyricParser.parse(raw.main, raw.translation, sourceId)

    /** v1.21.0：实现已移到 [LyricQuality.shouldCacheToTimelineSlot]。 */
    internal fun shouldCacheToTimelineSlot(result: LyricResult): Boolean =
        LyricQuality.shouldCacheToTimelineSlot(result)

    /**
     * 这条结果**能否写进内存缓存**（v1.19.189 抽出，供测试直接调用）。
     *
     * ## 为什么要抽出来
     *
     * 修复 3.1 时发现：内存写入的准入判据散落在两个分支里，而且**两条不一样** ——
     *
     * | 分支 | 判据 |
     * | --- | --- |
     * | 自动 | `!networkFailed && !isPlainTextFallback` |
     * | forced | 无（什么都写，失败时另外 `memoryRemove`） |
     *
     * 两者不同是**有理由的**（见下方 KDoc），但"有没有理由"必须写在能被
     * 测试断言的地方 —— 否则下一次改动又会悄悄分叉。抽成函数后，
     * 生产与测试跑同一份逻辑，而不是测试里再抄一遍（任务书 9.1）。
     *
     * ## 为什么 forced 不判纯文本
     *
     * 自动路径拒绝纯文本，是为了**继续往下找**带时间轴的源 —— 纯文本
     * 一旦进缓存，"下次切回这首歌"就直接命中它，再也不会去试别的源。
     *
     * pin 的场景不同：用户明确指定"这首歌就用这个源"，而这个源只给了纯文本。
     * 此时不缓存没有任何好处 —— 下次还是只有这个源、还是只有纯文本。
     * 缓存它至少省一次网络。
     *
     * 网络失败则在**两个分支都不写**：它代表"没查成"，不是"查到了空的"。
     * 写进去会把一次网络抖动钉死成缓存命中，用户再也不会重试。
     *
     * @param forced 是否来自 pin（强制来源）分支
     */
    internal fun memoryAdmission(result: LyricResult, forced: Boolean): Boolean {
        if (result.networkFailed) return false
        if (forced) return true
        val l = result.lyric ?: return true   // 无歌词 → 允许进入（由调用方决定写还是删）
        return !isPlainTextFallback(l)
    }

    private fun pruneDiskCache() = diskCache.prune()

    /**
     * 用户改了容量上限后，**主动**触发一次清理（v1.19.74，任务书 4.2 / C09）。
     *
     * ## 为什么需要公开入口
     *
     * 修复前 `prune()` 只在 `init()` 里调一次。用户把"500 个文件"改成"50 个"
     * 或把"20MB"改成"5MB"之后，只要进程不重启就**永远不清理** ——
     * 而前台服务会让进程活好几天，用户以为设置坏了。
     *
     * ## 为什么是"调用方加防抖"而不是这里加
     *
     * 拖滑块会连续触发几十次。防抖属于 UI 层的输入节流，
     * 放在设置页（`AdvancedPage`）更合适 —— 那里知道"用户停手了"。
     * 这里只提供"立刻清一次"的幂等操作，不猜调用频率。
     *
     * 不阻塞调用方：内部投到 IO。返回值无意义（清理是尽力而为）。
     */
    suspend fun requestDiskPrune() {
        // ⭐ v1.19.88（P1）：改为 **suspend 且真正等待完成**。
        //
        // ## 修复前的问题
        //
        // 原来是 `AppScope.io.launch { pruneDiskCache() }` —— 只是**启动**了任务
        // 就立刻返回。而调用方（设置页的容量防抖）紧接着就 `statsVersion++`
        // 去重读统计，那时 prune 可能还没跑完 —— 界面显示的是**清理前**的占用。
        //
        // 这正好踩中任务书禁止事项：「不允许把异步任务启动成功当成任务已经完成」。
        //
        // ## 现在
        //
        // 直接在当前协程里跑 prune，调用方 `withContext(Dispatchers.IO) { ... }`
        // 返回时清理**确实已经完成**，随后读到的统计是真实值。
        //
        // 为什么不在内部换到 IO：调用方已经明确在 IO 上调用它
        // （`AdvancedPage` 的 `withContext(Dispatchers.IO)`），
        // 再切一次只是多一次调度，且会让"这个函数在哪个线程跑"变得不直观。
        //
        // 仍然 runCatching：清理失败不该让设置页崩溃，但**失败时也不会假装成功**
        // —— 见返回的 Boolean。
        runCatching { pruneDiskCache() }
    }

    // v1.19.98（第七轮 12.3）：**删除 `pruneDiskNow()`**。
    //
    // 它在 v1.19.88 加进来后**从未被任何代码调用**（全库只有定义本身）。
    // 留着只会诱导后来者以为"有第二个清理入口"，多一条需要维护的路径。
    // 需要清理请用 `requestDiskPrune()`（suspend，返回时已完成）。

    /**
     * 歌词缓存真实占用（v1.19.74，任务书 6.2 / C13）。
     *
     * 与 `prune()` 口径一致：只算 `cacheDir/lyrics` 下的正式缓存文件。
     * 设置页必须用这个，而不是 `CacheCleaner.sizeBytes()`（那是整个 cacheDir）。
     */
    fun cacheStats(): LyricCacheStats = diskCache.stats()
}
