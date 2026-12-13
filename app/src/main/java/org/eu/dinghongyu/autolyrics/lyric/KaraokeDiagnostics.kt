/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 */

package org.eu.dinghongyu.autolyrics.lyric

import org.eu.dinghongyu.autolyrics.media.PlaybackMonitor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 逐字时间轴诊断通道（v1.20.1，第十一轮第二阶段）。
 *
 * ## 为什么需要这个文件
 *
 * 逐字歌词有两个长期问题：末字被提前切走、羽化进度与演唱不同步。
 * 前者已在第一阶段由源码证实（`indexAt` 只按行起始时间切换），
 * 后者有**三个候选根因**（YRC 累加、QRC 启发式、PRECISE 平滑滞后），
 * 仅凭读代码**无法**区分。
 *
 * 区分它们需要一件事：在真机播放时，看到 `KaraokeClock` 内部**真实的**值与
 * 播放位置、行边界、末字结束时间之间的差值。
 *
 * ## 为什么不能"在 DebugScreen 里再算一遍"
 *
 * `KaraokeClock` 的值来自 `produceState` 内部的增量累加 + 周期校准，
 * 它的行为**取决于帧时序**。在 DebugScreen 里用"当前播放位置"重新推一个值，
 * 得到的是**另一次计算**，不是那个正在驱动动画的数 ——
 * 两者的差值恰好就是我们要测量的对象。重算等于把被测量换成了测量方法本身。
 *
 * 所以本通道的设计原则是：**只接收时钟内部主动上报的真实值，绝不自行推算。**
 *
 * ## 开销控制（关键约束）
 *
 * | 状态 | 行为 |
 * | --- | --- |
 * | 关闭（默认） | `rememberKaraokeClock` 内**零额外调用**；本对象无订阅者 |
 * | 开启 | 时钟每 [PUBLISH_EVERY_N_FRAMES] 帧上报一次 |
 *
 * 关闭时之所以能做到"零额外调用"，是因为发布点被包在
 * `if (KaraokeDiagnostics.enabled.value)` 里 —— 一个 `StateFlow` 读值，
 * 开销可忽略，且**不会**每帧构造快照对象。
 *
 * ## 为什么用 StateFlow 而不是 State
 *
 * `DebugScreen` 与歌词页是两个不同的 Composable、不同的 Window
 *（悬浮窗更是独立 Window）。用 `StateFlow` 让 DebugScreen 单独 collect，
 * 不会把高频值塞进歌词页的 Composition 造成逐帧重组。
 *
 * ⚠️ 但 `StateFlow` 本身仍会推送给订阅者 —— 所以发布频率被限流到
 * 每 [PUBLISH_EVERY_N_FRAMES] 帧（60Hz 下约 [PUBLISH_EVERY_N_FRAMES] 次/秒），
 * 且**只有 DebugScreen 打开时才有人订阅**。
 */
object KaraokeDiagnostics {

    /**
     * 是否开启。
     *
     * 用户可在 DebugScreen 里切换。默认关闭 ——
     * 正式用户永远不会进这条路径。
     */
    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /**
     * 每多少帧上报一次。
     *
     * 取 6：60Hz 下约 10 次/秒，120Hz 下约 20 次/秒。
     * 再密没有信息增量（人要读的是数字，不是波形），
     * 再疏则可能错过一次行切换 —— 而"行切换瞬间"恰恰是最关键的采样点。
     */
    const val PUBLISH_EVERY_N_FRAMES = 6

    private val _snapshot = MutableStateFlow<KaraokeSnapshot?>(null)
    val snapshot: StateFlow<KaraokeSnapshot?> = _snapshot.asStateFlow()

    /** 切换开关。关闭时清空快照 —— 避免 DebugScreen 继续显示过期数据。 */
    fun setEnabled(on: Boolean) {
        _enabled.value = on
        if (!on) _snapshot.value = null
    }

    /**
     * 上报一次快照。**只能由 [org.eu.dinghongyu.autolyrics.ui.components.rememberKaraokeClock]
     * 内部调用** —— 别处调用会让快照与真实时钟脱钩。
     *
     * @param atNanos 采样时刻（`System.nanoTime()`）。展示端据此算数据年龄。
     */
    fun publish(snapshot: KaraokeSnapshot, atNanos: Long) {
        // 双重守卫：即便调用方忘了判断 enabled，这里也不会推。
        if (!_enabled.value) return
        _snapshot.value = snapshot.copy(sampledAtNanos = atNanos)
    }

    /** 供测试重置（仅测试可见）。 */
    internal fun resetForTest() {
        _enabled.value = false
        _snapshot.value = null
    }
}

/**
 * 一次诊断采样（v1.20.1）。
 *
 * ## 字段分组与含义
 *
 * 全部时间单位是**毫秒**，全部基于**歌曲起点**。唯一的例外是
 * [sampledAtNanos]（`nanoTime`，用于算年龄）。
 *
 * ## 差值的符号约定（重要）
 *
 * 每个 `xxxDelta` 字段都用 `A - B` 命名，注释写清"正值代表什么"。
 * 只给一个裸毫秒数字而没有方向说明，是最容易读错的形态 ——
 * 审阅者无法判断"+93ms"是超前还是滞后。
 */
