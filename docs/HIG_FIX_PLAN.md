# HIG 交互改造 · 代码级方案（只规划，不改码）

> 基线：`92b382c`
> 前提：**本文件全部是规划，未改动任何生产代码。**
> 每条给出「现状代码 → 问题 → 改动方案 → 连带影响 → 回归项」。
> 不再复述 HIG 依据（见 `HIG_INTERACTION_CHANGE_LIST.md`），这里只谈怎么改。

---

## 0. 先纠正上一份清单的一处错误

**4.1 我上一轮写错了。**

我当时写「给 `SettingsPage` 的 summary 加关键词」。实际读代码：

```kotlin
// SettingsScreen.kt:291-300
topPages.forEachIndexed { index, page ->
    NavigationRow(
        title = page.title,
        subtitle = summaryOf(page, settings, ctx),   // ← 用的是 summaryOf()
        ...
    )
}
```

`page.summary`（`SettingsPage` 的 getter）在整个 `app/src` 里**零调用**——它是死字段，`summaryOf()` 返回的是**动态状态摘要**（如「标准」「标准 · 偏移 -200ms」）。

所以真实缺陷不是"副标题缺少关键词"，而是：

> **副标题只显示当前状态，不显示这一页里能改什么。** 用户看到「取词引擎 · 标准」，无从得知「时间精度」在里面。

这反而让修法更简单：**把已经存在的死字段接上去。** 见 §4.1。

---

## 1.1 悬浮窗工具栏命中区

### 现状

```kotlin
// OverlayContent.kt:663-676
private fun ToolButton(label: String, color: Color, onClick: () -> Unit) {
    Text(
        text = label, fontSize = 12.sp, color = color, fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .widthIn(min = 28.dp)
            .clickable { onClick() }
            .padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

// OverlayContent.kt:679-690
private fun CloseButton(color: Color) {
    Text(
        text = "✕", fontSize = 12.sp, color = color, fontWeight = FontWeight.Bold,
        modifier = Modifier
            .padding(start = 10.dp)      // ← padding 在 clickable 之前
            .clickable { SettingsStore.update { s -> s.copy(overlayEnabled = false) } },
    )
}
```

### 两个不同的缺陷，别混为一谈

Modifier 链**越靠前越外层**，所以：

| 组件 | 链序 | 命中区实际尺寸 |
| --- | --- | --- |
| `ToolButton` | `widthIn → clickable → padding` | padding 在 clickable **内**，命中区含 padding ≈ **28 × 20dp** |
| `CloseButton` | `padding → clickable` | padding 在 clickable **外**，命中区 = **纯文字 ≈ 12 × 14dp** |

`CloseButton` 是三者中最严重的——它同时是**破坏性按钮**（关闭悬浮窗），却只有 12×14dp 可点。

### 改动方案

**核心约束：悬浮窗是 `WRAP_CONTENT` 高度（`OverlayWindow.kt:81-82`），工具栏尺寸直接决定窗口高度。**

```kotlin
// 改后
private fun ToolButton(label: String, color: Color, onClick: () -> Unit) {
    Text(
        text = label, fontSize = 12.sp, color = color, fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .widthIn(min = 34.dp)
            .clickable { onClick() }
            .padding(horizontal = 7.dp, vertical = 10.dp),   // 命中 ≈ 34 × 36
    )
}

private fun CloseButton(color: Color) {
    Box(
        modifier = Modifier
            .size(32.dp)          // 命中 32 × 32，padding 移到 clickable 之后
            .clickable { SettingsStore.update { s -> s.copy(overlayEnabled = false) } },
        contentAlignment = Alignment.Center,
    ) {
        Text("✕", fontSize = 13.sp, color = color, fontWeight = FontWeight.Bold)
    }
}
```

「逐字」按钮（`OverlayContent.kt:640-649`）同样处理：`widthIn(min = 34.dp)` + `padding(horizontal = 7.dp, vertical = 10.dp)`。

### ⚠️ 为什么这里做不到 48dp

必须说清楚，否则这是个看起来"没做彻底"的妥协：

- 工具栏单行有 **7 个元素**（A- / 字号 / A+ / 逐字 / 颜色 / 透明 / 锁定）
- 48dp × 7 = 336dp + 6×10dp 间隙 = **396dp**，再加容器 padding = **428dp**
- 主流手机内容宽约 **336~360dp** → 必然溢出成多行，或挤掉右侧的「透明 / 锁定」

而「透明 / 锁定」被挤出视野，正是 `OverlayContent.kt:496-519` 那段注释记录过的**真实历史 bug**。

**这是行业惯例的例外**：iOS 自己的密集工具条（照片编辑、键盘附件栏）也不遵守 44pt，因为那是"工具区"而非"主操作"。36dp 高 + 34dp 宽是在"可达性"和"不溢出"之间取的实测折中值。

### 连带改动（必须同步，否则会引入新 bug）

| 位置 | 现值 | 改为 | 为什么 |
| --- | --- | --- | --- |
| `OverlayContent.kt:801` `TOOLBAR_SINGLE_ROW_MIN_DP` | `310f` | `350f` | 元素变宽后，310 会在够宽时也误判成两行 |
| 同文件那段 272/302dp 的推算表注释 | 旧值 | 重算 | 否则注释与代码不符 |
| `OverlayContent.kt:852` `OVERLAY_TOOLBAR_ALLOWANCE_DP` | `80f` | `88f` | 两行时每行从 ~28 变 ~36dp，预留要加 |

`WHEEL_FIXED_OVERHEAD_DP = 170f` **不用改**——它只算取色盘自身，与工具栏无关。

