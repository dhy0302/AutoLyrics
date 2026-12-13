/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric.source

import org.eu.dinghongyu.autolyrics.lyric.FetchOutcome
import org.eu.dinghongyu.autolyrics.lyric.RawFormat
import org.eu.dinghongyu.autolyrics.lyric.RawLyric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QQ 双通道（QRC 逐字 + 明文 LRC）的**语义合并**测试（v1.20.2，第八轮 P0-1）。
 *
 * ## 测的是生产函数
 *
 * [QQSource.mergeDualChannel] 就是 `QQSource.fetch()` 真正调用的那个函数。
 * 不是复制一份规则。
 *
 * ## 为什么抽出来测
 *
 * `QQSource` 与 `Http` 都是 object，没有注入点，端到端测需要打真实网络。
 * 而这里要钉死的是**合并语义** —— 修复前的 bug 完全在语义层：
 *
 * ```
 * val qrc = fetchQrc(candidate)   // 返回 FetchOutcome?，5 处 return null
 * if (qrc != null) return qrc
 * fetchPlain(candidate)           // ← 明文结果覆盖了 qrc 的失败信号
 * ```
 *
 * 于是"逐字通道被风控 + 明文确实没有" → 结论 `none` → **写 3 天负缓存** →
 * 用户三天内再怎么重取都不会再试逐字通道。
 *
 * ## 真值表（本文件逐行验证）
 *
 * | QRC | 明文 | 期望 |
 * | --- | --- | --- |
 * | 成功 | 不执行 | 成功 |
 * | failed | 成功 | **成功**（降级生效） |
 * | none | 成功 | **成功** |
 * | failed | none | **failed**（不写负缓存） |
 * | none | none | none |
 * | failed | failed | failed |
 * | none | failed | failed |
 */
class QQSourceDualChannelTest {

    private fun lyric(format: RawFormat = RawFormat.LRC) = RawLyric(
        main = "[00:00.00]test",
        translation = null,
        format = format,
    )

    // ---------------- 前三个：成功路径 ----------------

    /**
     * QRC 成功 → 直接用（`fetch` 里此时不会再发明文请求）。
     */
    @Test
    fun `qrc success returns qrc lyric`() {
        val qrc = FetchOutcome.of(lyric(RawFormat.QRC))
        // 调用方根本不会取 plain；这里传 none 模拟"没取"
        val merged = QQSource.mergeDualChannel(qrc, FetchOutcome.none())

        assertNotNull("应返回歌词", merged.lyric)
        assertEquals("应是 QRC 格式", RawFormat.QRC, merged.lyric!!.format)
        assertFalse("不应标记为失败", merged.failed)
    }

    /**
     * ⭐ **QRC 失败 + 明文成功 → 成功**（降级生效）。
     *
     * 这条保证"恢复逐字失败语义"没有把降级功能改坏：
     * 用户拿不到逐字，但至少拿到整行歌词，不该报错。
     */
    @Test
    fun `qrc failed but plain success returns success`() {
        val merged = QQSource.mergeDualChannel(
            FetchOutcome.failed(),
            FetchOutcome.of(lyric()),
        )

        assertNotNull("明文成功就该成功", merged.lyric)
        assertFalse("不是失败", merged.failed)
    }

    /** QRC 确认没有（none）+ 明文成功 → 成功。 */
    @Test
    fun `qrc none but plain success returns success`() {
        val merged = QQSource.mergeDualChannel(
            FetchOutcome.none(),
            FetchOutcome.of(lyric()),
        )
        assertNotNull(merged.lyric)
        assertFalse(merged.failed)
    }

    // ---------------- ⭐ 核心：失败不能被降级掩盖 ----------------

    /**
     * ⭐⭐ **QRC 失败 + 明文 none → failed**。
     *
     * 这就是修复前被吞掉的那一类：修复前结论是 `none` → 写负缓存 → 锁死三天。
     * 现在必须报 `failed` —— 上层据此**不写负缓存**并安排退避重试。
     */
    @Test
    fun `qrc failed and plain none must be failed not none`() {
        val merged = QQSource.mergeDualChannel(
            FetchOutcome.failed(),
            FetchOutcome.none(),
        )

        assertNull("没有歌词", merged.lyric)
        assertTrue(
            "QRC 通道失败时不能断言「确实没有歌词」，必须报 failed（否则会写负缓存锁死用户）",
            merged.failed,
        )
    }

    /** 反向：QRC none + 明文失败 → failed。 */
    @Test
    fun `qrc none and plain failed must be failed`() {
        val merged = QQSource.mergeDualChannel(
            FetchOutcome.none(),
            FetchOutcome.failed(),
        )
        assertNull(merged.lyric)
        assertTrue("任一条通道没查成，就不能断言没有", merged.failed)
    }

