# HIG 交互改造 · 实施记录（v1.21.0）

> 基线：`92b382c`
> 本轮实施范围：触觉反馈（含开关）、转场方案 B、§4.2 返回来源修正
> **未实施**：§1.1 / §1.2 命中区、§3 空态重构、§5 一致性与控件、§8.2 调试页折叠
> 说明：§6 的转场改造在原规划里分 A / B 两步，本轮按用户要求**直接上 B**。

---

## 一、改了什么

| 文件 | 改动 |
| --- | --- |
| `ui/theme/StyleTokens.kt` | 新增 `pageSpring` / `pageSpringOffset` / `pageFadeSpring`；标注 `styleSpringOffset` / `m3eSpringOffset` 已无调用点 |
| `ui/ShellTransitionHost.kt` | 转场改为临界阻尼 + iOS 式双层位移；兜底子动画与真实动画同源；移除风格分派 |
| `ui/UiHaptics.kt` | **新增**。`rememberUiHaptics()` 作为触觉唯一入口 |
| `util/SettingsStore.kt` | 新增 `uiHapticsEnabled`（默认 `false`），含读 / 写 / 键 |
| `ui/screen/AppearanceSubPages.kt` | 「显示与交互 → 系统交互」新增「点击触觉反馈」开关 |
| `ui/screen/SettingComponents.kt` | `SwitchRow` / `OptionGroup` / `SliderRow` 接入触觉 |
| `ui/overlay/OverlayContent.kt` | 悬浮窗 `ToolButton` / 「逐字」按钮接入触觉 |
| `ui/MainActivity.kt` | §4.2：`from = APPEARANCE` → `from = t.page` |
| `androidTest/.../ShellTransitionHostTest.kt` | 4 处时间推进量随新弹簧收小 |

生产代码 8 个文件（1 新增），测试 1 个文件。

---

## 二、转场：为什么这么改

### 改前（用户反馈「弹簧来回弹」）

```kotlin
slideInHorizontally(m3eSpringOffset()) { it / 4 } + fadeIn(m3eSpring())
slideOutHorizontally(m3eSpringOffset()) { it }    + fadeOut(m3eSpring())
```

三处叠加导致观感问题：

1. **阻尼 0.8 / 0.75 → 2%~4% 过冲**：整页落点反向越界再弹回
2. **透明度复用位移弹簧**：alpha 被 clamp，淡出尾部截断
3. **新页 1/4 屏、旧页整屏、时长相同**：旧页速度是新页 4 倍

### 改后

```kotlin
slideInHorizontally(pageSpringOffset()) { it }           + fadeIn(pageFadeSpring())
slideOutHorizontally(pageSpringOffset()) { -(it * 3) / 10 } + fadeOut(pageFadeSpring())
```

| 参数 | 值 | 依据 |
| --- | --- | --- |
| 位移阻尼 / 刚度 | `1f` / `700` | 与 M3 **Standard** `defaultSpatial` 同档；临界阻尼数学上不过冲 |
| 位移 settle | ≈ 300ms | 与 iOS `UINavigationController` 的 0.35s 同量级 |
| 透明度阻尼 / 刚度 | `1f` / `1600` | M3 `default-effects`，官方 settle ≈ 212ms |
| 新页位移 | 整屏宽 `it` | iOS push：上层整屏进 |
| 旧页位移 | 反向 `-30%` | iOS 视差退场 |

### 关键安全论证：旧页只退 30% 不会复活串页

交互隔离与位移量**正交**，由两个独立机制保证：

1. 屏蔽层跟随 `transition.isRunning` —— 转场期间吞掉全部指针与语义事件
2. 转场结束 `AnimatedContent` 把旧 content **移出组合树**，节点销毁

v1.19.84 的串页根因是「旧页仍在组合树里且无屏蔽」，不是「位移不够」。
当时改成全宽退出只是保守保险。详见 `docs/NAV_TRANSITION_REPORT.md` 第二节。

### 必须同源的一处（容易漏）

`ShellTransitionHost` 里有一条**占位子动画**，它的唯一职责是让
`transition.isRunning` 有意义（屏蔽层判据）。它必须与真实转场用**同一条弹簧**：

