# 逐字歌词时间轴专项审计（第一阶段）

> **基线：`a044641`（v1.19.119 / build197）**
> **本阶段只审计，未修改任何生产逻辑。**
> 证据分级：**已证实**（源码/测试/数据直接支持）/ **高度怀疑**（有明确代码路径，缺实测数据）/ **待验证**（需诊断数据或真机）/ **已排除**

---

## 一、最新代码基线

| 项 | 值 |
| --- | --- |
| HEAD | `a0446410378ea61fca441909702b54640a36dbb1` |
| 分支 | `master` |
| 版本 | `1.19.119` / build `197` |
| 工作区 | 干净（无未提交修改） |
| 测试现状 | JVM 350（通过 346 / 跳过 4）/ Instr 49（全执行全通过） |

**任务书给出的路径 `/data/workspace/AutoLyrics_latest` 在本机不存在**，实际仓库为 `D:/WorkBuddy/Auto Lyrics/AutoLyrics`。

### 与历史审查结论的对照

| 历史结论 | 是否仍成立 |
| --- | --- |
| 存在双时间轴（行索引 vs KaraokeClock） | ✅ **成立**（见 §4） |
| `MAX_FRAME_GAP_MS = 400` | ✅ 成立 |
| `SYNC_EVERY_N_FRAMES = 16` | ✅ 成立，但**注释"60fps 下≈1 秒"错误**（实际 267ms） |
| `RESYNC_THRESHOLD_MS = 80` | ✅ 成立 |
| `FEATHER_WIDTH = 0.dp` | ✅ 成立（硬裁剪，非渐变） |
| 字符长度作为进度权重 | ✅ 成立 |
| DebugScreen 读不到 KaraokeClock | ✅ 成立（`grep` 零命中） |

---

## 二、相关文件清单

| 文件 | 行数 | 职责 |
| --- | --- | --- |
| `data/Model.kt` | — | `LyricWord` / `LyricLine` / `PrecisionMode` 定义 |
| `lyric/parser/QrcParser.kt` | 232 | QRC 解析 + **启发式时间口径判定** |
| `lyric/parser/KrcParser.kt` | 162 | KRC 解析（恒定 `lineStart + rel`） |
| `lyric/parser/YrcParser.kt` | 260 | YRC 解析（**`cursor` 累加**） |
| `lyric/parser/LyricParser.kt` | — | `indexAt` 二分查找（**行切换的唯一判据**） |
| `media/PlaybackMonitor.kt` | 854 | 播放位置轮询 + 一阶低通平滑 |
| `ui/components/KaraokeClock.kt` | 273 | 逐字时钟（增量累加 + 周期校准） |
| `ui/components/LyricText.kt` | 803 | 进度计算 + 羽化绘制 |
| `lyric/LyricEngine.kt` | — | `lyricPositionSample()` / `index` StateFlow |
| `ui/screen/HomeScreen.kt` | 1378 | 组装（1250/1261 行是时钟调用） |
| `ui/screen/DebugScreen.kt` | 438 | 诊断页（**当前读不到时钟**） |

---

## 三、完整时间链路

```
① 歌词源原始数据（QRC/KRC/YRC 字节）
      ↓  解析器（QrcParser / KrcParser / YrcParser）
② LyricLine { timeMs, durationMs, words[] }
      LyricWord { startMs（绝对）, durationMs, endMs = start+dur }
      ↓  LyricEngine
③ _index = LyricParser.indexAt(lines, adjusted)   ← 行切换唯一判据
   lyricPosition = PlaybackMonitor._positionMs（经 100/50/200ms 轮询）
      ↓
④ KaraokeClock（仅当前行 active）
   initialValue = positionMs()（一次性采样）
   每帧 value += delta；每 16 帧：|real - value| > 80ms 则 value = real
      ↓
⑤ LyricText
   curIndex = 最后一个 startMs <= pos 的字
   curProgress = (pos - cur.startMs) / cur.durationMs
   sungWeight = Σ(前面字的 length) + 当前字 length × curProgress
      ↓
⑥ Compose 绘制：硬裁剪边界 = 总宽 × (sungWeight / 总权重)
      ↓
⑦ 屏幕显示
```

