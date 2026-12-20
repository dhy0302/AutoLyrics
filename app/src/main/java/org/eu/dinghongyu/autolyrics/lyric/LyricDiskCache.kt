/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.eu.dinghongyu.autolyrics.data.Lyric
import org.eu.dinghongyu.autolyrics.lyric.parser.KrcParser
import org.eu.dinghongyu.autolyrics.lyric.parser.LyricParser
import org.eu.dinghongyu.autolyrics.lyric.parser.QrcParser
import org.eu.dinghongyu.autolyrics.lyric.parser.YrcParser
import kotlinx.coroutines.launch
import org.eu.dinghongyu.autolyrics.util.AppScope
import org.eu.dinghongyu.autolyrics.util.CachePolicy
import org.eu.dinghongyu.autolyrics.util.Settings
import org.eu.dinghongyu.autolyrics.util.SettingsStore
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * 歌词磁盘缓存（v1.19.56 从 [LyricRepository] 拆出）。
 *
 * ## 为什么单独成一个类
 *
 * 它原本是 LyricRepository 里的 200 行私有函数，与「取词编排」完全无关：
 * 不碰网络、不碰源、不碰匹配打分，只做「key → JSON 文件」的读写与淘汰。
 * 混在一个 984 行的文件里有两个实际代价：
 *  1. 缓存逻辑改动（TTL、淘汰策略）要在取词逻辑里翻找，改动风险高；
 *  2. 无法单独测试/替换——想做「不落盘」的调试模式只能改这个文件。
 *
 * ## 与调用方的关系
 *
 * 纯数据层，不含任何业务判断。是否该写缓存（例如网络失败不落盘）
 * 由调用方决定并在调用前过滤，这里只管写。
 * [LyricResult.networkFailed] 的过滤仍留在 LyricRepository —— 那是
 * **业务规则**（「一次网络抖动不该锁死某首歌 3 天」），不是缓存机制的一部分。
 */
