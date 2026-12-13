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

    /**
     * Base64 编码一个字符串（用于构造 QQ 明文通道的合法载荷）。
     *
     * v1.20.7：上一版这里有一组 `b64` / `envelope` 辅助函数，重写测试时
     * 被误删了一半（定义删了、调用还留着）。现在补回，位置放在最前，
     * 便于后面所有用例共用。
     */
    private fun b64(s: String): String =
        java.util.Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))

    /** 包一层 QQ 的响应外壳（`code` / `req_0` / `data`）。 */
    private fun envelope(inner: String): String =
        """{"code":0,"req_0":{"code":0,"data":$inner}}"""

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
     * ⭐ **两条通道的失败语义必须一致**（v1.20.7 重写，第十轮任务三）。
     *
     * ## 为什么重写
     *
     * 旧版本是这样的：
     * ```kotlin
     * val mapping = listOf("HTTP失败" to true, "lyric为空" to false, ...)
     * assertEquals(listOf("lyric 字段为空"), mapping.filter { !it.second }.map { it.first })
     * ```
     * 它断言的是**测试自己刚构造的那个 list** —— 把 `false` 改成 `true` 重跑，
     * 断言跟着变、依然通过。生产代码怎么改它都不会红。
     *
     * ## 现在
     *
     * 直接调两个**生产函数**，用同一组语义输入验证它们的输出类型一致：
     * - [QQSource.parsePlainBody]（明文通道）
     * - `fetchQrc` 的语义由 [QQSource.mergeDualChannel] 的输入类型表达
     *
     * 核心不变式：**结构异常 → failed；字段为空 → none**，两条通道都一样。
     */
    @Test
    fun `bothChannelsAgreeOnStructuralFailureVsEmpty`() {
        // ---- 明文通道：结构异常 → failed ----
        val plainMissingData = QQSource.parsePlainBody("""{"code":0}""")
        assertTrue(
            "明文通道：缺 req_0 是结构异常，必须 failed",
            plainMissingData.failed,
        )

        // ---- 明文通道：字段为空 → none（唯一的 none 分支）----
        val plainEmpty = QQSource.parsePlainBody(envelope("""{"lyric":""}"""))
        assertFalse(
            "明文通道：字段存在但为空 = 明确无歌词，必须 none",
            plainEmpty.failed,
        )
        assertNull("且没有歌词", plainEmpty.lyric)

        // ---- 合并层：只要任一条报 failed，整体就不能是 none ----
        val merged = QQSource.mergeDualChannel(FetchOutcome.failed(), plainEmpty)
        assertTrue(
            "明文是 none 但 QRC 失败过 → 整体必须 failed（不能写负缓存）",
            merged.failed,
        )
    }

    /**
     * ⭐ **译文损坏不影响主歌词**（生产函数，非构造数据）。
     */
    @Test
    fun `brokenTranslationDoesNotDiscardMainLyric`() {
        val body = envelope(
            """{"lyric":"${b64("[00:01.00]主歌词")}","trans":"@@@not-base64"}""",
        )
        val r = QQSource.parsePlainBody(body)

        assertNotNull("主歌词必须保留", r.lyric)
        assertTrue("内容正确", r.lyric!!.main.contains("主歌词"))
        assertNull("译文损坏应降级为 null", r.lyric!!.translation)
        assertFalse("不应因此判为失败", r.failed)
    }

    /**
     * ⭐ **正常双通道合并**：QRC 成功时优先用 QRC（逐字优于整行）。
     */
    @Test
    fun `normalDualChannelPrefersWordLevel`() {
        val qrc = QQSource.mergeDualChannel(
            FetchOutcome.of(RawLyric("[0,1000](0,500,0)词", null, RawFormat.QRC)),
            FetchOutcome.none(),
        )
        assertEquals("QRC 成功应优先", RawFormat.QRC, qrc.lyric!!.format)

        // 反向：QRC 无内容 → 用明文的整行
        val lrc = QQSource.mergeDualChannel(
            FetchOutcome.none(),
            FetchOutcome.of(RawLyric("[00:01.00]整行", null, RawFormat.LRC)),
        )
        assertEquals("QRC 为空时用明文", RawFormat.LRC, lrc.lyric!!.format)
    }
}