### 各层时间单位与基准

| 层 | 单位 | 基准 | 偏移/取整 |
| --- | --- | --- | --- |
| ① 原始 | 毫秒（QRC/KRC/YRC 都是） | 歌曲起点 | QRC 有 `[offset:]` |
| ② 模型 | 毫秒 | 歌曲起点（**绝对**） | 解析器可能引入偏移（见 §5） |
| ③ 轮询 | 毫秒 | `PlaybackState.position` + `updateTime` 外推 | 量化到 `pollMs` |
| ④ 时钟 | 毫秒 | `System.nanoTime` 增量 | ±80ms 校准 |
| ⑤⑥ | 0~1 权重比 | 字符数 | 字符宽度近似 |

---

## 四、问题 A：末字截断 —— **已证实**

### 4.1 根因（一行代码）

```kotlin
// LyricParser.kt:98
/** 二分查找：返回 `timeMs <= positionMs` 的最后一行下标 */
fun indexAt(lines: List<LyricLine>, positionMs: Long): Int {
    // ...
    if (lines[mid].timeMs <= positionMs) { ans = mid; lo = mid + 1 }
}
```

**行切换只看下一行的 `timeMs`，完全不看当前行最后一个字的 `endMs`。**

因此只要 `lastWord.endMs > nextLine.timeMs`，末字必被截断 —— 这是**结构性的，与设备、歌词源无关**。

### 4.2 数学验证（已跑）

用 QRC 格式 `[行起,行时长](字起,字长,0)字` 构造：

| 场景 | 末字结束 | 下一行起 | 截断 | 缺口 |
| --- | --- | --- | --- | --- |
| 正常 | 11200 | 12500 | 否 | 0 |
| 恰好对齐 | 11200 | 11300 | 否 | 0 |
| **拖音** | **11800** | **11300** | **是** | **500ms** |
| 行时长与字累计不一致 | 11800 | 12000 | 否 | 0 |

**结论**：末字截断在"末字有拖音/长音"时**必然发生**，缺口 = `末字endMs - 下一行timeMs`。

### 4.3 加剧因素（已证实）

`HomeScreen.kt:1271` `resetKey = line.timeMs`

行切换 → `line` 变 → `resetKey` 变 → **KaraokeClock 重启，`initialValue` 重新采样**。

⇒ 旧行末字的进度**不是"停在半路"，而是随重组一起被销毁**。用户看到的正是"只显示一半就切走了"。

### 4.4 需要验证的部分

| 项 | 状态 |
| --- | --- |
| `indexAt` 忽略 `endMs` | ✅ **已证实**（源码） |
| 拖音时必然截断 | ✅ **已证实**（数学） |
| 实际发生频率（多少歌曲/多少行） | ⏳ **待验证**（需真实 QRC/KRC 样本统计） |
| 是否为用户报告的主因 | ⏳ **待验证**（需诊断数据） |

**不能直接断定"这就是用户看到的全部现象"** —— 需第二阶段数据。

---

## 五、问题 B：逐字羽化不同步

### 5.1 B-1 YRC 的累加误差 —— **高度怀疑**

```kotlin
// YrcParser.kt:237
var cursor = lineStart
for (i in 0 until arr.length()) {
    val duration = w.optLong("t", 0L).coerceAtLeast(0L)   // ← 只有 duration，没有 start
    words += LyricWord(startMs = cursor, durationMs = duration, text = text)
    cursor += duration                                     // ← 靠累加
}
```

**与 QRC/KRC 的语义差异（已证实）**：

| 格式 | 每字的时间数据 | 误差特性 |
| --- | --- | --- |
| **QRC** | `(字起, 字长)` **两者都有** | 单字独立，**不累积** |
| **KRC** | `<相对起, 时长, 0>` **两者都有** | 单字独立，**不累积** |
| **YRC** | 只有 `t`（时长） | **靠 `cursor += duration` 累积** |

