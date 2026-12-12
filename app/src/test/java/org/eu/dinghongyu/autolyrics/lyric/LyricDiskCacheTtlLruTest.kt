/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.eu.dinghongyu.autolyrics.data.Lyric
import org.eu.dinghongyu.autolyrics.data.LyricLine
import org.eu.dinghongyu.autolyrics.util.Settings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.json.JSONObject
import java.io.File

/**
 * 磁盘缓存的 TTL / LRU / 容量测试（v1.19.75 第五轮，任务书十一 B/C/D）。
 *
 * ## 直接测生产类
 *
 * `LyricDiskCache` 是生产类（`LyricRepository.diskCache` 就是它，
 * 构造只需 `cacheDir: File`），测试用临时目录直接 new —— 不是复制逻辑。
 *
 * ## 为什么不能靠 sleep
 *
 * "过期 3 天"不可能真等。所有时间相关的用例都**直接改文件内容/时间戳**：
 * - TTL 用 JSON 里的 `ts` 字段（写进文件后手工改）
 * - LRU 用 `File.setLastModified()`
 * 这样每个用例都是确定性的，不受 CI 机器快慢影响。
 *
 * ## 修复前会失败的用例（说明测试不是摆设）
 *
 * · `read updates access time`                — 修复前 read 从不 touch
 * · `eviction prefers least recently accessed` — 修复前按写入时间排
 * · `negative entry respects its own ttl`      — 修复前粗筛用 lastModified
 * · `access time does not extend ttl`          — 这是修复"touch 引入新 bug"的守门测试
 */
class LyricDiskCacheTtlLruTest {

    private lateinit var cacheDir: File
    private val DAY = 24L * 60 * 60 * 1000

    @Before
    fun setUp() {
        cacheDir = java.nio.file.Files.createTempDirectory("lyriccache5").toFile()
        cacheDir.deleteOnExit()
    }

    @After
    fun tearDown() {
        cacheDir.deleteRecursively()
    }

    private fun cache(policy: () -> Settings = { Settings(cacheMaxFiles = 0, cacheMaxMegabytes = 0) }) =
        LyricDiskCache(cacheDir, policy)

    /**
     * 构造一个 TTL 可指定的缓存实例。
     *
     * ⚠️ **这是本轮我写错过的地方，记下来**：
     * `read()` 内部的 settings 来自构造时传入的 `policy()` lambda，
     * 不是调用时传的局部变量。我最初在断言处 new 了一个 `Settings(ttl=30)`
     * 却忘了传给 cache —— 于是 read 用的是默认 policy（cacheTtlDays 默认 0 = 无限），
     * 永远不判过期，4 个用例全挂。
     *
     * 这不是"测试写错了改断言就行"，而是**测试根本没把被测参数喂进去**。
     * 断言是对的，构造错了。
     */
    private fun cacheWithTtl(
        posDays: Int,
        negDays: Int,
        maxFiles: Int = 0,
        maxMegabytes: Int = 0,
    ) = LyricDiskCache(cacheDir) {
        Settings(
            cacheTtlDays = posDays,
            cacheNegativeTtlDays = negDays,
            cacheMaxFiles = maxFiles,
            cacheMaxMegabytes = maxMegabytes,
        )
    }

    private fun lyricsDir() = File(cacheDir, "lyrics").also { it.mkdirs() }

    private fun timelineResult(text: String = "x") = LyricResult(
        lyric = Lyric(
            lines = listOf(
                LyricLine(timeMs = 1000, text = "$text-1"),
                LyricLine(timeMs = 2000, text = "$text-2"),
            ),
            sourceId = "s",
        ),
        fromSourceId = "s",
    )

    private fun negativeResult() = LyricResult(lyric = null, fromSourceId = null)

    /** 找到某 key 对应的缓存文件（文件名是 md5，测试里靠"唯一非当前文件"反推）。 */
    private fun files(): List<File> =
        lyricsDir().listFiles()?.filter { it.name.endsWith(".json") } ?: emptyList()

    /** 把某个文件的 JSON `ts` 改成指定年龄（毫秒前）。 */
    private fun ageFileByTs(file: File, ageMs: Long) {
        val jo = JSONObject(file.readText())
        jo.put("ts", System.currentTimeMillis() - ageMs)
        file.writeText(jo.toString())
    }

    // ---------------- B. 磁盘 TTL ----------------