    /** 两条都失败 → failed。 */
    @Test
    fun `both failed returns failed`() {
        val merged = QQSource.mergeDualChannel(FetchOutcome.failed(), FetchOutcome.failed())
        assertNull(merged.lyric)
        assertTrue(merged.failed)
    }

    /** 两条都确认没有 → 才是真正的 none。 */
    @Test
    fun `both none returns none`() {
        val merged = QQSource.mergeDualChannel(FetchOutcome.none(), FetchOutcome.none())
        assertNull("确实没有歌词", merged.lyric)
        assertFalse(
            "两条通道都成功返回空，才算「确实没有」——此时可以写负缓存",
            merged.failed,
        )
    }

    // ---------------- 边界：极端情况 ----------------

    /**
     * 两条都有歌词时取 QRC（逐字优于整行）。
     *
     * 生产路径不会走到（`fetch` 在 qrc 有歌词时就 return 了），
     * 但纯函数必须对任意输入有确定行为，不能让"哪个赢"成为偶然。
     */
    @Test
    fun `both have lyric prefers qrc`() {
        val merged = QQSource.mergeDualChannel(
            FetchOutcome.of(lyric(RawFormat.QRC)),
            FetchOutcome.of(lyric(RawFormat.LRC)),
        )
        assertEquals("逐字优先", RawFormat.QRC, merged.lyric!!.format)
    }

    /**
     * `failed=true` 但恰好带歌词（理论上不该出现）→ 仍算成功。
     *
     * 判据是"有没有歌词"，不是"failed 字段"——歌词是客观存在的结果。
     * 这与 `SourceFetchDecision` 的原则一致（候选/结果优先于完整性标记）。
     */
    @Test
    fun `failed flag with lyric still counts as success`() {
        val merged = QQSource.mergeDualChannel(
            FetchOutcome(lyric = lyric(), failed = true),
            FetchOutcome.none(),
        )
        assertNotNull("有歌词就是有歌词", merged.lyric)
        assertFalse("不应因为 failed 标记而丢弃已拿到的歌词", merged.failed)
    }

    // ---------------- 语义映射：被删掉的 null 去哪了 ----------------

    /**
     * 修复前 `fetchQrc` 的 5 处 `return null` 各自的正确归类。
     *
     * 这个测试**不调用** `fetchQrc`（它需要网络），而是把那张映射表
     * 作为文档固定下来 —— 任何人改动 `fetchQrc` 的返回语义时，
     * 应该先回来读这个测试并同步更新。
     *
     * | 分支 | 应为 |
     * | --- | --- |
     * | HTTP/网络失败 | failed |
     * | JSON 结构异常 | failed |
     * | `lyric` 字段为空 | **none**（唯一） |
     * | 解密失败 | failed |
     * | 不含 LyricContent | failed |
     */
    @Test
    fun `only blank lyric field maps to none`() {
        // 用一个显式的数据结构表达这张表，便于代码审查时对照
        val mapping = listOf(
            "HTTP/网络失败" to true,
            "JSON 结构异常" to true,
            "lyric 字段为空" to false,   // ← 唯一该报 none 的
            "解密失败" to true,
            "解密内容非 QRC" to true,
        )

        val shouldBeFailed = mapping.filter { it.second }.map { it.first }
        val shouldBeNone = mapping.filter { !it.second }.map { it.first }

        assertEquals("只有字段为空属于「确实没有」", listOf("lyric 字段为空"), shouldBeNone)
        assertEquals("其余四个都是「没查成」", 4, shouldBeFailed.size)

        // 反过来验证：如果把"解密失败"错判成 none，会写负缓存锁死用户
        assertTrue(
            "解密失败必须报 failed —— 报 none 会写 3 天负缓存",
            shouldBeFailed.contains("解密失败"),
        )
    }

    // ================================================================
    // v1.20.5（第九轮 P1-2）：明文通道的结构判据
    // ================================================================