⇒ **YRC 的误差随字数线性累积**。第 n 个字的起始误差 = 前 n-1 个 duration 的误差之和。

**这与任务书描述的"前半段基本准确，越往后偏差越明显"完全吻合** —— 但需真机数据确认。

**注意**：若上游 `t` 值准确，累加不会产生误差。误差只在
- 上游 `t` 有取整误差，或
- `optLong("t", 0L)` 遇到缺失字段返回 0（**丢失该字时长**）

时产生。**第 2 种是真实风险**：`coerceAtLeast(0L)` 会把负数/缺失都变成 0，该字时长归零 → 后续全部**提前**。

### 5.2 B-2 QRC 的启发式时间口径 —— **高度怀疑**

```kotlin
// QrcParser.kt:172-176
val span = raw.last().first + raw.last().second        // 字累计跨度
val target = lineStart + lineDuration                  // 行声明的结束
val asRelative = lineStart + span                      // 假设字是相对
val asAbsolute = span                                  // 假设字是绝对
val base = if (abs(asRelative - target) <= abs(asAbsolute - target)) lineStart else 0L
```

**这是启发式判定，不是格式规定的**。若判错：
- 本该 `base = lineStart` 判成 0 → 整行**提前 `lineStart` 毫秒**（通常是数秒，极其明显）
- 本该 `base = 0` 判成 `lineStart` → 整行**滞后 `lineStart`**

**风险点**：当 `lineDuration` 为 0（某些载荷）时，`target = lineStart`，判定会偏向"绝对"。若实际是相对，整行错位。

**这是"整行偏移"类现象的候选根因**，但需真实样本验证。

### 5.3 B-3 PRECISE 平滑滤波的稳态滞后 —— **已证实（数学）**

```kotlin
// PlaybackMonitor.kt:628
else -> prev + ((raw - prev) * SMOOTH_FACTOR).toLong()   // SMOOTH_FACTOR = 0.35
```

一阶低通稳态滞后：

```
lag = pollMs × (1 - α) / α
PRECISE: 50 × 0.65 / 0.35 ≈ 93ms
```

**关键事实（已证实）**：`smoothing` 只有 PRECISE 为 `true`：

| 模式 | pollMs | smoothing | 理论滞后 |
| --- | --- | --- | --- |
| POWER_SAVING | 200 | **false** | 0（但量化 ±100ms） |
| STANDARD | 100 | **false** | 0（量化 ±50ms） |
| **PRECISE** | 50 | **true** | **≈93ms 稳态滞后** |

⇒ **PRECISE 档反而可能比 STANDARD 更滞后**。这直接解释了任务书说的
"不能把 PRECISE 与 STANDARD 的差异全部归因于轮询频率"。

**但** KaraokeClock 的 ±80ms 校准会部分抵消（93ms 略超阈值，会被拉回，然后继续滞后 —— 形成**锯齿**）。

### 5.4 B-4 KaraokeClock 的校准周期注释错误 —— **已证实（文档问题）**

```kotlin
private const val SYNC_EVERY_N_FRAMES = 16   // 注释写"60fps 下 16 帧≈1 秒"
```

**实际**：60Hz → 267ms；90Hz → 178ms；120Hz → 133ms。**没有一个是 1 秒**。

这是**注释错误**，不是行为 bug（16 帧校准本身是合理的）。

### 5.5 已排除的怀疑

| 怀疑 | 结论 | 证据 |
| --- | --- | --- |
| KaraokeClock 会造成"越往后偏差越大" | ❌ **已排除** | 增量累加 + 每 16 帧 ±80ms 校准，偏差被**夹住**不会累积 |
| 视觉层（字符权重）会造成累积误差 | ❌ **已排除** | 权重是**静态**的（`remember(words)`），不随时间累积 |
| `curProgress` 在 `pos < first.startMs` 时变负 | ❌ **已排除** | `coerceIn(0f, 1f)` 兜住 |
| `FEATHER_WIDTH = 0` 造成时间不同步 | ❌ **已排除** | 羽化宽度是**视觉参数**，与时间轴无关（任务书也明确禁止用它修时间） |
| 行切换会"停在半路" | ❌ **已排除** | 实际是**整行被销毁重建**（resetKey 变化），不是停在半路 |

