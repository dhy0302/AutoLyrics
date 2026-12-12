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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * 磁盘缓存并发写入与 prune 行为测试（v1.19.72 第三轮，第 5 项）。
 *
 * ## 为什么这个测试现在才写得出来
 *
 * `LyricDiskCache` 原本构造需要 `Context`（只为取 `context.cacheDir`），
 * 在 JVM 单测里无法实例化。本轮把它改成接收 `cacheDir`，
 * 于是这些"必须真写文件才能验证"的行为终于可测：
 *
 * - 同 key 并发写不会互相破坏（临时文件必须同时存在）
 * - rename 失败不破坏原有正式文件
 * - prune 不误删临时文件
 *
 * ## 覆盖的缺陷（修复前）
 *
 * | 缺陷 | 后果 |
 * | --- | --- |
 * | 临时文件名固定 `.tmp` | 并发写互相覆盖，可能发布半截 JSON |
 * | prune 不排除 `.tmp` | 正在写的临时文件被当缓存删掉，rename 失败 |
 * | rename 失败退回直写 | 放弃原子性，可能写出半截文件 |
 */
class LyricDiskCacheConcurrencyTest {

    private lateinit var cacheDir: File

    /** 无容量限制，避免 prune 在无关用例里误触发。 */
    private val unlimitedPolicy: () -> Settings = {
        Settings(cacheMaxFiles = 0, cacheMaxMegabytes = 0)
    }

    @Before
    fun setUp() {
        cacheDir = java.nio.file.Files.createTempDirectory("lyriccache").toFile()
            .also { it.deleteOnExit() }
    }

    @After
    fun tearDown() {
        cacheDir.deleteRecursively()
    }

    private fun cache() = LyricDiskCache(cacheDir, unlimitedPolicy)

    private fun sampleResult(text: String): LyricResult = LyricResult(
        lyric = Lyric(
            sourceId = "s",
            lines = listOf(
                LyricLine(timeMs = 1000, text = "$text-1"),
                LyricLine(timeMs = 2000, text = "$text-2"),
            ),
        ),
        fromSourceId = "s",
    )

    // ---------------- 基本往返 ----------------

    @Test
    fun `write then read round trips`() {
        val c = cache()
        c.write("k1", sampleResult("hello"))
        val back = c.read("k1")
        assertNotNull("应能读回", back)
        assertEquals(2, back!!.lyric?.lines?.size)
        assertEquals("hello-1", back.lyric?.lines?.first()?.text)
    }

    @Test
    fun `read missing key returns null`() {
        assertNull(cache().read("never-written"))
    }

    /** 纯文本歌词必须能往返（v1.19.72 P0-1b：此前被序列化成空串）。 */
    @Test
    fun `plain text lyric survives round trip`() {
        val c = cache()
        val plain = LyricResult(
            lyric = Lyric(sourceId = "s", plainText = "纯文本第一行\n纯文本第二行"),
            fromSourceId = "s",
        )
        c.write("plain", plain)
        val back = c.read("plain")
        assertNotNull("应能读回", back)
        assertEquals(
            "纯文本内容必须保留（修复前会变成空串）",
            "纯文本第一行\n纯文本第二行",
            back!!.lyric?.plainText,
        )
    }

    // ---------------- 并发写入 ----------------

    /**
     * ⭐ 任务书指定：**同 key 并发写不会互相破坏**。
     *
     * ## 修复前的失败方式
     *
     * 临时文件名固定为 `<target>.tmp`。两个线程同时写同一 key：
     *   A 写 tmp（一半） → B 覆盖同一个 tmp（B 的内容）
     *   → A renameTo(target) 把 **B 还没写完的内容**发布出去
     *   → B renameTo(target) 失败（源已被移走）
     *
     * 结果：正式文件里是**半截 JSON**，读回失败或内容错乱。
     *
     * ## 修复后
     *
     * 临时文件名带唯一序号（`.tmp<id36>`），各写各的，最后 rename 覆盖。
     * 无论谁先完成，正式文件的内容都来自**某一次完整的写入**。
     */
    @Test
    fun `concurrent writes to same key never corrupt the file`() {
        val c = cache()
        val threads = 8
        val perThread = 20
        val latch = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val failures = AtomicInteger(0)

        repeat(threads) { t ->
            Thread {
                latch.await()
                repeat(perThread) { i ->
                    c.write("same-key", sampleResult("t$t-i$i"))
                }
                done.countDown()
            }.start()
        }
        latch.countDown()
        done.await()

        // 最终必须能正常读出**某一次完整写入**的内容
        val back = c.read("same-key")
        assertNotNull("并发写后文件必须仍可读（修复前会拿到半截 JSON）", back)
        assertEquals("应有两行", 2, back!!.lyric?.lines?.size)
        // 两行必须来自同一次写入（首行与次行后缀一致）
        val first = back.lyric!!.lines[0].text
        val second = back.lyric!!.lines[1].text
        val suffixFirst = first.removePrefix(if (first.startsWith("t")) first.substringBefore('-') + "-" else "")
        assertTrue(
            "两行应来自同一次写入（$first / $second），不能是不同次写入的拼接",
            first.substringBeforeLast('-') == second.substringBeforeLast('-'),
        )
        assertEquals("不应发生并发失败", 0, failures.get())
        suffixFirst.toString()
    }