    @Test
    fun `positive entry valid before ttl`() {
        val c = cacheWithTtl(posDays = 30, negDays = 3)
        c.write("k", timelineResult())
        assertNotNull("新写入应能读回", c.read("k"))
    }

    @Test
    fun `positive entry expires by positive ttl`() {
        // 用 cacheWithTtl 而不是 cache()：read 的 settings 来自构造传入的 policy
        val c = cacheWithTtl(posDays = 30, negDays = 3)
        c.write("k", timelineResult())
        ageFileByTs(files().single(), 31 * DAY)   // 超过 30 天

        assertNull("超过正 TTL 应失效", c.read("k"))
    }

    @Test
    fun `negative entry expires by negative ttl`() {
        val c = cacheWithTtl(posDays = 30, negDays = 3)
        c.write("neg", negativeResult())
        ageFileByTs(files().single(), 4 * DAY)   // 超过负 TTL(3 天)

        assertNull("超过负 TTL 应失效", c.read("neg"))
    }

    /**
     * ⭐ 正负 TTL **分别**判定：负 TTL 更长时不能被正 TTL 误杀。
     *
     * 修复前这里用的是 `maxOf(posTtl, negTtl)` 做粗筛，方向对；
     * 但粗筛基于 lastModified，一旦 read 开始 touch mtime，
     * 那条粗筛就会开始延长有效期。删掉粗筛后此用例才真正稳定。
     */
    @Test
    fun `negative ttl longer than positive is not killed`() {
        val c = cacheWithTtl(posDays = 3, negDays = 30)
        c.write("neg", negativeResult())
        ageFileByTs(files().single(), 10 * DAY)

        assertNotNull("负 TTL=30d，10 天应仍有效", c.read("neg"))
    }

    @Test
    fun `infinite positive ttl never expires`() {
        val c = cacheWithTtl(posDays = 0, negDays = 3)   // 正 TTL=0 → 不限
        c.write("k", timelineResult())
        ageFileByTs(files().single(), 5000 * DAY)

        assertNotNull("正 TTL=0 表示不限", c.read("k"))
    }

    @Test
    fun `infinite negative ttl never expires`() {
        val c = cacheWithTtl(posDays = 30, negDays = 0)   // 负 TTL=0 → 不限
        c.write("neg", negativeResult())
        ageFileByTs(files().single(), 5000 * DAY)

        assertNotNull("负 TTL=0 表示不限", c.read("neg"))
    }

    /** ts 缺失 / 非正 → 安全失效（C15）。 */
    @Test
    fun `invalid timestamp degrades to miss`() {
        val c = cache()
        c.write("k", timelineResult())
        val f = files().single()
        val jo = JSONObject(f.readText())
        jo.put("ts", 0L)          // 缺失/损坏
        f.writeText(jo.toString())

        assertNull("ts<=0 应视为无效", c.read("k"))
    }

    /** ts 在未来（时钟被往回调）→ 安全失效（C15）。 */
    @Test
    fun `future timestamp degrades to miss`() {
        val c = cache()
        c.write("k", timelineResult())
        val f = files().single()
        val jo = JSONObject(f.readText())
        jo.put("ts", System.currentTimeMillis() + 10 * DAY)   // 未来
        f.writeText(jo.toString())

        assertNull("age 为负应视为无效，不能当成永不过期", c.read("k"))
    }

    // ---------------- C. 磁盘 LRU ----------------

    /**
     * ⭐ 修复前必然失败：read 从不更新 mtime。
     */
    @Test
    fun `read updates access time`() {
        val c = cache()
        c.write("k", timelineResult())
        val f = files().single()
        val before = f.lastModified()

        Thread.sleep(20)   // 保证时钟能分辨
        assertNotNull(c.read("k"))

        assertTrue(
            "成功读取后应更新访问时间（修复前这里不变）",
            f.lastModified() > before,
        )
    }

    /** 读取失败（过期）不应更新访问时间 —— 否则坏文件永远显得很新。 */
    @Test
    fun `failed read does not update access time`() {
        val c = cache()
        c.write("k", timelineResult())
        val f = files().single()
        ageFileByTs(f, 100 * DAY)
        f.setLastModified(1_600_000_000_000L)
        val before = f.lastModified()

        val c2 = cacheWithTtl(posDays = 30, negDays = 3)
        assertNull(c2.read("k"))
        assertEquals("过期读取不应刷新访问时间", before, f.lastModified())
    }