---

## 六、各歌词源解析机制对比

| 维度 | QRC | KRC | YRC |
| --- | --- | --- | --- |
| 字时间数据 | `(相对起, 时长)` | `<相对起, 时长, 0>` | **只有时长** |
| 绝对化方式 | `base + start`（**base 启发式**） | `lineStart + startRel`（**恒定**） | `cursor += duration`（**累加**） |
| 累积误差风险 | 无 | 无 | **有** |
| 判定逻辑风险 | **有**（启发式） | 无 | 无 |
| `durationMs` 来源 | 行标签第 2 字段 | 行标签（同 QRC） | `cursor - lineStart`（**算出**） |
| 空格处理 | 保留在 text 里 | **独立字段时间片** | 保留在 text 里 |

### 已确认的文档不一致

`Model.kt:60` 注释：`/** 本行总时长（QRC 提供，整行歌词为 0） */`

**实际**：三个解析器**都**填 `durationMs`（QrcParser:87 / KrcParser:84 / YrcParser:169）。
⇒ **注释过时**（E 类文档问题，非功能 bug）。

---

## 七、行级与字级时间戳关系

### 7.1 三组关键时间

| 量 | 定义 | 实际用途 |
| --- | --- | --- |
| `line.timeMs` | 行起始 | **行切换唯一判据** + 时钟 resetKey |
| `line.durationMs` | 行声明时长 | **仅 QRC 启发式判定用**，绘制不用 |
| `lastWord.endMs` | 末字结束 | **绘制用，切换不用** ⚠️ |

### 7.2 四种关系

```
情况 1（正常）：  line.timeMs ──[words...]──> lastWord.endMs      nextLine.timeMs
                                                     ↑ 有间隔，无截断

情况 2（对齐）：  line.timeMs ──[words...]──> lastWord.endMs == nextLine.timeMs
                                                      ↑ 刚好，无截断

情况 3（拖音）：  line.timeMs ──[words...]──────────> lastWord.endMs
                                    nextLine.timeMs ↑
                                          ↑ 截断！（缺口 = endMs - nextTime）
情况 4（重叠）：  两行时间区间重叠（对唱/合唱）
                  indexAt 会选后一行，前一行末字被立即截断
```

**只有情况 3、4 触发问题 A。**

### 7.3 为什么不能直接改成 `max(lastWord.endMs, nextLine.timeMs)`

任务书明确禁止。理由（我的补充）：

1. **对唱/重叠歌词**：两行**本就该同时显示**，强行延后会让第一行多显示，与第二行冲突
2. **长拖音**：若末字拖 2 秒而下一行已开始，强行延后会导致**第二行晚 2 秒才出现**，整体滞后
3. **异常数据**：若 `endMs` 因解析错误而极大（如某字 duration 被解析成 999999），会**永久卡住不换行**

⇒ 必须先在第三阶段用真实数据确定"什么情况下该延后、延后多少"。

---

## 八、播放时钟机制分析

### 8.1 两层时间源

| 层 | 来源 | 更新频率 | 特性 |
| --- | --- | --- | --- |
| `lyricPosition` | `PlaybackMonitor._positionMs` | `pollMs`（50/100/200） | 低频、Binder 事实、可能外推 |
| `karaokeValue` | `withFrameNanos` 增量 | 屏幕刷新率（60~120fps） | 高频、平滑、±80ms 校准 |

### 8.2 校准逻辑评估

```kotlin
syncCounter++
if (syncCounter >= 16) {
    syncCounter = 0
    val real = currentPosition.value()
    if (abs(real - value) > 80) value = real   // 硬跳
}
```

**优点**：能纠正漂移，且 80ms 阈值避免抖动。

**潜在问题（待验证）**：
- 校准是**硬跳**（`value = real`），不是渐进 → 若 93ms 稳态滞后持续存在，会出现"每 16 帧跳一次"的**周期性顿挫**
- `MAX_FRAME_GAP_MS = 400` 丢弃大间隔增量 → 长期卡顿后 `value` **落后**，靠 80ms 校准补 → 若落后 >80ms 会跳