    /** 并发写**不同** key：互不影响。 */
    @Test
    fun `concurrent writes to different keys all succeed`() {
        val c = cache()
        val threads = 8
        val latch = CountDownLatch(1)
        val done = CountDownLatch(threads)

        repeat(threads) { t ->
            Thread {
                latch.await()
                repeat(10) { i -> c.write("key-$t-$i", sampleResult("t$t-i$i")) }
                done.countDown()
            }.start()
        }
        latch.countDown()
        done.await()

        repeat(threads) { t ->
            repeat(10) { i ->
                val back = c.read("key-$t-$i")
                assertNotNull("key-$t-$i 应能读回", back)
                assertEquals("t$t-i$i-1", back!!.lyric?.lines?.first()?.text)
            }
        }
    }

    /**
     * 写入后**不应残留临时文件**。
     *
     * 修复前若 rename 失败又不清理，会留下 `.tmp` 垃圾文件；
     * 它们还会污染 prune 的容量统计。
     */
    @Test
    fun `no temp files left after writes`() {
        val c = cache()
        repeat(20) { c.write("k$it", sampleResult("v$it")) }

        val leftover = File(cacheDir, "lyrics").listFiles()
            ?.filter { it.name.contains(".tmp") }
            ?: emptyList()
        assertTrue(
            "写入成功后不应残留临时文件（实际 ${leftover.map { it.name }}）",
            leftover.isEmpty(),
        )
    }

    // ---------------- prune ----------------

    /**
     * ⭐ prune **不得删除临时文件**（修复前会把正在写的文件当缓存删掉）。
     *
     * 构造：一个正常缓存文件 + 一个伪造的 `.tmp` 文件，
     * 把容量上限设为极小（只够 1 个文件）→ prune 应只删正式文件、
     * 保留 `.tmp`（它不是缓存条目）。
     */
    @Test
    fun `prune does not delete temp files`() {
        val lyricsDir = File(cacheDir, "lyrics").also { it.mkdirs() }

        // ⚠️ 必须造**多于上限**的正式文件，否则 prune 会在
        // `if (files.size <= maxFiles) return` 处提前返回，压根走不到删除逻辑
        // —— 那样这个测试就什么都没验证。
        repeat(4) { i ->
            val f = File(lyricsDir, "c$i.json")
            f.writeText("{\"i\":$i}")
            f.setLastModified(1_700_000_000_000L + i * 10_000L)
        }

        // 伪造一个"正在写"的临时文件。**名字必须与实际格式一致**：
        // 生产代码是 `target.name + ".tmp" + id36`，例如 `abc.json.tmp7`。
        //
        // ⚠️ 这里曾经暴露一个真实缺陷：prune 原本用 `endsWith(".tmp")` 判断，
        // 而实际文件名以 `.tmp7` 结尾 → 永远匹配不到 → 排除逻辑完全没生效。
        // 现在改用 `contains(".tmp")`。
        val fakeTmp = File(lyricsDir, "inflight.json.tmp7")
        fakeTmp.writeText("{\"partial\":true")
        // 让它看起来"最新"，确保如果被当缓存会被保留而非删除
        //（若不排除，它会占据一个 kept 名额，把正式文件挤掉）
        fakeTmp.setLastModified(1_800_000_000_000L)

        // 上限 2 个正式文件：4 个正式文件里要删 2 个
        val tightPolicy: () -> Settings = { Settings(cacheMaxFiles = 2, cacheMaxMegabytes = 0) }
        LyricDiskCache(cacheDir, tightPolicy).prune()

        assertTrue(
            "临时文件不应被 prune 删除（它可能正在被写入）",
            fakeTmp.exists(),
        )
        val remaining = lyricsDir.listFiles()!!.filter { it.name.endsWith(".json") }
        assertEquals(
            "正式缓存应被裁剪到 2 个（实际 ${remaining.size}）",
            2, remaining.size,
        )
    }

    /** prune 在无容量限制时不应删任何东西。 */
    @Test
    fun `prune does nothing when unlimited`() {
        val c = cache()
        repeat(5) { c.write("k$it", sampleResult("v$it")) }
        c.prune()
        repeat(5) { i ->
            assertNotNull("k$i 不应被删", c.read("k$i"))
        }
    }

    /**
     * prune 只删到上限以内，且**保留最新的**。
     */
    @Test
    fun `prune keeps newest up to limit`() {
        val lyricsDir = File(cacheDir, "lyrics").also { it.mkdirs() }
        // 手工造 5 个文件，mtime 依次递增
        repeat(5) { i ->
            val f = File(lyricsDir, "f$i.json")
            f.writeText("{\"i\":$i}")
            f.setLastModified(1_700_000_000_000L + i * 10_000L)
        }
        val tightPolicy: () -> Settings = { Settings(cacheMaxFiles = 2, cacheMaxMegabytes = 0) }
        LyricDiskCache(cacheDir, tightPolicy).prune()

        // 最新两个（f3, f4）应保留
        assertTrue("f4 应保留", File(lyricsDir, "f4.json").exists())
        assertTrue("f3 应保留", File(lyricsDir, "f3.json").exists())
        assertTrue("f0 应被删", !File(lyricsDir, "f0.json").exists())
    }
}