data class KaraokeSnapshot(
    /** 采样时刻（`System.nanoTime()`）。展示端用 `now - sampledAtNanos` 算年龄。 */
    val sampledAtNanos: Long = 0L,

    // ---------------- 时钟层 ----------------

    /**
     * `KaraokeClock` **内部的真实值**。
     *
     * 这是本通道存在的理由：它来自 `produceState` 的 `value` 本体，
     * 不是任何形式的重新推算。
     */
    val clockValueMs: Long,
    /** 时钟是否在推进（false = 暂停挂起中，值已冻结）。 */
    val clockRunning: Boolean,
    /**
     * **最近一次真正发生跳变**时，`real - value` 的值。正值 = 时钟落后。
     *
     * ⚠️ 这是**历史值**，不是本次采样的值。实测出现过
     * `lastResyncDelta=96` 而 `resyncJump=false` —— 读者会以为
     * "本次跳变了 96ms 但标记说没跳"，自相矛盾。
     *
     * 所以展示时必须与 [hadResyncJump] 一起读：
     * - `hadResyncJump=true` → 这个值就是**本次**跳变量
     * - `hadResyncJump=false` → 这个值是**上一次**的残留，只能当参考
     */
    val lastResyncDeltaMs: Long,
    /** 距上次校准过去多少帧。 */
    val framesSinceResync: Int,
    /** 本次采样前是否出现过大帧间隔（`delta > MAX_FRAME_GAP_MS`，增量被丢弃）。 */
    val hadAbnormalFrame: Boolean,
    /** 本次采样前是否发生过硬校准跳变（`|real-value| > 阈值` 时 `value = real`）。 */
    val hadResyncJump: Boolean,

    // ---------------- 播放层 ----------------

    /** 用于校准的播放位置（`LyricEngine.lyricPositionSample()` 同源）。 */
    val positionMs: Long,

    /**
     * **未经平滑**的原始播放位置（`PlaybackState.position` 直读值）。
     *
     * ## 为什么必须记录它
     *
     * 真机数据里 `clock − position` 只有 -1ms，但用户明确感觉"比实际唱得慢"。
     * 这说明**两者一起**滞后于真实演唱 —— 滞后发生在它们之前。
     *
     * 链路是这样的：
     * ```
     * 真实演唱
     *   → 播放器上报 position（系统采样）
     *   → PlaybackMonitor 每 pollMs 轮询一次   ← 平均滞后 pollMs/2
     *   → 不做外推（两次轮询之间位置冻结）
     *   → PRECISE 再过一阶低通 smooth()      ← 稳态滞后 pollMs×0.65/0.35
     *   → KaraokeClock 校准到它（±80ms）
     * ```
     *
     * `positionMs - rawPositionMs` 就是**平滑引入的滞后**，可直接测出来。
     */
    val rawPositionMs: Long = 0L,

    /**
     * 当前播放位置值的**年龄**（毫秒）。
     *
     * 轮询是离散的：两次写入之间 `_positionMs` 冻结。
     * 这个数回答"我现在读到位置有多旧"。
     * -1 = 从未更新。
     */
    val positionAgeMs: Long = -1L,

    /**
     * **实测**的平滑滞后补偿量（毫秒，v1.20.5）。
     *
     * 不是常量 —— `PlaybackMonitor` 在每次 `smooth()` 时测 `raw - smoothed`
     * 并取 EMA，换歌/暂停/改档位时清零重测。
     *
     * 它同时是诊断读数与补偿量：两者用同一个值，避免"显示的"和"用的"不是一回事。
     */
    val measuredSmoothLagMs: Long = 0L,
    /** A 开关当前状态。 */
    val lagFixNoSmoothing: Boolean = false,
    /** B 开关当前状态。 */
    val lagFixCompensate: Boolean = false,
    /** 是否正在播放。 */
    val playing: Boolean,
    /**
     * 精度模式名（POWER_SAVING / STANDARD / PRECISE）。
     *
     * 任务书要求"不能把 PRECISE 与 STANDARD 的差异全归因于轮询频率" ——
     * 所以同时记录 [pollMs] 与 [smoothing]，让读者自己判断差异来自哪个变量。
     */
    val precisionMode: String,
    /** 该模式的轮询间隔（毫秒）。 */
    val pollMs: Long,
    /**
     * 该模式是否启用一阶低通平滑。
     *
     * ⚠️ 只有 PRECISE 为 true。平滑会带来约 `pollMs × 0.65 / 0.35` 的稳态滞后
     *（50ms 档约 93ms）—— 这是"PRECISE 反而更滞后"的算术来源。
     */
    val smoothing: Boolean,

    // ---------------- 行级 ----------------

    /** 当前行下标（`LyricEngine.index`）。-1 = 还没到第一行。 */
    val lineIndex: Int,
    /** 当前行起始时间。 */
    val lineTimeMs: Long,
    /** 当前行声明的时长（0 = 未声明）。 */
    val lineDurationMs: Long,
    /** 下一行起始时间；-1 = 没有下一行。 */
    val nextLineTimeMs: Long,
    /** 当前行最后一个字的结束时间；-1 = 无逐字。 */
    val lastWordEndMs: Long,

    // ---------------- 字级 ----------------

    /** 当前正在羽化的字下标（在 `words` 里）。-1 = 不在任何字上。 */
    val currentWordIndex: Int,
    /** 当前字文本（可能为空串）。 */
    val currentWordText: String,
    /** 当前字起始时间。 */
    val currentWordStartMs: Long,
    /** 当前字时长。 */
    val currentWordDurationMs: Long,
    /** 当前字进度 0f~1f。 */
    val currentWordProgress: Float,
    /** 末字文本。 */
    val lastWordText: String,
    /** 末字开始时间。 */
    val lastWordStartMs: Long,
    /** 末字时长。 */
    val lastWordDurationMs: Long,
    /** 末字是否已唱完（`position >= lastWordEndMs`）。 */
    val lastWordDone: Boolean,

    // ---------------- 来源 ----------------

    /** 歌词源 id（qq / kugou / ...）。 */
    val sourceId: String,
    /** 原始格式（QRC / KRC / YRC / LRC）。 */
    val formatName: String,
    /** 当前行字级数据的原始起点（若解析器有记录）。 */
    val rawLineStartHint: Long,

    /**
     * 当前行**全部字**的时间表（v1.20.2 加入）。
     *
     * 格式：`"字|起始|时长"`，用 `;` 分隔。
     *
     * ## 为什么必须带上整行而不只是末字
     *
     * 本轮要判定的核心疑问之一是"YRC 靠 `cursor += duration` 累加，
     * 误差会不会随字数增长"。只末字一行的快照**看不出**这件事 ——
     * 需要把一行里**每个字**的起始时间摆在一起，才能看出
     * "前面准、后面越来越偏"。
     *
     * 而这类偏差在单次快照里是**静态**的（字的起始时间不会随播放变化），
     * 所以复制一次就够，不必逐帧采样。
     */
    val wordsTimeline: String = "",
) {
    /**
     * 时钟超前量：`clock - position`。
     *
     * **正值 = 时钟走得比播放位置快（羽化提前）**；
     * 负值 = 羽化滞后。这是判断"整体提前/滞后"的核心指标。
     */
    val clockMinusPositionMs: Long get() = clockValueMs - positionMs

    /**
     * 末字结束与下一行起点之差：`lastWordEnd - nextLineTime`。
     *
     * ## 符号含义（三态，不是二态）
     *
     * | 符号 | 含义 |
     * | --- | --- |
     * | **正** | 末字还没唱完下一行就开始了 ⇒ **必然被截断**，数值 = 被截的毫秒数 |
     * | **零** | 恰好衔接（末字最后一刻正好是下一行起点） |
     * | **负** | 末字在下一行之前结束了 `|值|` 毫秒 ⇒ 行间有停顿，**正常** |
     *
     * ## 为什么负值不压成 0
     *
     * 负值本身是有信息的：它告诉你这一行的字唱完后还有多久的空白。
     * 若一律返回 0，就没法区分"刚好衔接"与"停顿 3 秒"——
     * 而后者在诊断里恰恰值得注意（可能是源数据把行尾标早了）。
     *
     * 无下一行 / 无逐字（`-1` 哨兵）时返回 0：那种情况下本量无意义。
     */
    val lastWordOverrunMs: Long get() = when {
        lastWordEndMs < 0 || nextLineTimeMs < 0 -> 0L
        else -> lastWordEndMs - nextLineTimeMs
    }

    /**
     * 末字超出**行声明结束**的量：`lastWordEnd - (lineTime + lineDuration)`。
     *
     * **正值 = 上游数据里字累计比行声明更长** ⇒ 提示解析或源数据不一致。
     * `lineDuration <= 0` 时返回 0（未声明，无从比较）。
     */
    val lastWordOverLineMs: Long get() = when {
        lastWordEndMs < 0 || lineDurationMs <= 0 -> 0L
        else -> lastWordEndMs - (lineTimeMs + lineDurationMs)
    }

    /**
     * 数据年龄（毫秒）。展示端必须显示它 ——
     *
     * 时钟只在当前行 active 时推进；若刚切到没有逐字的行，
     * 快照会**停住**。此时若把旧值当实时看，会得出完全错误的结论。
     */
    /**
     * 数据年龄（毫秒）。
     *
     * ⚠️ **clamp 到 0**：界面里的 `nowNanos` 由 `LaunchedEffect` 每 500ms
     * 刷新一次，而快照在两次刷新**之间**被 publish —— 于是
     * `nowNanos < sampledAtNanos`，年龄算出来是负数（实测 -79ms / -18ms）。
     *
     * 这不是时钟问题，是采样时刻与刷新时刻的先后关系。负数会让人以为
     * "数据来自未来"或"时钟超前"，所以必须夹成 0。
     */
    fun ageMs(nowNanos: Long): Long =
        if (sampledAtNanos <= 0L) Long.MAX_VALUE
        else ((nowNanos - sampledAtNanos) / 1_000_000L).coerceAtLeast(0L)

    /**
     * 平滑滤波引入的滞后：`position - rawPosition`。
     *
     * 正值 = 平滑后的位置**落后**于原始上报值。
     * PRECISE 档理论上约 `pollMs × 0.65 / 0.35`（50ms 档 ≈ 93ms）。
     * 其他档不做平滑，应为 0。
     */
    val smoothingLagMs: Long get() = positionMs - rawPositionMs

    /**
     * 行声明时长是否**可疑**。
     *
     * ## 真实数据发现
     *
     * 酷狗末行实测 `lineStart=199275ms`、`lineDur=231836ms`（3.9 分钟）。
     * 那是**上游数据噪音**（酷狗对末行填了无效时长），不是我们的解析错误。
     * 但诊断里若照原样显示，读者会以为"字累计超出声明 221397ms"是真实现象。
     *
     * ## 判据为什么是"时长本身"而不是"超出当前播放位置"
     *
     * 第一版写成 `lineEnd > position + 10 分钟`，结果是**永远不触发** ——
     * 因为 10 分钟的余量比那个坏值（3.9 分钟）还大。
     * 而且它依赖当前播放位置：同一个坏行在播放到 4 分钟时才"变得可疑"，
     * 这没有道理 —— 数据坏就是坏的，与播到哪儿无关。
     *
     * 改成直接看时长：[MAX_PLAUSIBLE_LINE_MS] = 60 秒。
     *
     * 为什么是 60 秒：歌词一行就是一口气唱完的一句，
     * 极端拖音也就 20~30 秒（实测真实数据里最长单行 9 秒）。
     * 单行声明超过一分钟，只可能是填错了。
     */
    fun lineDurationSuspicious(): Boolean =
        lineDurationMs > MAX_PLAUSIBLE_LINE_MS

    /** 年龄超过它就标为"已过期"（秒级，够宽松；正常采样约 100ms 一次）。 */
    fun isStale(nowNanos: Long): Boolean = ageMs(nowNanos) > STALE_AFTER_MS

    companion object {
        /** 超过 3 秒没有新采样即视为过期 —— 正常 60Hz 下每 6 帧采一次（约 100ms）。 */
        const val STALE_AFTER_MS = 3_000L

        /**
         * 单行歌词的**最大可信时长**（60 秒）。
         *
         * 一行就是一口气唱完的一句，极端拖音也就 20~30 秒
         *（实测真实数据里最长单行 9 秒）。超过一分钟只可能是数据填错。
         */
        const val MAX_PLAUSIBLE_LINE_MS = 60_000L
    }
}
/**
 * 把时钟上报的少量值补全成完整快照（v1.20.1）。
 *
 * ## 为什么由它补全，而不是让时钟自己填所有字段
 *
 * 时钟只知道 `value` / 校准信息。行下标、末字时间、歌词来源这些
 * 它**不持有**（也不该持有 —— 那是 LyricEngine 与解析器的职责）。
 *
 * 若让时钟去读那些，等于把"时钟"和"歌词模型"耦合起来，
 * 而当前架构里它们是分开的（时钟只收 `active` / `positionMs` / `resetKey`）。
 *
 * 所以：时钟通过 [KaraokeProbe] 交出自己的值，本类负责从
 * [org.eu.dinghongyu.autolyrics.lyric.LyricEngine] 与当前歌词补齐上下文。
 *
 * ## 代价
 *
 * 每 [KaraokeDiagnostics.PUBLISH_EVERY_N_FRAMES] 帧读一次
 * `LyricEngine` 的 StateFlow 与歌词行 —— 都是内存读，无 Binder。
 * 且**只在诊断开启时**发生。
 */