**这些都需要第二阶段实测数据才能定性。**

### 8.3 刷新率影响

`SYNC_EVERY_N_FRAMES = 16` 意味着校准间隔**随刷新率变化**：

| 刷新率 | 校准周期 |
| --- | --- |
| 60Hz | 267ms |
| 90Hz | 178ms |
| 120Hz | 133ms |

**高刷设备校准更频繁** → 滞后更小、但顿挫更频。这是**已知的设计取舍**，非 bug。

---

## 九、羽化与字符进度计算分析

### 9.1 权重

```kotlin
val weight = if (word.text.isBlank()) 0f else word.text.length.toFloat()
```

| 内容 | 精度 |
| --- | --- |
| 中文（等宽） | ✅ **精确**（一字一权） |
| 英文（i 窄 w 宽） | ⚠️ 近似（注释已承认） |
| 空格 | ✅ 权重 0（避免"打嗝"） |
| 标点 | ⚠️ 与字母同权（可能偏快） |

**误差性质**：**静态**。同一行的权重不随时间变化 → **不会累积** → **不是"越往后越偏"的原因**（已排除）。

### 9.2 羽化宽度

`FEATHER_WIDTH = 0.dp` → `featherPx = 0` → 硬裁剪。

**与时间轴无关**（任务书明确禁止用它修时间）。

---

## 十、根因矩阵

| 问题 | 代码证据 | 诊断数据 | 根因结论 | 需修复 |
| --- | --- | --- | --- | --- |
| **末字提前切行** | `indexAt` 只看 `timeMs`（LyricParser:98） | 数学验证：拖音场景缺口 500ms | ✅ **已证实：行切换忽略末字 endMs** | ✅ 是 |
| **整体羽化提前** | QRC 启发式 `base` 判定（QrcParser:172） | ❌ 无 | ⏳ **待验证** | 待定 |
| **整体羽化滞后** | PRECISE 平滑稳态滞后 ≈93ms | 数学推导 | 🟡 **高度怀疑** | 待验证 |
| **局部羽化错位** | YRC `cursor` 累加（YrcParser:237） | ❌ 无 | 🟡 **高度怀疑** | 待验证 |
| **不同来源不同表现** | QRC/KRC 有独立 start，YRC 靠累加 | ❌ 无 | 🟡 **高度怀疑：格式语义差异** | 待验证 |
| **时钟持续漂移** | — | — | ❌ **已排除**（±80ms 夹住） | 否 |
| **字符视觉进度误差** | 权重 = 字符数 | — | ❌ **已排除为累积原因**（静态） | 否（可优化但不影响时间同步） |

---

## 十一、诊断方案与建议采样字段

### 11.1 核心难点（已确认）

`karaokeValue` 在 `rememberKaraokeClock` 的 `produceState` **内部**，外部读不到。
`DebugScreen` `grep` 零命中，确认无法直接访问。

⚠️ **不能在 DebugScreen 重新算一个相似值冒充** —— 那会把"我们以为的时间"当成"真实的时钟"。

### 11.2 建议的低侵入方案

**在 `rememberKaraokeClock` 内部，每 N 帧把真实 `value` 写入一个可选的诊断快照。**

```kotlin
// 伪代码，第二阶段实现
@Composable
fun rememberKaraokeClock(..., diagnosticsEnabled: Boolean): State<Long> {
    // ...
    if (diagnosticsEnabled) {
        KaraokeDiagnostics.publish(value = value, atNanos = nowNanos)  // 仅开关时
    }
}
```

**关键约束**（对应任务书要求）：

| 要求 | 实现 |
| --- | --- |
| 只采集真实值 | 直接写 `value`，不重算 |
| 不建第二套时钟 | 复用现有 `withFrameNanos` |
| 不改正常行为 | 开关关闭时**零额外调用** |
| 不持续高频 StateFlow | 关闭时不 publish；开启时限流（如每 10 帧） |
| 不导致重组 | 用 `MutableStateFlow` + `DebugScreen` 单独 collect |
| 提供数据年龄 | 记录 `atNanos`，展示时算 `(now - at)/1e6` |
| 不假报实时 | 年龄 > 阈值时标"已过期" |