    private fun b64(s: String): String =
        java.util.Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))

    /** 包一层 QQ 的响应外壳。 */
    private fun envelope(inner: String) =
        """{"code":0,"req_0":{"code":0,"data":$inner}}"""

    /** 正常有歌词。 */
    @Test
    fun plain_normalLyric() {
        val body = envelope("""{"lyric":"${b64("[00:01.00]歌词")}"}""")
        val r = QQSource.parsePlainBody(body)

        assertNotNull("应拿到歌词", r.lyric)
        assertTrue("内容应正确", r.lyric!!.main.contains("歌词"))
        assertFalse("不是失败", r.failed)
    }

    /** 正常空歌词：字段存在但为空 → **none**（唯一该报 none 的）。 */
    @Test
    fun plain_emptyLyricIsNone() {
        val body = envelope("""{"lyric":""}""")
        val r = QQSource.parsePlainBody(body)

        assertNull(r.lyric)
        assertFalse(
            "字段存在但为空 = 服务端明确答复无歌词，应报 none 而不是 failed",
            r.failed,
        )
    }

    /** ⭐ 缺 `req_0`：**结构异常 → failed**（修复前会报 none）。 */
    @Test
    fun plain_missingReq0IsFailed() {
        val r = QQSource.parsePlainBody("""{"code":0}""")
        assertNull(r.lyric)
        assertTrue(
            "缺 req_0 是结构异常，不能当成「确实没有歌词」（否则会写负缓存）",
            r.failed,
        )
    }

    /** ⭐ 缺 `data`：同样 failed。 */
    @Test
    fun plain_missingDataIsFailed() {
        val r = QQSource.parsePlainBody("""{"code":0,"req_0":{"code":0}}""")
        assertNull(r.lyric)
        assertTrue("缺 data 是结构异常", r.failed)
    }

    /** ⭐ `data` 类型异常（是字符串不是对象）：failed。 */
    @Test
    fun plain_dataWrongTypeIsFailed() {
        val r = QQSource.parsePlainBody("""{"code":0,"req_0":{"code":0,"data":"oops"}}""")
        assertNull(r.lyric)
        assertTrue("data 类型不对是结构异常", r.failed)
    }

    /** 缺 `lyric` 字段（data 存在）：等价于字段为空 → none。 */
    @Test
    fun plain_missingLyricFieldIsNone() {
        val r = QQSource.parsePlainBody(envelope("""{"trans":"${b64("[00:01.00]译")}"}"""))
        assertNull("没有 lyric 就没有主歌词", r.lyric)
        assertFalse(
            "data 结构正常、只是没有 lyric 字段 ⇒ 确实没有歌词",
            r.failed,
        )
    }

    /** body 不是 JSON（风控 HTML 页）：failed。 */
    @Test
    fun plain_notJsonIsFailed() {
        val r = QQSource.parsePlainBody("<html>blocked</html>")
        assertTrue("非 JSON 响应是失败", r.failed)
    }

    /** ⭐ Base64 无效：failed（载荷损坏，不可断言没有）。 */
    @Test
    fun plain_invalidBase64IsFailed() {
        val r = QQSource.parsePlainBody(envelope("""{"lyric":"!!!not-base64!!!"}"""))
        assertNull(r.lyric)
        assertTrue("Base64 解不出来是失败，不是「没有歌词」", r.failed)
    }

    /** 有译文无原文：none（译文是可选增强，不能单独算有歌词）。 */
    @Test
    fun plain_translationWithoutLyricIsNone() {
        val r = QQSource.parsePlainBody(
            envelope("""{"lyric":"","trans":"${b64("[00:01.00]译文")}"}"""),
        )
        assertNull("没有主歌词就是没有歌词", r.lyric)
        assertFalse(r.failed)
    }

    /**
     * 主歌词正常 + 译文损坏：**主歌词仍可用**，译文降级为 null。
     *
     * 这是"译文失败不影响主歌词"的验证 —— 译文是可选的。
     */
    @Test
    fun plain_brokenTranslationKeepsMainLyric() {
        val r = QQSource.parsePlainBody(
            envelope("""{"lyric":"${b64("[00:01.00]主歌词")}","trans":"@@@"}"""),
        )
        assertNotNull("主歌词不受译文影响", r.lyric)
        assertTrue(r.lyric!!.main.contains("主歌词"))
        assertNull("译文损坏应降级为 null", r.lyric!!.translation)
    }

    /**
     * Base64 解出来是空白 → none（内容确实为空）。
     */
    @Test
    fun plain_whitespaceLyricIsNone() {
        val r = QQSource.parsePlainBody(envelope("""{"lyric":"${b64("   \n  ")}"}"""))
        assertNull(r.lyric)
        assertFalse("解出来是空白 = 确实没有内容", r.failed)
    }

    /** 与 QRC 通道的联合验证：QRC failed + 明文 none → 整体 failed（不写负缓存）。 */
    @Test
    fun plainNonePlusQrcFailedIsFailed() {
        val plain = QQSource.parsePlainBody(envelope("""{"lyric":""}"""))
        val merged = QQSource.mergeDualChannel(FetchOutcome.failed(), plain)
        assertTrue(
            "明文确实是 none，但 QRC 通道失败过 ⇒ 不能断言「没有歌词」",
            merged.failed,
        )
    }

}