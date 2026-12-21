/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.ui.components

/**
 * 交叉淡化的状态机（**纯逻辑**，v1.19.210）。
 *
 * ## 为什么把这段抽出来
 *
 * v1.19.34 实现了 500ms 交叉淡化，但**从未生效过** —— 用户报
 * 「切歌很突兀地就变了」，我在 v1.19.210 才查出根因：
 *
 * 淡化状态（[previous] / [crossFade] / `fadeRequested`）挂在
 * `FlowingLightFrames` 实例上，而 `AlbumBackdrop` 用
 * `remember(<含 current>, ...)` 创建它 —— **每换一个封面就造一个新对象**，
 * 所有淡化状态归零。`onCoverChanged()` 里那个
 * `if (!coverChangeSeen)` 守卫因此永远成立，一次都走不到淡化分支。
 *
 * 这属于"逻辑写对了、接线错了"的缺陷：单看那段代码毫无问题，
 * 所以既没有测试抓到、也没有 review 发现。
 *
 * ## 这个类解决什么
 *
 * 把"什么时候该淡化 / 淡化到哪一步"从 Compose 与 Bitmap 里剥离出来，
 * 变成可纯 JVM 测试的状态机。生产代码（[FlowingLightFrames]）委托给它，
 * 于是**判据只有一份实现**，测试测的就是生产跑的那份。
 *
 * ## 它不负责什么
 *
 * 不管 Bitmap、不管线程、不管绘制 —— 那些仍在 [FlowingLightFrames] 里。
 * 这里只有"现在该不该淡、淡到几成"两个问题。
 */
internal class CrossFadeState {

    /** 淡化进度：0f = 全是旧画面，1f = 全是新画面（无淡化）。 */
    var progress: Float = 1f
        private set

    /** 是否正在淡化。 */
    var isFading: Boolean = false
        private set

    /** 淡化起始时刻（[start] 传入的时间基准）。 */
    private var startedAtMs: Long = 0L

    /**
     * 是否已请求淡化、等待下一帧启动。
     *
     * 为什么不在 [request] 里直接开始：淡化必须在**合成帧**里推进
     * （时间基准来自渲染循环的 `now`），而 [request] 由 UI 线程在
     * 换封面时调用 —— 两者时间基准不同，混用会让第一帧时长偏大或偏小。
     */
    var pending: Boolean = false
        private set

    /**
     * 请求一次淡化（换封面时调用）。
     *
     * 若上一次淡化还在进行，**直接重置**而不是排队 —— 快速连续切歌时，
     * 排队会让画面停留在"半旧半新"状态更久，观感更差。
     */
    fun request() {
        pending = true
    }

    /**
     * 推进一帧。
     *
     * @param nowMs 当前时刻（渲染循环的单调时钟）
     * @param durationMs 淡化总时长
     * @return `true` 表示**本帧刚好结束**淡化（调用方据此释放旧画面）
     */
    fun advance(nowMs: Long, durationMs: Float): Boolean {
        if (pending) {
            pending = false
            startedAtMs = nowMs
            isFading = true
            progress = 0f
            // 从 0 开始，本帧还没结束
            return false
        }
        if (!isFading) return false

        val t = (nowMs - startedAtMs).toFloat() / durationMs
        if (t >= 1f) {
            progress = 1f
            isFading = false
            // 本帧结束 —— 调用方应当把旧画面丢掉
            return true
        }
        // t < 0 只在时间倒流时出现（不同时钟源混用）。按 0 处理，
        // 不要让进度变成负数（那会让旧画面 alpha > 1，被 clamp 掉，
        // 表现是"淡化中途闪一下"）。
        progress = if (t < 0f) 0f else t
        return false
    }

    /**
     * 立即结束淡化（例如主题/尺寸变化导致整体重建）。
     *
     * 不动 [pending]：那表示"还有一次请求没被消费"，
     * 由调用方决定是否丢弃。
     */
    fun finish() {
        progress = 1f
        isFading = false
    }
}