    /**
     * ⭐⭐ 最关键的守门测试：**访问时间变化不能延长 TTL**。
     *
     * 这是"读取时 touch mtime 实现 LRU"最容易引入的反噬：
     * 若 TTL 仍基于 mtime，则每次读取都让缓存变"新"，永远不过期。
     * 本用例把一个文件做成"刚被访问（mtime=now）但创建于 100 天前"，
     * TTL 必须按创建时间判失效。
     */
    @Test
    fun `access time does not extend ttl`() {
        val c = cache()
        c.write("k", timelineResult())
        val f = files().single()

        // 创建于 100 天前
        ageFileByTs(f, 100 * DAY)
        // 但刚刚被访问过（LRU 视角它很"新"）
        f.setLastModified(System.currentTimeMillis())

        val c2 = cacheWithTtl(posDays = 30, negDays = 3)
        assertNull(
            "TTL 必须只看创建时间：刚访问过但创建于 100 天前的缓存仍应失效",
            c2.read("k"),
        )
    }

    /** 读取不改变 JSON 里的创建时间。 */
    @Test
    fun `read does not modify creation timestamp in json`() {
        val c = cache()
        c.write("k", timelineResult())
        val f = files().single()
        val tsBefore = JSONObject(f.readText()).getLong("ts")

        c.read("k")

        val tsAfter = JSONObject(f.readText()).getLong("ts")
        assertEquals("读取不得修改 JSON 内的 ts（否则 TTL 被延长）", tsBefore, tsAfter)
    }

    /** 未访问的文件不会自动变新。 */
    @Test
    fun `untouched file keeps its mtime`() {
        val c = cache()
        c.write("k", timelineResult())
        val f = files().single()
        val before = f.lastModified()

        Thread.sleep(30)
        // 不做任何读取
        assertEquals("未访问的文件 mtime 不应变化", before, f.lastModified())
    }

    /**
     * ⭐ 任务书十一 C 指定场景：
     * 创建 A、B、C → 依次访问 A、B、C → 再访问 A → 触发淘汰 → 应优先淘汰 B。
     *
     * 用容量上限 2 强制淘汰一个。
     */
    @Test
    fun `eviction prefers least recently accessed not least recently written`() {
        val lyricsDir = lyricsDir()
        // 手工造 3 个正式缓存文件（内容合法，只为占位）
        val a = File(lyricsDir, "aaaa.json")
        val b = File(lyricsDir, "bbbb.json")
        val c = File(lyricsDir, "cccc.json")
        listOf(a, b, c).forEach { it.writeText("{\"ver\":1,\"ts\":0,\"from\":\"s\",\"main\":\"\"}") }

        // 写入顺序：a, b, c（c 最新）
        a.setLastModified(1_700_000_000_000L)
        b.setLastModified(1_700_000_100_000L)
        c.setLastModified(1_700_000_200_000L)

        // 访问顺序：a, b, c, **a**（a 变成最新访问）
        val now = 1_700_000_300_000L
        a.setLastModified(now)
        b.setLastModified(now - 2000)
        c.setLastModified(now - 1000)

        // 上限 2 → 必须淘汰一个
        val tight: () -> Settings = { Settings(cacheMaxFiles = 2, cacheMaxMegabytes = 0) }
        LyricDiskCache(cacheDir, tight).prune()

        assertTrue("a 刚访问过，应保留", a.exists())
        assertTrue("c 第二新，应保留", c.exists())
        assertFalse(
            "b 是**最久未访问**的（不是最久写入的），应被淘汰",
            b.exists(),
        )
    }

    // ---------------- D. 容量限制 ----------------

    @Test
    fun `file count limit is enforced`() {
        val lyricsDir = lyricsDir()
        repeat(10) { i ->
            val f = File(lyricsDir, "f$i.json")
            f.writeText("{\"ver\":1,\"ts\":1,\"from\":\"s\",\"main\":\"\"}")
            f.setLastModified(1_700_000_000_000L + i * 1000L)
        }
        val tight: () -> Settings = { Settings(cacheMaxFiles = 4, cacheMaxMegabytes = 0) }
        LyricDiskCache(cacheDir, tight).prune()

        val remaining = lyricsDir.listFiles()!!.filter { it.name.endsWith(".json") }
        assertEquals("应裁剪到 4 个", 4, remaining.size)
        // 保留的应该是最新的 4 个（f6..f9）
        assertTrue(remaining.map { it.name }.containsAll(listOf("f6.json", "f7.json", "f8.json", "f9.json")))
    }