### 回归项

1. 单行/两行切换的临界宽度（真实测量，不能只靠推算）
2. 取色盘展开时「取消 / 确定」仍可点（窄屏 + 两行工具栏 + 取色盘是最坏组合）
3. 锁定 → 解锁后工具栏仍完整
4. 窗口高度变化后 `clampWithinScreen` 仍把窗口夹在屏内

---

## 1.2 全局小按钮命中区

### 实测清单

| # | 位置 | 现状 | 建议命中 | 视觉是否变 |
| --- | --- | --- | --- | --- |
| 1 | `MainActivity.kt:846` `SettingsSubBar` 返回 | `Box(36.dp)` | **48** | 图标仍 20dp |
| 2 | `SettingsScreen.kt:329` `ThemeToggleButton` | `Box(36.dp)` | **48** | 图标仍 19dp |
| 3 | `SettingComponents.kt:590` `ColorDot` | `Box(28.dp)` | **40**（见下） | 色块仍 28dp |
| 4 | `AboutPage.kt` 入口图标 | `.size(34.dp)` | **48** | 图标不变 |
| 5 | `SettingsPages.kt:441` 可点方块 | `Box(28.dp)` | **40** | 不变 |
| 6 | `CornerIcon.kt:65` 四角圆钮 | `Box(44.dp)` | **48** | 玻璃片仍 44dp |
| 7 | `ColorWheel.kt:332` 色块 | `Box(24.dp)` | **不改** | 它是纯预览色块，无 `clickable` |

### 1/2/4/6 的统一做法

命中区扩大但视觉不变，用**外层 Box 承载点击**：

```kotlin
// 以 ThemeToggleButton 为例
Box(
    modifier = Modifier
        .size(48.dp)                     // 命中 48
        .clip(CircleShape)
        .clickable(onClick = onToggle),
    contentAlignment = Alignment.Center,
) {
    Box(                                  // 内层 36dp 只负责视觉底色
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        Icon(..., modifier = Modifier.size(19.dp))
    }
}
```

`SettingsSubBar` 的返回按钮同理，但要注意它所在 Row 高 `52.dp`——48dp 命中区能放进去，**不用改行高**。

### 3/5 为什么只能到 40dp（真实约束）

`QuickColorRow` 是单行 7 个色点：

```
现状：7 × 28 + 6 × 10 间隙 = 256dp
48dp：7 × 48 + 6 × 10    = 396dp  ← 超屏
40dp + 间隙收到 4dp：7 × 40 + 6 × 4 = 304dp  ← 可行
```

所以：**命中 40dp，`horizontalArrangement.spacedBy(10.dp)` 改 `4.dp`**。

40 < 48 是横向空间的硬约束，不是偷懒。若一定要 48，只能改成 `FlowRow` 换行——那会让色板从 1 行变 2 行，反而降低可用性。**建议接受 40，并在注释写明原因。**

### 回归项

1. 设置一级页 13 行的行高未变（命中区改动只影响右侧图标区域，不影响 Row 高度）
2. 色板 7 个色点仍在单行内、不换行、不截断
3. 返回按钮与标题的垂直对齐未偏移

---

## 2.1 UI 点击零触觉反馈

### 现状

`grep -r "performHapticFeedback|LocalHapticFeedback" ui/` → **零命中**。

（`MusicHapticsService` 那套是跟音乐节奏输出，与 UI 反馈完全无关，不要复用。）

### 改动方案

**只加 4 处，不要铺开**——触觉过多会变成噪音：

| 位置 | 时机 | 类型 |
| --- | --- | --- |
| `SwitchRow` | 整行点击切换 | `TextHandleMove` |
| `OptionGroup` | 选中某选项 | `TextHandleMove` |
| `OverlayContent.ToolButton` | 悬浮窗按钮点击 | `TextHandleMove` |
| `SliderRow` | 拖动跨过 `steps` 分档 | `TextHandleMove` |

```kotlin
// 在 composable 内取一次
val haptics = LocalHapticFeedback.current

// SwitchRow 的 clickable 里
.clickable(...) {
    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    onCheckedChange(!checked)
}
```

### 为什么用 `TextHandleMove` 而不是 `ToggleOn`

已核对 `app/build.gradle.kts:18` → **`minSdk = 26`**。

- `HapticFeedbackType.ToggleOn` / `ToggleOff` 是 **API 34** 才加入 Compose 的常量，minSdk 26 意味着大量设备拿不到
- `TextHandleMove` 在 API 26 起就可用，全版本行为一致，且是**最轻**的一档
- 也不用 `LongPress`——那档偏重，用在开关上像报错

### ⚠️ 这是唯一需要你先点头的项

理由不是技术，是偏好：有些人把任何震动都视为干扰。**这一项我建议你明确回答"要"或"不要"再动。**

### 回归项

1. 静音/振动关闭的系统设置下不崩（`performHapticFeedback` 本身安全，系统自行决定是否执行）
2. 不影响 `MusicHapticsPage` 的音乐触感（两套并行，互不读取对方状态）

---

## 3. 状态可见 / 空态 / 错误

### 现状（`HomeScreen.kt:1361-1389`）

