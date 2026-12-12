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
        // 最新在前 —— lastModified 拿不到时的文件（少见）排最后
        val byNewest = files.sortedByDescending { it.lastModified() }
        var totalBytes = 0L
        var kept = 0
        byNewest.forEach { f ->
            val len = f.length()
            // 超出任一上限就删
            if (kept >= maxFiles || totalBytes + len > maxBytes) {
                f.delete()
            } else {
                kept++
                totalBytes += len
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
        val coarseTtl = maxOf(posTtl, negTtl)
        if (System.currentTimeMillis() - file.lastModified() > coarseTtl) return null
        return try {
            val jo = JSONObject(file.readText())
            // 版本不匹配 → 当作无缓存（见 CACHE_FORMAT 的说明）。
            if (jo.optInt("ver", 0) != CACHE_FORMAT) return null
            val age = System.currentTimeMillis() - jo.optLong("ts", 0L)
            val from = jo.optString("from").takeIf { it.isNotBlank() }
            if (from == null) {
                // 负缓存：短期内不再重复请求
                if (age > negTtl) null else LyricResult(null, null)
            } else {
                if (age > posTtl) null
                else {
                    val lyric = parseCachedFormat(
                        jo.optString("fmt"),
                        jo.optString("main"),
                        jo.optString("trans"),
                        from,
                    )
                    LyricResult(lyric, from)
                }
            }
        } catch (_: Throwable) {
            null
        }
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
            }
        } catch (_: Throwable) {
            // 缓存写失败不影响主流程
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