class DefaultKaraokeProbe : KaraokeProbe {

    /**
     * 上一行的结算基线（v1.20.6）。
     *
     * ## 为什么必须记住上一行
     *
     * 要判断"末字是否被截断"，最可靠的证据不是某一帧的瞬时值，
     * 而是**这一行被换掉的那一刻**：末字唱到哪了。但换行之后
     * 就再也拿不到上一行的数据了 —— 所以必须在它离场前结算。
     *
     * 这里的做法：每次 publish 时，若行下标变了，就把**上一行**的
     * 最差记录结算出去。这样整首歌播完，每一行都有一条结算记录。
     */
    private var lastLineIndex: Int = Int.MIN_VALUE
    private var lastLineStart: Long = 0
    private var lastLineDuration: Long = 0
    private var lastLineNextStart: Long = -1
    private var lastLineLastWordEnd: Long = -1
    private var lastLineLastWordText: String = ""
    private var lastLineLastWordStart: Long = -1
    private var lastLineLastWordDuration: Long = 0
    /** 该行存续期间见过的最差"末字超出下一行"值（越大越糟）。 */
    private var worstOverrun: Long = Long.MIN_VALUE
    /** 该行存续期间是否已报过"未超出"的结算（避免重复）。 */
    private var settledFor: Int = Int.MIN_VALUE