### 11.3 必须采集的字段（按层）

**播放层**：`track.pkg` / `raw position` / `extrapolated position` / `updateTime` / `sampleAt` / `playing` / `precisionMode` / `pollMs` / `smoothing`

**行级**：`lineIndex` / `line.timeMs` / `line.durationMs` / `lineEndDeclared = timeMs+duration` / `nextLine.timeMs` / `indexAt 使用的时间` / 是否判定结束

**字级**：`lastWord.text` / `lastWord.startMs` / `lastWord.durationMs` / `lastWord.endMs` / `curIndex` / `curProgress` / `lastWordDone` / 进度对应位置

**时钟**：`karaokeValue`（真实）/ `lastSampleAt` / `ageMs` / `running` / `lastResyncAt` / `resyncDelta` / `hadAbnormalFrame` / `hadJump`

**来源**：`sourceId` / `format` / 原始时间戳 / 解析后时间戳 / 行原始↔解析对照

**差值（必须带方向和含义）**：
| 字段 | 含义 | 正值表示 |
| --- | --- | --- |
| `karaokeMinusAdjusted` | 时钟 - 播放位置 | 时钟**超前** |
| `lastWordEndMinusNextLine` | 末字结束 - 下一行起 | **会被截断** |
| `lineEndMinusLastWordEnd` | 行声明结束 - 末字结束 | 末字**超出声明** |
| `positionMinusLastWordEnd` | 播放位置 - 末字结束 | 末字**已唱完** |

---

## 十二、推荐的最小修改范围

**按证据强度排序，第三阶段确认后再动**：

| 优先级 | 项 | 依据 | 预估改动 |
| --- | --- | --- | --- |
| **1** | 行切换考虑 `lastWord.endMs` | ✅ 已证实 | 新增纯函数 `LineBoundary`，`indexAt` 加可选边界 |
| 2 | YRC `optLong("t", 0)` 缺失保护 | 🟡 高度怀疑 | 缺失时用相邻字时长中位数兜底 |
| 3 | QRC 启发式判定加固 | 🟡 高度怀疑 | `lineDuration <= 0` 时不走启发式 |
| 4 | PRECISE 平滑滞后评估 | 🟡 高度怀疑 | 可能降低 α 或提高校准频率 |
| 5 | `SYNC_EVERY_N_FRAMES` 注释修正 | ✅ 已证实（文档） | 1 行 |
| 6 | `durationMs` 注释修正 | ✅ 已证实（文档） | 1 行 |

**明确不改**：
- `FEATHER_WIDTH`（与时间无关）
- 字符权重（静态，不累积）
- `MAX_FRAME_GAP_MS` / `RESYNC_THRESHOLD_MS`（无证据显示有问题）

---

## 十三、本阶段结论

| 项 | 状态 |
| --- | --- |
| **问题 A 根因** | ✅ **已证实**：`indexAt` 忽略 `lastWord.endMs`，拖音场景数学必然截断 |
| **问题 B 根因** | 🟡 **三个候选**（YRC 累加 / QRC 启发式 / PRECISE 平滑），均需实测数据 |
| 时钟漂移 | ❌ 已排除 |
| 视觉层累积误差 | ❌ 已排除 |
| 诊断能力 | ❌ 当前不存在（DebugScreen 读不到时钟） |

**下一步（第二阶段）**：建立诊断通道，让你在真机上看到真实数据。**在此之前不修改任何生产时间轴逻辑。**

### 还缺少的数据

1. 真实 QRC/KRC 载荷样本（统计末字超出的频率）
2. QQ 音乐 vs 酷狗 同一首歌的逐字时间戳对照
3. 三种精度模式下的 `karaokeMinusAdjusted` 分布
4. 用户主观感受与 `lastWordEndMinusNextLine` 的相关性