```kotlin
@Composable
private fun EmptyHint(
    listenerOk: Boolean, status: LyricEngine.Status, plainText: String?,
    instrumental: Boolean, color: Color, modifier: Modifier = Modifier,
) {
    val text = when {
        !listenerOk -> tr("先授予「通知读取」权限…", ...)
        status == LyricEngine.Status.LOADING -> tr("正在获取歌词…", ...)
        status == LyricEngine.Status.NOT_FOUND -> tr("没找到歌词，去「歌词源」页可手动排查", ...)
        status == LyricEngine.Status.ERROR -> tr("取词出错，去「歌词源」页看回退日志", ...)
        instrumental -> tr("纯音乐，请欣赏", ...)
        !plainText.isNullOrBlank() -> plainText
        else -> "打开播放器放一首歌试试"          // ← 唯一没走 tr() 的文案
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(text, textAlign = TextAlign.Center, color = color.copy(alpha = 0.65f), ...)
    }
}
```

**三个问题叠在一处**：

1. **6 种语义状态被压成一个 `String`** —— 加不了图标、加不了按钮、加不了进度指示
2. `NOT_FOUND` / `ERROR` 的文案里**写着"去歌词源页"**，但那是个**不可点的文字**
3. `else` 分支漏了三语

### 改动方案：先换数据模型，再加 UI

**第一步：引入 sealed 状态（消除字符串拼接）**

```kotlin
// 新增 private sealed interface EmptyState
private sealed interface EmptyState {
    data object NoPermission : EmptyState
    data object Loading : EmptyState
    data object NotFound : EmptyState
    data object Error : EmptyState
    data object Instrumental : EmptyState
    data object Idle : EmptyState
    data class Plain(val text: String) : EmptyState

    companion object {
        fun of(listenerOk: Boolean, status: LyricEngine.Status, lyric: Lyric?): EmptyState = when {
            !listenerOk -> NoPermission
            status == LyricEngine.Status.LOADING -> Loading
            status == LyricEngine.Status.NOT_FOUND -> NotFound
            status == LyricEngine.Status.ERROR -> Error
            lyric?.instrumental == true -> Instrumental
            !lyric?.plainText.isNullOrBlank() -> Plain(lyric?.plainText.orEmpty())
            else -> Idle
        }
    }
}
```

**第二步：`EmptyHint` 接收状态 + 两个回调**

```kotlin
@Composable
private fun EmptyHint(
    state: EmptyState,
    color: Color,
    onOpenSources: () -> Unit,      // 复用 HomeScreen 已有的参数
    onRetry: () -> Unit,            // 新增，接 LyricEngine.refresh(force = true)
    modifier: Modifier = Modifier,
)
```

**第三步：按状态给不同内容**

| 状态 | 主文案 | 附加元素 |
| --- | --- | --- |
| `Loading` | 正在获取歌词… | 下方 `CircularProgressIndicator`（16dp，`color`） |
| `NotFound` | 没找到歌词 | 下方可点文字「手动搜索 ›」→ `onOpenSources()` |
| `Error` | 取词出错 | 下方「重试」→ `onRetry()`；「查看详情 ›」→ `onOpenSources()` |
| `NoPermission` | 先授予「通知读取」权限… | 不变（顶部已有「开权限」） |
| `Instrumental` / `Plain` / `Idle` | 纯文字 | 无（`Idle` 文案补 `tr()`） |

**关于加载指示的分寸**：不引入新依赖，就用 M3 的 `CircularProgressIndicator`，`strokeWidth = 2.dp`、`size(16.dp)`。歌词页背景是动态渐变，不透明指示器要压暗一点（`alpha 0.7f`）才不刺眼。

### 悬浮窗侧（`OverlayContent.kt:353`）

```kotlin
state.status == LyricEngine.Status.LOADING ->
    Tip(tr("正在获取歌词…", ...), fontSize, textColor)
```

悬浮窗是 `WRAP_CONTENT`，加指示器会让窗口在高频重组中抖动。**方案：不加指示器，只把文案改成带省略点动画的版本**，或干脆**保持现状**（悬浮窗本来就该安静）。

**建议：悬浮窗不改。** 理由：窗口尺寸稳定性 > 加载动画。这是与歌词页不同的正确取舍。

### 回归项

1. `EmptyState.of()` 的 7 个分支逐一可见（可用 instrumented 测，`EmptyState` 是纯函数）
2. 加载中 → 有歌词 的切换不进 `EmptyHint`（`lines.isEmpty()` 判断不变）
3. 重试按钮真的触发一次 force refresh（不产生重复请求风暴 → 依赖 `LyricEngine.refresh` 内部去重）
4. 三语下读得到「手动搜索 ›」

---

## 3.4 悬浮窗锁定后无可见提示

### 这个问题的本质是死结，必须点明

```kotlin
// OverlayContent.kt:419
if (!locked) {
    OverlayToolbar(...)      // ← 锁定后整个工具栏不渲染
}
```

锁定瞬间要显示的任何"已锁定"状态**都在被移除的那个子树里**。所以：

> **只能靠工具栏之外的反馈通道**——Toast，或者锁定前的瞬时动画。

### 改动方案

```kotlin
onToggleLock = {
    val willLock = !settings.overlayLocked
    SettingsStore.update { s -> s.copy(overlayLocked = willLock) }
    if (willLock) {
        Toast.makeText(
            ctx,
            tr("已锁定 · 解锁请到 设置 → 显示与交互 → 锁定位置",
               "Locked · unlock in Settings → Display & interaction",
               "已鎖定 · 解鎖請至 設定 → 顯示與互動"),
            Toast.LENGTH_LONG,
        ).show()
    }
}
```

要点：
- 只在**锁定**时提示，解锁时不提示（解锁后工具栏立刻回来，无需告知）
- `Toast` 是系统窗口，不受 `FLAG_NOT_FOCUSABLE` 影响，能正常显示
- `ctx` 从 `LocalContext.current` 取（`OverlayContent` 目前没有，需加一行）

### 回归项

