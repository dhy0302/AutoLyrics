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
 * 盐系「流光」的三层旋转合成器。
 *
 * ## 为什么需要它
 *
 * 反编译 SaltPlayer 12.9.0 的流光类 `androidx.media3.c10` 得到确切做法：
 *
 * ```
 * ࡨ = 20 (densityDpi<420) / 32 (>=420)
 * bw = ceil(w/ࡨ + 58),  bh = ceil(h/ࡨ + 58)     ← buffer 极小
 * side = round(max(bw,bh) * 1.3)                ← 正方形
 * scale = side / coverHeight                    ← 封面缩到 side 高（比 buffer 大得多）
 * 三层：不透明，各自 postRotate(角度, side/2) + postTranslate(对齐)
 *       再各自额外平移（buffer 尺寸倍数）：层2 (-0.95,-0.70)、层3 (-0.50,+0.70)
 * 整张 blur r=25 → 放大铺屏
 * ```
 *
 * 两个要点决定了「流动感」与「无硬边」：
 *
 * 1. **buffer 极小、封面被放大好几倍** → 屏幕上看到的是封面的**放大局部**，
 *    旋转时色块在画面里大幅位移。若改成「整张封面铺满屏幕再旋转」，
 *    看到的只是整张封面原地打转（用户反馈「总觉得没流动起来」）。
 * 2. **整张合成完才模糊** → 层与层的边界被彻底糊掉，没有硬边。
 *    纯 Compose 的「三张 Image 叠在屏幕上」做不到这点：平移会让图层移出
 *    屏幕，露出硬边直角（探针 scripts/salt_layers_probe.py 复现）。
 *
 * 本机不能照搬 Salt 的 Canvas 管线（软件 Canvas / drawBitmapMesh /
 * RenderScript 在这台 ROM 上全部产出纯黑），所以改为**纯 CPU 逐像素合成**：
 * buffer 只有一万多像素，每帧重算完全来得及。
 */
class FlowingLightSynthesizer(
    val bufferW: Int,
    val bufferH: Int,
) {
    /**
     * 三层各自的不透明平移（buffer 尺寸的倍数），与 Salt 一致。
     *
     * Salt 的第三层还会再绕 (bw/2, bh/2) 旋转一次；这里用同样的支点。
     */
    private val layerOffsets = arrayOf(
        floatArrayOf(0f, 0f),
        floatArrayOf(-0.95f, -0.70f),
        floatArrayOf(-0.50f, 0.70f),
    )

    /**
     * 源纹理的像素缓存。
     *
     * 纹理每帧不变（只有角度变），所以 [compose] 不该每帧 getPixels 一次
     * （173×173 = 3 万像素的复制）。缓存住，只在纹理换时重建。
     */
    private var cachedTexture: Bitmap? = null
    private var cachedPixels: IntArray = IntArray(0)
    private var cachedW = 0
    private var cachedH = 0

    /**
     * 把三层纹理按给定角度合成进 buffer。
     *
     * @param texture 源纹理（正方形，已模糊、已提饱和度）
     * @param angles 三层角度（度）
     * @param out 目标 buffer（尺寸须为 bufferW×bufferH）
     * @param baseColor 底色（封面平均色），图层没盖到的地方露它 —— 不是黑块
     */
    fun compose(texture: Bitmap, angles: FloatArray, out: Bitmap, baseColor: Int) {
        val tw = texture.width
        val th = texture.height
        val srcPx: IntArray
        if (cachedTexture === texture && cachedW == tw && cachedH == th) {
            srcPx = cachedPixels
        } else {
            srcPx = IntArray(tw * th)
            texture.getPixels(srcPx, 0, tw, 0, 0, tw, th)
            cachedTexture = texture
            cachedPixels = srcPx
            cachedW = tw
            cachedH = th
        }

        val outW = out.width
        val outH = out.height
        val outPx = IntArray(outW * outH)

        // 先铺底色（封面平均色）。Salt 用 eraseColor(平均色) 铺 buffer，
        // 图层没盖到的地方就是它 —— 这也是为什么放大后不会露出黑块。
        val base = baseColor or (0xFF shl 24)
        java.util.Arrays.fill(outPx, base)

        // 三层依次绘制：不透明，后画的直接覆盖先画的（与 Salt 的 drawBitmap 一致）。
        for (layerIdx in 0 until 3) {
            val rad = Math.toRadians(angles[layerIdx].toDouble())
            val cos = Math.cos(rad).toFloat()
            val sin = Math.sin(rad).toFloat()
            val ox = layerOffsets[layerIdx][0]
            val oy = layerOffsets[layerIdx][1]
            // 旋转中心：纹理中心；目标位置：buffer 中心 + 额外平移
            val srcCx = tw / 2f
            val srcCy = th / 2f
            val dstCx = outW / 2f + ox * outW
            val dstCy = outH / 2f + oy * outH

            for (y in 0 until outH) {
                val dy = y + 0.5f - dstCy
                val rowBase = y * outW
                for (x in 0 until outW) {
                    val dx = x + 0.5f - dstCx
                    // 反向旋转：目标点 → 源点
                    val sx = srcCx + dx * cos + dy * sin
                    val sy = srcCy - dx * sin + dy * cos
                    // 越界不写，保留底色/下层
                    if (sx < 0f || sy < 0f || sx > tw - 1f || sy > th - 1f) continue
                    outPx[rowBase + x] = srcPx[sy.toInt() * tw + sx.toInt()]
                }
            }
        }
        out.setPixels(outPx, 0, outW, 0, 0, outW, outH)
    }
}
