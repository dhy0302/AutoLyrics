/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.plugin

import java.io.File
import java.security.MessageDigest

/** SHA-256 校验。目录里给了哈希就必须核，这是「装进来的东西没被动过」的唯一证据。 */
object Checksums {

    fun sha256Hex(bytes: ByteArray): String = digest().digest(bytes).toHex()

    fun sha256Hex(file: File): String {
        val md = digest()
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().toHex()
    }

    private fun digest(): MessageDigest = MessageDigest.getInstance("SHA-256")

    private fun ByteArray.toHex(): String {
        val sb = StringBuilder(size * 2)
        for (b in this) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v shr 4])
            sb.append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    private const val HEX = "0123456789abcdef"
}
