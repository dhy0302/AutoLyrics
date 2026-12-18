# 参考 Apple HIG 的交互改造清单（只列不改）

> 基线：`92b382c`（v1.19.147 之后）
> 生成方式：逐文件读主歌词页、设置页/二级页、悬浮窗、取色盘、导航与转场、主题与通用组件
> 原则：**只列不影响功能的改动**——不动歌词时间轴、匹配/缓存/状态机、导航栈语义、窗口 flags 逻辑、预测返回与转场锁。
> 状态：**全部未实施**。
> 与旧清单关系：`UI_INTERACTION_CHANGE_LIST.md` 是"按风险列"，本清单是"按 Apple HIG 章节列"，重复项已标注旧编号。

---

## 0. 边界：为什么有些 HIG 条目不能照搬

这是 Android App，HIG 里有几类内容**只适用于 iOS**，直接照搬会破坏功能或平台惯例，因此**不列入改造**：

| HIG 条目 | 本项目的处理 |
| --- | --- |
| iOS 左上角返回按钮 / 导航栏 | 已有 `SettingsSubBar`（手写轻量返回栏）+ 系统返回键 + 预测返回，语义一致 |
| 全屏模态 present / 卡片模态 | 已有覆盖式页面栈（`AnimatedContent` + 转场交互锁），换成模态要重写导航 |
| SF Symbols / iOS 圆角与毛玻璃 | 图标用 `R.drawable.*`，形状用 SaltUI token（12dp 卡片 / 20dp 弹窗） |
| Home Indicator / 安全区 | 用 `statusBarsPadding` / `navigationBarsPadding`，已覆盖 |
| 3D Touch / 强制按压 | Android 无对应能力 |

苹果的 **44×44pt 最小点击区**在 Android 落地为 **48dp**（Material 无障碍下限）。下面涉及命中区的条目统一按 48dp 计。

---

## 1. 触控目标（HIG: 44pt minimum tap target）

### 1.1 悬浮窗工具栏按钮命中区过小 ⭐ 最值得先做 〔旧 #1〕

**位置**：`ui/overlay/OverlayContent.kt` · `ToolButton` 664-676 行、`CloseButton` 680-690 行、「逐字」按钮 640-649 行

**现状**：
```kotlin
Modifier.widthIn(min = 28.dp).clickable { ... }.padding(horizontal = 4.dp, vertical = 2.dp)
```
- `ToolButton` 实际命中区约 **28dp × 16dp**
- 关闭叉 `✕` 只有文字本身 + `padding(start=10dp)`，约 12dp × 14dp
- 「逐字」按钮同上

**HIG 依据**：*44pt minimum tap target*——手指点击需要足够容错，尤其在边缘与可拖动窗口上。

**建议**：给三者加 `.sizeIn(minWidth = 48.dp, minHeight = 48.dp)` 的透明命中区，视觉字号不变。

**功能影响**：无（只改命中区）。**注意**：`OverlayWindow` 里有按工具栏宽度推算窗口高度的注释（约 762 行），改完要同步核对。

**风险**：低。

---

### 1.2 全局小按钮命中区低于 48dp

**位置**（实测尺寸）：
- `ui/MainActivity.kt:846` `SettingsSubBar` 返回按钮 `.size(36.dp)`
- `ui/screen/SettingsScreen.kt:329` `ThemeToggleButton` `.size(36.dp)`
- `ui/screen/SettingComponents.kt:590` `ColorDot` `.size(28.dp)`
- `ui/components/ColorWheel.kt` 内按钮 `.size(24.dp)`
- `ui/screen/AboutPage.kt:约 34dp` 入口图标
- `ui/components/CornerIcon.kt:65` `.size(44.dp)`（已接近，可不动）

**HIG 依据**：同上。

**建议**：给这些按钮加透明命中区到 48dp，视觉尺寸不变。`ColorDot` 的间距是 10dp，扩命中区后要检查是否重叠——必要时把间距一起调到 12dp。

**功能影响**：无（只改命中区）。**风险**：低。

---

## 2. 反馈（HIG: Feedback / Haptics）

### 2.1 UI 点击零触觉反馈 〔旧 #3，需用户确认〕

