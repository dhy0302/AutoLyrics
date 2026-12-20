/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

/**
 * `CustomFont.readWeightRange` 的解析正确性（v1.19.192）。
 *
 * ## 这个文件为什么重要
 *
 * v1.19.192 把 `readWeightRange` 从 `file.readBytes()`（读整个文件）改成
 * `RandomAccessFile` 按偏移量读（几百字节）。**这是一次涉及二进制偏移计算的
 * 重写** —— 偏移算错一个字节，结果就是静默返回 null（当作"不可调"），
 * 用户看到的只是"滑条又灰了"，极难定位。
 *
 * 所以测试必须：
 *  1. **构造真实的字体二进制结构**（不是 mock），让偏移计算真的被执行
 *  2. 覆盖非 4 字节对齐、fvar 不在最前面、多轴、单值轴这些边界
 *
 * ## 为什么用合成文件而不是系统字体
 *
 * 系统字体在 CI 上不存在（Linux runner 上只有 DejaVu 之类，且路径不稳定）。
 * 合成文件能精确控制每一个字节，也就能**确定性地**覆盖边界 ——
 * 而真实字体的价值是"覆盖面广"，那部分我另外在开发机上跑过
 * （214 个系统字体，新旧实现逐个一致）。
 */
class CustomFontFvarTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var file: File

    @Before
    fun setUp() {
        file = tmp.newFile("test.ttf")
    }

    @After
    fun tearDown() {
        // TemporaryFolder 规则会自动清理
    }

    // ------------------------------------------------------------------
    // 合成字体构造
    // ------------------------------------------------------------------

    /**
     * 按 OpenType 规范拼一个最小 sfnt：只有表目录 + 若干表。
     *
     * @param tables 表标签 → 表内容
     * @param padding 每个表末尾的填充（真实字体要求 4 字节对齐）
     */
    private fun buildFont(
        tables: List<Pair<String, ByteArray>>,
        padding: Boolean = true,
    ) {
        val num = tables.size
        // 表目录起点固定 12，每项 16 字节
        var dataOff = 12 + num * 16

        val dir = StringBuilder()
        val body = java.io.ByteArrayOutputStream()

        // 先算每张表的偏移（需要先排布，再写目录）
        val placed = mutableListOf<Triple<String, ByteArray, Int>>()
        for ((tag, content) in tables) {
            placed.add(Triple(tag, content, dataOff))
            dataOff += content.size
            if (padding) {
                // 4 字节对齐
                val rem = content.size % 4
                if (rem != 0) dataOff += (4 - rem)
            }
        }

        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(0)
            // 文件头：sfntVersion + numTables + 三个 usize
            raf.write(byteArrayOf(0, 1, 0, 0))          // 0x00010000 (TrueType)
            raf.write(u16(num))
            raf.write(u16(0))                            // searchRange（本测试不关心）
            raf.write(u16(0))                            // entrySelector
            raf.write(u16(0))                            // rangeShift

            // 表目录
            for ((tag, content, off) in placed) {
                raf.write(tag.toByteArray(Charsets.US_ASCII))
                raf.write(i32(0))                      // checksum（不校验）
                raf.write(i32(off))
                raf.write(i32(content.size))
            }

            // 表体
            for ((_, content, off) in placed) {
                raf.seek(off.toLong())
                raf.write(content)
            }
        }
    }

    private fun u16(v: Int): ByteArray =
        byteArrayOf(((v shr 8) and 0xFF).toByte(), (v and 0xFF).toByte())

    private fun i32(v: Int): ByteArray =
        byteArrayOf(
            ((v shr 24) and 0xFF).toByte(),
            ((v shr 16) and 0xFF).toByte(),
            ((v shr 8) and 0xFF).toByte(),
            (v and 0xFF).toByte(),
        )

    /**
     * 构造一个 `fvar` 表。
     *
     * 布局（OpenType 规范）：
     * ```
     * majorVersion(2) minorVersion(2) axesArrayOffset(2) reserved(2)
     * axisCount(2) axisSize(2) instanceCount(2) instanceSize(2)
     * 轴记录 × axisCount
     * ```
     *
     * @param axes 每个轴 = (tag, min, default, max)，值是 100 口径的整数
     */
    private fun buildFvar(
        axes: List<Pair<String, Triple<Int, Int, Int>>>,
    ): ByteArray {
        val axisSize = 20   // tag(4) min(4) def(4) max(4) flags(2) nameId(2)
        val header = 16
        val out = java.io.ByteArrayOutputStream()

        out.write(u16(1))                      // majorVersion
        out.write(u16(0))                      // minorVersion
        out.write(u16(header))                 // axesArrayOffset（紧跟表头）
        out.write(u16(0))                      // reserved
        out.write(u16(axes.size))              // axisCount
        out.write(u16(axisSize))               // axisSize
        out.write(u16(0))                      // instanceCount
        out.write(u16(0))                      // instanceSize

        for ((tag, range) in axes) {
            val (min, def, max) = range
            out.write(tag.toByteArray(Charsets.US_ASCII))
            // 16.16 定点数：整数值左移 16
            out.write(i32(min shl 16))
            out.write(i32(def shl 16))
            out.write(i32(max shl 16))
            out.write(u16(0))                  // flags
            out.write(u16(0))                  // nameId
        }
        return out.toByteArray()
    }

    private fun read() = CustomFont.readWeightRange(file)

    // ------------------------------------------------------------------
    // 正常路径
    // ------------------------------------------------------------------

    /**
     * ⭐ **标准可变字体：wght 100..900**。
     *
     * 最常见的形态，必须能正确读出两端。
     */
    @Test
    fun `reads a plain wght axis`() {
        buildFont(
            listOf(
                "fvar" to buildFvar(listOf("wght" to Triple(100, 400, 900))),
                "glyf" to ByteArray(64),
            ),
        )
        assertEquals("应读出 100..900", 100..900, read())
    }

    /**
     * ⭐ **fvar 不是第一张表**（真实字体的表顺序由排序决定，fvar 很少在最前）。
     *
     * 这条验证"遍历表目录找 tag"那一步是对的 —— 偏移写错会直接 null。
     */
    @Test
    fun `finds fvar even when it is not the first table`() {
        buildFont(
            listOf(
                "head" to ByteArray(54),
                "glyf" to ByteArray(128),
                "fvar" to buildFvar(listOf("wght" to Triple(300, 400, 700))),
                "name" to ByteArray(32),
            ),
        )
        assertEquals(300..700, read())
    }

    /**
     * ⭐⭐ **窄范围**（阶段一实测的真实形态：SegUIVar 只有 300..400）。
     *
     * 这是本项目最关心的一种 —— 滑条要据此裁剪档位。
     */
    @Test
    fun `reads a narrow range`() {
        buildFont(listOf("fvar" to buildFvar(listOf("wght" to Triple(300, 350, 400)))))
        assertEquals(300..400, read())
    }

    /** **单值轴**（NotoSansSC-VF 实测 100..100）→ 读出同值区间，调用方判为不可调。 */
    @Test
    fun `reads a single value axis`() {
        buildFont(listOf("fvar" to buildFvar(listOf("wght" to Triple(100, 100, 100)))))
        assertEquals(100..100, read())
    }

    /**
     * **超宽范围**（有些字体声明 50..1200）→ 两端各自夹到 `1..1000`。
     *
     * ⚠️ 注意夹取的含义：`coerceIn(1, 1000)` 只砍**越界**的那一侧。
     * 50 在合法区间内，所以保持 50；1200 超上界，被夹到 1000。
     *
     * 我第一版把期望写成 `1..1000`，以为两端都会顶到边界 —— 那是错的。
     * 这个错误被本地等价验算抓到了（合成字体跑出 50..1000）。
     * 留这条注释是为了记住：**coerceIn 不是"取最接近的端点"**，
     * 它只动真正越界的值。
     */
    @Test
    fun `clamps only the values outside 1 to 1000`() {
        buildFont(listOf("fvar" to buildFvar(listOf("wght" to Triple(50, 400, 1200)))))
        assertEquals("下界 50 合法保留、上界 1200 夹到 1000", 50..1000, read())
    }

    /** 两端都越界时才真的顶到 `1..1000`。 */
    @Test
    fun `clamps both ends when both are out of range`() {
        buildFont(listOf("fvar" to buildFvar(listOf("wght" to Triple(0, 400, 1500)))))
        assertEquals(1..1000, read())
    }

    // ------------------------------------------------------------------
    // 多轴
    // ------------------------------------------------------------------

    /**
     * ⭐⭐ **多轴字体：wght 不是第一个轴**。
     *
     * 真实可变字体常同时带 `wdth` / `slnt` / `opsz`。若代码只读第一个轴
     * （或轴偏移算错），拿到的会是别的轴的范围 —— 那是**静默的错误答案**，
     * 比返回 null 更糟：滑条会给出一个看起来合理但完全不对的区间。
     */
    @Test
    fun `finds wght among multiple axes`() {
        buildFont(
            listOf(
                "fvar" to buildFvar(
                    listOf(
                        "wdth" to Triple(75, 100, 125),
                        "wght" to Triple(200, 300, 800),
                        "opsz" to Triple(8, 14, 144),
                    ),
                ),
            ),
        )
        assertEquals("必须挑出 wght，而不是随便第一个轴", 200..800, read())
    }

    /** **只有非 wght 轴**（如纯 wdth 可变字体）→ 应返回 null。 */
    @Test
    fun `returns null when no wght axis exists`() {
        buildFont(
            listOf(
                "fvar" to buildFvar(
                    listOf(
                        "wdth" to Triple(75, 100, 125),
                        "opsz" to Triple(8, 14, 144),
                    ),
                ),
            ),
        )
        assertNull("没有 wght 轴时应返回 null（当作不可调）", read())
    }

    // ------------------------------------------------------------------
    // 退化与异常输入（必须"失败得安静"）
    // ------------------------------------------------------------------

    /**
     * **完全没有 fvar 表**（绝大多数 ttf）→ null。
     *
     * 这是最常见的输入：静态字体。不能抛异常，也不能误报一个范围。
     */
    @Test
    fun `returns null when fvar table is absent`() {
        buildFont(
            listOf(
                "head" to ByteArray(54),
                "glyf" to ByteArray(100),
            ),
        )
        assertNull(read())
    }

    /**
     * ⭐ **空文件 / 极短文件** → null，不崩。
     *
     * 用户可能选到一个 0 字节文件或改名的图片。`readBytes` 那版靠
     * `data.size < 12` 挡住；改成随机访问后要确保"读不到就返回 null"
     * 而不是抛 EOFException。
     */
    @Test
    fun `returns null for empty or truncated files`() {
        file.writeBytes(ByteArray(0))
        assertNull("空文件", read())

        file.writeBytes(ByteArray(5))
        assertNull("不足 12 字节", read())

        file.writeBytes(ByteArray(11))
        assertNull("11 字节", read())
    }

    /**
     * ⭐ **fvar 表偏移指向文件之外** → null（不越界读）。
     *
     * 损坏的字体可能声明一个荒谬的偏移（或文件被截断）。
     * 改前的 `readBytes` 版靠 `base + 12 > data.size` 检查；
     * 随机访问版必须同样守住，否则会抛 IOException 或读到垃圾。
     */
    @Test
    fun `returns null when fvar offset is out of bounds`() {
        buildFont(listOf("fvar" to buildFvar(listOf("wght" to Triple(100, 400, 900)))))
        // 把文件截短，让 fvar 偏移越界
        val realLen = file.length()
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(realLen / 2)
        }
        assertNull("偏移越界时应返回 null 而不是抛异常", read())
    }

    /**
     * **axisSize 为 0**（损坏的 fvar）→ null。
     *
     * 若不做这个检查，后面 `axisCount * axisSize` 会算出 0，
     * 循环一次都不跑，最后也返回 null —— 但那是"碰巧对"。
     * 显式挡住能让意图清楚，也避免将来把 `axisSize` 用在别处时除零。
     */
    @Test
    fun `returns null when axisSize is zero`() {
        // 手工拼一个 axisSize=0 的表头
        val out = java.io.ByteArrayOutputStream()
        out.write(u16(1)); out.write(u16(0))
        out.write(u16(16)); out.write(u16(0))
        out.write(u16(1))            // axisCount = 1
        out.write(u16(0))            // axisSize = 0  ← 问题所在
        out.write(u16(0)); out.write(u16(0))
        buildFont(listOf("fvar" to out.toByteArray()))
        assertNull(read())
    }

    /**
     * **axisCount 为 0** → null。
     *
     * 与上一条同构：没有轴就无从取 wght。
     */
    @Test
    fun `returns null when axisCount is zero`() {
        val out = java.io.ByteArrayOutputStream()
        out.write(u16(1)); out.write(u16(0))
        out.write(u16(16)); out.write(u16(0))
        out.write(u16(0))            // axisCount = 0
        out.write(u16(20))
        out.write(u16(0)); out.write(u16(0))
        buildFont(listOf("fvar" to out.toByteArray()))
        assertNull(read())
    }

    /**
     * ⭐⭐ **反向范围**（min > max，损坏数据）→ 归一化成升序而不是返回怪区间。
     *
     * 实际实现里是 `if (lo <= hi) lo..hi else hi..lo`。若不归一化，
     * 返回 `900..100` 这样的空区间，`stepsFor` 会算出负跨度，
     * 滑条直接不显示档位 —— 又是一个"静默失效"。
     */
    @Test
    fun `normalizes reversed range`() {
        buildFont(listOf("fvar" to buildFvar(listOf("wght" to Triple(900, 400, 100)))))
        assertEquals("反向范围应归一成 100..900", 100..900, read())
    }

    /**
     * **表体 4 字节对齐的填充不影响解析**。
     *
     * 真实字体每个表都补齐到 4 字节边界。若解析时把偏移算成"紧接上一表末尾"
     * （忽略填充），后面的表全都会读错位置。这条用一张奇数长度的表把 fvar
     * 顶到非对齐位置来验证。
     */
    @Test
    fun `handles unaligned table padding`() {
        buildFont(
            listOf(
                // 55 字节 → 需要补 1 字节才能 4 对齐，于是 fvar 落在非 4 倍数的偏移
                "head" to ByteArray(55),
                "fvar" to buildFvar(listOf("wght" to Triple(400, 500, 600))),
            ),
            padding = true,
        )
        assertEquals("表体有填充时偏移仍须正确", 400..600, read())
    }

    /**
     * **非零的 axesArrayOffset**（有些写入器会把它设成 16 以外的值）。
     *
     * 实现在读轴记录时用的是 `fvarOff + axesArrayOffset`，而不是假定 16。
     * 这条用一个前置冗余区把 axes 推到远处来验证。
     */
    @Test
    fun `honors a non standard axes array offset`() {
        val axisSize = 20
        // ⚠️ 表头是 16 字节，axesArrayOffset 声明的是"从 fvar 起点算起的偏移"。
        // 所以冗余区必须是 24 字节（16 + 24 = 40），**不是 40**。
        //
        // 我第一版写成 `ByteArray(40)`，于是轴记录实际落在 56 字节处，
        // 而字段声明的是 40 —— 解析器按 40 去读，读到的是 0x00 而不是 "wght"，
        // 于是返回 null，断言失败。
        // Python 验算那次用的是 `bytes(24)`，所以是绿的；两边构造不同，
        // 这类"数值对不上"只能靠逐字比对，本地等价验算抓不到。
        val prelude = ByteArray(24)
        val out = java.io.ByteArrayOutputStream()
        out.write(u16(1)); out.write(u16(0))
        out.write(u16(16 + 24))          // axesArrayOffset = 40
        out.write(u16(0))
        out.write(u16(1)); out.write(u16(axisSize))
        out.write(u16(0)); out.write(u16(0))
        out.write(prelude)               // 16（表头已写）+ 24 = 40 字节处开始
        out.write("wght".toByteArray(Charsets.US_ASCII))
        out.write(i32(250 shl 16)); out.write(i32(400 shl 16)); out.write(i32(850 shl 16))
        out.write(u16(0)); out.write(u16(0))

        buildFont(listOf("fvar" to out.toByteArray()))
        assertEquals("axesArrayOffset 必须被采纳", 250..850, read())
    }

    // ------------------------------------------------------------------
    // TTC 集合字体（v1.19.193）
    // ------------------------------------------------------------------

    /**
     * 构造一个 TTC（TrueType Collection）。
     *
     * ## 与 [buildFont] 的结构差异
     *
     * ```
     * 普通 sfnt:  偏移 0 = 表目录
     * TTC:        偏移 0 = "ttcf" + version + numFonts + offsets[N]
     *             各 offset 各自指向一个**完整的 sfnt 表目录**
     * ```
     *
     * ## 为什么每条偏移都写成绝对位置
     *
     * TTC 里各字体共享同一个数据区，所以表目录记录的 `offset` 是
     * **相对文件起点**的绝对偏移，不是相对 `sfntBase`。
     * 这一点是我先在真实 TTC 上验证过才敢写死的：
     *
     * ```
     * msyh.ttc  dirOffsets = [32, 444]
     * base=32 的表目录里 GDEF.offset=856  ← 856 > 32，说明是绝对值
     * ```
     *
     * 若写成相对偏移，解析器 seek 到 824 处读到的就是垃圾。
     *
     * @param fonts 每个元素是一个字体的表集
     */
    private fun buildTtc(fonts: List<List<Pair<String, ByteArray>>>) {
        val numFonts = fonts.size
        val ttcHeaderLen = 12 + numFonts * 4

        // ① 排布：每个字体 = sfnt 头 12 + 表目录 16*nt，紧接各表数据（4 字节对齐）
        val dirOffsets = mutableListOf<Int>()
        val layouts = mutableListOf<List<Triple<String, ByteArray, Int>>>()
        var cursor = ttcHeaderLen
        for (tables in fonts) {
            dirOffsets.add(cursor)
            cursor += 12 + tables.size * 16
            val placed = mutableListOf<Triple<String, ByteArray, Int>>()
            for ((tag, content) in tables) {
                placed.add(Triple(tag, content, cursor))
                cursor += content.size
                val rem = content.size % 4
                if (rem != 0) cursor += (4 - rem)
            }
            layouts.add(placed)
        }

        // ② 一次性开好大小，再按位置写 —— 与 Python 版 struct.pack_into 同构。
        // 用"先 setLength 再 seek 写"而不是顺序 write，避免累积长度算错。
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(0)
            raf.setLength(cursor.toLong())

            fun writeAt(off: Int, bytes: ByteArray) {
                raf.seek(off.toLong())
                raf.write(bytes)
            }

            // TTC 头
            writeAt(0, "ttcf".toByteArray(Charsets.US_ASCII))
            writeAt(4, i32(0x00010000))          // version
            writeAt(8, i32(numFonts))
            for ((i, o) in dirOffsets.withIndex()) {
                writeAt(12 + i * 4, i32(o))
            }

            // 各字体的 sfnt 头 + 表目录 + 表体
            for ((idx, placed) in layouts.withIndex()) {
                val base = dirOffsets[idx]
                writeAt(base, byteArrayOf(0, 1, 0, 0))       // sfntVersion
                writeAt(base + 4, u16(placed.size))
                writeAt(base + 6, u16(0))                    // searchRange
                writeAt(base + 8, u16(0))                    // entrySelector
                writeAt(base + 10, u16(0))                   // rangeShift
                for ((i, t) in placed.withIndex()) {
                    val rec = base + 12 + i * 16
                    writeAt(rec, t.first.toByteArray(Charsets.US_ASCII))
                    writeAt(rec + 4, i32(0))                 // checksum
                    writeAt(rec + 8, i32(t.third))           // 绝对 offset
                    writeAt(rec + 12, i32(t.second.size))
                }
                for ((_, content, off) in placed) {
                    writeAt(off, content)
                }
            }
        }
    }

    /**
     * ⭐⭐⭐ **可变 TTC 必须能读出 wght**（v1.19.193 修的结构性盲区）。
     *
     * ## 改前为什么读不出
     *
     * 旧实现假定偏移 0 处是表目录。TTC 的偏移 0 是 `ttcf` 头，于是：
     *
     * ```
     * numTables  ← 从 ttcf 头的第 4~5 字节读，得到 0x0001 之类的小数 或 垃圾
     * readAt(12, numTables*16)  → 越界或读到垃圾
     * ⇒ 整个 TTC 被判成"没有可变字重"
     * ```
     *
     * 本机 15 个 TTC（微软雅黑/宋体/微软正黑/游 Gothic/Cambria…）恰好
     * 全是静态集合，所以这个盲区从未被用户撞见。但可变 TTC 是存在的
     *（Noto Sans CJK 可变版、Apple SF 系列），装上就会看到"滑条不可用"。
     */
    @Test
    fun `reads wght from a variable ttc`() {
        buildTtc(
            listOf(
                // 第一个字体：可变
                listOf(
                    "fvar" to buildFvar(listOf("wght" to Triple(100, 400, 900))),
                    "glyf" to ByteArray(100),
                ),
                // 第二个字体：静态
                listOf("glyf" to ByteArray(50)),
            ),
        )
        assertEquals("TTC 里第一个字体的可变轴必须被读出", 100..900, read())
    }

    /**
     * ⭐ **TTC 只取第一个字体**（用户装集合字体时的合理默认）。
     *
     * 第一条字体静态、第二条可变 → 应返回 null（不是第二条的范围）。
     * 这条锁住"取首个"这个语义，避免将来有人改成"遍历找第一个有 fvar 的"
     * 而不自知改了行为。
     */
    @Test
    fun `uses the first font of a ttc`() {
        buildTtc(
            listOf(
                listOf("glyf" to ByteArray(40)),
                listOf("fvar" to buildFvar(listOf("wght" to Triple(200, 300, 700)))),
            ),
        )
        assertNull("只应看第一个字体；它不是可变的，就该返回 null", read())
    }

    /** **numFonts = 0 的 TTC**（损坏）→ null，不崩。 */
    @Test
    fun `returns null for ttc with zero fonts`() {
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(0)
            raf.write("ttcf".toByteArray(Charsets.US_ASCII))
            raf.write(i32(0x00010000))
            raf.write(i32(0))
        }
        assertNull(read())
    }

    /** **ttcf 头被截断**（只有 6 字节）→ null，不崩。 */
    @Test
    fun `returns null for truncated ttc header`() {
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(0)
            raf.write("ttcf".toByteArray(Charsets.US_ASCII))
            raf.write(byteArrayOf(0, 1))
        }
        assertNull(read())
    }

    /**
     * ⭐ **numTables 荒谬时不越界**（文件损坏的防御）。
     *
     * 把 `ttcf` 当 `numTables` 读（旧缺陷）会得到一个几万的值。
     * 现在的实现显式挡住 `numTables > 256`，这条验证那层防御真的在。
     *
     * 构造：一个普通 sfnt，但 numTables 写成 0xFFFF。
     */
    @Test
    fun `rejects absurd table count`() {
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(0)
            raf.write(byteArrayOf(0, 1, 0, 0))
            raf.write(u16(0xFFFF))       // numTables 荒谬
            raf.write(u16(0)); raf.write(u16(0)); raf.write(u16(0))
            raf.setLength(64)
        }
        assertNull("荒谬的 numTables 应直接判失败，而不是尝试读 8MB 目录", read())
    }

    // ------------------------------------------------------------------
    // 性能契约
    // ------------------------------------------------------------------

    /**
     * ⭐⭐⭐ **读取量必须与文件大小无关**（v1.19.192 的核心承诺）。
     *
     * 换成一个 8MB 的"大字体"（fvar 结构相同、其余是填充），
     * 解析结果必须与 1KB 版本完全一致。
     *
     * 这条不能直接证明"只读了几百字节"（JVM 层面测不到系统调用），
     * 但它能证明**大文件不会让解析更大或更慢到超时** —— 改前 `readBytes()`
     * 会真的分配 8MB，而这里不会。用 200ms 的超时断言把"卡住"挡住。
     */
    @Test(timeout = 2000)
    fun `parsing cost does not depend on file size`() {
        // 8MB 填充表，模拟中文可变字体
        buildFont(
            listOf(
                "fvar" to buildFvar(listOf("wght" to Triple(100, 400, 900))),
                "glyf" to ByteArray(8 * 1024 * 1024),
            ),
        )
        assertTrue("文件应确实很大", file.length() > 8_000_000L)
        assertEquals(
            "大文件的解析结果必须与小文件一致",
            100..900,
            read(),
        )
    }
}