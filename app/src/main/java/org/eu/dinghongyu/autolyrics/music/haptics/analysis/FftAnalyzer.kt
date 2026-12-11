/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.music.haptics.analysis

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 原地基-2 快速傅里叶变换（v1.19.63 新增）。
 *
 * ## 为什么自己写而不用现成库
 *
 * 需要的是一个**零分配、可复用缓冲**的定长 FFT：实时路径上每帧都调用，
 * 若每次 new 数组会产生大量垃圾，触发 GC 抖动，触感就会卡顿。
 * 这个实现的所有工作缓冲都在构造时分配一次，之后 [transform] 只读写
 * 已存在的数组，稳态下零分配。
 *
 * ## 使用约束
 *
 * - 长度必须是 2 的幂（构造时校验）。
 * - [transform] 是**原地**操作：输入被覆盖为输出。
 * - 输出是完整的复数谱（实部/虚部交替），幅度谱由 [magnitudeSpectrum] 提取。
 * - 非线程安全：每个分析线程各自持有一个实例，不要共享。
 *
 * @param size 变换点数，必须是 2 的幂
 */
class FftAnalyzer(private val size: Int) {

    init {
        require(size > 0 && size and (size - 1) == 0) {
            "FFT size must be a power of two, got $size"
        }
    }

    /** 位反转表：预计算一次，避免每帧重算索引。 */
    private val reverse = IntArray(size).also { rev ->
        var bits = 0
        while ((1 shl bits) < size) bits++
        for (i in 0 until size) {
            var r = 0
            for (b in 0 until bits) {
                if (i and (1 shl b) != 0) r = r or (1 shl (bits - 1 - b))
            }
            rev[i] = r
        }
    }

    /** 旋转因子预计算（正变换用）。 */
    private val cosTable = FloatArray(size / 2) { cos(2.0 * PI * it / size).toFloat() }
    private val sinTable = FloatArray(size / 2) { sin(2.0 * PI * it / size).toFloat() }

    /** 实部工作区；[transform] 会把输入写进来。 */
    val real = FloatArray(size)

    /** 虚部工作区；输入时应清零。 */
    val imag = FloatArray(size)

    /** 幅度谱工作区（前半段，size/2 个频点）。 */
    val magnitude = FloatArray(size / 2)

    /**
     * 原地 FFT。
     *
     * 调用约定：[real] 里已放好输入样本，[imag] 全零；返回后两者是复数结果。
     * 之所以不用参数传数组，是为了让调用方反复复用同一组缓冲。
     */
    fun transform() {
        // --- 位反转重排 ---
        for (i in 0 until size) {
            val j = reverse[i]
            if (j > i) {
                var t = real[i]; real[i] = real[j]; real[j] = t
                t = imag[i]; imag[i] = imag[j]; imag[j] = t
            }
        }

        // --- 蝶形运算 ---
        var len = 2
        while (len <= size) {
            val half = len / 2
            val step = size / len
            var i = 0
            while (i < size) {
                var k = 0
                while (k < half) {
                    val wr = cosTable[k * step]
                    val wi = -sinTable[k * step]
                    val a = i + k
                    val b = a + half
                    val tr = real[b] * wr - imag[b] * wi
                    val ti = real[b] * wi + imag[b] * wr
                    real[b] = real[a] - tr
                    imag[b] = imag[a] - ti
                    real[a] += tr
                    imag[a] += ti
                    k++
                }
                i += len
            }
            len *= 2
        }
    }

    /**
     * 从当前 [real]/[imag] 计算幅度谱，写入 [magnitude]，并返回其引用。
     *
     * 幅度做了 `1/size` 的归一化，使幅度不随 FFT 长度变化——
     * 否则改窗口长度就要重调所有阈值。
     */
    fun magnitudeSpectrum(): FloatArray {
        val n = size / 2
        val inv = 1f / size
        for (i in 0 until n) {
            val re = real[i] * inv
            val im = imag[i] * inv
            magnitude[i] = sqrt(re * re + im * im)
        }
        return magnitude
    }
}