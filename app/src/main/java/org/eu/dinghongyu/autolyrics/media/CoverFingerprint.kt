/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.media

/**
 * 封面内容指纹（第十二轮任务六，从 `MediaSessionWatcher` 抽出）。
 *
 * ## 它是干什么的
 *
 * 判断"两次拿到的封面是不是同一张图"。用途只有一个：
 * 若是同一张，就**复用上一帧的 Bitmap**，不再上传给 Compose。
 *
 * ## 为什么不能用图片内容语义判断
 *
 * v1.18.0 的教训：曾用"低饱和度 = 占位图"来识别占位图，
 * 结果**黑胶类真实封面被误杀**。图像语义判断在这里不可靠。
 *
 * 所以这里只做**像素采样** —— 6×6 = 36 个点，同一张图必然算出同值，
 * 不同图几乎不可能撞上。它只说"是不是同一张"，不说"是什么图"。
 *
 * ## 为什么抽出来
 *
 * 它原本是 `MediaSessionWatcher` 里的 `private fun`，直接吃 `Bitmap`，
 * 在 JVM 单测里没法构造（`android.graphics.Bitmap` 是桩实现）。
 *
 * 抽出来后改成接收**坐标 + 取像素函数**，于是可以用纯 Kotlin 的二维数组
 * 验证采样位置与哈希稳定性 —— 而采样位置算错（例如边界取整）正是
 * 这类代码最容易出的 bug。
 */
object CoverFingerprint {

    /** 采样网格边长（6×6 = 36 个点）。 */
    const val GRID = 6

    /** 哈希初始值。任意奇数即可 —— 它只影响具体数值，不影响判别能力。 */
    private const val SEED = 1125899906842597L

    /**
     * 计算指纹。
     *
     * @param width 位图宽（>0）
     * @param height 位图高（>0）
     * @param pixelAt 取指定坐标的像素（ARGB int）
     * @return 指纹；`width`/`height` <= 0 或取像素抛异常时返回 0。
     *
     * ## 为什么失败返回 0 而不是抛
     *
     * 硬件位图的 `getPixel` 会抛异常（只可 GPU 读）。封面处理必须容错 ——
     * 一个封面读不出来不该让整个悬浮窗重建流程崩掉。
     *
     * 而 0 在所有调用点都被当作"**未知，不要复用**"（见 `toSnapshot` 的复用条件），
     * 所以它不会和真实指纹混淆。
     */
    fun compute(width: Int, height: Int, pixelAt: (x: Int, y: Int) -> Int): Long {
        if (width <= 0 || height <= 0) return 0L
        return runCatching {
            var hash = SEED
            for (iy in 0 until GRID) {
                for (ix in 0 until GRID) {
                    val px = pixelAt(sampleX(ix, width), sampleY(iy, height))
                    hash = hash * 31L + px
                }
            }
            hash
        }.getOrDefault(0L)
    }

    /**
     * 第 [i] 个采样点的 x 坐标。
     *
     * 公式 `(i+1) * w / 7`：把宽度分成 7 段，取第 1~6 段的端点。
     * 这样采样点**不贴边** —— 边缘常有纯色边框或黑边，
     * 贴上会让不同封面的指纹更容易撞。
     *
     * 整数除法会向下取整，但 `i+1 >= 1` 保证结果 >= 0，
     * `i+1 <= 6` 且除以 7 保证结果 < w，不会越界。
     */
    fun sampleX(i: Int, width: Int): Int = (i + 1) * width / (GRID + 1)

    /** 第 [i] 个采样点的 y 坐标（同 [sampleX] 的分段逻辑）。 */
    fun sampleY(i: Int, height: Int): Int = (i + 1) * height / (GRID + 1)
}