**位置**：全 `ui/` 目录 grep 确认零处 `performHapticFeedback` / `LocalHapticFeedback`。

**现状**：切开关、点导航行、点悬浮窗按钮，都没有任何震动确认。

**HIG 依据**：*Feedback*——操作要有即时、轻量的确认；触觉适合"看屏幕之外"的确认场景。

**建议**：在 `SwitchRow` / `NavigationRow` / `ToolButton` 加 `HapticFeedbackType.TextHandleMove` 级轻量反馈。**注意**：项目已有「音乐触感」（`MusicHapticsPage`，跟音乐节奏输出），这套是 UI 点击反馈，是两回事，别复用、别混淆。

**功能影响**：无（不改数据流）。**风险**：低，但**先问用户要不要震动**——有些人反感任何震动。

---

### 2.2 开关状态确认

**位置**：`ui/screen/SettingComponents.kt` · `SwitchRow` 用 `pressScale` + `indication = null`。

**现状**：整行可点，按压有缩放，但开关本身的视觉反馈由 `Switch` 组件承担。

**HIG 依据**：*Visibility of state*——选中态要一眼可辨。

**建议**：**保持现状**，不额外加动画。理由：`Switch` 自带状态过渡，叠加按压缩放已足够；再叠反馈会和 `indication = null` 的设计意图冲突。

**功能影响**：无。**风险**：无（建议不动）。

---

## 3. 状态可见 / 空态 / 错误（HIG: Visibility of system status）

### 3.1 加载态只有一行文字

**位置**：`HomeScreen.kt:1372` EmptyHint、`OverlayContent.kt:353` LOADING 分支。

**现状**：`正在获取歌词…` 纯文字，无活动指示。

**HIG 依据**：*Show progress for loading*——等待超过约 1 秒要给出"正在进行"的可视反馈，纯文字容易被当成卡死。

**建议**：文字前加小型 `CircularProgressIndicator`（歌词页用主题色，悬浮窗用 textColor），或至少三点省略动画。**不动取词逻辑**。

**功能影响**：无（纯 UI）。**风险**：低。悬浮窗那处要确认不会撑高窗口。

---

### 3.2 空态无行动引导 〔旧 #4〕

**位置**：`HomeScreen.kt:1362-1389` `EmptyHint`。

**现状**：没取到歌词时只有一句提示，`打开播放器放一首歌试试` 等。

**HIG 依据**：*Empty states should educate and offer a next step*。

**建议**：空态给一个可点的「手动搜索歌词」入口，复用现有导航跳歌词源页（DebugScreen 的搜索），并说明"自动取词失败时可手动指定"。

**功能影响**：无（复用已有导航）。**风险**：低。

---

### 3.3 错误态没有恢复动作

**位置**：`HomeScreen.kt:1374` `取词出错，去「歌词源」页看回退日志`。

**现状**：告诉用户出错了，但恢复动作要自己猜（顶部「重取」在空态可见但不在提示里）。

**HIG 依据**：*Recover from errors*——错误信息要附带可操作的下一步。

**建议**：错误态文案区加一枚「重试」按钮，直接调 `LyricEngine.refresh(force = true)`（与顶部重取同一入口，无新逻辑）。

**功能影响**：无（复用已有入口）。**风险**：低。

---

### 3.4 悬浮窗锁定后无可见解锁提示 〔旧 #6〕

**位置**：`OverlayContent.kt:92-96`、工具栏 `onToggleLock`。

**现状**：锁定后标题栏、工具栏、关闭叉全隐藏，窗口转为点击穿透；注释写着"解锁回设置页「显示 → 锁定位置」"，但界面上没有任何提示。

**HIG 依据**：*User control*——用户要能看出当前状态并找到退出路径。

**建议**：点「锁定」后短暂 toast 提示"已锁定，解锁请到 设置 → 显示与交互 → 锁定位置"；或给「锁定」按钮加选中态字重/描边（与「逐字」按钮的做法一致，用字重不用颜色，注释里已有先例）。

**功能影响**：无（toast / 视觉状态，不改窗口 flags 逻辑）。**风险**：低—中（涉及悬浮窗状态呈现同步，要实测锁定/解锁两态）。