- 留在 `0.8/380`（≈436ms）而真实转场是 ≈344ms → 屏蔽层多锁 92ms
- 反过来更糟 → 漏屏蔽 → 串页复活

已改为同一个 `StyleTokens.pageSpring()`。

---

## 三、触觉：设计与取舍

### 开关位置

放在 **设置 → 外观 → 显示与交互 → 系统交互**，与「预测性返回手势」同组。

理由：该组回答"App 怎么跟系统/硬件打交道"，震动属于硬件反馈。
「实验室」里的音乐触感是**跟音乐节奏走**的另一套，语义上不该混。

⚠️ 该组原本整体包在 `SDK >= TIRAMISU` 条件里（返回手势需要 33+）。
触觉 API 从 26 就有，所以改为**卡片内逐项判断**，否则低版本用户看不到这个开关。

### 触发范围（有意收窄到 4 处）

| 位置 | 时机 |
| --- | --- |
| `SwitchRow` | 整行点击 **或** 右侧 Switch 本体 |
| `OptionGroup` | 选中**非当前项**时 |
| `SliderRow` | 跨过一个档位时（非每帧） |
| 悬浮窗 `ToolButton` / 「逐字」 | 点击 |

**不覆盖**：滚动、页面转场、逐字歌词推进 —— 要么高频，要么已有视觉反馈。

### 三个容易做错的点

**① `SwitchRow` 的 Switch 是独立命中区**

它有自己的 `onCheckedChange`，事件**不冒泡**到外层 `clickable`。
所以外层和 Switch 内部都要震，否则「点文字行会震、点开关本体不震」。
不会重复震：两者命中区互斥。

**② 滑条不能每次 `onValueChange` 都震**

一次拖动触发几十上百次回调，每次都震会让手指一路麻，
且无法从中判断"移动了几档"。改为**只在档位编号变化时**震 ——
震动次数等于实际拖过的档数，触觉成了刻度信息。
`steps = 0` 的连续滑条按 5% 量程归一。

**③ `LocalHapticFeedback` 在悬浮窗里可用**

悬浮窗是 `ComposeView` 挂在 `WindowManager` 上、脱离 Activity。
已确认这不影响：该 CompositionLocal 由 Compose 平台根层提供，
不依赖 Activity（悬浮窗里已在用同类的 `LocalDensity`、`MaterialTheme`）。
且 `performHapticFeedback` 本身在无振动硬件/系统关闭时只是静默不执行，不抛异常。

### 类型选择

用 `HapticFeedbackType.TextHandleMove`：

- 最轻的一档，语义是"光标移动"，不会被误解成"长按触发"
- `ToggleOn` / `ToggleOff` 是 **API 34** 才有的常量，`minSdk = 26` 用不了

---

## 四、§4.2 返回来源修正

```kotlin
// 改前
onOpenPage = { nav.openSettings(it, from = SettingsPage.APPEARANCE) }
// 改后
onOpenPage = { nav.openSettings(it, from = t.page) }
```

`NavState.openSettings(page, from = subPage)` 的默认值本来就是"当前子页"，
硬编码反而破坏了语义。

| 路径 | 改前返回 | 改后返回 |
| --- | --- | --- |
| 外观 → 主题与配色 | 外观 ✓ | 外观 ✓ |
| 外观 → 文字与语言 | 外观 ✓ | 外观 ✓ |
| 外观 → 显示与交互 | 外观 ✓ | 外观 ✓ |
| **显示与交互 → 歌词页** | **外观 ❌（跳层）** | **显示与交互 ✓** |
| **显示与交互 → 桌面悬浮窗** | **外观 ❌（跳层）** | **显示与交互 ✓** |

**只修错的那两条路径**，其余行为完全不变（因为那几处 `t.page` 恰好就是 APPEARANCE）。

⚠️ 不要写成 `from = null` —— 那表示"来源是一级目录"，会让所有二级页
返回时直接跳回设置首页。

---

## 五、测试影响（重要）

弹簧 settle 从 ≈436ms 缩到 ≈344ms，测试里"推进 N 毫秒后断言仍在转场中"
的余量必须同步收小，否则会在不同 ROM 的帧时钟下假失败。

