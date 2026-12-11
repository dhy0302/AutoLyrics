/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.components

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.eu.dinghongyu.autolyrics.util.BitmapBlur
import org.eu.dinghongyu.autolyrics.util.FlowingLightSynthesizer

/**
 * 流动背景的逐帧合成器（v1.19.33）。
 *
 * ## 它做什么
 *
 * 复刻 SaltPlayer 流光类 `c10.onDraw` 的真实管线：
 *
 * ```
 * 小 buffer（宽/20 或 宽/32 + 58）
 *   → 三层封面按 100/70/40 秒错位旋转合成
 *   → 整张大模糊
 *   → 放大铺满屏幕
 * ```
 *
 * 屏幕上看到的是封面的**放大局部**，所以旋转时色块在画面里大幅位移，
 * 这才是 Salt 那种「流动」的观感；把整张封面铺满屏幕再旋转只会原地打转。
 *
 * ## 为什么用 CPU 而不用 Compose 图层
 *
 * Salt 是「三层合成完才模糊」，层间边界被彻底糊掉。纯 Compose 叠三层 Image
 * 做不到：平移会让图层移出屏幕、露出硬边直角（探针
 * scripts/salt_layers_probe.py 复现出黑色三角）。
 * 而本机软件 Canvas / drawBitmapMesh / RenderScript 全部产出纯黑，
 * 只能自己用 CPU 逐像素合成。
 *
 * buffer 很小（1080×2400@32 → 92×133 = 1.2 万像素），每帧重算完全来得及。
 */
internal class FlowingLightFrames(
    private val bw: Int,
    private val bh: Int,
    /** 正方形边长：封面被缩到这个高度（Salt 的 side）。 */
    private val side: Int,
    private val texture: Bitmap,
    private val baseColor: Int,
) {
    private val synthesizer = FlowingLightSynthesizer(bw, bh)

    /** 三层的源纹理：缩到 side 高（与 Salt 的 scale = side/coverHeight 一致）。 */
    private val scaled: Bitmap = Bitmap.createScaledBitmap(texture, side, side, true)

    private var buffer: Bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)

    /**
     * 对外暴露的当前帧。
     *
     * 存 [ImageBitmap] 而不是 [Bitmap]：Compose 的 Image 直接吃 ImageBitmap，
     * 若在重组时现调 asImageBitmap() 会每次新建包装对象，纹理上传行为不可控。
     * 这里在合成线程里就转好，Compose 侧只读取。
     */
    var current: ImageBitmap by mutableStateOf(buffer.asImageBitmap())
        private set

    /**
     * 合成循环。角度按 Salt 的三个 ValueAnimator 线性推进：
     * 0→360/100s、0→-360/70s、0→-360/40s。
     *
     * 角度**自己按经过时间算**，不从 Compose 状态读 —— 这样合成循环不受
     * 重组节奏影响，暂停/恢复也能精确接上（记 elapsed）。
     *
     * @param runningProvider 返回当前是否该继续推进。传 lambda 而不是 Boolean，
     *   这样调用方的开关变化能被循环读到，而不必重启循环（重启会丢角度进度）。
     */
    suspend fun loop(runningProvider: () -> Boolean) {
        // 第一帧立刻出一张，避免首屏空白
        var elapsed = 0L
        render(elapsed)
        var last = System.currentTimeMillis()
        while (true) {
            if (!runningProvider()) {
                // 冻结：把基准时间往后挪，恢复时角度从冻结处继续
                delay(120)
                last = System.currentTimeMillis()
                continue
            }
            delay(42)  // 目标 ~24fps。Salt 自己也是 postInvalidateDelayed(42)
            val now = System.currentTimeMillis()
            elapsed += now - last
            last = now
            render(elapsed)
        }
    }

    private suspend fun render(elapsedMs: Long) {
        val t = elapsedMs / 1000f
        val a1 = (t * 360f / 100f) % 360f
        val a2 = (-t * 360f / 70f) % 360f
        val a3 = (-t * 360f / 40f) % 360f
        val out = withContext(Dispatchers.Default) {
            synthesizer.compose(scaled, floatArrayOf(a1, a2, a3), buffer, baseColor)
            // 整张大模糊：把层与层之间的斜向边界彻底糊掉（Salt 是「合成完才模糊」，
            // 这是它没有硬边的原因）。
            //
            // 半径按 buffer 尺度给：探针 scripts/ 测得 r=4 起层间斜线的边缘占比
            // 已降到 0%，这里取 6 留余量。maxSize 取 bw 的一半让降采样也参与
            // （Salt 的 r=25 大模糊本质就是「降采样 + 模糊」）。
            // 必须用 blurKeepAspect：buffer 是非正方形，普通 blur 会拉成正方形。
            BitmapBlur.blurKeepAspect(buffer, maxSize = (bw / 2).coerceAtLeast(16), radius = 6)
        }
        // ⚠️ 状态必须在主线程写：mutableStateOf 的写入发生在后台线程会导致
        // Compose 快照并发异常（运行时崩溃）。withContext 回到调用方上下文
        // （LaunchedEffect 默认在主线程），此处即主线程。
        current = out.asImageBitmap()
    }
}