---

## 4. 导航与层级（HIG: Navigation / Hierarchy）

### 4.1 设置分类副标题加关键词 〔旧 #2-B〕

**位置**：`ui/screen/SettingsScreen.kt:54-205` `SettingsPage` enum 的 `summaryZh/summaryEn/summaryZhTw`。

**现状**：13 个分类平铺，找「时间精度」要点进「取词引擎」才知道在里面。

**HIG 依据**：*Hierarchy*——导航标签要能预告内容，减少试错。

**建议**：给相关分类的 summary 补关键词（如「取词引擎」副标题加"时间精度 / 偏移 / 平滑 / 缓存"）。**三语都要补**，`check_i18n.py` 会检查。

**功能影响**：无（文案数据）。**风险**：极低。

> 旧 #2-A「设置搜索框」这次**不推荐**：HIG 更强调层级清晰，13 项的两级目录加关键词已够；真搜索要处理状态/跳转/键盘，改动面大且不属于"不影响功能"的最小改动。

---

### 4.2 二级页返回来源硬编码 〔旧 #5〕

**位置**：`ui/MainActivity.kt:651` `onOpenPage = { nav.openSettings(it, from = SettingsPage.APPEARANCE) }`。

**现状**：从任意二级页跳到别处，`from` 都写成 `APPEARANCE`。`NavState` 已有 `subPageOrigin` 和正确的 `back()` 逻辑，但传入值不对。

**HIG 依据**：*Navigate predictably*——返回应回到用户来的地方。

**建议**：把写死的 `APPEARANCE` 换成当前实际子页。**注意**：这会改变返回落点，属导航语义，严格说超出"不影响功能"边界——列在这里供你决定，如果要求绝对零行为变化就**不做**。

**功能影响**：有（改返回落点）。**风险**：中，需实测各路径。

---

### 4.3 覆盖页转场与返回手势——符合规范，不动 〔旧 #9〕

**位置**：`ui/MainActivity.kt:434-503`、`ui/ShellTransitionHost.kt`。

**现状**：预测性返回有跟手进度、交互锁、换代检查、testTag；转场用弹簧推入。

**HIG 依据**：*Directional, coherent motion*——转场方向与层级一致。

**建议**：**不动**。这是多次踩坑后稳定的部分。

**功能影响**：无。**风险**：高（不建议动）。

---

## 5. 一致性与标准控件（HIG: Consistency / Use platform conventions）

### 5.1 Chevron 用字符 "›" 而非图标

**位置**：`ui/screen/SettingComponents.kt:332-336` `NavigationRow`。

**现状**：```kotlin Text(text = "›", fontSize = 20.sp)```

**问题**：字符宽度随字体/字号变化，切自定义字体或系统字号缩放时会漂移；HIG/Material 都建议用标准矢量图标。

**建议**：换成 `Icon(painterResource(...))` 或 Material 的 chevron，尺寸固定 16-20dp。若无现成资源，用 `Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight)` 需加 material-icons-extended 依赖——**优先用现有 drawable**，避免加依赖。

**功能影响**：无（纯视觉）。**风险**：低。

---

### 5.2 状态只用字重表达

**位置**：`OverlayContent.kt:640-649`「逐字」按钮：`fontWeight = if (wordByWord) Bold else Normal` + 颜色 alpha 0.5。

**现状**：开启态靠 Bold + 全不透明，关闭态靠 Normal + 半透明。

**HIG 依据**：*Don't rely on color alone to convey state*——状态要有非颜色线索（字重算一个，但在小字号 12sp 下 Bold/Normal 区分度有限）。

**建议**：叠加一个常驻的小指示（如下划线或选中描边），视觉字号不变。透明背景下尤其需要（该处注释已明确不能用低 alpha 表达"关"）。

**功能影响**：无。**风险**：低。

---

### 5.3 硬编码字号低于可读下限

**位置**：
- `ColorWheel.kt` `Text(label, fontSize = 9.sp)`
- `OverlayContent.kt:403` 来源标签 `fontSize = 9.sp`
- `OverlayContent.kt:342` 标题行 `fontSize = 10.sp`
- `HomeScreen.kt:532` 来源标签 `fontSize = 10.sp`