1. 锁定后无残留工具栏（`if (!locked)` 逻辑不变）
2. Toast 在深色/浅色主题下都可读（系统 Toast 自带样式，与我们主题无关）
3. 解锁路径与现在一致（设置页 → 显示与交互）

---

## 4.1 设置分类副标题：把死字段接上

### 改动方案（两行改动，收益最大）

```kotlin
// SettingsScreen.kt:291-300
NavigationRow(
    title = page.title,
    subtitle = summaryOf(page, settings, ctx),
    ...
)

// 改为
subtitle = buildList {
    add(summaryOf(page, settings, ctx))
    // ABOUT 的 summaryOf 已经是版本号，再拼关键词会变成
    // "1.19.147 · 版本、仓库、许可" —— 冗余，跳过
    if (page != SettingsPage.ABOUT) add(page.summary)
}.joinToString(" · ")
```

`page.summary` 是现成的 getter（`SettingsScreen.kt:204`），会跟随语言切换，**不新增任何字段**。

### 效果对照

| 分类 | 现在 | 改后 |
| --- | --- | --- |
| 取词引擎 | `标准` | `标准 · 精度、偏移、缓存` |
| 歌词页 | `21sp · 逐字 · 译文` | `21sp · 逐字 · 译文 · 颜色、字号、逐字、背景` |
| 桌面悬浮窗 | `18sp · 仅当前句` | `18sp · 仅当前句 · 字号、行数、颜色、行为` |
| 实验室 | `适中` | `适中 · 音乐触感（测试中）` |

⚠️ 「歌词页」那行会偏长（约 24 字），`NavigationRow` 的副标题是 `bodySmall` 会自动换行——**要真机确认最多两行、不撑高异常**。

### 需要微调的文案

只有一个真不对：

```kotlin
ALIASES(
    summaryZh = "各平台歌手名写法不一",   // 这是"为什么"，不是"有什么"
    // 改
    summaryZh = "手动补充、按平台匹配",
    summaryEn = "Manual entries, per-platform matching",
    summaryZhTw = "手動補充、依平台匹配",
)
```

其余 12 条的 summary 文案本身已经合格（"精度、偏移、缓存"、"字号、行数、颜色、行为"等），只是从未被显示。

### 回归项

1. 三语下副标题不串行
2. 一级目录仍 8 行（过滤逻辑不动）
3. `check_i18n.py` 通过（改的是 enum 构造参数，走既有检查）

---

## 4.2 二级页返回来源硬编码

### 现状

```kotlin
// MainActivity.kt:651 —— 在 ShellTarget.Sub 分支内
SettingsSubPageContent(
    page = t.page,
    ...
    onOpenPage = { nav.openSettings(it, from = SettingsPage.APPEARANCE) },
)
```

而 `NavState.openSettings` 的签名是：

```kotlin
fun openSettings(page: SettingsPage, from: SettingsPage? = subPage)
```

**默认值 `subPage` 本来就是对的**——此刻 `subPage == t.page`。硬编码 `APPEARANCE` 反而破坏了它。

### 实际走错的路径

```
设置 → 显示与交互(DISPLAY) → 点「歌词页」
  期望返回：显示与交互
  现在返回：外观（因为 from 被写死 APPEARANCE）
```

### 改动方案

```kotlin
onOpenPage = { nav.openSettings(it, from = t.page) }
```

一行。用 `t.page` 而不是省略（省略也行，但显式更易读，且避免将来 `openSettings` 默认值被改时静默失联）。

`NavState.back()` 的逻辑不用动：

```kotlin
if (origin != null && origin != sub) { subPage = origin; subPageOrigin = null }
else { subPage = null; subPageOrigin = null }
```

改后行为：
- `APPEARANCE → THEME`：返回 → `APPEARANCE` ✓
- `DISPLAY → LYRIC_PAGE`：返回 → `DISPLAY` ✓（现在错回 `APPEARANCE`）
- `DISPLAY → LYRIC_PAGE` 再返回：→ 一级页 ✓

### 这是唯一改行为的一项

严格说它超出"不影响功能"边界。但不改的话，从「显示与交互」进任何详细设置，返回都会跳一层——这是**现存 bug**，不是新特性。

### 回归项

1. `APPEARANCE → 三个子页 → 返回`（各一次）
2. `DISPLAY → 歌词页/悬浮窗 → 返回`
3. 二级页连跳两次后返回两次的落点
4. 预测性返回手势路径与返回键路径**结果一致**

---

## 5. 一致性与标准控件

### 5.1 chevron 用字符 `›`

```kotlin
// SettingComponents.kt:332-336
Text(text = "›", fontSize = 20.sp, color = ...onSurfaceVariant.copy(alpha = 0.5f))
```

**问题**：字形宽度随字体家族变化。项目支持**自定义字体**（`CustomFont.family` 接管 `LocalTextStyle`），用户换字体后 `›` 可能变宽/变窄/掉字形。

**已核对资源目录（33 个图标）：没有 chevron，必须新建。**

现有图标里最接近的两个都不能用：
- `ic_back.xml` — 是返回箭头，语义不对
- `ic_expand.xml` / `ic_collapse.xml` — 是「两横条向外/向内」的方块图形（极简模式切换用），**不是箭头**

**方案 A（推荐）**：新建 `res/drawable/ic_chevron_right.xml`，与 `ic_back` 同风格（24dp viewport、纯 `pathData`、无 tint 属性由调用方着色）：

```xml
<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp"
    android:viewportWidth="24" android:viewportHeight="24">
    <!-- 细线 chevron：两段 2dp 描边，与 ic_back 的线宽一致 -->
    <path android:fillColor="@android:color/white"
        android:pathData="M9.2,5.7 L10.6,4.3 L17.3,11 L10.6,17.7 L9.2,16.3 L14.5,11 Z" />
</vector>
```

