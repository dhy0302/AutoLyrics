/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric.source

/**
 * QQ 音乐 QRC 载荷的解密。
 *
 * ## 为什么不用 `javax.crypto.Cipher("DESede")`
 *
 * QRC 用的是 3DES + zlib，看起来可以直接交给 Java 标准库。**不行**：
 * 上游这套实现的第 2 个 S 盒里有一格与标准 DES 不同
 * （`[3,13,4,7,...]` 那行第 23 项写的是 15，标准是 14），
 * 用标准库解出来是乱码（本机实测：解出的数据没有 `789c` 头，
 * zlib 直接报 `incorrect header check`）。
 *
 * 所以这里**忠实移植**上游的位运算实现：以 `bitnum` 那种
 * 「4 字节一组、组内倒序、字节内 MSB 在前」的取位方式为准。
 * 虽然啰嗦，但它与真实接口对得上，这是唯一标准。
 *
 * ## 加密参数来自公开插件协议
 *
 * 密钥 `!@#)(*$%123ZXC!@!@#)(NHL`（24 字节）是 QQ 公开接口的固定常量，
 * 三段子密钥按 **K3 解密 → K2 加密 → K1 解密** 的顺序应用。
 *
 * ## 同族实现与许可
 *
 * LDDC（GPL-3.0）的 `core/decryptor/tripledes.py` 是同一算法的 GPL-3.0 实现，
 * 其注释注明可追溯到 WXRIW/QQMusicDecoder 的 C# 版本。本仓库同为 GPL-3.0，
 * 若该实现确属这条来源链，则**本项目只能维持 GPL-3.0**，不能改为 Apache-2.0
 * （GPL 代码无法反向以更宽松协议分发）。
 *
 * 另外：实测用**标准** DES 表（含多种字节序变换）解不出 `789c` 头，
 * 说明这是私有变体 —— 不能用 `javax.crypto.DESede` 替代。
 */
object QqQrcCodec {

    private const val QRC_KEY = "!@#)(*$%123ZXC!@!@#)(NHL"

    private val SBOX = arrayOf(
        intArrayOf(
            14, 4, 13, 1, 2, 15, 11, 8, 3, 10, 6, 12, 5, 9, 0, 7,
            0, 15, 7, 4, 14, 2, 13, 1, 10, 6, 12, 11, 9, 5, 3, 8,
            4, 1, 14, 8, 13, 6, 2, 11, 15, 12, 9, 7, 3, 10, 5, 0,
            15, 12, 8, 2, 4, 9, 1, 7, 5, 11, 3, 14, 10, 0, 6, 13,
        ),
        intArrayOf(
            15, 1, 8, 14, 6, 11, 3, 4, 9, 7, 2, 13, 12, 0, 5, 10,
            3, 13, 4, 7, 15, 2, 8, 15, 12, 0, 1, 10, 6, 9, 11, 5,
            0, 14, 7, 11, 10, 4, 13, 1, 5, 8, 12, 6, 9, 3, 2, 15,
            13, 8, 10, 1, 3, 15, 4, 2, 11, 6, 7, 12, 0, 5, 14, 9,
        ),
        intArrayOf(
            10, 0, 9, 14, 6, 3, 15, 5, 1, 13, 12, 7, 11, 4, 2, 8,
            13, 7, 0, 9, 3, 4, 6, 10, 2, 8, 5, 14, 12, 11, 15, 1,
            13, 6, 4, 9, 8, 15, 3, 0, 11, 1, 2, 12, 5, 10, 14, 7,
            1, 10, 13, 0, 6, 9, 8, 7, 4, 15, 14, 3, 11, 5, 2, 12,
        ),
        intArrayOf(
            7, 13, 14, 3, 0, 6, 9, 10, 1, 2, 8, 5, 11, 12, 4, 15,
            13, 8, 11, 5, 6, 15, 0, 3, 4, 7, 2, 12, 1, 10, 14, 9,
            10, 6, 9, 0, 12, 11, 7, 13, 15, 1, 3, 14, 5, 2, 8, 4,
            3, 15, 0, 6, 10, 10, 13, 8, 9, 4, 5, 11, 12, 7, 2, 14,
        ),
        intArrayOf(
            2, 12, 4, 1, 7, 10, 11, 6, 8, 5, 3, 15, 13, 0, 14, 9,
            14, 11, 2, 12, 4, 7, 13, 1, 5, 0, 15, 10, 3, 9, 8, 6,
            4, 2, 1, 11, 10, 13, 7, 8, 15, 9, 12, 5, 6, 3, 0, 14,
            11, 8, 12, 7, 1, 14, 2, 13, 6, 15, 0, 9, 10, 4, 5, 3,
        ),
        intArrayOf(
            12, 1, 10, 15, 9, 2, 6, 8, 0, 13, 3, 4, 14, 7, 5, 11,
            10, 15, 4, 2, 7, 12, 9, 5, 6, 1, 13, 14, 0, 11, 3, 8,
            9, 14, 15, 5, 2, 8, 12, 3, 7, 0, 4, 10, 1, 13, 11, 6,
            4, 3, 2, 12, 9, 5, 15, 10, 11, 14, 1, 7, 6, 0, 8, 13,
        ),
        intArrayOf(
            4, 11, 2, 14, 15, 0, 8, 13, 3, 12, 9, 7, 5, 10, 6, 1,
            13, 0, 11, 7, 4, 9, 1, 10, 14, 3, 5, 12, 2, 15, 8, 6,
            1, 4, 11, 13, 12, 3, 7, 14, 10, 15, 6, 8, 0, 5, 9, 2,
            6, 11, 13, 8, 1, 4, 10, 7, 9, 5, 0, 15, 14, 2, 3, 12,
        ),
        intArrayOf(
            13, 2, 8, 4, 6, 15, 11, 1, 10, 9, 3, 14, 5, 0, 12, 7,
            1, 15, 13, 8, 10, 3, 7, 4, 12, 5, 6, 11, 0, 14, 9, 2,
            7, 11, 4, 1, 9, 12, 14, 2, 0, 6, 10, 13, 15, 3, 5, 8,
            2, 1, 14, 7, 4, 10, 8, 13, 15, 12, 9, 0, 3, 5, 6, 11,
        ),
    )