**HIG 依据**：*Body text should remain legible*——辅助文字也不宜长期低于 11sp。

**建议**：提到 11sp，并复核悬浮窗总高（工具栏有固定高度预留常量，字号变化要同步核对）。

**功能影响**：无（纯视觉）。**风险**：低—中（悬浮窗高度联动）。

---

### 5.4 空态文案漏三语

**位置**：`HomeScreen.kt:1377` `else -> "打开播放器放一首歌试试"`——**唯一一处没走 `tr()` 的提示文案**。

**问题**：英文/繁体界面下仍显示简体，违反一致性。

**建议**：改为 `tr("打开播放器放一首歌试试", "Open a player and play a song to begin", "開啟播放器並播放一首歌曲即可開始")`。

**功能影响**：无（文案补齐）。**风险**：极低。

---

## 6. 排版与可读性（HIG: Typography / Dynamic Type）

### 6.1 系统字号缩放（Dynamic Type）

**现状**：项目用自己的字号设置（`inAppFontSizeSp` / `fontSizeSp`），全项目大量 `fontSize = N.sp` 硬编码，`Theme.kt` 的 Typography 也写死 sp。

**HIG 依据**：*Support Dynamic Type*——文本应随系统字号偏好缩放。

**建议**：**这次不做独立开关**。理由：歌词对齐常量（`ACTIVE_FONT_SCALE`、`LINE_HEIGHT_RATIO`、`LINE_PADDING_TOTAL_DP`）和悬浮窗窗口高度推算都依赖固定字号，接入系统缩放会牵动这些常量，超"不影响功能"边界。若以后要做，需单独一个专项。

**功能影响**：会改变布局。**风险**：高（建议不动）。

---

## 7. 动效与无障碍（HIG: Motion / Reduce Motion / Accessibility）

### 7.1 "减少动态效果"未跟随系统

**位置**：`ui/theme/StyleTokens.kt`、`ShellTransitionHost.kt`、`HomeScreen.kt` 的 `FluidBackdrop`、`SettingComponents.kt` 的 `staggerIn`。

**现状**：有弹簧转场、错峰入场、按压缩放、流体背景动画，但没看到读取系统"减少动态效果"设置的逻辑。

**HIG 依据**：*Respect Reduce Motion*——用户开启减少动态后，应用应减弱/关闭非必要动画（前庭敏感用户）。

**建议**：加一个 CompositionLocal 读系统动画时长比例（`Settings.Global.ANIMATION_DURATION_SCALE`），为 0 时把 `staggerIn` / 弹簧转场 / 流体动画降级为淡入或直接切换。**不动歌词逐字动画**——那是功能反馈，不是装饰。

**功能影响**：无（只改装饰性动效）。**风险**：中（涉及转场，要实测各风格）。

---

### 7.2 文本按钮缺 TalkBack 语义角色

**位置**：
- `OverlayContent.kt:460-471` 关闭叉 `Text("✕")`，无 `contentDescription`
- `OverlayContent.kt:640-659` 工具栏纯文字按钮，无语义
- `ColorWheel.kt` 取消/确定用 `Text` + clickable，TalkBack 会读成文本而非按钮

**HIG 依据**：*Accessibility labels*——可点击元素要有明确语义角色与标签。

**建议**：给这些 `Text` 加 `semantics { role = Role.Button; contentDescription = tr(...) }`。`CornerIcon` / `ThemeToggleButton` / `SettingsSubBar` 已有 description，保持。

**功能影响**：无。**风险**：低。文案要补三语。

---

### 7.3 透明度层级的对比度

**位置**：`OverlayContent.kt:210-214`：`titleColor = textColor.copy(alpha = 0.6f)`、`sourceColor = 0.4f`、`dimColor = 0.5f`。

**现状**：透明背景模式下，0.4 alpha 的来源/标题文字在浅色桌面壁纸上有可能读不清。

**HIG 依据**：*Contrast*——正文与重要信息 ≥ 4.5:1。