替换为：

```kotlin
Icon(
    painter = painterResource(R.drawable.ic_chevron_right),
    contentDescription = null,      // 装饰性，行本身有 onClick 语义
    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
    modifier = Modifier.size(14.dp),
)
```

**方案 B（零新资源）**：保留 `Text`，补 `.width(20.dp)` + `textAlign = TextAlign.Center`，把漂移锁在固定宽度内。

**推荐 A**：只多一个 xml，彻底解决自定义字体下的字形漂移；且 `ic_back` 已是同类线框风格，视觉一致。

### 5.2 「逐字」状态只靠字重

```kotlin
// OverlayContent.kt:640-649
fontWeight = if (wordByWord) FontWeight.Bold else FontWeight.Normal,
color = if (wordByWord) textColor else textColor.copy(alpha = 0.5f),
```

12sp 下 Bold/Normal 的区分度很弱，且注释已明确说明"不能用低 alpha 表达关闭态"（透明背景下浅色壁纸会彻底看不清）——但代码里仍然用了 `alpha = 0.5f`，**注释与实现自相矛盾**。

**方案**：保留颜色不变（都全不透明或都 0.85），改用**下划线**表达开启：

```kotlin
Text(
    text = tr("逐字", "Word", "逐字"),
    fontSize = 12.sp,
    fontWeight = if (wordByWord) FontWeight.Bold else FontWeight.Normal,
    color = textColor,                                    // 不再压 alpha
    textDecoration = if (wordByWord) TextDecoration.Underline else null,
    ...
)
```

下划线在任何底色上都可见，且不依赖颜色，正好满足"透明模式下不能用 alpha"的约束。

### 5.3 字号低于可读下限

| 位置 | 现值 | 改为 |
| --- | --- | --- |
| `ColorWheel.kt` 标签 | `9.sp` | `11.sp` |
| `OverlayContent.kt:403` 来源标签 | `9.sp` | `11.sp` |
| `OverlayContent.kt:342` 标题行 | `10.sp` | `11.sp` |
| `HomeScreen.kt:532` 来源标签 | `10.sp` | `11.sp` |

⚠️ 悬浮窗那两处会**增加窗口高度**（各 +2~3dp），与 §1.1 的工具栏改动叠加后要一起测最坏组合。

`ColorWheel` 的标签字号变化会牵动 `WHEEL_FIXED_OVERHEAD_DP = 170f` 的估算——**那个值需要重新核对**（它明确写着"若改了 ColorWheel 内部布局必须同步改这里"）。

### 5.4 空态漏三语

```kotlin
else -> "打开播放器放一首歌试试"

// 改
else -> tr(
    "打开播放器放一首歌试试",
    "Open a player and start a song",
    "開啟播放器並播放一首歌曲即可開始",
)
```

这一处会被 §3 的 `EmptyState` 重构顺带修掉（`Idle` 分支），**不要单独改两遍**。

### 回归项

1. 自定义字体下 chevron 与标题基线对齐
2. 透明悬浮窗 + 浅色壁纸下「逐字」开/关可辨
3. 悬浮窗最坏组合（工具栏两行 + 取色盘展开 + 来源标签 11sp）不溢出
4. `check_i18n.py` 通过

---

## 8.2 调试页信息密度

### 现状结构

`KaraokeTimelineDiagnosticsCard()`（`DebugScreen.kt:509-913`，约 400 行）是一个大 `Surface`，内部用 4 个 `Text(labelLarge)` 分组：

| 分组 | 行号 | 内容 |
| --- | --- | --- |
| 核心差值 | 618-646 | 时钟−位置、末字结束、末字−行声明 |
| 时钟 | 650-671 | value、跳变幅度、校准帧数、异常帧 |
| 行与字 | 675-735 | 行下标、时长、当前字、末字、**整行字表** |
| 播放与来源 | 739-797 | 位置、新鲜度、平滑、偏移、来源、格式 |

展开后约 **25 行 `DiagRow` + 整行字表**（字表每字一行，一句 10 字就是 10 行）。

底部「复制快照」「复制全部记录」被推到很远——**这正是 `DebugScreen.kt:109-113` 注释记录过的老问题**（"屏幕上根本没有复制键"），上次用"外层加 `verticalScroll`"缓解了，但没解决"信息太多"。

### 改动方案：分组折叠，默认只开一组

```kotlin
@Composable
private fun DiagSection(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(if (expanded) R.drawable.ic_collapse else R.drawable.ic_expand),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(title, style = MaterialTheme.typography.labelLarge)
    }
    if (expanded) content()
}
```

状态放在 `KaraokeTimelineDiagnosticsCard` 内：

```kotlin
var openCore    by rememberSaveable { mutableStateOf(true) }   // 核心差值：默认开
var openClock   by rememberSaveable { mutableStateOf(false) }
var openLine    by rememberSaveable { mutableStateOf(false) }
var openPlayback by rememberSaveable { mutableStateOf(false) }  // 含来源
```

展开指示器**复用现成的 `ic_expand` / `ic_collapse`**（已核对：`ic_expand` 是「两横条外扩」图形，语义正好是"展开"，无需新建资源）：

```kotlin
Icon(
    painter = painterResource(if (expanded) R.drawable.ic_collapse else R.drawable.ic_expand),
    contentDescription = null,
    tint = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.size(14.dp),
)
```

