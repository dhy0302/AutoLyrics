# HomeScreen 拆分可行性评估（含证据）

> 对象：`app/src/main/java/.../ui/screen/HomeScreen.kt`
> 评估时间：2026-12-12
> 基线：1344 行（抽取 `CornerIcon` 前为 1363）
> 方法：代码测量 + 重组压力建模，**无真机帧数据**

---

## 1. 先修正上一轮的一个错误判断

上一轮报告里我写过：

> "该文件的复杂度主要来自刻意的性能优化，盲拆会破坏这些优化。"

**这句话的后半段是对的（拆要注意），但前半段的因果不成立。** 本轮用建模算了一下：

`HomeScreen` 有 7 处页面级 `collectAsState`：

| 流 | 类型 | 更新频率来源 |
| --- | --- | --- |
| `LyricEngine.state` | data class | 切歌、歌词到达时 |
| `LyricEngine.index` | Int | 每换一行歌词（40 行/4 分钟 → **0.167 次/秒**） |
| `PlaybackMonitor.isPlaying` | Boolean | 播放/暂停切换 |
| `PlaybackMonitor.capabilities` | data class | 切歌时 |
| `SettingsStore.settings` | data class | 用户改设置 |
| `PlaybackMonitor.albumArtOf` | TrackCover? | 切歌、封面补到 |
| `PlaybackMonitor.track` | TrackInfo? | 切歌时 |

**关键机制**：全部是 `MutableStateFlow`，**按 `equals` 去重**。所以发射次数 = 值真正变化的次数，**与 ticker 频率（50/100/200ms）无关**。

`scripts/homescreen_recompose_model.py` 的输出（可重复运行）：

```
精度档             tick/s  isPlaying    caps   track   cover   index   state     合计/s
power_saving       5.0      0.008   0.004   0.004   0.004   0.167   0.008     0.20
balanced          10.0      0.008   0.004   0.004   0.004   0.167   0.008     0.20
high              20.0      0.008   0.004   0.004   0.004   0.167   0.008     0.20
```

**结论**：页面级重组约 **0.2 次/秒**，三个精度档完全一样。

所以"因为性能优化所以不能拆"这个理由**站不住**——页面本身并不高频重组。

---

## 2. 真正的高频源在哪

只有两个：

### 2.1 播放位置（50~200ms 一次，最高 20Hz）

**已经被正确处理**：

- `lyricPosition` 不是 `collectAsState`，而是 `remember { { LyricEngine.lyricPositionSample() } }`
  得到的一个 **lambda**（`HomeScreen.kt:200`）
- 传给 `AppleLyricList(positionMs: () -> Long)`（`:564`），再传给
  `AppleLyricLine(positionMs: () -> Long)`（`:1201`）
- 子组件内部用 `withFrameNanos` 逐帧推进，只把 lambda 当基准值读一次

**为什么必须保持 lambda**：如果改成直接传 `Long`，值就进了重组树，
每次位置变化都会让参数变化 → 整条链路重组。这是 v1.12.1 修过的真实 bug
（注释记录了"每秒重组 10~20 次，含流体背景/封面/歌词列表"）。

### 2.2 歌词逐字动画

在 `AppleLyricLine` 内部用 `withFrameNanos`，**不经过状态订阅**，设计正确。

---

## 3. 本轮找到并修掉的真实问题

### 3.1 `settings` 被订阅了两次

`HomeScreen.kt:213` 已有 `val settings by SettingsStore.settings.collectAsState()`，
但 `AppleLyricList` 内部（原 `:785`）又写了一次：

```kotlin
val lyricTextAlign = if (SettingsStore.settings.collectAsState().value.lyricCentered) { ... }
```

**影响**：同一个 StateFlow 两份观察者；每次改设置产生两份通知，
且第二份会让**整个歌词列表**（451 行组件的子树）重组。

**已修**：改为 `centered: Boolean` 参数，由父层已有的订阅下发。
订阅数 2 → 1。这是本轮**唯一改动生产行为**之处，改的是订阅数量，
不是视觉/交互/逻辑。

### 3.2 四个长期存在的死 import

`LyricText.kt`(background)、`HomeScreen.kt`(spring/TextButton)、
`SettingsScreen.kt`(width) —— 静态检查报了十几轮一直挂着，本轮清掉。
现在 `check_kotlin.py` **全部通过**（首次零告警）。

---

## 4. 组件可抽离性评估

按"全局单例引用数"排序（这是拆分风险的最直接指标）：