    /**
     * 该行存续期间，**时钟推进到的最远位置**（v1.20.7）。
     *
     * ## 为什么它是判断"末字没显示完"的关键
     *
     * `LyricText` 的羽化进度是 `pos`（即 `KaraokeClock.value`）的函数：
     * ```
     * curProgress = (pos - cur.startMs) / cur.durationMs
     * ```
     * 所以"末字羽化走到哪"完全由**行切走那一刻的 clockValue** 决定。
     *
     * 若 `clockValue` 在行切走时还没到 `lastWordEndMs`，
     * 末字就**必然**只显示了一部分 —— 这才是"没显示完"的直接证据，
     * 而不是 `overrun`（那是源数据层面的）。
     *
     * 两者是不同的东西：
     * - `overrun > 0` → 源数据里末字就跨过下一行了
     * - `clockValue < lastWordEnd` → **无论源数据如何**，画面都没走到末字
     */
    private var maxClockInLine: Long = Long.MIN_VALUE

    /** 行内 clock-position 差的累计（v1.20.7）。正值 = 时钟超前。 */
    private var lagSum: Long = 0
    private var lagCount: Int = 0
    private var lagMin: Long = Long.MAX_VALUE
    private var lagMax: Long = Long.MIN_VALUE
    /** 是否已处于"位置老化"状态（用于边沿触发，避免每帧刷屏）。 */
    private var wasStale: Boolean = false