**默认展开「核心差值」的理由**：这三行是判断"逐字对不对"的主指标（时钟−位置、末字 overrun、末字−行声明），其余是排查细节。

### 为什么这不影响诊断能力

- `buildDiagnosticsText(s, ageMs, stale)`（`DebugScreen.kt:955`）读的是**快照对象**，与 UI 展开状态**完全无关** → 折叠后「复制快照」内容一字不少
- `KaraokeTimelineRecorder.summary()` 同理
- 只是"看"的方式变了，不是"记"的方式变了

### 需要小心的一处

「整行字表」（721-735）在「行与字」组内，逐字一行。它本身就是长列表，建议**默认折叠且单独成一个子段**，否则展开「行与字」后仍然很长。

### 回归项

1. 折叠状态下所有 `testTag` 仍能找到（当前诊断卡**没有** `testTag`，可顺手加 `diag_card` / `diag_section_*` 便于将来测试）
2. 展开/收起不触发 `LaunchedEffect(diagEnabled)` 重启（那个 500ms 刷新循环与折叠状态无关）
3. `rememberSaveable` 在旋转后保持展开状态
4. 诊断关闭（`diagEnabled == false`）时整块折叠逻辑不渲染

---

## 6. 转场动画专项

这是本轮最需要"调查清楚再动手"的部分。

### 6.1 现状代码

```kotlin
// ShellTransitionHost.kt:223-240
private fun shellTransitionSpec(style: UiStyle): ContentTransform {
    val offsetSpec = when (style) {
        UiStyle.M3E  -> StyleTokens.m3eSpringOffset()    // 0.8 / 380
        UiStyle.MUIX -> StyleTokens.styleSpringOffset()  // 0.75 / StiffnessMediumLow(400)
    }
    val fadeSpec = when (style) {
        UiStyle.M3E  -> StyleTokens.m3eSpring()          // 0.8 / 380
        UiStyle.MUIX -> StyleTokens.styleSpring()        // 0.75 / 400
    }
    return (slideInHorizontally(offsetSpec) { it / 4 } + fadeIn(fadeSpec)) togetherWith
        (slideOutHorizontally(offsetSpec) { it } + fadeOut(fadeSpec))
}
```

### 6.2 "来回弹"的四个真实来源

**① 阻尼小于 1，必然过冲（主因）**

`dampingRatio = 0.8` 在 M3 官方数据里对应 **settle 436ms / 2% overshoot**；`0.75` 更软，过冲约 **3~4%**。

`slideInHorizontally { it / 4 }` 的终值是 0，2% 过冲 = 从 `+width/4` 出发、**越过 0 到 `-width/4 × 0.02`（屏宽的 -0.5%）**再回来。1440px 屏上约 **7px** 的反向位移——不夸张，但**在静止的页面上看得见**，尤其整页一起动时。

**② 透明度也在用 spatial spring（token 误用）**

`fadeIn/fadeOut(fadeSpec)` 传的是 `0.8/380` 的**空间**弹簧。Material 规范明确区分：

> *Spatial springs move things and may overshoot; effects springs fade and recolor, and never do.*

alpha 过冲会被 clamp 到 [0,1]，结果是**淡出曲线尾部被截断**——视觉上"淡到一半突然没了"。

**③ 位移距离比 4:1，但时长相同 → 速度差 4 倍**

弹簧的 settle 时间由 `stiffness` 决定，**与距离无关**。所以：

- 新页走 `width/4`，436ms → 慢悠悠飘进来
- 旧页走 `width`（整屏），436ms → 嗖地冲出去

两个动作**不在一个节奏上**，这是"不协调"的根源，也是"弹"的观感被放大的原因。

**④ 返回时只有一页在动**

`ShellTarget.None` 是空 Box：

```kotlin
// MainActivity.kt:677-679
ShellTarget.None -> Box(Modifier.fillMaxSize().testTag("shell_none"))
```

`HomeScreen` 是常驻底板，**在 `AnimatedContent` 之外**，完全不参与转场。所以返回时：

- 设置页向右滑出整屏（唯一在动的元素）
- 歌词页**原地不动**
- 没有任何视差

iOS 的 pop 是"上层右移 100% + 下层从 -30% 归位 + 轻微 dimming"——三层联动。我们只有一层，所以动作显得又大又空。

**⑤ 交互锁把整个弹簧时长都锁掉**

`if (transition.isRunning)` 期间屏蔽所有指针与语义。MIUIX 弹簧 settle 近 **700ms** → **返回后近 0.7 秒点不动**。这与"弹"的观感叠加，主观上就是"又弹又卡"。

### 6.3 主流做法实测数据

| 平台 / 方案 | 时长 | 阻尼 | 新页位移 | 旧页位移 | 视差 |
| --- | --- | --- | --- | --- | --- |
| **iOS UINavigationController**（push/pop） | **0.35s** | 近临界 | 整屏 | 30% + dimming | ✅ 双层 |
| **M3 Standard** `default-spatial` | **324ms** | 0.9 / 700 | — | — | 规范说"calm, barely overshoots" |
| **M3 Standard** `slow-spatial`（全屏推荐） | 496ms | 0.9 / 300 | — | — | 同上，偏长 |
| **M3 Expressive** `default-spatial` | 436ms | 0.8 / 380 | — | — | **2% 过冲** ← 现在用的 |
| **M3 Effects**（透明度专用） | 212ms | 1 / 1600 | — | — | **永不 overshoot** |
| 本项目现状 M3E | ~436ms | 0.8 / 380 | 25% 屏宽 | 100% 屏宽 | ❌ 单层 |
| 本项目现状 MIUIX | ~500-700ms | 0.75 / 400 | 25% 屏宽 | 100% 屏宽 | ❌ 单层 |

