# 第十一 / 十二轮：回归验证报告

> **基线：`56c9699`（v1.19.144 / build222）**
> **起点：`a08c5e9`（v1.19.120 / build198）**
> 本报告只记录**已验证**的结论，不含推测。

---

## 一、验证范围

| 项 | 结果 |
| --- | --- |
| Kotlin 静态自查（115 文件） | ✅ 全部通过 |
| 版本一致性（gradle / CHANGELOG / 3 份文档） | ✅ 通过 |
| i18n 完整性（1053 处中文字面量） | ✅ 全部接入 `tr()` |
| 字节体检（22 个改动文件） | ✅ NUL=0 / REPL=0 / CRLF=0 |
| JVM 单元测试 | ✅ **454**（通过 450 / 跳过 4 / 失败 0） |
| Instrumentation 测试 | ✅ **49**（实际执行 49 / 通过 49） |
| APK 双产物 | ✅ debug 19.3MB / release 2.41MB |

---

## 二、测试数量变化

| 提交 | JVM 总数 |
| --- | --- |
| `a08c5e9`（本轮起点） | 387 |
| `94a7a8f`（任务六第二批） | 450 |
| `56c9699`（最终） | **454** |

**净增 67 项**，全部来自本轮的诊断通道、时间轴修复、任务六拆分。

---

## 三、生产代码改动清单

### 3.1 新增文件（6 个）

| 文件 | 行数 | 职责 |
| --- | --- | --- |
| `lyric/KaraokeDiagnostics.kt` | 820 | 诊断快照 + `KaraokeProbe` 接口 + 行结算 |
| `lyric/KaraokeTimelineRecorder.kt` | 258 | 整首歌滚动记录（行结算 + 异常事件） |
| `lyric/LyricQuality.kt` | 108 | 歌词质量判定（占位 / 降级 / 缓存准入） |
| `media/PositionEstimator.kt` | 67 | 播放位置外推（时间源参数化） |
| `media/CoverFingerprint.kt` | 88 | 封面 6×6 采样指纹 |
| `media/TransportActions.kt` | 55 | 传输能力位判定 |

### 3.2 修改的关键逻辑

| 文件 | 改动 | 行为变化 |
| --- | --- | --- |
| `ui/components/KaraokeClock.kt` | 时间源统一 + 诊断上报 | **有**（见 §4） |
| `media/PlaybackMonitor.kt` | 实测平滑滞后 + A/B 开关 + 原始位置 | **有**（仅开关开启时） |
| `ui/overlay/OverlayWindow.kt` | 拖动时落盘位置 | **有**（修复 bug） |
| `ui/overlay/OverlayController.kt` | 注入 `onYChanged` | 同上 |
| `lyric/LyricEngine.kt` | 整行歌词行切换记录 | 无（诊断开启才有） |
| `lyric/LyricQuality.kt` | `Instrumental` 大小写 | **有**（修复漏判） |
| `ui/screen/SettingsPages.kt` | A/B 开关 UI | **有**（新增设置项） |
| `ui/screen/DebugScreen.kt` | 诊断面板 + 记录区 + 滚动修复 | **有**（仅调试页） |

---

## 四、唯一的行为变化：`KaraokeClock` 首帧

**改前**：
```kotlin
var lastFrameAt = System.nanoTime()
...
val deltaMs = (nowNanos - lastFrameAt) / 1_000_000L   // 首帧 ≈ 16ms
value += deltaMs
```

**改后**：
```kotlin
var hasFrameBaseline = false
...
val deltaMs = if (!hasFrameBaseline) 0L else (nowNanos - lastFrameAt) / 1_000_000L
```

**判定：改后更正确。**

`initialValue = startPosition` 已经是"现在"的采样值。首帧再加一个 delta 是**重复计算** —— 时钟会在启动瞬间凭空多出一帧的时长（约 16ms）。

**影响量级**：正偏移从 ~16ms 降到 0ms。肉眼不可辨，但方向是对的。

**这是本轮唯一改变生产行为的时钟改动**，其余均为诊断或独立开关。

---

## 五、回归中发现的三个真实缺陷

### 5.1 `Instrumental` 从未被识别（v1.19.140）

```kotlin
txt.contains("instrumental")     // 小写
```

各源实际写 `Instrumental` / `INSTRUMENTAL` —— **一个都不命中**，于是「纯音乐」占位被当成真歌词缓存 **30 天**。

**为什么长期没被发现**：中文标记（"暂无歌词"/"纯音乐"）没有大小写概念，一直正常。只有英文这条静默失效。

### 5.2 诊断开关没有真的省下开销（v1.19.143）

两处**在检查开关之前就把字符串拼好了**：

```kotlin
KaraokeTimelineRecorder.add(
    detail = "line=$newIndex ... text='${line.text.take(12)}' ..."   // ← 先求值
)
// add() 第一行才判 _recording
```

记录关闭时，每次换行仍做一次字符串拼接 + 分配。

**更隐蔽的一处**：诊断面板开关与记录器开关是**两个独立开关**。面板开、记录关时，行结算仍完整执行（算 fill、格式化、再丢弃）。

**修复时踩到的坑**：不能把整个 `if (idx != lastLineIndex)` 挂在开关下 —— 否则记录关闭期间基线停在旧值，重新开启时会把"很久以前那一行"当成刚切走结算一条假数据。**拆成两层**：基线始终维护，只有 `add()` 受控。

