package org.eu.dinghongyu.autolyrics.ui.components

import android.graphics.Bitmap

/**
 * SaltPlayer 的流光网格。
 *
 * 数据来自 SaltPlayer 12.9.0 的 `androidx.media3.ju3` 枚举：5 组预设顶点数组，
 * 每组 72 个 float（6×6 顶点 / 5×5 网格），`setArtwork` 每次随机选一组。
 *
 * Salt 用 `Canvas.drawBitmapMesh`（硬件 Canvas）。本机 ROM 上任何往
 * **软件 Bitmap Canvas** 的绘制都会得到纯黑图，所以这里改成纯 CPU 的
 * 逐像素位移场：把预设顶点相对规则网格的偏移做双线性插值，再反采样原图。
 * 视觉上等价于同一组顶点造成的扭曲，且不会变黑。
 */
object SaltMesh {

    /** 5 组预设：顺序为 row-major，每行 6 个顶点 (x, y)，已归一化。 */
    val presets: Array<FloatArray> = arrayOf(
        floatArrayOf(
            0f, 0f, 0.2f, 0f, 0.4f, 0f, 0.6f, 0f, 0.8f, 0f, 1f, 0f,
            0f, 0.2f, -0.0933f, 0.4f, 0.4f, 0.2f, 0.6f, 0.2f, 0.3653f, 0.1335f, 1f, 0.2f,
            0f, 0.4f, 0.4232f, 0.359f, 0.3429f, 0.5349f, 0.6f, 0.4f, 0.832f, 0.4148f, 1f, 0.4f,
            0f, 0.6f, 0.2f, 0.6f, 0.2293f, 0.7775f, 0.7829f, 0.5595f, 0.6514f, 0.7302f, 1f, 0.6f,
            0f, 0.8f, 0.2f, 0.8f, 0.28f, 0.9195f, 0.4773f, 0.8f, 0.8f, 0.8f, 1f, 0.8f,
            0f, 1f, 0.6514f, 1.1073f, 0.4f, 1f, 1.0317f, 1f, 1.1302f, 1f, 1f, 1f,
        ),
        floatArrayOf(
            0f, 0f, 0.2f, 0f, 0.4f, 0f, 0.6f, 0f, 0.8f, 0f, 1f, 0f,
            0f, 0.2f, 0.3265f, 0.3839f, 0.4f, 0.2f, 0.462f, 0.3424f, 0.683f, 0.2797f, 1f, 0.2f,
            0f, 0.4f, 0.2f, 0.4f, 0.4f, 0.4f, 0.6f, 0.4903f, 0.6574f, 0.4903f, 1f, 0.4f,
            0f, 0.6f, -0.1173f, 0.4597f, 0.3771f, 0.4384f, 0.6415f, 0.5947f, 0.8254f, 0.6935f, 1f, 0.6f,
            0f, 0.8f, -0.0437f, 0.6533f, 0.2f, 0.6618f, 0.683f, 0.7362f, 0.8139f, 0.833f, 1f, 0.8f,
            0f, 1f, 0.2f, 1f, 0.4f, 1f, 0.6f, 1f, 0.8f, 1f, 1f, 1f,
        ),
        floatArrayOf(
            0f, 0f, 0.2f, 0f, 0.4f, 0f, 0.7465f, -0.0935f, 0.9702f, -0.0872f, 1.5935f, -0.0308f,
            -0.1675f, 0.2878f, 0.7185f, 0.3087f, 0.5952f, 0.0728f, 0.7823f, 0.0815f, 0.9318f, 0.301f, 1.1369f, 0.3756f,
            0f, 0.4f, 0.3295f, 0.4607f, 0.7823f, 0.3087f, 0.7465f, 0.365f, 0.9514f, 0.4305f, 1.1514f, 0.4424f,
            0f, 0.6f, 0.2f, 0.6f, 0.3295f, 0.4424f, 0.5703f, 0.5f, 0.7887f, 0.4847f, 1f, 0.6f,
            0f, 0.8f, 0.2414f, 0.7926f, 0.0418f, 0.7303f, 0.5952f, 0.4688f, 0.9433f, 0.6929f, 1f, 0.8f,
            0f, 1f, 0.2f, 1f, 0.4f, 1f, 0.6f, 1f, 0.8f, 1f, 1f, 1f,
        ),
        floatArrayOf(
            -0.1739f, -0.0461f, 0.0712f, -0.0699f, 0.4773f, -0.0551f, 0.5871f, -0.0342f, 0.8f, 0f, 1f, 0f,
            -0.1192f, 0.0943f, 0.1034f, 0.0661f, 0.3712f, 0.1801f, 0.6161f, 0.2997f, 0.8f, 0.2f, 1f, 0.2f,
            -0.2158f, 0.2997f, 0.1034f, 0.1515f, 0.3712f, 0.2244f, 0.6676f, 0.3435f, 0.8f, 0.3911f, 1.2928f, 0.4824f,
            0f, 0.6f, 0.4225f, 0.5539f, 0.8283f, 0.5345f, 0.6676f, 0.4601f, 0.9739f, 0.4542f, 1.4767f, 0.5345f,
            0f, 0.8f, 0.2f, 0.8f, 0.6512f, 0.8179f, 0.6f, 0.8f, 1.2928f, 0.7271f, 1.6892f, 0.9235f,
            0f, 1f, 0.2f, 1f, 0.4f, 1f, 0.6f, 1f, 0.8f, 1f, 1f, 1f,
        ),
        floatArrayOf(
            -0.2351f, -0.0967f, 0.2135f, -0.1414f, 0.9221f, -0.0908f, 0.9221f, -0.0685f, 1.3027f, 0.0253f, 1.2351f, 0.1786f,
            -0.3768f, 0.1851f, 0.2f, 0.2f, 0.6615f, 0.3146f, 0.9543f, 0f, 0.6969f, 0.1911f, 1f, 0.2f,
            0f, 0.4f, 0.2f, 0.4f, 0.0776f, 0.2318f, 0.6f, 0.4f, 0.6615f, 0.3851f, 1f, 0.4f,
            0f, 0.6f, 0.1291f, 0.6f, 0.4f, 0.6f, 0.4f, 0.4304f, 0.4264f, 0.5792f, 1.2029f, 0.8188f,
            -0.1192f, 1f, 0.6f, 0.8f, 0.4264f, 0.8104f, 0.6f, 0.8f, 0.8f, 0.8f, 1f, 0.8f,
            0f, 1f, 0.0776f, 1.0283f, 0.4f, 1f, 0.6f, 1f, 0.8f, 1f, 1.1868f, 1.0283f,
        ),
    )