**结论：0.9 以上阻尼 + 300ms 左右 + 双层联动，是 iOS 与 M3 Standard 的共同答案。** 现在的实现（expressive 的 0.8 + 单层 + 4:1 距离比）恰好踩中了三个偏离项。

### 6.4 现状打分

| 维度 | 权重 | 得分 | 依据 |
| --- | --- | --- | --- |
| 方向语义（前进/返回是否同源反向） | 20% | **8** | 前进右入、返回右出，方向本身正确 |
| 阻尼（是否过冲回弹） | 25% | **3** | 0.8 / 0.75 欠阻尼，可见 2~4% 过冲 |
| 时长 | 20% | **4** | 436~700ms vs iOS 350ms / M3 324ms |
| 层次感（视差） | 15% | **5** | 进入有 25% 视差；退出全宽；返回时双层缺失 |
| 交互锁代价 | 10% | **3** | 锁满整个弹簧，MIUIX 近 700ms 不可点 |
| Motion token 正确性 | 10% | **3** | 透明度误用 spatial spring |

**加权总分：4.5 / 10**

失分集中在"阻尼"和"交互锁代价"两项——正好对应用户说的"弹簧来回弹"和"感觉卡"。

### 6.5 方案 A（保守，推荐先做）

**只改曲线，不动位移比例。核心是 `dampingRatio = 1f`（临界阻尼，数学上永不越过目标值）。**

```kotlin
// StyleTokens.kt 新增
/**
 * 全屏页面转场专用：临界阻尼（dampingRatio = 1.0）→ **永不 overshoot**。
 *
 * 为什么不用 m3eSpring()（0.8/380）：
 *   0.8 有 2% 过冲，落点会反向越过后回弹，整页一起动时肉眼可见。
 *   页面转场是"导航"语义，不是"表达性"动效，不该有回弹。
 * settle ≈ 300ms，与 iOS 的 0.35s 同一量级。
 */
fun pageSpring() = spring<Float>(dampingRatio = 1f, stiffness = 700f)
fun pageSpringOffset() = spring<IntOffset>(dampingRatio = 1f, stiffness = 700f)

/**
 * 透明度专用：M3 default-effects token（1 / 1600，212ms），永不 overshoot。
 * 页面位移用 spatial spring，淡入淡出必须用 effects spring —— 两者不可混用。
 */
fun pageFadeSpring() = spring<Float>(dampingRatio = 1f, stiffness = 1600f)
```

```kotlin
// ShellTransitionHost.kt 替换 shellTransitionSpec
private fun shellTransitionSpec(style: UiStyle): ContentTransform {
    // ⚠️ 两种风格共用同一套页面转场。
    // 导航动效应当一致、克制；风格差异保留在按压缩放与错峰入场上。
    val offsetSpec = StyleTokens.pageSpringOffset()
    val fadeSpec = StyleTokens.pageFadeSpring()
    return (slideInHorizontally(offsetSpec) { it / 4 } + fadeIn(fadeSpec)) togetherWith
        (slideOutHorizontally(offsetSpec) { it } + fadeOut(fadeSpec))
}
```

**副作用（必须承认）**：MIUIX 的转场观感会变成与 M3E 一致，不再"更软更弹"。这是有意的——用户明确不要回弹。若想保留一点风格差异，可让 MIUIX 用 `stiffness = 600f`（略慢 ~15%），但 **damping 必须保持 1.0**。

**收益**：
- 回弹消失（damping = 1 数学上不越过）
- 时长 436→300ms，MIUIX 700→300ms
- 交互锁从 ~700ms 降到 ~300ms
- 透明度不再被 clamp 截断

**风险**：低。只改两个 spec 常量与一个函数体，不动 `AnimatedContent` 结构、不动屏蔽层、不动 `contentKey`、不动占位动画。

### 6.6 方案 B（进阶，观感最接近 iOS）

**在方案 A 基础上调整位移比例，复刻 iOS 的"双层联动"。**

```kotlin
private fun shellTransitionSpec(style: UiStyle): ContentTransform {
    val offsetSpec = StyleTokens.pageSpringOffset()
    val fadeSpec = StyleTokens.pageFadeSpring()
    return (
        // 新页：整屏宽滑入（真实位置），不再是 1/4 视差
        slideInHorizontally(offsetSpec) { it } +
            fadeIn(fadeSpec)
    ) togetherWith (
        // 旧页：反向 30% + 淡出（iOS 的视差退场）
        slideOutHorizontally(offsetSpec) { -it * 3 / 10 } +
            fadeOut(fadeSpec)
    )
}
```

⚠️ **方向与当前实现相反，这是关键**：

- 现在：新页 `it/4`（小位移）、旧页 `it`（整屏）
- iOS：新页 `it`（整屏）、旧页 `-it * 0.3`（小位移）

新页整屏进、旧页小位移退 → 视觉主体是新页扑面而来，旧页"退到后面去"——这才是 iOS 的层次感。

**关于"旧页只退 30% 会不会重新引发串页"**——这一点必须查清，我核对了 `NAV_TRANSITION_REPORT.md` 与 `ShellTransitionHost` 的实现：

- 交互锁的判据是 `transition.isRunning`，**不是**旧页的可见性
- 转场结束时 `AnimatedContent` 会把旧 content **从组合树移除**，节点销毁 → 不可能再命中
- 所以**旧页位移量本身不构成串页风险**，安全性完全由屏蔽层 + 节点移除保证

