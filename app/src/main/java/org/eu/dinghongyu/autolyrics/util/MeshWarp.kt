/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.util

import android.graphics.Bitmap

/**
 * Salt 流光的 mesh 扭曲（CPU 实现）。
 *
 * ## Salt 怎么做的
 *
 * 反编译 SaltPlayer 12.9.0 的流光类 `androidx.media3.c10.onDraw`：
 *
 * ```
 * // 三层合成到 buffer 后：
 * v1_19 = 新 Bitmap（同 buffer 尺寸）
 * v1_19.drawBitmap(v14_0, 0, 0, 0)     // 把合成结果拷进 v1_19
 * v14_0.eraseColor(平均色)              // 原 buffer 清成平均色
 * v5_1[i]   = meshVertices[i]   * bufferWidth    // 归一化 → 绝对像素
 * v5_1[i+1] = meshVertices[i+1] * bufferHeight
 * canvas.drawBitmapMesh(v1_19, 5, 5, v5_1, 0, 0, 0, 0)   // 在主 buffer 上画扭曲图
 * ```
 *
 * 即：**三层合成之后、模糊之前**做一次全局扭曲，扭曲结果直接进入最终输出。
 * 顶点来自静态预设（见 [org.eu.dinghongyu.autolyrics.data.FlowingMeshPresets]），
 * 换封面时才换，不是每帧重算。
 *
 * ## 本机为什么不能直接用 drawBitmapMesh
 *
 * 本机 ROM 上软件 Canvas 画出的 mesh 结果是**纯黑**（见项目记忆）。
 * 只能用 CPU 逐像素做。
 *
 * ## 算法
 *
 * Android 的 `drawBitmapMesh` 是**正向映射**（源格 → 目标四边形）。
 * CPU 上只能反向做（目标像素 → 源像素），而反向的双线性逆映射要解方程，
 * 既慢又容易在网格边界出错。
 *
 * 这里改用**正向光栅化**：把每个格子拆成两个三角形，逐三角形扫描其
 * 包围盒，用重心坐标同时解出「目标位置」与「源纹理坐标」。
 * 一次扫描即得结果，无需迭代，也不会有边界缝合问题。
 */
object MeshWarp {

    /**
     * 对 [src] 做 mesh 扭曲，结果写进 [dst]。
     *
     * @param src 源图（会被读）
     * @param dst 目标图（尺寸须与 src 相同）
     * @param verts 归一化顶点（长度 = GRID*GRID*2），行优先 x0,y0,x1,y1...
     * @param grid 网格边长（顶点数每边），Salt 用 6
     */
    fun warp(src: Bitmap, dst: Bitmap, verts: FloatArray, grid: Int = 6) {
        val sw = src.width
        val sh = src.height
        val dw = dst.width
        val dh = dst.height
        if (sw <= 0 || sh <= 0 || dw <= 0 || dh <= 0) return
        if (verts.size < grid * grid * 2) return

        val srcPx = IntArray(sw * sh)
        src.getPixels(srcPx, 0, sw, 0, 0, sw, sh)
        val dstPx = IntArray(dw * dh)
        java.util.Arrays.fill(dstPx, 0)

        // 网格边长对应的格子数
        val cells = grid - 1

        // 预计算每个顶点的目标像素坐标（归一化 × 目标尺寸）
        val vx = FloatArray(grid * grid)
        val vy = FloatArray(grid * grid)
        for (i in 0 until grid * grid) {
            vx[i] = verts[i * 2] * dw
            vy[i] = verts[i * 2 + 1] * dh
        }

        for (j in 0 until cells) {
            for (i in 0 until cells) {
                val p00 = j * grid + i
                val p10 = p00 + 1
                val p01 = p00 + grid
                val p11 = p01 + 1

                // 源纹理坐标（固定网格）：(i/cells, j/cells)
                val u0 = i.toFloat() / cells
                val v0 = j.toFloat() / cells
                val u1 = (i + 1).toFloat() / cells
                val v1 = (j + 1).toFloat() / cells

                // 两个三角形
                rasterTriangle(
                    dstPx, dw, dh, srcPx, sw, sh,
                    vx[p00], vy[p00], vx[p10], vy[p10], vx[p11], vy[p11],
                    u0, v0, u1, v0, u1, v1,
                )
                rasterTriangle(
                    dstPx, dw, dh, srcPx, sw, sh,
                    vx[p00], vy[p00], vx[p11], vy[p11], vx[p01], vy[p01],
                    u0, v0, u1, v1, u0, v1,
                )
            }
        }
        dst.setPixels(dstPx, 0, dw, 0, 0, dw, dh)
    }

    /**
     * 光栅化一个三角形。
     *
     * 用重心权重同时解出目标位置与源纹理坐标（两个三角形共享同一组
     * 目标顶点，但纹理坐标不同）。
     */
    private fun rasterTriangle(
        dstPx: IntArray, dw: Int, dh: Int,
        srcPx: IntArray, sw: Int, sh: Int,
        ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float,
        ua: Float, va: Float, ub: Float, vb: Float, uc: Float, vc: Float,
    ) {
        val minX = maxOf(0, kotlin.math.floor(minOf(ax, bx, cx)).toInt())
        val maxX = minOf(dw - 1, kotlin.math.ceil(maxOf(ax, bx, cx)).toInt())
        val minY = maxOf(0, kotlin.math.floor(minOf(ay, by, cy)).toInt())
        val maxY = minOf(dh - 1, kotlin.math.ceil(maxOf(ay, by, cy)).toInt())
        if (minX > maxX || minY > maxY) return

        val den = (by - cy) * (ax - cx) + (cx - bx) * (ay - cy)
        if (kotlin.math.abs(den) < 1e-6f) return

        for (y in minY..maxY) {
            val py = y + 0.5f
            for (x in minX..maxX) {
                val px = x + 0.5f
                val w0 = ((by - cy) * (px - cx) + (cx - bx) * (py - cy)) / den
                val w1 = ((cy - ay) * (px - cx) + (ax - cx) * (py - cy)) / den
                val w2 = 1f - w0 - w1
                // 重心权重全非负才算在三角形内（留一点容差，避免边缘漏采样）
                if (w0 < -0.001f || w1 < -0.001f || w2 < -0.001f) continue
                val su = w0 * ua + w1 * ub + w2 * uc
                val sv = w0 * va + w1 * vb + w2 * vc
                val sx = (su * sw).toInt()
                val sy = (sv * sh).toInt()
                if (sx < 0 || sy < 0 || sx >= sw || sy >= sh) continue
                dstPx[y * dw + x] = srcPx[sy * sw + sx]
            }
        }
    }
}