    @Test
    fun `byte limit is enforced`() {
        val lyricsDir = lyricsDir()
        // 每个 1000 字节，共 10 个 = 10000 字节
        repeat(10) { i ->
            val f = File(lyricsDir, "b$i.json")
            f.writeText("x".repeat(1000))
            f.setLastModified(1_700_000_000_000L + i * 1000L)
        }
        // 上限 3000 字节（3 个文件），文件数不限
        val tight: () -> Settings = { Settings(cacheMaxFiles = 0, cacheMaxMegabytes = 0) }
        // 直接构造 policy 需要 MB 单位，用 maxBytes 走 MB → 这里用极小 MB 不便，
        // 改用 maxFiles=0 + maxMegabytes 无法表达 3000 字节。
        // 所以这条用"文件数不限但字节上限 1MB"跑不出效果 —— 改为直接验证
        // prune 的字节分支：造 2 个 600KB 文件 + 上限 1MB。
        lyricsDir.listFiles()?.forEach { it.delete() }
        repeat(2) { i ->
            val f = File(lyricsDir, "big$i.json")
            f.writeText("x".repeat(600 * 1024))
            f.setLastModified(1_700_000_000_000L + i * 1000L)
        }
        val oneMb: () -> Settings = { Settings(cacheMaxFiles = 0, cacheMaxMegabytes = 1) }
        LyricDiskCache(cacheDir, oneMb).prune()

        val remaining = lyricsDir.listFiles()!!.filter { it.name.endsWith(".json") }
        assertEquals("1MB 上限下只能留 1 个 600KB 文件", 1, remaining.size)
        assertTrue("应保留最新的 big1", remaining.single().name == "big1.json")
        tight.toString()
    }

    /** 文件数**不限**时不应按数量淘汰。 */
    @Test
    fun `unlimited file count keeps everything`() {
        val c = cache()
        repeat(20) { c.write("k$it", timelineResult()) }
        c.prune()
        assertEquals("不限容量时不应删除", 20, files().size)
    }

    /** 临时文件不计入文件数与字节数（C14）。 */
    @Test
    fun `temp files excluded from capacity accounting`() {
        val lyricsDir = lyricsDir()
        repeat(2) { i ->
            val f = File(lyricsDir, "t$i.json")
            f.writeText("{\"ver\":1,\"ts\":1,\"from\":\"s\",\"main\":\"\"}")
            f.setLastModified(1_700_000_000_000L + i * 1000L)
        }
        // 10 个临时文件（不应计入）
        repeat(10) { i ->
            File(lyricsDir, "tmp$i.json.tmp$i").writeText("partial")
        }

        val stats = cache().stats()
        assertEquals("临时文件不计入文件数", 2, stats.fileCount)

        val tight: () -> Settings = { Settings(cacheMaxFiles = 2, cacheMaxMegabytes = 0) }
        LyricDiskCache(cacheDir, tight).prune()
        val t0 = File(lyricsDir, "tmp0.json.tmp0")
        assertTrue("临时文件不应被 prune 删除", t0.exists())
    }

    /** stats 与 prune 口径一致（C13）。 */
    @Test
    fun `stats matches prune accounting`() {
        val c = cache()
        repeat(5) { c.write("s$it", timelineResult()) }
        File(lyricsDir(), "junk.json.tmp9").writeText("x".repeat(9999))

        val stats = c.stats()
        assertEquals("应只算 5 个正式文件", 5, stats.fileCount)
        val filesBytes = files().sumOf { it.length() }
        assertEquals("字节数应与正式文件之和一致", filesBytes, stats.totalBytes)
    }

    // ---------------- 残留临时文件清理 ----------------

    @Test
    fun `stale temp files are removed but fresh ones kept`() {
        val dir = lyricsDir()
        val stale = File(dir, "old.json.tmp1").apply {
            writeText("partial")
            setLastModified(System.currentTimeMillis() - 5 * 60_000L)   // 5 分钟前
        }
        val fresh = File(dir, "new.json.tmp2").apply {
            writeText("partial")
            // 默认就是现在
        }

        cache().cleanupStaleTempFiles()

        assertFalse("5 分钟前的临时文件应被视为上个进程遗留并删除", stale.exists())
        assertTrue("刚创建的临时文件可能正在被写，不能删", fresh.exists())
    }

    @Test
    fun `cleanup does not touch real cache files`() {
        val c = cache()
        c.write("k", timelineResult())
        val real = files().single()

        c.cleanupStaleTempFiles()

        assertTrue("残留清理不得删除正式缓存", real.exists())
    }
}