    private val SHIFTS = intArrayOf(1, 1, 2, 2, 2, 2, 2, 2, 1, 2, 2, 2, 2, 2, 2, 1)
    private val PC = intArrayOf(
        56, 48, 40, 32, 24, 16, 8, 0, 57, 49, 41, 33, 25, 17, 9, 1,
        58, 50, 42, 34, 26, 18, 10, 2, 59, 51, 43, 35,
    )
    private val PD = intArrayOf(
        62, 54, 46, 38, 30, 22, 14, 6, 61, 53, 45, 37, 29, 21, 13, 5,
        60, 52, 44, 36, 28, 20, 12, 4, 27, 19, 11, 3,
    )
    private val KC = intArrayOf(
        13, 16, 10, 23, 0, 4, 2, 27, 14, 5, 20, 9, 22, 18, 11, 3,
        25, 7, 15, 6, 26, 19, 12, 1,
        40, 51, 30, 36, 46, 54, 29, 39, 50, 44, 32, 47, 43, 48, 38, 55,
        33, 52, 45, 41, 49, 35, 28, 31,
    )

    /** 十六进制 QRC 载荷 → 明文 XML；任何一步失败返回 null（由调用方回退明文 LRC）。 */
    fun decryptHex(hex: String): String? {
        val bytes = hexToBytes(hex) ?: return null
        if (bytes.isEmpty() || bytes.size % 8 != 0) return null
        return runCatching {
            val plain = tripleDesDecrypt(bytes)
            String(inflate(plain), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun hexToBytes(hex: String): ByteArray? {
        val clean = hex.filter { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }
        if (clean.length < 2) return null
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    private fun tripleDesDecrypt(bytes: ByteArray): ByteArray {
        val key = ByteArray(QRC_KEY.length) { (QRC_KEY[it].code and 0xFF).toByte() }
        val schedules = arrayOf(
            keySchedule(key.copyOfRange(16, 24), true),
            keySchedule(key.copyOfRange(8, 16), false),
            keySchedule(key.copyOfRange(0, 8), true),
        )
        val out = ByteArray(bytes.size)
        var i = 0
        while (i + 8 <= bytes.size) {
            var block = bytes.copyOfRange(i, i + 8)
            for (s in schedules) block = cryptBlock(block, s)
            System.arraycopy(block, 0, out, i, 8)
            i += 8
        }
        return out
    }

    private fun cryptBlock(input: ByteArray, schedule: Array<IntArray>): ByteArray {
        val ip = initialPermutation(input)
        var s0 = ip[0]
        var s1 = ip[1]
        for (i in 0 until 15) {
            val previous = s1
            s1 = desF(s1, schedule[i]) xor s0
            s0 = previous
        }
        s0 = desF(s1, schedule[15]) xor s0
        return inversePermutation(s0, s1)
    }

    /**
     * 取第 b 位。
     *
     * 上游把 8 字节当作「4 字节一组、组内倒序、字节内 MSB 在前」编号，
     * 所以 `byteIndex = (b/32)*4 + 3 - (b%32)/8` —— 照抄，不要改成直觉写法。
     */
    private fun bitnum(bytes: ByteArray, b: Int, c: Int): Int {
        val byteIndex = (b / 32) * 4 + 3 - (b % 32) / 8
        if (byteIndex >= bytes.size) return 0
        return (((bytes[byteIndex].toInt() ushr (7 - (b % 8))) and 1) shl c)
    }

    private fun bitnumIntr(value: Int, b: Int, c: Int): Int =
        (((value ushr (31 - b)) and 1) shl c)

    private fun bitnumIntl(value: Int, b: Int, c: Int): Int =
        ((value shl b) and Int.MIN_VALUE) ushr c

    private fun sboxBit(value: Int): Int =
        (value and 32) or ((value and 31) ushr 1) or ((value and 1) shl 4)

    private fun initialPermutation(input: ByteArray): IntArray {
        val s0 = (bitnum(input, 57, 31) or bitnum(input, 49, 30) or bitnum(input, 41, 29) or
            bitnum(input, 33, 28) or bitnum(input, 25, 27) or bitnum(input, 17, 26) or
            bitnum(input, 9, 25) or bitnum(input, 1, 24) or
            bitnum(input, 59, 23) or bitnum(input, 51, 22) or bitnum(input, 43, 21) or
            bitnum(input, 35, 20) or bitnum(input, 27, 19) or bitnum(input, 19, 18) or
            bitnum(input, 11, 17) or bitnum(input, 3, 16) or
            bitnum(input, 61, 15) or bitnum(input, 53, 14) or bitnum(input, 45, 13) or
            bitnum(input, 37, 12) or bitnum(input, 29, 11) or bitnum(input, 21, 10) or
            bitnum(input, 13, 9) or bitnum(input, 5, 8) or
            bitnum(input, 63, 7) or bitnum(input, 55, 6) or bitnum(input, 47, 5) or
            bitnum(input, 39, 4) or bitnum(input, 31, 3) or bitnum(input, 23, 2) or
            bitnum(input, 15, 1) or bitnum(input, 7, 0))
        val s1 = (bitnum(input, 56, 31) or bitnum(input, 48, 30) or bitnum(input, 40, 29) or
            bitnum(input, 32, 28) or bitnum(input, 24, 27) or bitnum(input, 16, 26) or
            bitnum(input, 8, 25) or bitnum(input, 0, 24) or
            bitnum(input, 58, 23) or bitnum(input, 50, 22) or bitnum(input, 42, 21) or
            bitnum(input, 34, 20) or bitnum(input, 26, 19) or bitnum(input, 18, 18) or
            bitnum(input, 10, 17) or bitnum(input, 2, 16) or
            bitnum(input, 60, 15) or bitnum(input, 52, 14) or bitnum(input, 44, 13) or
            bitnum(input, 36, 12) or bitnum(input, 28, 11) or bitnum(input, 20, 10) or
            bitnum(input, 12, 9) or bitnum(input, 4, 8) or
            bitnum(input, 62, 7) or bitnum(input, 54, 6) or bitnum(input, 46, 5) or
            bitnum(input, 38, 4) or bitnum(input, 30, 3) or bitnum(input, 22, 2) or
            bitnum(input, 14, 1) or bitnum(input, 6, 0))
        return intArrayOf(s0, s1)
    }

    private fun inversePermutation(s0: Int, s1: Int): ByteArray = byteArrayOf(
        (bitnumIntr(s1, 4, 7) or bitnumIntr(s0, 4, 6) or bitnumIntr(s1, 12, 5) or
            bitnumIntr(s0, 12, 4) or bitnumIntr(s1, 20, 3) or bitnumIntr(s0, 20, 2) or
            bitnumIntr(s1, 28, 1) or bitnumIntr(s0, 28, 0)).toByte(),
        (bitnumIntr(s1, 5, 7) or bitnumIntr(s0, 5, 6) or bitnumIntr(s1, 13, 5) or
            bitnumIntr(s0, 13, 4) or bitnumIntr(s1, 21, 3) or bitnumIntr(s0, 21, 2) or
            bitnumIntr(s1, 29, 1) or bitnumIntr(s0, 29, 0)).toByte(),
        (bitnumIntr(s1, 6, 7) or bitnumIntr(s0, 6, 6) or bitnumIntr(s1, 14, 5) or
            bitnumIntr(s0, 14, 4) or bitnumIntr(s1, 22, 3) or bitnumIntr(s0, 22, 2) or
            bitnumIntr(s1, 30, 1) or bitnumIntr(s0, 30, 0)).toByte(),
        (bitnumIntr(s1, 7, 7) or bitnumIntr(s0, 7, 6) or bitnumIntr(s1, 15, 5) or
            bitnumIntr(s0, 15, 4) or bitnumIntr(s1, 23, 3) or bitnumIntr(s0, 23, 2) or
            bitnumIntr(s1, 31, 1) or bitnumIntr(s0, 31, 0)).toByte(),
        (bitnumIntr(s1, 0, 7) or bitnumIntr(s0, 0, 6) or bitnumIntr(s1, 8, 5) or
            bitnumIntr(s0, 8, 4) or bitnumIntr(s1, 16, 3) or bitnumIntr(s0, 16, 2) or
            bitnumIntr(s1, 24, 1) or bitnumIntr(s0, 24, 0)).toByte(),
        (bitnumIntr(s1, 1, 7) or bitnumIntr(s0, 1, 6) or bitnumIntr(s1, 9, 5) or
            bitnumIntr(s0, 9, 4) or bitnumIntr(s1, 17, 3) or bitnumIntr(s0, 17, 2) or
            bitnumIntr(s1, 25, 1) or bitnumIntr(s0, 25, 0)).toByte(),
        (bitnumIntr(s1, 2, 7) or bitnumIntr(s0, 2, 6) or bitnumIntr(s1, 10, 5) or
            bitnumIntr(s0, 10, 4) or bitnumIntr(s1, 18, 3) or bitnumIntr(s0, 18, 2) or
            bitnumIntr(s1, 26, 1) or bitnumIntr(s0, 26, 0)).toByte(),
        (bitnumIntr(s1, 3, 7) or bitnumIntr(s0, 3, 6) or bitnumIntr(s1, 11, 5) or
            bitnumIntr(s0, 11, 4) or bitnumIntr(s1, 19, 3) or bitnumIntr(s0, 19, 2) or
            bitnumIntr(s1, 27, 1) or bitnumIntr(s0, 27, 0)).toByte(),
    )

    private fun desF(state: Int, key: IntArray): Int {
        val t1 = (bitnumIntl(state, 31, 0) or ((state and 0xF0000000.toInt()) ushr 1) or
            bitnumIntl(state, 4, 5) or bitnumIntl(state, 3, 6) or
            ((state and 0x0F000000) ushr 3) or bitnumIntl(state, 8, 11) or
            bitnumIntl(state, 7, 12) or ((state and 0x00F00000) ushr 5) or
            bitnumIntl(state, 12, 17) or bitnumIntl(state, 11, 18) or
            ((state and 0x000F0000) ushr 7) or bitnumIntl(state, 16, 23))
        val t2 = (bitnumIntl(state, 15, 0) or ((state and 0x0000F000) shl 15) or
            bitnumIntl(state, 20, 5) or bitnumIntl(state, 19, 6) or
            ((state and 0x00000F00) shl 13) or bitnumIntl(state, 24, 11) or
            bitnumIntl(state, 23, 12) or ((state and 0x000000F0) shl 11) or
            bitnumIntl(state, 28, 17) or bitnumIntl(state, 27, 18) or
            ((state and 0x0000000F) shl 9) or bitnumIntl(state, 0, 23))

        val l = intArrayOf(
            (t1 ushr 24) and 0xFF, (t1 ushr 16) and 0xFF, (t1 ushr 8) and 0xFF,
            (t2 ushr 24) and 0xFF, (t2 ushr 16) and 0xFF, (t2 ushr 8) and 0xFF,
        )
        for (i in 0 until 6) l[i] = l[i] xor key[i]

        val r = (SBOX[0][sboxBit(l[0] ushr 2)] shl 28) or
            (SBOX[1][sboxBit(((l[0] and 3) shl 4) or (l[1] ushr 4))] shl 24) or
            (SBOX[2][sboxBit(((l[1] and 15) shl 2) or (l[2] ushr 6))] shl 20) or
            (SBOX[3][sboxBit(l[2] and 63)] shl 16) or
            (SBOX[4][sboxBit(l[3] ushr 2)] shl 12) or
            (SBOX[5][sboxBit(((l[3] and 3) shl 4) or (l[4] ushr 4))] shl 8) or
            (SBOX[6][sboxBit(((l[4] and 15) shl 2) or (l[5] ushr 6))] shl 4) or
            SBOX[7][sboxBit(l[5] and 63)]

        return (bitnumIntl(r, 15, 0) or bitnumIntl(r, 6, 1) or bitnumIntl(r, 19, 2) or
            bitnumIntl(r, 20, 3) or bitnumIntl(r, 28, 4) or bitnumIntl(r, 11, 5) or
            bitnumIntl(r, 27, 6) or bitnumIntl(r, 16, 7) or bitnumIntl(r, 0, 8) or
            bitnumIntl(r, 14, 9) or bitnumIntl(r, 22, 10) or bitnumIntl(r, 25, 11) or
            bitnumIntl(r, 4, 12) or bitnumIntl(r, 17, 13) or bitnumIntl(r, 30, 14) or
            bitnumIntl(r, 9, 15) or bitnumIntl(r, 1, 16) or bitnumIntl(r, 7, 17) or
            bitnumIntl(r, 23, 18) or bitnumIntl(r, 13, 19) or bitnumIntl(r, 31, 20) or
            bitnumIntl(r, 26, 21) or bitnumIntl(r, 2, 22) or bitnumIntl(r, 8, 23) or
            bitnumIntl(r, 18, 24) or bitnumIntl(r, 12, 25) or bitnumIntl(r, 29, 26) or
            bitnumIntl(r, 5, 27) or bitnumIntl(r, 21, 28) or bitnumIntl(r, 10, 29) or
            bitnumIntl(r, 3, 30) or bitnumIntl(r, 24, 31))
    }

    private fun keySchedule(key: ByteArray, decrypt: Boolean): Array<IntArray> {
        val schedule = Array(16) { IntArray(6) }
        var c = 0
        var d = 0
        for (i in 0 until 28) {
            c = c or bitnum(key, PC[i], 31 - i)
            d = d or bitnum(key, PD[i], 31 - i)
        }
        for (i in 0 until 16) {
            val shift = SHIFTS[i]
            c = ((c shl shift) or (c ushr (28 - shift))) and 0xFFFFFFF0.toInt()
            d = ((d shl shift) or (d ushr (28 - shift))) and 0xFFFFFFF0.toInt()
            val idx = if (decrypt) 15 - i else i
            for (j in 0 until 24) {
                schedule[idx][j / 8] = schedule[idx][j / 8] or
                    bitnumIntr(c, KC[j], 7 - (j % 8))
            }
            for (j in 24 until 48) {
                schedule[idx][j / 8] = schedule[idx][j / 8] or
                    bitnumIntr(d, KC[j] - 27, 7 - (j % 8))
            }
        }
        return schedule
    }

    /** zlib 解压（上游用 `inflateBytesToText`，等同 zlib 包装）。 */
    private fun inflate(data: ByteArray): ByteArray {
        val inflater = java.util.zip.Inflater()
        try {
            inflater.setInput(data)
            val out = java.io.ByteArrayOutputStream(data.size * 4)
            val buf = ByteArray(8192)
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    out.write(buf, 0, n)
                }
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }
}