### 5.3 `worst frame gap=0ms` 自相矛盾（v1.19.137）

真机日志出现 `ABNORMAL_FRAME|120886|0|worst frame gap=0ms` —— 既然触发"间隔 > 400ms"，就不可能是 0。

**根因**：`lastFrameAt` 初始化用 `System.nanoTime()`，循环里用 `nowNanos`（Compose 帧时钟）。首帧 delta 可能为**负**：

- 负值不满足 `deltaMs in 0..400` → 走异常分支 → `sawAbnormal = true`
- 但 `deltaMs > worstGap` 也不成立（负数 < 0）→ `worstGap` 停在 0

**这不是掉帧，是两个时钟对不上。** 已用 `hasFrameBaseline` 标志修正。

---

## 六、已排除的怀疑（有数据支持）

| 怀疑 | 结论 | 证据 |
| --- | --- | --- |
| 时钟持续漂移 | ❌ **排除** | 四首歌所有 `CLOCK_JUMP` 在 81~100ms，即"一漂过 80ms 阈值就被纠正" |
| 字时间戳累加误差 | ❌ **排除** | 四份样本中每字 `start` 精确等于前字 `start+duration`，累计间隙 0ms |
| 解析器丢行尾 | ❌ **排除** | `末字结束 − 行声明结束` 在 0~9ms（四首歌一致） |
| 平滑在任何档位都生效 | ❌ **排除** | STANDARD 实测 `smoothingLag=0ms`，只有 PRECISE 有 |
| 字符长度权重造成累积误差 | ❌ **排除** | 权重是 `remember(words)` 静态值，不随时间变化 |

---

## 七、未解决项（明确标注）

### 7.1 末字截断：已定位，**决定不改**

| 项 | 状态 |
| --- | --- |
| 根因（`indexAt` 只看 `nextLine.timeMs`） | ✅ 源码证实 |
| 实际发生率 | ✅ 10.7%（28 行中 3 行） |
| 触发条件 | ✅ 上游末字拖音 291~300ms |
| 分布 | ✅ **全部集中在同一首歌**，其余三首 0 次 |
| 是否修复 | ❌ **用户决定不改** —— 判定为上游数据特征，非系统性缺陷 |

### 7.2 `ABNORMAL_FRAME` 的严重性：**未验证**

真机测到一首歌 58 次、其他歌 0~1 次。

**已修的**：记录里现在带 `worstFrameGapMs` 真实数值（之前误报 0）。

**仍未确认的**：那 58 次是"410ms 偶发跳帧"还是"长时间冻结"。两者对逐字进度的影响差两个数量级。

**需要**：一次新版采集。

### 7.3 新版诊断字段：**未验证**

以下在本轮加入但尚未在真机验证：

| 字段 | 用途 |
| --- | --- |
| `lastWordFill=??%` | 末字画到几成（修正了"永远报 0%"的 bug） |
| `PLAIN_LINE` | 整行歌词行数（之前完全看不到） |
| `lagAvg` / `lagRange` | 慢是稳定偏移还是波动 |
| `measuredSmoothLagMs` | 实测补偿量（应接近 93ms @PRECISE） |

### 7.4 任务六未完成的部分

`MediaSessionWatcher`（1636 行）/ `LyricRepository`（1333 行）**未做深度拆分**。

**理由（已评估）**：剩余候选（`refreshWith` / `startInternal` / `toSnapshot`）都涉及协程换代、锁、Binder 生命周期。当前正确性**依赖"同处一个对象、共用一把锁"** —— 拆成类会引入跨类状态同步，风险高于收益。

---

## 八、验证分级（严格区分）

| 项 | 自动化测试 | 代码审计 | 真机验证 |
| --- | --- | --- | --- |
| 位置外推边界 | ✅ 10 项（含 240 组等价性） | ✅ | — |
| 封面指纹 | ✅ 18 项 | ✅ | — |
| 传输能力位 | ✅ 含在同文件 | ✅ | — |
| 歌词质量判定 | ✅ 17 项 | ✅ | — |
| 平滑滞后算法 | ✅ 8 项 + 常量同步 | ✅ | ⏳ 补偿量真机未读数 |
| 诊断快照语义 | ✅ 30 项 | ✅ | ⏳ 部分字段未采 |
| 记录器 | ✅ 23 项 | ✅ | ⏳ `PLAIN_LINE` 未采 |
| 时间轴（末字） | — | ✅ | ✅ 四首歌数据 |
| 悬浮窗位置 | — | ✅ | ✅ 用户确认已修复 |
| A/B 开关 | — | ✅ | ✅ 用户确认"没啥问题了" |

---

## 九、结论

**可以宣称**：

- 静态检查、版本一致性、i18n、字节体检全部通过
- 454 + 49 项测试全绿
- 三个真实缺陷已修（`Instrumental` 漏判、诊断开关无效、`worst gap=0`）
- 末字截断的根因与发生率已用真实数据定量
- 悬浮窗位置丢失已修复并经用户确认

**不能宣称**：

- 不能说"逐字同步已完全准确" —— 上游末字拖音 291~300ms 的问题**仍在**（用户决定不改）
- 不能说"`ABNORMAL_FRAME` 已解决" —— 只修了记录方式，实际影响未验证
- 不能说"任务六已完成" —— 深度拆分按风险评估**主动放弃**