    private const val GRID = 5

    /** 按封面 hash 选一组预设（Salt 用的是随机数，这里用 hash 保证同一首歌稳定）。 */
    fun presetFor(key: Int): FloatArray = presets[(key and Int.MAX_VALUE) % presets.size]

    /**
     * 纯 CPU 的网格扭曲：把预设顶点相对规则网格的偏移做双线性插值，
     * 得到位移场，再对原图做反向采样。不会用到 Canvas，不会产生黑图。
     */
    fun warp(src: Bitmap, preset: FloatArray): Bitmap {
        val w = src.width
        val h = src.height
        val srcPx = IntArray(w * h)
        src.getPixels(srcPx, 0, w, 0, 0, w, h)
        val outPx = IntArray(w * h)

        for (y in 0 until h) {
            val v = y / (h - 1f)
            val gy = v * GRID
            val iy = gy.toInt().coerceIn(0, GRID - 1)
            val fy = gy - iy
            for (x in 0 until w) {
                val u = x / (w - 1f)
                val gx = u * GRID
                val ix = gx.toInt().coerceIn(0, GRID - 1)
                val fx = gx - ix

                val d00 = offsetAt(preset, ix, iy, w, h)
                val d10 = offsetAt(preset, ix + 1, iy, w, h)
                val d01 = offsetAt(preset, ix, iy + 1, w, h)
                val d11 = offsetAt(preset, ix + 1, iy + 1, w, h)

                val dx = (d00[0] * (1 - fx) + d10[0] * fx) * (1 - fy) +
                    (d01[0] * (1 - fx) + d11[0] * fx) * fy
                val dy = (d00[1] * (1 - fx) + d10[1] * fx) * (1 - fy) +
                    (d01[1] * (1 - fx) + d11[1] * fx) * fy

                val sx = (x - dx).coerceIn(0f, (w - 1).toFloat())
                val sy = (y - dy).coerceIn(0f, (h - 1).toFloat())
                outPx[y * w + x] = sampleBilinear(srcPx, w, h, sx, sy)
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(outPx, 0, w, 0, 0, w, h)
        return out
    }

    /** 顶点相对规则网格的像素偏移。 */
    private fun offsetAt(preset: FloatArray, i: Int, j: Int, w: Int, h: Int): FloatArray {
        val idx = (j * (GRID + 1) + i) * 2
        val px = preset.getOrElse(idx) { 0f }
        val py = preset.getOrElse(idx + 1) { 0f }
        val idealX = i / GRID.toFloat()
        val idealY = j / GRID.toFloat()
        return floatArrayOf((px - idealX) * w, (py - idealY) * h)
    }

    private fun sampleBilinear(px: IntArray, w: Int, h: Int, x: Float, y: Float): Int {
        val x0 = x.toInt().coerceIn(0, w - 1)
        val y0 = y.toInt().coerceIn(0, h - 1)
        val x1 = (x0 + 1).coerceAtMost(w - 1)
        val y1 = (y0 + 1).coerceAtMost(h - 1)
        val fx = x - x0
        val fy = y - y0

        val c00 = px[y0 * w + x0]
        val c10 = px[y0 * w + x1]
        val c01 = px[y1 * w + x0]
        val c11 = px[y1 * w + x1]

        val r = mix(c00 shr 16 and 0xFF, c10 shr 16 and 0xFF, c01 shr 16 and 0xFF, c11 shr 16 and 0xFF, fx, fy)
        val g = mix(c00 shr 8 and 0xFF, c10 shr 8 and 0xFF, c01 shr 8 and 0xFF, c11 shr 8 and 0xFF, fx, fy)
        val b = mix(c00 and 0xFF, c10 and 0xFF, c01 and 0xFF, c11 and 0xFF, fx, fy)
        val a = mix(c00 ushr 24 and 0xFF, c10 ushr 24 and 0xFF, c01 ushr 24 and 0xFF, c11 ushr 24 and 0xFF, fx, fy)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun mix(c00: Int, c10: Int, c01: Int, c11: Int, fx: Float, fy: Float): Int {
        val top = c00 + (c10 - c00) * fx
        val bottom = c01 + (c11 - c01) * fx
        return (top + (bottom - top) * fy).toInt().coerceIn(0, 255)
    }
}