    override fun publish(
        valueMs: Long,
        justResynced: Boolean,
        lastResyncDelta: Long,
        framesSinceResync: Int,
        hadAbnormalFrame: Boolean,
        worstFrameGapMs: Long,
        realPosition: Long,
    ) {
        // 到这里说明调用方已判过 enabled，但再守一次 ——
        // 便宜，且防止将来有人绕过时钟直接调本方法。
        if (!KaraokeDiagnostics.enabled.value) return

        val mode = org.eu.dinghongyu.autolyrics.util.SettingsStore.current().precisionMode
        val st = LyricEngine.state.value

        // 换歌 → 清空历史记录（v1.20.6）。
        //
        // 放在这里而不是 PlaybackMonitor：后者不该依赖诊断模块，
        // 而本类本来就要读 `LyricEngine.state`，顺手拿到 track 是零成本。
        st.track?.let { KaraokeTimelineRecorder.onTrackChanged(it.key()) }
        val lines = st.lyric?.lines.orEmpty()
        val idx = LyricEngine.index.value
        val line = lines.getOrNull(idx)
        val next = lines.getOrNull(idx + 1)

        val words = line?.words.orEmpty()
        val pos = LyricEngine.lyricPositionSample()
        val last = words.lastOrNull()

        // 当前字：用与 LyricText 相同的判据（最后一个 start <= 位置的字），
        // 但只用于**展示**，不参与任何生产计算。
        var curIdx = -1
        var curProgress = 0f
        if (words.isNotEmpty()) {
            for (i in words.indices) {
                if (pos >= words[i].startMs) curIdx = i
            }
            if (curIdx >= 0) {
                val cw = words[curIdx]
                curProgress = ((pos - cw.startMs).toFloat() / cw.durationMs.coerceAtLeast(1L))
                    .coerceIn(0f, 1f)
            }
        }
        val cur = words.getOrNull(curIdx)

        // ============================================================
        // 行结算（v1.20.6）：把**上一行**在离场前结掉
        // ============================================================
        //
        // 时序说明：本函数在每 6 帧被调用一次，而行的切换由 LyricEngine
        // 的另一条流驱动。所以这里看到的是"已经切到新行"的时刻，
        // 此时 lastLine* 里存的是上一行的数据 —— 正好可以结算。
        //
        // 关键点：**用上一行存续期间见过的最差值**，而不是切换瞬间的值。
        // 因为"末字超出"在行内是静态的（字时间不变），
        // 取最差一次就够；而取瞬时值可能刚好在切换后为负（新行数据）。
        // ⚠️ v1.21.1：行结算只在**记录器开启**时做。
        //
        // 诊断面板开关（enabled）与记录器开关（recording）是**两个独立开关** ——
        // 用户可以只开面板看实时值而不记录历史。
        // 若不判 recording，面板开着但记录关着时，
        // 仍会为每行拼接 detail 字符串、做 fill 计算、调用 add()（内部再丢弃）。
        //
        // 结算块里有一次字符串拼接 + 若干浮点运算，属于"不该白做"的量。
        // ⚠️ v1.21.1：**基线维护始终执行，只有 add() 受开关控制**。
        //
        // 若把整个 `if (idx != lastLineIndex)` 都挂在 recordingOn 下，
        // 记录关闭期间 lastLineIndex 会停在旧值 —— 之后打开记录，
        // 第一次 publish 会把"很久以前那一行"当成"刚切走"结算一条假数据。
        //
        // 所以拆成两层：外层维护基线（必须每帧跑，代价只是几个字段赋值），
        // 内层才决定要不要真的记下来。
        val recordingOn = KaraokeTimelineRecorder.recording.value
        if (idx != lastLineIndex) {
            if (recordingOn && lastLineIndex != Int.MIN_VALUE && settledFor != lastLineIndex) {
                settledFor = lastLineIndex
                val overrun = if (worstOverrun == Long.MIN_VALUE) 0L else worstOverrun
                // ⚠️ fillPct 必须**在 buildString 之外**算 ——
                // 它同时被 detail 字符串与后面的 INCOMPLETE_WORD 判定使用。
                // 写成 buildString 内部的 val 会导致外层 Unresolved reference。
                val fillPct: Double = if (lastLineLastWordDuration > 0 && lastLineLastWordStart >= 0) {
                    val cm = if (maxClockInLine == Long.MIN_VALUE) 0L else maxClockInLine
                    ((cm - lastLineLastWordStart).toDouble() / lastLineLastWordDuration)
                        .coerceIn(0.0, 1.0) * 100
                } else {
                    100.0
                }
                val detail = buildString {
                    append("line=").append(lastLineIndex)
                    append(" start=").append(lastLineStart)
                    append(" dur=").append(lastLineDuration)
                    append(" lastWord='").append(lastLineLastWordText).append("'")
                    append(" lastWordEnd=").append(lastLineLastWordEnd)
                    append(" nextStart=").append(lastLineNextStart)
                    append(" overrun=").append(overrun)
                    append(if (overrun > 0) " (CUT)" else " (ok)")
                    // ⭐ 这两个是关键：末字羽化实际走到多少
                    append(" clockMax=").append(if (maxClockInLine == Long.MIN_VALUE) 0 else maxClockInLine)
                    append(" lastWordFill=")
                    append("%.0f%%".format(fillPct))
                    if (lagCount > 0) {
                        append(" lagAvg=").append(lagSum / lagCount)
                        append(" lagRange=[")
                        append(if (lagMin == Long.MAX_VALUE) 0 else lagMin).append(",")
                        append(if (lagMax == Long.MIN_VALUE) 0 else lagMax).append("]")
                    }
                }
                KaraokeTimelineRecorder.add(
                    kind = if (overrun > 0) {
                        KaraokeTimelineRecorder.Kind.OVERRUN
                    } else {
                        KaraokeTimelineRecorder.Kind.LINE
                    },
                    atMs = lastLineStart,
                    detail = detail,
                    value = overrun,
                )
                // ⭐ 末字羽化没走完 —— 这是用户报的"没显示完"的直接证据。
                //
                // 判据：行切走时末字完成度 < 90%。
                // 取 90% 而不是 100%：最后 10% 在视觉上已经接近满，
                // 且取整误差不该报警。
                if (fillPct < 90.0 && lastLineLastWordEnd > 0) {
                    val cm = if (maxClockInLine == Long.MIN_VALUE) 0L else maxClockInLine
                    KaraokeTimelineRecorder.add(
                        kind = KaraokeTimelineRecorder.Kind.INCOMPLETE_WORD,
                        atMs = lastLineStart,
                        detail = "line=$lastLineIndex lastWord='$lastLineLastWordText' " +
                            "fill=${"%.0f".format(fillPct)}% " +
                            "clockMax=$cm lastWordEnd=$lastLineLastWordEnd " +
                            "deficit=${lastLineLastWordEnd - cm}ms",
                        value = fillPct.toLong(),
                    )
                }

                // 行声明时长可疑：单独一条，便于统计上游噪音
                if (lastLineDuration > KaraokeSnapshot.MAX_PLAUSIBLE_LINE_MS) {
                    KaraokeTimelineRecorder.add(
                        kind = KaraokeTimelineRecorder.Kind.BAD_LINE_DUR,
                        atMs = lastLineStart,
                        detail = "line=$lastLineIndex dur=$lastLineDuration (>${KaraokeSnapshot.MAX_PLAUSIBLE_LINE_MS}ms)",
                        value = lastLineDuration,
                    )
                }
            }
            // 换行：重置基线为新行
            lastLineIndex = idx
            lastLineStart = line?.timeMs ?: 0L
            lastLineDuration = line?.durationMs ?: 0L
            lastLineNextStart = next?.timeMs ?: -1L
            lastLineLastWordEnd = last?.endMs ?: -1L
            lastLineLastWordText = last?.text.orEmpty()
            worstOverrun = Long.MIN_VALUE
            maxClockInLine = valueMs
            lastLineLastWordStart = -1
            lastLineLastWordDuration = 0
            lagSum = 0
            lagCount = 0
            lagMin = Long.MAX_VALUE
            lagMax = Long.MIN_VALUE
        } else {
            // 同一行内：更新时钟推进的最远位置
            if (valueMs > maxClockInLine) maxClockInLine = valueMs
            // clock-position 差：正 = 超前（羽化提前），负 = 滞后
            if (realPosition > 0) {
                val lag = valueMs - realPosition
                lagSum += lag
                lagCount++
                if (lag < lagMin) lagMin = lag
                if (lag > lagMax) lagMax = lag
            }
            // 末字羽化完成度（v1.20.8 修正）。
            //
            // ## 修复前的问题（真机数据暴露）
            //
            // 原代码用 `valueMs`（当前帧的时钟）算 fill，然后取**最小值**：
            // ```
            // val fill = (valueMs - last.startMs) / last.durationMs
            // if (fill < worstLastWordFill) worstLastWordFill = fill
            // ```
            // 但一行开始时 `valueMs` 远小于末字起点 → fill = 0（被 coerceIn 夹住）
            // → 记下 0% → 之后即使涨到 98% 也**再也改不回来**。
            //
            // 实测三行全部报 `lastWordFill=0%`，而按 deficit 反算应是 98% / 83% / 88%。
            //
            // ## 正确做法
            //
            // 要的是"这一行**结束时**末字画到几成"，而结束时的时钟就是
            // `maxClockInLine`（存续期间推进到的最远位置）。
            // 所以应当用 **maxClockInLine** 算，且**只在结算时算一次** ——
            // 不参与逐帧比较，也就不存在"取最小值被 0 锁死"的问题。
            if (last != null) {
                lastLineLastWordStart = last.startMs
                lastLineLastWordDuration = last.durationMs
            }

            // 只更新"最差超出量"与末字信息（末字可能在解析后补齐）
            val overrun = if (last?.endMs != null && next?.timeMs != null) {
                last.endMs - next.timeMs
            } else {
                Long.MIN_VALUE
            }
            if (overrun != Long.MIN_VALUE && overrun > worstOverrun) {
                worstOverrun = overrun
            }
            if (last != null) {
                lastLineLastWordEnd = last.endMs
                lastLineLastWordText = last.text
            }
            lastLineDuration = line?.durationMs ?: lastLineDuration
        }

        // 异常事件（低频，逐条记）—— 同样只在记录器开启时
        if (recordingOn && justResynced) {
            KaraokeTimelineRecorder.add(
                KaraokeTimelineRecorder.Kind.CLOCK_JUMP,
                atMs = pos,
                detail = "resync delta=$lastResyncDelta (positive = clock was behind)",
                value = lastResyncDelta,
            )
        }
        if (recordingOn && hadAbnormalFrame) {
            KaraokeTimelineRecorder.add(
                KaraokeTimelineRecorder.Kind.ABNORMAL_FRAME,
                atMs = pos,
                detail = "worst frame gap=${worstFrameGapMs}ms; delta discarded " +
                    "(severity: <500ms=skip, >2000ms=freeze)",
                value = worstFrameGapMs,
            )
        }
        // ⚠️ 位置老化是**持续状态**，不是一次性事件。
        //
        // 若不加去重，它会在每 6 帧被记录一次 —— 一分钟就是 150 条，
        // 把整份日志淹掉。这里只在"进入老化状态"的**那一刻**记一条，
        // 恢复正常后重置标志。
        val stale = PlaybackMonitor.positionAgeMs() > mode.pollMs * 3 / 2
        if (stale && !wasStale) {
            wasStale = true
            KaraokeTimelineRecorder.add(
                KaraokeTimelineRecorder.Kind.STALE_POSITION,
                atMs = pos,
                detail = "positionAge=${PlaybackMonitor.positionAgeMs()}ms pollMs=${mode.pollMs}",
                value = PlaybackMonitor.positionAgeMs(),
            )
        } else if (!stale) {
            wasStale = false
        }

        KaraokeDiagnostics.publish(
            KaraokeSnapshot(
                clockValueMs = valueMs,
                clockRunning = PlaybackMonitor.isPlaying.value,
                lastResyncDeltaMs = lastResyncDelta,
                framesSinceResync = framesSinceResync,
                hadAbnormalFrame = hadAbnormalFrame,
                hadResyncJump = justResynced,

                positionMs = pos,
                playing = PlaybackMonitor.isPlaying.value,
                // 精度模式直接从设置读 —— 它就是 PlaybackMonitor 轮询时用的那个值
                precisionMode = mode.name,
                pollMs = mode.pollMs,
                smoothing = mode.smoothing,
                rawPositionMs = PlaybackMonitor.rawPositionSample(),
                positionAgeMs = PlaybackMonitor.positionAgeMs(),
                measuredSmoothLagMs = PlaybackMonitor.measuredSmoothLagMs(),
                lagFixNoSmoothing = PlaybackMonitor.lagFixNoSmoothing,
                lagFixCompensate = PlaybackMonitor.lagFixCompensate,

                lineIndex = idx,
                lineTimeMs = line?.timeMs ?: -1L,
                lineDurationMs = line?.durationMs ?: 0L,
                nextLineTimeMs = next?.timeMs ?: -1L,
                lastWordEndMs = last?.endMs ?: -1L,

                currentWordIndex = curIdx,
                currentWordText = cur?.text.orEmpty(),
                currentWordStartMs = cur?.startMs ?: -1L,
                currentWordDurationMs = cur?.durationMs ?: 0L,
                currentWordProgress = curProgress,
                lastWordText = last?.text.orEmpty(),
                lastWordStartMs = last?.startMs ?: -1L,
                lastWordDurationMs = last?.durationMs ?: 0L,
                // ⚠️ 用 `valueMs`（时钟）而不是 `pos`（播放位置）判断。
                //
                // 实测出现过 `curProgress=100%` 但 `末字已唱完=false` 的矛盾：
                // 进度用 `pos` 算、完成标记也我用 `pos` 算，而两者在同一帧里
                // 本该一致 —— 真正的差异来自 `pos` 与 `value` 不是同一个数。
                //
                // 羽化看到的是**时钟**，所以"是否唱完"也应以时钟为准，
                // 否则诊断里的两个数字描述的是两套时间。
                lastWordDone = last != null && valueMs >= last.endMs,

                // ⚠️ `LyricEngine.State` **没有** format 字段 ——
                // 原始格式（QRC/KRC/YRC）在 `RawLyric.format`，
                // 而它不会流到这里（解析后只剩 Lyric）。
                //
                // 所以 formatName 只能显示"不知道"，并**明确标出来**。
                // 显示一个猜测的格式名比显示"未知"更糟：读者会据此推断
                // "这条数据是 QRC 所以应该准" —— 而那正是我们要验证的假设。
                sourceId = st.fromSourceId.orEmpty().ifBlank { st.lyric?.sourceId.orEmpty() },
                formatName = org.eu.dinghongyu.autolyrics.i18n.tr(
                    "未知（解析后不保留 RawFormat）",
                    "unknown (RawFormat not kept after parsing)",
                    "未知（解析後不保留 RawFormat）",
                ),
                rawLineStartHint = line?.timeMs ?: -1L,
                // 整行字表：只取前 40 个，避免超长行把复制文本撑爆
                wordsTimeline = words.take(40).joinToString(";") {
                    "${it.text}|${it.startMs}|${it.durationMs}"
                },
            ),
            System.nanoTime(),
        )
    }
}