**建议**：把 `sourceColor` 从 0.4f 提到 0.55f 左右，或给透明模式下的文字加极淡描边/阴影。注意该处注释明确说过"透明背景下字本来就该全不透明"，所以只调次要文字。

**功能影响**：无。**风险**：低。

---

## 8. 模态与破坏性操作（HIG: Modality / Undo）

### 8.1 关闭悬浮窗无撤销

**位置**：`OverlayContent.kt:467-469`、`CloseButton` 688 行——点击立即写 `overlayEnabled = false`。

**HIG 依据**：*Give people a way to undo*——可逆操作优先提供撤销，而非二次确认弹窗。

**建议**：关闭后给一条短 toast / Snackbar「已关闭悬浮窗 · 撤销」，撤销只把设置值改回来（复用 `SettingsStore.update`）。**注意**：悬浮窗本身没有宿主 Snackbar，最简单是 toast 提示 + 告诉用户从设置页重开；真撤销要评估窗口生命周期，若复杂就只做提示。

**功能影响**：低（可选撤销会改设置值）。**风险**：中。

---

### 8.2 调试页信息密度过高 〔旧 #7〕

**位置**：`ui/screen/DebugScreen.kt`（45.6KB，全项目第三大 UI 文件）。

**现状**：搜索区 + 诊断卡片 + 候选列表 + 记录区堆在一页，靠 `verticalScroll` 滚动；诊断卡片有几十行字段。

**HIG 依据**：*Organize information into scannable groups*。

**建议**：诊断卡片按分组折叠（时钟 / 行 / 字 / 播放 / 来源），默认只展开常用组。

**功能影响**：无（纯 UI）。**风险**：中（文件大、改动面广，注意别破坏已有 testTag）。

---

## 9. 明确不动的清单

| 项 | 原因 |
| --- | --- |
| 预测性返回 / 转场交互锁〔旧 #9〕 | 历史多次踩坑后稳定，HIG 方向性动效已满足 |
| 歌词行行高与 spring 节奏〔旧 #8〕 | 没有明确用户反馈"节奏不好"，改动收益不明、风险高 |
| 歌词时间轴 / 逐字时钟 / A-B 补偿 | 专项刚验证完，属于功能，不在本次范围 |
| 悬浮窗窗口 flags / 拖动与滚动拆分 | 手势竞争问题已按 Compose 分派语义修好 |
| 导航栈语义（除 4.2 的传参修正外） | `NavState` 的 `subPageOrigin` / `back()` 已正确 |
| 自定义字体 / Monet / OLED 主题 | 已符合"跟随用户偏好"原则 |

---

## 10. 建议批次

| 批次 | 条目 | 理由 |
| --- | --- | --- |
| **第一批：零风险纯视觉** | 5.1 chevron 图标、5.3 字号下限、5.4 三语补齐、7.2 TalkBack 语义 | 不动状态/窗口/导航，改完只做视觉与文案回归 |
| **第二批：命中区** | 1.1 悬浮窗工具栏、1.2 全局小按钮 | 有量化依据（28dp vs 48dp），但要核对窗口高度推算 |
| **第三批：状态与反馈** | 3.1 加载指示、3.2 空态引导、3.3 错误恢复、3.4 锁定提示、2.2 不动 | 复用已有入口，无新逻辑 |
| **第四批：需你拍板** | 2.1 触觉反馈（要不要震动）、4.2 返回来源（是否接受改返回落点）、7.1 减少动态效果、8.1 关闭撤销 | 涉及偏好或轻微行为变化 |
| **暂不做** | 6.1 Dynamic Type、9 明确不动清单 | 超"不影响功能"边界 |

---

## 11. 需要你确认的三件事

1. **2.1 触觉反馈**：UI 点击要不要震动？（项目已有独立的"音乐触感"功能）
2. **4.2 返回来源**：`from` 硬编码的修正会改变返回落点——接受这点行为变化，还是严格保持零变化就不做？
3. **7.1 减少动态效果**：是否要做"跟随系统"的无障碍降级？做完流光背景在开启该设置的用户设备上会静止。

其余项我按批次执行，每一批做完单独回归，不混在一起。