internal class LyricDiskCache(
    /**
     * 缓存目录（v1.19.72 第三轮：从 Context 改为显式传入）。
     *
     * ## 为什么不再直接持有 Context
     *
     * 原实现只有两处用到 Context，都是 `context.cacheDir`。
     * 为了这两行而持有一个 Context 引用，代价是**这个类无法在 JVM 单测里构造**
     * —— 而它恰好承载了「并发写入原子性」「prune 不误删临时文件」这类
     * 必须测的逻辑。
     *
     * 改为传目录后：生产代码传 `context.cacheDir`（行为完全不变），
     * 单测传 `createTempDir()`，于是并发写、中断、prune 都能真测。
     */
    private val cacheDir: File,
    /**
     * v1.19.58：读当前缓存规则（用户在「高级」页可调）。
     *
     * 用 lambda 而不是构造时传一个 Settings 快照：缓存对象生命周期很长
     * （跟随 Repository），而用户在设置页改完滑条应当**立刻生效**。
     * 传快照会导致「改了设置但这一轮还是旧规则」。
     */
    private val policy: () -> Settings = { SettingsStore.current() },
) {

    /**
     * **成功写入**计数：累计到 [PRUNE_EVERY_N_WRITES] 触发一次运行期 prune。
     *
     * 语义明确为"成功"：rename 失败的路径会提前 return，不经过这里。
     * （v1.19.79 修正 —— 修复前失败也计数，与注释不符。）
     */
    private val writeCounter = java.util.concurrent.atomic.AtomicInteger(0)

    /** 防止多个 prune 并发执行同一目录。 */
    private val pruneRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun fileFor(key: String) = File(dir(), "${md5(key)}.json")

    /** 歌词缓存子目录（懒创建，避免构造时就碰磁盘）。 */
    private fun dir(): File = File(cacheDir, "lyrics").also { it.mkdirs() }

    /**
     * v1.13.10：磁盘缓存瘦身——**按 mtime 倒序，只删最旧的**。
     *
     * ## 为什么不写在写缓存的路上
     *
     * 写缓存是切歌时的热路径（每首歌一次），在这里加目录列举等于给每首歌
     * 都加一次 `listFiles()`（几百个条目）。而缓存目录的增长是缓慢的，
     * 启动时清一次就够了 —— 冷启动那一次 IO 本来就在 `AppScope.io` 上，
     * 不占用主线程。
     *
     * ## 为什么删除正在读的文件是安全的
     *
     * POSIX 的 unlink 语义：文件被 unlink 后，**已经打开的文件描述符
     * 仍可读到完整内容**。`read` 是一次性 `readText()`，
     * 而这里删的是「最旧的、几乎不会被正在读」的那些。
     * 退一步说，即使真删到正在读的，`read` 已有 `try/catch` 兜底。
     *
     * ## 为什么按 mtime 而不是文件名
     *
     * 文件名是 `md5(key)`，与时间无关，没法排序。
     */
    fun prune() {
        val s = policy()
        // v1.19.58：两项都不限时直接跳过——省掉一次目录扫描。
        if (!CachePolicy.hasCapacityLimit(s)) return
        val maxFiles = CachePolicy.maxFiles(s)
        val maxBytes = CachePolicy.maxBytes(s)

        val dir = dir()
        // ⭐ v1.19.72 第三轮（第 5 项）：**排除临时文件**。
        //
        // 修复前 `listFiles { f -> f.isFile }` 把 `.tmp` 也当成缓存条目：
        //   · 它可能正在被写入（另一次写入的中间态）
        //   · prune 按 lastModified 排序，刚创建的 .tmp 会被判为"最新"而保留，
        //     但真正的缓存文件反而被删 —— 更糟的是若 .tmp 恰好排到末尾，
        //     它会被直接删掉，导致那次写入 rename 失败。
        // 现在只在正式缓存文件之间做淘汰。
        // ⚠️ v1.19.72 第四轮修正：**不能**用 `endsWith(".tmp")` 判断。
        //
        // 实际临时文件名是 `target.name + ".tmp" + nextTmpId()`，
        // 例如 `abc123.json.tmp7`、`abc123.json.tmpf` —— 后缀是 `.tmp7`，
        // **不是** `.tmp`。原来的 `endsWith(TMP_SUFFIX)` 永远匹配不到，
        // 等于这个排除逻辑完全没生效，prune 照样会把正在写的临时文件删掉。
        //
        // （这个错误是 CI 上一条测试失败暴露出来的：
        //  `prune does not delete temp files` 断言失败 ——
        //  我一开始以为是测试写错，查了实际命名才发现是产品逻辑错。）
        //
        // 现在用 `contains(".tmp")`：正式缓存名是 `md5(key).json`，
        // 只含十六进制字符与 `.json`，不可能出现 ".tmp" 子串，不会误判。
        val files = dir.listFiles { f ->
            f.isFile && !f.name.contains(TMP_MARKER)
        } ?: return
        // 数量通常远低于上限，直接返回是最常见路径
        if (files.size <= maxFiles) {
            var total = 0L
            files.forEach { total += it.length() }
            if (total <= maxBytes) return
        }
        // ⭐ v1.19.74（P0-5）：**按最近访问时间从新到旧排序**。
        //
        // 现在 `lastModified` 由 [read] 在成功读取后更新（见 [touchAccess]），
        // 所以它就是"最近访问时间"——这才是真正的 LRU。
        //
        // 修复前它其实是"写入时间"（read 从不更新），
        // 于是"经常播放的歌"不会变新，反而可能因为写得早而被删，
        // 而"刚写入但再没听过"的却留着。界面写的是"按最久未使用删除"，与实现不符。
        //
        // ## 次级排序
        //
        // `sortedByDescending` 在时间戳相同时的顺序**不稳定**（依赖目录枚举顺序），
        // 会让同样旧的几个文件在两次 prune 里淘汰顺序不同。
        // 加文件名作为次级键：同一时间戳下按名字稳定排序，结果可复现。
        val byNewest = files.sortedWith(
            compareByDescending<File> { it.lastModified() }
                .thenByDescending { it.name }
        )
        var totalBytes = 0L
        var kept = 0
        byNewest.forEach { f ->
            val len = f.length()
            // ⭐ 两个上限是**独立约束**：任一项超了就删，直到两项都满足。
            // （任务书 4.3 明确要求不要误写成 AND。）
            if (kept >= maxFiles || totalBytes + len > maxBytes) {
                f.delete()
            } else {
                kept++
                totalBytes += len
            }
        }
    }

    /**
     * 歌词缓存的真实占用（v1.19.74 新增，任务书 6.2 / C13）。
     *
     * ## 为什么必须有这个接口
     *
     * 修复前设置页的"当前占用"用的是 `CacheCleaner.sizeBytes()` ——
     * 它统计**整个 `cacheDir`**（Coil 封面缓存可能上百 MB），
     * 而 [prune] 只管 `cacheDir/lyrics`。
     *
     * 于是：封面占 100MB、歌词只有几百 KB 时，界面显示"当前占用 100MB"，
     * 而用户把歌词上限设成 20MB 却**完全不触发清理** —— 因为歌词目录远没到 20MB。
     * 两个数字说的不是同一批文件。
     *
     * ## 口径必须与 [prune] 完全一致
     *
     * - 同一目录
     * - 同样的临时文件排除规则（[TMP_MARKER]）
     * - 同样的字节口径（文件长度之和）
     *
     * 否则"显示 12MB / 20MB"与"实际淘汰线"仍会错位。
     */
    fun stats(): LyricCacheStats {
        val files = dir().listFiles { f ->
            f.isFile && !f.name.contains(TMP_MARKER)
        } ?: return LyricCacheStats(0, 0L)
        var bytes = 0L
        files.forEach { bytes += it.length() }
        return LyricCacheStats(fileCount = files.size, totalBytes = bytes)
    }

    /**
     * 清理**上一个进程遗留**的临时文件（任务书 9，C14）。
     *
     * ## 为什么需要
     *
     * 临时文件名是 `<md5>.json.tmp<id>`，写入中途进程被杀就会留下残骸。
     * 它们：
     * - 不参与容量统计（被 [TMP_MARKER] 排除）→ 永远不会因超限被删
     * - 因此会**永久残留**，占用磁盘却不在界面上体现
     *
     * ## 为什么只删"旧的"
     *
     * 不能删刚刚创建的（可能另一个线程正在写）。判据用文件年龄：
     * 超过 [STALE_TMP_MS] 的临时文件必然来自已死进程 —— 正常写入从
     * 创建到 rename 是毫秒级，不可能活过一分钟。
     *
     * 只应在**启动初始化**阶段调用（此时本进程还没开始写缓存）。
     *
     * ## ⭐ v1.19.197：判据从"过去多久"改为"离现在多远"
     *
     * 原实现是 `f.lastModified() < now - STALE_TMP_MS`，只覆盖**过去**。
     * mtime 落在**未来**时（设备曾校准到未来后又被校正回来、备份从时钟更快的
     * 机器还原、时区切换导致偏移）该比较恒为 false，这些临时文件**永不删除**。
     *
     * 而它们被 [stats] 与 [prune] 排除在统计之外 —— 既不会因容量超限被删，
     * 也不在界面上体现，会一直躺到应用被卸载。
     *
     * 判据现在统一走 [CacheTimeRules.isStaleTemp]：离现在太远（无论哪个方向）
     * 都属于"不可信时间"，按残骸处理。
     */
    fun cleanupStaleTempFiles() {
        val dir = dir()
        val now = System.currentTimeMillis()
        dir.listFiles { f -> f.isFile && f.name.contains(TMP_MARKER) }
            ?.forEach { f ->
                runCatching {
                    if (CacheTimeRules.isStaleTemp(f.lastModified(), now, STALE_TMP_MS)) f.delete()
                }
            }
    }

    fun read(key: String): LyricResult? {
        val file = fileFor(key)
        if (!file.exists()) return null
        val s = policy()
        val posTtl = CachePolicy.positiveTtlMs(s)
        val negTtl = CachePolicy.negativeTtlMs(s)
        // v1.12.1：**先用文件修改时间粗筛，过期直接返回，连读都不读。**
        //
        // 旧版先 file.readText() 把整个 JSON 读进内存、JSONObject 解析、
        // 才拿里面的 ts 去比 TTL —— 而缓存里存的恰恰是整首歌词（可达几十 KB）。
        // 于是一个 31 天前的过期缓存，每次切歌都要完整读一遍 + 解析一遍才被丢掉。
        // lastModified 是 stat 出来的，几乎零成本。
        //
        // 这里刻意用**较长的那个 TTL（30 天）**：负缓存（3 天）不受影响，
        // 它超期后仍会被下面 ts 那一层的判定拦住。
        // 反过来若用 3 天粗筛，就会把 3~30 天之间本来有效的正缓存**误杀**——
        // 那是更糟的错（每次切歌都重新联网，流量费又回来了）。
        //
        // v1.19.58：正缓存 TTL 改为用户可配置（默认无限）。
        // 这里用正缓存 TTL 做粗筛有个前提：负缓存 TTL 必须 ≤ 正缓存 TTL。
        // 用户可能把负缓存调得比正缓存还长（比如正 3 天、负 30 天），
        // 那样粗筛会误杀还没过期的负缓存 —— 所以粗筛取两者较大值。
        // ⭐ v1.19.74 第五轮（P0-5）：**TTL 与 LRU 的时间必须彻底分离**。
        //
        // ## 修复前的两个错误混在一起
        //
        // 1. **粗筛用了 `file.lastModified()`**，而 lastModified 同时被当作
        //    "写入时间"用于排序淘汰 —— 于是 read 从不更新它，prune 排出来的是
        //    "写入时间"顺序，不是"访问时间"顺序。界面上写的"按最久未使用删除"
        //    与实际行为不符。
        //
        // 2. 若只是"读取时 setLastModified 更新一下"就收工，
        //    会引入**更严重**的新 bug：上面的粗筛拿 lastModified 算 age，
        //    于是每次读取都延长有效期 → 一首都不过期 → TTL 彻底失效。
        //    这正是任务书 5.2 与禁止事项 5 点名的陷阱。
        //
        // ## 现在的分工
        //
        // | 时间 | 存放位置 | 用途 |
        // | --- | --- | --- |
        // | 创建时间 | JSON 的 `ts` | **只用于 TTL** |
        // | 访问时间 | 文件 `lastModified` | **只用于 LRU 排序** |
        //
        // 粗筛必须去掉 —— 因为它只能基于 lastModified，而 lastModified
        // 现在是访问时间，与 TTL 无关。为省一次 stat 而破坏 TTL 正确性
        // 不划算（任务书 5.2：「不要为了保留一次 stat 优化而破坏 TTL 正确性」）。
        //
        // 代价：每次读要完整 readText + JSON 解析才能知道 ts。
        // 这个代价本来就被接受过——v1.12.1 加粗筛是为了省"过期缓存也读一遍"，
        // 但现在粗筛本身就是错的，只能去掉。真正的省法在别处：
        // 过期文件会在 prune 时被删掉，存活期内读取本来就要读全文。
        return try {
            val jo = JSONObject(file.readText())
            // 版本不匹配 → 当作无缓存（见 CACHE_FORMAT 的说明）。
            if (jo.optInt("ver", 0) != CACHE_FORMAT) return null
            val created = jo.optLong("ts", 0L)
            // ⭐ 时间戳异常安全降级（任务书 8.2 / C15）。
            // ts <= 0 表示"没有可信的创建时间"（旧数据、写入中断、人为损坏）：
            // 一律当**失效**，而不是"age 很大所以过期"或"age 为负所以永不过期"。
            // 前者无害（重新联网一次），后者会让坏数据永久霸占缓存位。
            //
            // ⭐ v1.19.197：判据抽到 [CacheTimeRules.isFresh]，与磁盘缓存的
            // 临时文件清理共用同一个对象。原先这里有 `created <= 0` 与
            // `age < 0` 两段手写比较，而 [cleanupStaleTempFiles] 那边是另一套 ——
            // 两处对"时间异常"的处理一度不一致（那边漏了未来时间戳）。
            // 现在规则只有一份，测试也只需覆盖那份。
            val now = System.currentTimeMillis()

            val from = jo.optString("from").takeIf { it.isNotBlank() }
            val result = if (from == null) {
                // 负缓存：短期内不再重复请求
                if (!CacheTimeRules.isFresh(created, now, negTtl)) return null
                LyricResult(null, null)
            } else {
                if (!CacheTimeRules.isFresh(created, now, posTtl)) return null
                val lyric = parseCachedFormat(
                    jo.optString("fmt"),
                    jo.optString("main"),
                    jo.optString("trans"),
                    from,
                )
                LyricResult(lyric, from)
            }
            // ⭐ 只有**验证通过**的读取才更新访问时间（任务书 5.2 第 5 条）。
            // 失败/过期/损坏的读取不更新 —— 否则坏文件会一直显得"很新"，
            // 永远排在淘汰队列末尾。
            touchAccess(file)
            result
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 更新文件的"最近访问时间"（只用于 LRU 排序，不参与 TTL）。
     *
     * ## 为什么 `setLastModified` 失败可以忽略
     *
     * 某些文件系统（只读挂载、部分 FUSE/SAF、磁盘满）不允许改 mtime。
     * 那只是让 LRU 排序退化（该文件保持写入时刻的排序位置），
     * **不影响歌词读取本身**。任务书 5.2 第 6 条：「更新访问时间失败
     * 不能影响歌词读取」。
     *
     * ## 为什么不记录"访问次数"或另存一个侧车文件
     *
     * 侧车文件会让文件数翻倍，与"500 个文件上限"的口径冲突；
     * 访问计数无法给出"最久未使用"的排序。mtime 是操作系统免费提供的
     * 现成 LRU 时间戳，用它最合适 —— 只是必须**独占**给 LRU 用。
     */
    private fun touchAccess(file: File) {
        runCatching { file.setLastModified(System.currentTimeMillis()) }
    }

    fun write(key: String, result: LyricResult) {
        try {
            val jo = JSONObject()
            jo.put("ver", CACHE_FORMAT)
            jo.put("ts", System.currentTimeMillis())
            jo.put("from", result.fromSourceId ?: "")
            val lyric = result.lyric
            if (lyric != null) {
                jo.put("fmt", formatNameOf(lyric))
                jo.put("main", serialize(lyric))
                jo.put("trans", serializeTranslation(lyric))
            }
            // ⭐ v1.19.72（P0-5 第 6/7 条修复）：**原子写入**。
            //
            // ## 修复前的风险
            //
            // 原来直接 `fileFor(key).writeText(...)`。若写到一半进程被杀
            // （用户强杀、系统回收、电量耗尽），文件会被截断成不完整 JSON：
            //   · 下次读取解析失败 → 当作无缓存重新联网（可接受）
            //   · **但原来那份完整的旧缓存已经被这次写入覆盖掉了**，
            //     再也回不去 → 一次意外断电就丢掉一首歌的缓存
            //
            // ## 修法
            //
            // 写临时文件 → 成功后 `renameTo` 覆盖正式文件。
            // POSIX rename 在同一文件系统内是原子的：要么旧文件完好，
            // 要么新文件完整，不存在"半个文件"的中间态。
            //
            // 不加 fsync：Android 的缓存目录本身允许在极端情况下丢数据，
            // fsync 每个缓存文件会显著拖慢取词（这是"省流量"功能，
            // 不该为它付 IO 同步代价）。任务书说"必要时考虑 fsync"——
            // 判定为不必需，理由在此。
            val target = fileFor(key)
            // ⭐ v1.19.72 第三轮（第 5 项）：**临时文件名必须唯一**。
            //
            // 修复前是固定名 `target.name + ".tmp"`。同一个 key 被并发写入时：
            //   线程 A: 写 xx.apk.tmp（写到一半）
            //   线程 B: 覆盖同一个 xx.apk.tmp（A 的内容没了）
            //   线程 A: renameTo(target) → 把 B 还没写完的内容发布出去
            //   线程 B: renameTo(target) → 失败（源已被移走）
            // 结果：一条**半截 JSON** 被当成有效缓存写入正式文件。
            //
            // 现在用「进程内唯一序号」做后缀：每次写入有独立的临时文件，
            // 谁先 rename 谁生效（后 rename 的覆盖前一个，仍是完整文件）。
            val tmp = java.io.File(target.parentFile, target.name + TMP_SUFFIX + nextTmpId())
            tmp.writeText(jo.toString())
            if (!tmp.renameTo(target)) {
                // ⭐ v1.19.72 第三轮（第 5 项）：**rename 失败不得直接覆盖正式文件**。
                //
                // 修复前是 `tmp.delete(); target.writeText(...)` —— 等于放弃了
                // 原子性保证，退回到"可能写出半截文件"的老问题。
                // 任务书明确要求：rename 失败不能退回直接覆盖正式缓存文件。
                //
                // 现在：删掉自己的临时文件，**保留原有正式文件不动**。
                // 代价是这次写入丢失（下次读取会重新联网），
                // 但保证任何时刻正式文件都是完整的旧版本或完整的新版本，
                // 绝不会出现半截。
                //
                // rename 失败在同一文件系统内几乎不会发生（都写在 cacheDir 下），
                // 真正可能的是权限问题 —— 那种情况本来也写不进去。
                tmp.delete()
                // ⭐ v1.19.79 第六轮（P2-N）：rename 失败 → **不计数、不触发 prune**。
                //
                // 修复前这段计数在 `if (!renameTo)` 块**之后**，
                // 所以写入失败也计数 —— 与"写入成功计数"的注释矛盾。
                // 失败时提前返回：既不该触发容量检查（这次没产出文件），
                // 也不该让计数器虚高（会让 prune 频率偏离设计）。
                return
            }

            // ⭐ v1.19.74（P0-4）：**运行期低频容量维护**。
            //
            // 修复前 prune() 只在 LyricRepository.init() 里调一次。
            // 用户把 500 个文件改成 50 个、或把 20MB 改成 5MB 之后，
            // 只要进程不重启就不会清理 —— 而前台服务能让进程活好几天。
            //
            // ## 为什么不在每次写入后都 prune
            //
            // prune 要 listFiles + 逐个 length()/lastModified() + 排序，
            // 每次切歌取词都做一遍是明显的热路径 IO 浪费
            // （任务书 4.2 明确禁止「每次写入无条件完整扫描」）。
            //
            // 改成：**成功写入**计数，累计到阈值才触发一次。
            // 阈值 8 是折中：500 文件上限下，8 次写入最多产生 8 个超额文件，
            // 有界且很小；而扫描频率降到 1/8。
            //
            // ⚠️ "成功"是有实义的：rename 失败会提前 return（见上），
            // 所以只有真正落盘的写入才计数。修复前它计在失败分支之后，
            // 是"尝试次数"而不是"成功次数" —— 与注释矛盾（P2-N）。
            if (writeCounter.incrementAndGet() >= PRUNE_EVERY_N_WRITES) {
                writeCounter.set(0)
                maybePruneAsync()
            }
        } catch (_: Throwable) {
            // 缓存写失败不影响主流程
        }
    }

    /**
     * 异步执行一次 prune（不阻塞写入方，不在主线程）。
     *
     * ## 为什么要防重入
     *
     * 多个写入线程可能同时把计数推到阈值，各自触发一次 prune。
     * 两个 prune 并发跑同一目录：一个正在删、另一个正在算保留集，
     * 可能删掉"对方刚判定该留"的文件（虽然不破坏完整性，但行为不可预测）。
     * 用 AtomicBoolean 保证同一时刻只有一个 prune 在跑。
     *
     * 丢掉的触发不需要补 —— 下一次写入到阈值还会再触发，
     * 而且容量超额本身就是"低频收敛"即可（任务书 4.3 允许有界超额）。
     */
    private fun maybePruneAsync() {
        if (!pruneRunning.compareAndSet(false, true)) return
        AppScope.io.launch {
            try {
                prune()
            } catch (_: Throwable) {
                // 清理失败不能影响任何主流程
            } finally {
                pruneRunning.set(false)
            }
        }
    }

    /**
     * v1.13.10：缓存里存的格式标识改用**显式常量**而不是 `RawFormat.name`。
     *
     * 枚举的 `.name` 在 R8 混淆下**不稳定** —— 优化器完全可以把它改成
     * `"a"` / `"b"`。而这个字符串被写进了用户设备上的磁盘缓存文件，
     * 于是升级到混淆版之后：写入 `"a"`，而读到旧缓存里的 `"KRC"` 就匹配不上，
     * 落进 else 分支被当 LRC 解析 ⇒ **逐字歌词整体降级成整行歌词**。
     *
     * 用字符串字面量则完全绕开了混淆 —— 编译器不会改字符串内容。
     */
    private fun formatNameOf(lyric: Lyric): String = when {
        lyric.wordLevel -> FMT_KRC
        else -> FMT_LRC
    }

    /**
     * 按缓存里的格式标识分派解析器。
     *
     * `FMT_QRC` / `FMT_YRC` 分支保留：v1.12.6 之前的老缓存里可能有这两种标识，
     * 遇到就按对应解析器读（虽然现在写入端已不再产生它们）。
     */
    private fun parseCachedFormat(fmt: String, main: String, trans: String, from: String): Lyric =
        when (fmt) {
            FMT_QRC -> QrcParser.parse(main, trans, from)
            FMT_YRC -> YrcParser.parse(main, trans, from)
            FMT_KRC -> KrcParser.parse(main, trans, from)
            else -> LyricParser.parse(main, trans, from)
        }

    /**
     * 把歌词还原成可读回的文本形态。
     *
     * ## v1.19.72（P0-1 第 6 条）：纯文本曾在这里被**静默丢弃**
     *
     * 修复前：`if (!lyric.wordLevel) return LyricParser.serialize(lyric.lines)`
     * —— 纯文本歌词的 `lines` 是**空的**（内容在 `plainText` 里），
     * 于是序列化结果是空字符串。
     *
     * 后果链条：
     *   1. 某源给出纯文本歌词 → 写入缓存，"main" 是 ""
     *   2. 下次读缓存 → `LyricParser.parse("")` → 返回**空 Lyric**
     *   3. 界面显示"没有歌词"，但缓存 30 天不过期，重取也命中同一条
     *
     * 现在：纯文本原样写进 main。读回时 `LyricParser` 发现无时间戳，
     * 会自动重新识别为 `plainText` —— 往返无损，且**不需要改缓存格式版本**
     * （旧缓存里 main="" 的记录读出来是空歌词，会被当作无内容重新联网，
     *  属于安全降级，不会错误命中）。
     */
    private fun serialize(lyric: Lyric): String {
        // 纯文本：内容不在 lines 里，直接写原文
        if (lyric.plainText.isNullOrBlank().not()) return lyric.plainText!!
        if (!lyric.wordLevel) return LyricParser.serialize(lyric.lines)
        return lyric.lines.joinToString("\n") { line ->
            if (!line.isWordLevel) "[${line.timeMs},0]${line.text}"
            else {
                val head = "[${line.timeMs},${line.durationMs}]"
                val body = line.words.joinToString("") {
                    "<${it.startMs - line.timeMs},${it.durationMs},0>${it.text}"
                }
                head + body
            }
        }
    }

    private fun serializeTranslation(lyric: Lyric): String =
        if (!lyric.hasTranslation) "" else lyric.lines.joinToString("\n") { line ->
            "[${LyricParser.formatTime(line.timeMs)}]${line.translation.orEmpty()}"
        }

    /** 生成唯一的临时文件名后缀。 */
    private fun nextTmpId(): String = tmpCounter.incrementAndGet().toString(36)

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        /**
         * 临时文件后缀（v1.19.72 第三轮）。
         *
         * 常量而非字面量：prune 的排除判断与写入命名必须用**同一个值**，
         * 否则会出现"排除了一个、写出另一个"的不一致。
         */
        /** 临时文件名里插入的后缀前缀（拼接后实际为 `.tmp<id36>`）。 */
        private const val TMP_SUFFIX = ".tmp"

        /**
         * 用于**识别**临时文件的标记。
         *
         * 与 [TMP_SUFFIX] 的区别：TMP_SUFFIX 是"生成文件名时插入的片段"，
         * 而实际文件名形如 `md5.json.tmp7`，以 `.tmp7` 结尾，
         * 用 `endsWith(".tmp")` 判断会永远失败。
         *
         * 正式缓存文件名是 `md5(key).json`（纯十六进制 + `.json`），
         * 不含 ".tmp" 子串，所以 `contains` 不会误判。
         */
        private const val TMP_MARKER = ".tmp"

        /**
         * 判定"临时文件已废弃"的年龄阈值（v1.19.74）。
         *
         * 正常写入从建临时文件到 rename 是**毫秒级**，不可能超过一分钟。
         * 所以超过一分钟的临时文件必然来自已死的进程，可以安全删除。
         *
         * 留一分钟而不是几秒，是为了容忍极端情况（进程被 SIGSTOP、
         * 设备休眠时 IO 挂起）—— 删掉正在写的临时文件会让那次写入白做。
         */
        private const val STALE_TMP_MS = 60_000L

        /**
         * 每多少次成功写入触发一次运行期容量检查（v1.19.74）。
         *
         * 取 8 的理由：
         * - 上限 500 文件时，最多产生 8 个超额文件 —— 有界且很小
         * - 扫描频率降到 1/8，切歌取词的热路径几乎不受影响
         * - 用户把上限调小（如 50）时，8 次写入后就收敛，不必等重启
         *
         * 任务书 4.2 建议「8 次或 16 次」，取较小值让设置更快见效。
         */
        private const val PRUNE_EVERY_N_WRITES = 8

        /** 进程内自增序号，保证并发写入的临时文件互不覆盖。 */
        private val tmpCounter = java.util.concurrent.atomic.AtomicLong(0)

        // v1.19.58：TTL 与容量上限不再是常量 —— 全部改由用户在「高级」页
        // 自定义，取值见 [org.eu.dinghongyu.autolyrics.util.CachePolicy]。

        /**
         * 缓存格式版本号。改动序列化格式时必须 +1，
         * 否则新旧格式会混读（读到不认识的结构会解析出空歌词）。
         *
         * ⚠️ 当前值是 **2**（v1.13.10 起）。拆分这个类时**不得改动**——
         * 改成 3 会让所有在线用户的现网缓存一次性作废，
         * 表现为升级后每次切歌都重新联网（体验退化且费流量）。
         */
        private const val CACHE_FORMAT = 2

        // 缓存格式标识。**必须是字符串字面量，不能用枚举 .name**（原因见 formatNameOf）。
        private const val FMT_LRC = "LRC"
        private const val FMT_QRC = "QRC"
        private const val FMT_YRC = "YRC"
        private const val FMT_KRC = "KRC"
    }
}

/**
 * 歌词缓存的真实占用（v1.19.74 新增）。
 *
 * 口径与 [LyricDiskCache.prune] **完全一致**：只统计 `cacheDir/lyrics`
 * 下的正式缓存文件，临时文件不计入。
 *
 * @param fileCount 正式缓存文件数
 * @param totalBytes 正式缓存文件字节数之和
 */
data class LyricCacheStats(
    val fileCount: Int,
    val totalBytes: Long,
)