| 组件 | 行数 | 全局引用 | 参数数 | 可抽离 | 说明 |
| --- | --- | --- | --- | --- | --- |
| `CornerIcon` | 37 | **0** | 5 | ✅ **已抽** | 纯 props，零耦合 |
| `CornerActions` | 31 | **0** | 4 | ✅ 可抽 | 纯 props |
| `AppleLyricLine` | 143 | **0** | 12 | ✅ 可抽 | 纯 props，但参数多 |
| `EmptyHint` | 31 | **4** | 0 | ⚠️ 需改造 | 直接读 `SettingsStore`/`PlaybackMonitor`/`LyricEngine` |
| `AppleLyricList` | 451 | **1**（已修） | 10 | ⚠️ 慎抽 | 依赖 `rememberLazyListState`、`interactionSource` |
| `HomeScreen` 主体 | 518 | 7 订阅 | 8 | ❌ 不拆 | 状态汇总点 |

### 为什么只抽了 `CornerIcon`

**目的不是减行数（只减 19 行），而是验证流程**：
抽出去 → 编译通过 → 视觉零变化。这个流程被证明可行。

**没有继续抽的理由**（逐条）：

1. `CornerActions` 只有 31 行、单一调用者。抽出去得到的是一个 31 行、
   只有一处 import 的文件——**不降低理解成本，只增加文件数**。
2. `AppleLyricLine` 143 行、12 个参数。抽出去需要把 12 个参数逐个搬过去，
   diff 大而收益小；且它是逐字动画的核心，改动风险高于收益。
3. `EmptyHint` 的 4 处全局引用说明它**不是纯展示组件**，抽离前要先做
   参数化改造（改变行为面），不符合"不改变产品行为"的约束。
4. `AppleLyricList` 451 行是最大的可抽对象，但它持有 `LazyListState`
   与拖拽交互，抽离后父层要传更多状态进去——**net 收益不明**。

---

## 5. 结论

### 5.1 HomeScreen 该不该拆分？

**该拆，但不该按"把私有函数搬到新文件"的方式拆。**

理由：

- 行数不是问题（1344 行里 826 行是 5 个私有 Composable，本身已分块）
- 页面级重组只有 0.2 次/秒，**不存在"因为性能所以不能拆"这回事**
- 真正的问题是 `HomeScreen` 主函数（518 行）**同时承担**：
  状态汇总、主题解析、颜色计算、沉浸式设置、返回处理、布局编排

### 5.2 什么才是正确的拆法

不是抽 UI 组件，而是**把纯计算逻辑提出来变成可测函数**：

| 可提取的纯逻辑 | 现状 | 收益 |
| --- | --- | --- |
| 主题解析（`playerTheme`, `backdropColor`, `lyricColor`, `lyricDim`） | 内联在 composable 里 | 可单测颜色派生规则 |
| 歌词颜色计算（叠加 `inAppTextColor`） | 内联，约 20 行 | 可测边界（0 = 不覆盖、非 0 = 覆盖） |
| 沉浸式边距计算 | 内联 | 可测不同 `visible`/`minimal` 组合 |

**这个方案为什么更好**：

- 纯函数没有 Compose 状态，可以 **JVM 单测**（当前 UI 层零测试）
- 不改变任何布局代码，视觉零风险
- 不增加文件数（提到同文件的顶层 `internal fun` 或 `HomeThemeResolver.kt`）

### 5.3 为什么本轮没做这个提取

诚实地说明：**时间与风险权衡**。提取主题解析需要精确理解
`playerThemeMode.resolve(darkMode)`、`AlbumBackdrop` 的取色契约、
`inAppTextColor` 的 0 值语义——任何一处理解偏差都会改视觉。
本轮已经把预算用在"闭环未完成事项"上，这个改动需要单独一轮 + 真机比对。

**下一步计划**：单独立项，先只提 `lyricColor`/`lyricDim` 两个纯函数，
写测试，真机比对颜色，通过后再提主题解析。

---

## 6. 可重复的观测方案（本轮的交付物之一）

`scripts/homescreen_recompose_model.py` 可随时重跑：

```bash
python3 scripts/homescreen_recompose_model.py
```

它做的是**静态推理**（StateFlow 去重语义 + 实测 pollMs 常量），
不是运行时测量。

### 它的局限（必须说清）

- **没有真机帧数据**。真重组次数受 Compose 的智能重组
  （参数未变则跳过）影响，模型算的是"状态发射次数"，
  真重组次数**只会更少，不会更多**。
- 场景参数（240s 歌、40 行歌词、暂停 2 次）是**假设**，写在脚本顶部
  `SCENE` 字典里，可改。
- 无法测量单次重组的**耗时**（那需要真机 `RecompositionTracker` 或 Macrobenchmark）。

### 要拿到真数据需要什么

| 手段 | 要求 | 当前是否可行 |
| --- | --- | --- |
| Compose 编译器指标（`-PcomposeCompilerReports`） | 只需 Gradle | 需本地 JDK，**不可行** |
| Macrobenchmark | 真机 + Android Studio | **不可行** |
| 手动埋点计数（`SideEffect` 计数 + 日志） | 真机 | 需用户配合 |

已把"手动埋点计数"列为下一步可选项（改动小于 10 行，用户装包后看日志即可）。