但 `NAV_TRANSITION_REPORT.md` 第五节把"退出改为全宽"记为"独立价值：屏蔽层撤销那一帧旧页已不在可视区"。这句是**保守表述**，实际安全性不依赖它。

**保守起见**：方案 B 必须配 6 项现有 instrumented 测试全绿 + 真机确认"撤销屏蔽层那一帧确实看不到旧页"。**测试是现成的**（`ShellTransitionHostTest.kt` 6 项），不用新写。

**方案 B 的额外收益**：退出只走 30%，旧页停留时间变长但位移小，配合淡出更从容，不会"嗖一下没了"。

### 6.7 三个方案打分对比

| 维度 | 权重 | 现状 | 方案 A | 方案 B |
| --- | --- | --- | --- | --- |
| 方向语义 | 20% | 8 | 8 | 8 |
| 阻尼 | 25% | 3 | **10** | **10** |
| 时长 | 20% | 4 | **9** | **9** |
| 层次感 | 15% | 5 | 5 | **9** |
| 交互锁代价 | 10% | 3 | **9** | **9** |
| Motion token | 10% | 3 | **10** | **10** |
| **加权总分** | | **4.5** | **8.7** | **9.1** |

方案 A 已经拿到 8.7——**用两个常量 + 一个函数体换来的**，是这一轮性价比最高的改动。方案 B 再加 0.4 分，代价是要真机验证转场结束时机。

**我的建议：先做 A，观察一版；A 稳定后再评估 B。不要一次改两样，否则分不清是哪个改动带来的观感变化。**

### 6.8 一个必须一起考虑的点：屏蔽层时长

改完后 `isRunning` 时长会从 436~700ms 降到 ~300ms。这对**用户感知的"响应速度"是立刻的改善**，但要注意：

`ShellTransitionHostTest.kt` 里有几项测试依赖"转场进行中"这个窗口：

```kotlin
ok ShellTransitionHostTest::clickDuringTransition_doesNotReachOldPage
ok ShellTransitionHostTest::clicksDuringTransition_notReplayedLater
ok ShellTransitionHostTest::interruptedTransition_stillEndsClean
```

测试用的是 `mainClock.advanceTimeBy(...)` 控制帧时钟。**若测试里写了固定等待时长（如 `advanceTimeBy(500)`），改短后仍会通过；但如果写了 `advanceTimeBy(100)` 就断言"转场已结束"，改短反而更容易过。**

真正要小心的是相反的：如果测试断言"转场中"，而等待时间**短于**新时长，会**误判仍在中途**。改短只会让"中段"窗口变小，命中概率降低——**若某测试变红，说明它原本就依赖一个过宽的窗口，是测试脆弱而非代码错**。

→ **实施时先跑这 6 项，若红，改的是测试的等待时长，不是把弹簧改回去。**

### 6.9 转场回归清单

1. `ShellTransitionHostTest` 6 项全绿（`./gradlew connectedAndroidTest`）
2. 歌词页 → 设置 → 返回，**返回后立即可点**（不卡）
3. 设置 → 显示与交互 → 歌词页 → 返回 → 返回，层级正确（与 §4.2 一起验）
4. 转场中快速连点右下角两个圆钮，不串页
5. 预测性返回手势跟手进度仍正常（`predictiveBackLayer` 未动）
6. M3E 与 MIUIX 两种风格各跑一遍
7. **慢动作确认**（开发者选项 → 动画缩放 10x）：落点无反向越界

---

## 7. 建议实施顺序

| 批次 | 内容 | 为什么这个顺序 |
| --- | --- | --- |
| **1** | §6.5 转场方案 A | 用户直接不满，改动最小（2 常量 + 1 函数体），单独一版便于对比观感 |
| **2** | §4.1 副标题接死字段 + §4.2 `from = t.page` | 各 1~2 行，纯数据/导航修正，无 UI 结构变化 |
| **3** | §5.4 / §5.1 / §5.2 / §5.3 | 文案与视觉一致性，纯局部 |
| **4** | §3 空态重构（`EmptyState` sealed + 加载/重试/引导） | 独立函数重写，影响面局限在 `EmptyHint` |
| **5** | §1.1 悬浮窗工具栏 + §1.2 全局命中区 | 尺寸连带多（窗口高度、阈值常量），单独一版好定位问题 |
| **6** | §8.2 调试页分组折叠 | 文件大、纯 UI，放最后不阻塞其他 |
| **7** | §2.1 触觉（**待你确认**） | 需明确要不要震动 |
| 待定 | §6.6 方案 B（转场进阶） | 等方案 A 观察一版后决定 |

**每批单独提交、单独回归。** 尤其批次 1 和批次 5 都不要和其他批次混——它们各自都会改变"页面/窗口的尺寸或时长"，混在一起出问题不好二分定位。

---

## 8. 需要你确认的四件事

1. **触觉反馈（§2.1）**：UI 点击要不要震动？（这是唯一纯偏好项）
2. **转场方案取舍（§6.5 / §6.6）**：先做 A，还是直接上 B？我建议先 A。
3. **MIUIX 转场是否保留一点风格差异（§6.5）**：统一（更一致）vs `stiffness=600`（略慢一点点）？
4. **§4.2 的返回落点修正**：这确实会改变行为（修正一个现存 bug）。确认接受，还是严格零变化就不做？

另外两个已核实、不需要你现在回答的：
- **`res/drawable` 全部 33 个图标已列出**：无 chevron（§5.1 需新建一个 xml）；`ic_expand` / `ic_collapse` 可复用于诊断分组（§8.2）✓
- **`minSdk = 26`**（`app/build.gradle.kts:18`）→ 触觉用 `TextHandleMove`（§2.1）✓