/**
 * 时钟向诊断通道上报的接口（v1.20.1）。
 *
 * ## 为什么要抽接口而不是让时钟直接调 [KaraokeDiagnostics]
 *
 * 时钟（`KaraokeClock.kt`）只需要"把值交出去"，不需要知道
 * 对方是全局单例、还是悬浮窗专用实例。抽成接口后：
 *
 * - 时钟对诊断的依赖是**一个函数**，不是整个单例
 * - 测试可以传一个记录调用的 fake，**不需要**改全局状态
 * - 将来若要做"主界面与悬浮窗分别采样"，换个实现即可
 *
 * ## 实现约束（写在这里，因为实现方必须遵守）
 *
 * 1. **不得**在 [publish] 里做重计算（它每帧可能被调用）
 * 2. **不得**在 [publish] 里回调时钟（会形成环）
 * 3. 必须自己保证"关闭时不推送"
 */
interface KaraokeProbe {
    /**
     * @param valueMs 时钟**内部真实值**（`produceState` 的 `value`）
     * @param justResynced 本次采样前是否发生了硬校准跳变
     * @param lastResyncDelta 最近一次校准的 `real - value`（正值 = 时钟落后）
     * @param framesSinceResync 距上次校准过了多少帧
     */
    fun publish(
        valueMs: Long,
        justResynced: Boolean,
        lastResyncDelta: Long,
        framesSinceResync: Int,
        /** 自上次上报以来是否出现过 `delta > MAX_FRAME_GAP_MS` 的帧（增量被丢弃）。 */
        hadAbnormalFrame: Boolean,
        /**
         * 自上次上报以来**最大**的那次帧间隔（毫秒，0 = 没有异常帧）。
         *
         * ## 为什么必须记它
         *
         * 只知道"发生过异常帧"没法判断严重性：
         * - 410ms → 偶发跳一帧，80ms 校准立刻补回，可忽略
         * - 5000ms → 长时间冻结，这段时间的动画**完全没推进**
         *
         * 这两者对"逐字慢"的贡献差两个数量级，不能混为一谈。
         */
        worstFrameGapMs: Long,
        /** 最近一次校准读到的真实播放位置；0 = 还没校准过。 */
        realPosition: Long,
    )
}