| 用例 | 原推进 | 改为 | 余量 |
| --- | --- | --- | --- |
| `clickDuringTransition_doesNotReachOldPage` | 250 | **120** | 224ms |
| `miuixStyle_blocksClicksDuringTransition` | 250 | **120** | 224ms |
| `semanticsClickDuringTransition_isBlocked` | 250 | **120** | 224ms |
| `clicksDuringTransition_notReplayedLater` | 步进 50 | **步进 40** | 最紧一次 144ms |
| `reverseTransition_alsoBlocks` | 150 | 150（不变） | 194ms |

另：两条 `miuixStyle_*` 用例的**性质变了** —— 两种风格已共用同一套弹簧，
它们不再验证"MIUIX 弹簧更久也能覆盖"，而是验证**风格设置不影响交互锁正确性**。
仍然值得保留（保证 MIUIX 下界面可用且不串页）。

---

## 六、⚠️ 本轮无法编译验证

**本机没有 JDK、也没有 Android SDK**（`local.properties` 里的 sdk.dir 指向的目录不存在）。
所以：

- 没有执行 `./gradlew compileDebugKotlin`
- 没有执行任何 JVM / instrumentation 测试

已完成的**静态**校验：

| 检查 | 结果 |
| --- | --- |
| `python scripts/check_i18n.py` | ✓ 1059 处中文全部接入 tr() |
| `python scripts/check_version.py` | ✓ 版本一致性通过 |
| 括号/花括号平衡（剔除注释与字符串后） | ✓ 5 个主要改动文件全部平衡 |
| 新增字段读 / 写 / UI 三处齐全 | ✓ |
| 弹簧函数全部调用点已更新 | ✓ 无遗留旧调用 |
| `SettingsStore` diff | ✓ 纯新增，无误删（过程中曾误删 `lyricCentered` 一行，已修回并核对） |

**必须由 CI 或本地构建验证的**：

1. `./gradlew compileDebugKotlin` —— 类型与 Compose 编译器检查
2. `./gradlew test` —— JVM 测试
3. `./gradlew connectedAndroidTest` —— 尤其是 `ShellTransitionHostTest` 的 9 项

**风险点（我无法在本机排除的）**：

- `MiuixSwitch` 的 `onCheckedChange` 签名是否确为 `(Boolean) -> Unit`
  （原代码直接传函数引用可编译，推断应该是；但包一层 lambda 后需重新确认）
- `sheet`/`fadeIn` 等泛型组合在 `togetherWith` 下的类型推断
- 新版 Compose 编译器对 `remember(haptics, enabled)` 中 lambda 的稳定性判断

---

## 七、建议的验收顺序

**先本地构建，再真机，最后才推送。**

1. `./gradlew compileDebugKotlin` —— 若红了，优先看 `MiuixSwitch` 那处
2. `./gradlew test`
3. `./gradlew connectedAndroidTest`（`ShellTransitionHostTest` 9 项必须全绿）
4. 真机：

| 项 | 预期 |
| --- | --- |
| 歌词页 → 设置 → 返回 | **无回弹**，落点干净，返回后立即可点 |
| 设置 → 显示与交互 → 歌词页 → 返回 | 回到**显示与交互**（不是外观） |
| 设置 → 显示与交互 → 桌面悬浮窗 → 返回 | 回到**显示与交互** |
| 转场中快速连点右下角两个圆钮 | 不串页 |
| 预测性返回手势跟手拖动 | 跟手平移正常，无跳变 |
| 设置 → 显示与交互 | 看到「点击触觉反馈」开关，默认**关** |
| 打开开关后切开关 / 选选项 / 拖滑块 / 点悬浮窗按钮 | 有轻震 |
| 关掉开关后重复上述 | **完全不震** |
| 拖动滑条 | 只在跨档时震，不是一路麻 |
| 点右侧 Switch 本体（不点文字行） | 也震（两条路径一致） |
| 「实验室 → 音乐触感」 | 不受影响，仍是独立功能 |
| M3E 与 MIUIX 两种风格 | 转场观感一致（有意），按压缩放仍各自不同 |
| 开发者选项动画缩放 10x 慢放 | 落点**无反向越界** |
| Android 12 及以下设备 | 「系统交互」组里只有触觉开关，**无**返回手势项 |

5. 若第 4 步观察转场仍不够理想，再评估调整 `stiffness`（**damping 必须保持 1f**）。