# UI / 主题 / 悬浮窗 / 播放监控 执行前审计

> 审计时间：2026-12-12 18:40 GMT+8
> **实际最新 HEAD：`c4021bb`**（已 `git fetch` 确认，与远端 `origin/master` 一致）
> 版本：`1.19.71` / build `149`
> 工作区：干净
> 审查参考版本 `c4021bba3abec4fa509678d77e8376c8e034f1e4` **就是当前 HEAD** —— 本轮不需要 diff。

**下文的行号全部来自本次实际读取，不是从旧报告复制。**

---

## 一、明暗主题状态不一致

### 1.1 现状：`effectiveDark` 被重复实现了三遍，其中一遍是错的

| 文件 | 行 | 实现 | 评价 |
| --- | --- | --- | --- |
| `ui/MainActivity.kt` | 135/152 | `if (settings.darkModeFollowSystem) isSystemInDarkTheme() else settings.darkMode` | **正确** |
| `ui/screen/SettingsScreen.kt` | 184/185 | 同上（又写了一遍） | **正确但重复** |
| `ui/screen/AppearancePage.kt` | 114 | `if (s.darkModeFollowSystem) **false** else s.darkMode` | ❌ **错**：跟随系统时硬编码浅色 |

`AppearancePage:114` 的实际影响：`115` 行用它决定"是否显示主题参考色块"——
系统夜间 + 跟随系统时，`effectiveDark = false` → 判定"不是深色" → 不显示深色参考色。

> 任务书 2.1 第 8 条"不允许在各个页面重新编写一套互相独立的有效明暗计算"
> 就是针对这个结构：三处独立实现，其中一处已经错了。

### 1.2 语义混用：`settings.darkMode`（手动值）被当成"当前主题"

`darkMode` 的语义是**手动选择值**，不等于当前实际生效的明暗。
`darkModeFollowSystem` 表示是否跟随系统。
`effectiveDark` 才是实际生效值。

**实际误用点（逐个确认过语义，不是机械替换）：**

| 文件 | 行 | 代码 | 后果 |
| --- | --- | --- | --- |
| `ui/MainActivity.kt` | 710 | `MiuixTheme(colors = if (settings.darkMode) ...` | SettingsShell 的 MIUIX 配色用手动值 |
| `ui/MainActivity.kt` | 786 | 同上（SourcesShell） | 歌词源页的 MIUIX 配色用手动值 |
| `ui/screen/HomeScreen.kt` | 232 | `settings.playerThemeMode.resolve(settings.darkMode)` | FOLLOW_GLOBAL 时歌词页主题用手动值 |
| `ui/screen/SettingsPages.kt` | 79 | `s.playerThemeMode.resolve(s.darkMode)` | 同上（另一处） |
| `ui/screen/AppearancePage.kt` | 114 | 见 1.1 | 参考色判定错 |

`PlayerTheme.resolve(globalDark)` 的签名（`data/PlayerTheme.kt:169`）：

```kotlin
fun resolve(globalDark: Boolean): PlayerTheme = when (this) {
    FOLLOW_GLOBAL -> if (globalDark) PlayerTheme.DARK else PlayerTheme.LIGHT
    DARK -> PlayerTheme.DARK
    LIGHT -> PlayerTheme.LIGHT
}
```

参数名就叫 `globalDark` —— 应该传 `effectiveDark`，实际传了 `settings.darkMode`。

**复现条件（任务书指定的关键场景）**

系统夜间 + `darkModeFollowSystem = true` + `darkMode = false`（手动值仍是浅色，因为用户从未手动切过）：

- `effectiveDark = true`（系统夜间生效）
- `MiuixTheme(colors = if (settings.darkMode = false))` → **用浅色配色**
- 结果：整个 App 是深色，但 MIUIX 的设置壳是浅色 → **割裂**
- `HomeScreen` 的 `FOLLOW_GLOBAL` → `resolve(false)` → **浅色歌词主题**

**用户可见症状**：系统切到夜间后，歌词页和设置页主题不一致；
部分区域仍是白天配色。

### 1.3 OLED 纯黑生效条件

`MainActivity:169` `oled = settings.oledBlack` —— 传给 `AppTheme`。
但 `MiuixTheme`（710/786）里是 `if (settings.darkMode) { if (settings.oledBlack) 纯黑 }`。

**问题**：MiuixTheme 的分支用手动值判断"是否深色"，于是
`darkModeFollowSystem = true` + 系统夜间 + `darkMode = false` 时：
- 走 `else` 分支（浅色）
- **OLED 纯黑完全不生效**，即使 `oledBlack = true`

任务书 2.1 第 6 条"OLED 纯黑只能在实际深色模式下生效" —— 当前是
"只在手动深色下生效"，跟随系统时失效。

### 1.4 计划

1. 新增 `LocalEffectiveDark` CompositionLocal（`ui/theme/`），
   由 `MainActivity` 在 `AppTheme` 外层提供一次
2. 删除 `SettingsScreen:184/185` 的重复计算，改读 `LocalEffectiveDark.current`
3. 修 `AppearancePage:114` 改为读 CompositionLocal
4. `MainActivity:710/786` 的 MiuixTheme 改用 `effectiveDark`
5. `HomeScreen:232` / `SettingsPages:79` 的 `resolve()` 实参改为 `effectiveDark`
6. `darkMode` / `darkModeFollowSystem` 字段**保留**（用户手动值仍需要）

---

## 二、快捷主题按钮语义错误

### 2.1 现状

`ui/screen/SettingsScreen.kt` 的主题按钮：图标按 `effectiveDark` 显示（"点下去会变成什么"），
但调用的是 `SettingsStore.toggleDarkMode()`：

`util/SettingsStore.kt:600-610`

```kotlin
fun toggleDarkMode() {
    prefs.edit().putBoolean(KEY_DARK_TOUCHED, true).apply()
    update { s ->
        s.copy(darkMode = !s.darkMode, darkModeFollowSystem = false)
    }
}
```

**缺陷**：`darkMode = !s.darkMode` 翻的是**手动值**，不是 `!effectiveDark`。

### 2.2 复现条件（任务书指定的关键场景）

系统夜间 + 跟随系统开 + 手动 `darkMode = false`：

1. 按钮图标：`effectiveDark = true` → 显示"太阳"（表示点下去变浅色）
2. 点击 → `darkMode = !false = true`，`followSystem = false`
3. 结果 `effectiveDark = true` → **仍是深色**
4. 用户看到：点了按钮，图标变成"月亮"，但**界面一点没变**

这是"按钮看起来是坏的"的真实成因。

### 2.3 计划

`toggleDarkMode()` 需要知道 `effectiveDark`。两个方案：

- **A**：`toggleDarkMode(effectiveDark: Boolean)`，由调用方传入
- **B**：`toggleDarkMode()` 内部自己算（需注入 `isSystemInDarkTheme`）

选 **A**：`SettingsStore` 是纯数据层，不应依赖 Compose 的 `isSystemInDarkTheme()`。
调用方（SettingsScreen / AppearancePage）本来就有 `effectiveDark`。

新语义：

```kotlin
fun setDarkTheme(targetDark: Boolean) {
    prefs.edit().putBoolean(KEY_DARK_TOUCHED, true).apply()
    update { s ->
        // 一次性写入：目标值 + 关闭跟随，不允许分两次（中间状态会闪）
        s.copy(darkMode = targetDark, darkModeFollowSystem = false)
    }
}
```

`toggleDarkMode()` 保留但标注 deprecated（若有其他调用方）。

### 2.4 需一并检查的点

- `AppearancePage:106` 的手动"夜间模式"开关 `checked = s.darkMode` ——
  这是**手动值**，语义正确（它就是这个意思），但要确认开启时是否自动关跟随
- `AppearancePage:96` 的"跟随系统"开关 `checked = s.darkModeFollowSystem` —— 正确
- `AppearancePage:120` 的 OLED 开关：`checked = s.oledBlack`，
  但**只在深色下有意义**，浅色时应禁用或提示

---

## 三、悬浮窗横屏 / 窄屏

### 3.1 取色盘高度：只靠"横竖屏"猜数值，无任何测量

`ui/overlay/OverlayContent.kt:166-167`

```kotlin
val compact = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
val wheelSize = if (compact) 110.dp else 180.dp
```

注释（163~165 行）自己写着：
> "横屏高度只有竖屏的一半左右，180dp 取色盘会把窗口撑出屏幕，底部的取消/确定就点不到。横屏时缩到 110dp。"

**缺陷**：
1. `wheelSize` 只控制**圆盘**，不代表整个取色面板高度
2. 面板总高度 = 顶部（取消/确定/RGB 读数）+ 颜色预览 + 圆盘（wheelSize）
   + 明度滑条 + 透明度滑条 + 内边距与间距 —— 这些**都没有参与计算**
3. 判据是"横竖屏"，不是**实际可用高度**：分屏、自由窗口、21:9 都覆盖不到
4. 无任何滚动兜底 —— 高度不够时直接溢出不可达

**ColorWheel 的真实结构**（`ui/components/ColorWheel.kt`）需要实测确认各段高度，
不能凭 wheelSize 推断。

### 3.2 工具栏：单行 Row，无宽度自适应

`OverlayContent.kt:363-408`：单行 `Row` 含 7 个元素
（`A-` / 字号文本 / `A+` / 逐字 / 颜色 / 透明 / 锁定），
`horizontalArrangement = spacedBy(10.dp)`，**没有任何宽度判断或换行**。

窄屏 / 分屏 / 自由窗口下必然溢出。溢出的可能是**右侧的"透明"和"锁定"**
—— 正好是最需要能点的两个。

### 3.3 窗口边界：像素单位 + 只用完整屏幕矩形

`ui/overlay/OverlayWindow.kt:224, 233`

```kotlin
val clampedX = params.x.coerceIn(-(screenW - MIN_VISIBLE_PX), screenW - MIN_VISIBLE_PX)
...
private val MIN_VISIBLE_PX = 200
```

**缺陷**：
1. `200` 是**像素**，不是 dp。1080p 屏上约 66dp，高 dpi 上更少
2. `screenW` 来自 `currentWindowMetrics.bounds`（完整矩形）
   —— 没有扣掉状态栏 / 导航栏 / 刘海 / 挖孔
3. 横屏时系统栏在左右两侧，`screenW` 包含不可用区域
4. 无 `FLAG_LAYOUT_NO_LIMITS` 处理说明（需确认是否用了）

### 3.4 计划

- 取色面板：`BoxWithConstraints` 取实际可用高度，按"面板内容总高 vs 可用高"决定
  圆盘尺寸与是否启用垂直滚动；取消/确定固定在滚动区外（始终可达）
- 工具栏：`BoxWithConstraints` 判宽，够宽单行、不够换两行；不用
  `horizontalScroll`（会让"锁定"滚出视野）
- 边界：改 dp；用 `WindowInsets` 算真实可用区域；旋转/尺寸变化后重新 clamp

---

## 四、MediaNotificationListener 主线程 Binder

### 4.1 现状

`media/MediaNotificationListener.kt` 有 **3 处**直接调 `PlaybackMonitor.update()`：

| 行 | 回调 |
| --- | --- |
| 64 | `onListenerConnected()` |
| 109 | `onNotificationPosted()` |
| 116 | `onNotificationRemoved()` |

**这三处都在系统回调线程上执行**（`NotificationListenerService` 的回调默认走主线程）。

### 4.2 调用链（已验证）

```
PlaybackMonitor.update()
  → MediaSessionWatcher.best()
    → snapshots()
      → MediaController.metadata          ← 跨进程 Binder IPC
      → MediaController.playbackState     ← 跨进程 Binder IPC
```

`MediaSessionWatcher.kt:60-75` 的注释早已记录过这个坑（Callback 已从主线程 Handler
挪到 HandlerThread），但**通知回调这条路径没走那个 HandlerThread**。

### 4.3 用户可见症状

播放器进程 GC / 被系统降权时，通知回调在主线程等 Binder →
主线程被卡 → 掉帧 / 短暂无响应 / 严重时 ANR。

`onNotificationPosted` 尤其密集：很多播放器每次进度更新都发通知。

### 4.4 计划

统一后台刷新入口（去抖 + 顺序保证）：

```
MediaNotificationListener / onResume / 看门狗
        ↓ 全部走同一个入口
PlaybackMonitor.requestRefresh(reason)
        ↓ 内部
  · 若已有在途查询 → 标记 pending，丢弃重复请求（合并）
  · 在 AppScope.io 上执行 update()
  · 用 generation 保证旧结果不覆盖新状态
```

---

## 五、PlaybackMonitor ticker 生命周期（并发启动窗口）

### 5.1 现状

`media/PlaybackMonitor.kt` `startTicker()`：

```kotlin
fun startTicker(scope: CoroutineScope) {
    val myGate = Any()          // ← 第 3 行，synchronized 之外
    _tickerGate = myGate        // ← 第 4 行，synchronized 之外
    scope.launch { ... }        // 旧代码（已改）
    synchronized(collectorLock) {
        collectorJob?.cancel()
        collectorJob = scope.launch { runTickerCollector(myGate) }
    }
}
```

**缺陷**：`myGate` 的创建与 `_tickerGate` 赋值在锁外。
两线程并发调用时：

```
A: myGate=A, _tickerGate=A
B: myGate=B, _tickerGate=B
A: 进锁 → cancel(旧) → collectorJob = launch(用 gate A)
B: 进锁 → cancel(A 的 job) → collectorJob = launch(用 gate B)
```

结果看起来是对的（最终只有 B 活着，A 被 cancel）。
**但**：A 的 `_tickerGate` 赋值在 B 之后被覆盖前，
A 的 collector 可能已经跑起来并读了 `_tickerGate == B`
→ A 的 collector 认为自己已换代 → 立即 `return@collect` 退出
→ 而 B 的还没启动 → **窗口期无 collector**（短暂漏更新）

更隐蔽的问题：`_tickerGate` 是普通 `var`（非 volatile 非原子），
`runTickerCollector` 读它时可能读到旧值。

### 5.2 任务书明确要求

> 1. gate 的创建、替换和 collectorJob 的取消/更新使用一致的同步策略
> 3. 不允许旧 collector 在新一代启动后重新创建 tickJob
> 4. 不允许旧 Job 的 finally 修改新 Job 的状态

### 5.3 计划

把 `myGate` 的创建 + `_tickerGate` 赋值 + `collectorJob` 的 cancel/替换
**全部放进同一个 `synchronized(collectorLock)`**。
`launch` 本身不放在锁内（避免在锁里做挂起工作）——
只把"决定谁是当前代"这件事串行化，协程启动可以在锁外。

---

## 六、OverlayController 窗口线程约束

### 6.1 现状（大部分已正确）

`ui/overlay/OverlayController.kt` 已有明确的主线程切换：

- 79 `fun attach(context: Context)` — 需确认内部
- 121~124 注释：「判定与 IO 解耦，但 addView / removeView / updateViewLayout
  必须主线程……它内部用 withContext(Dispatchers.Main)」
- 191 `withContext(Dispatchers.Main.immediate) { block() }`
- 189 注释记录了踩坑：「能在 withContext 里表达的语义就不要手写判断

### 6.2 需实际核实（不能只信注释）

必须逐个确认：
- `attach()` / `detach()` / `show()` / `hide()` 是否都经过 `onMain`
- 是否存在**未经过** `onMain` 就调 `WindowManager` 的路径
- 重复 `attach` / `detach` 是否有幂等保护
- 权限撤销时状态是否一致

**这一项先核实，若已修好则不重复修改（任务书 1.6 要求）。**

---

## 七、无效设置与文档

### 7.1 `sourceCookies` 是死字段

```
util/SettingsStore.kt:122   val sourceCookies: Map<String, String> = emptyMap(),   ← 字段定义
util/SettingsStore.kt:675   sourceCookies = emptyMap(),                            ← 反序列化时丢弃
lyric/source/NeteaseSource.kt:103   注释：「因此这里不再读取 Settings.sourceCookies」
```

**结论**：字段存在但**零读取**，且反序列化时直接置空 —— 历史数据本身已被丢弃。

**处置**：删除字段与相关序列化逻辑（`675` 行那处），
**保留** 反序列化时对该 key 的忽略（避免旧数据解析异常）。
任务书 7 条 3：「如果需要兼容旧数据，保留迁移读取，但不要伪装成有效功能」——
这里连迁移都不需要（数据已在 675 行被丢弃多年），直接删字段。

### 7.2 文档待核对项

需要逐条对代码核实（不凭印象）：

| 项 | 核实方法 |
| --- | --- |
| 匹配阈值 | 对比 `CandidateMatcher.SCORE_LADDER` 实际值 `1.00…0.70` 与 README 描述 |
| QQ 来源优先级 | 对比 `LyricRepository.allSources` 实际顺序 |
| `README_EN.md` 引用 | `grep README_EN` 确认是否存在于仓库；不存在则删引用 |
| 支持的歌词源 | 对比 `allSources` 实际列表 |
| 缓存时长 | 对比 `LyricDiskCache` 的 TTL 常量 + `CachePolicy` |
| 权限与隐私 | 对比 AndroidManifest 实际声明的权限 |
| Music Haptics | 确认 README 是否有该功能说明 |

---

## 八、执行计划（四个批次）

### 第一批：主题状态统一 + 快捷按钮（P0）

1. 新增 `LocalEffectiveDark`
2. 删除 `SettingsScreen` 重复计算、修 `AppearancePage:114`
3. `MainActivity` 两处 MiuixTheme 改 `effectiveDark`
4. `HomeScreen:232` / `SettingsPages:79` 的 `resolve()` 改传 `effectiveDark`
5. `toggleDarkMode` → `setDarkTheme(targetDark)`，一次性写入
6. 测试：主题组合矩阵（8 种）+ 快捷按钮状态转换

### 第二批：悬浮窗横屏 / 窄屏 / 边界（P0）

1. 取色面板：`BoxWithConstraints` + 实测高度 + 滚动兜底 + 取消/确定固定
2. 工具栏：按宽度单行/两行
3. 边界：dp + WindowInsets + 旋转后重新 clamp
4. 测试：布局测量断言（控件可见性/可点击性）

### 第三批：通知 Binder + ticker 生命周期（P1）

1. `PlaybackMonitor.requestRefresh()` 统一入口（去抖 + generation）
2. 三个通知回调改走该入口
3. `startTicker` 的 gate 创建/赋值/替换全部进锁
4. 测试：线程断言（Binder 不在主线程）+ 并发 startTicker

### 第四批：OverlayController 核实 + 死字段 + 文档（P1）

1. 逐个核实窗口操作的线程（已修则不重复改）
2. 删 `sourceCookies`
3. 逐条核对 README 七项
4. 最终报告

---

## 九、本轮不做

- 不新增产品功能
- 不做无关架构重构
- 不做 Rust 重写
- 不把"CI 绿"写成"真机正常"
- 不凭旧报告行号改代码（本审计的行号全部来自本次读取）

---

## 十、审计结论：任务书所列问题的当前实际状态

| # | 问题 | 当前是否仍存在 | 证据 |
| --- | --- | --- | --- |
| 2.1 | `effectiveDark` 三处独立实现，`AppearancePage` 那处错 | ✅ 存在 | `AppearancePage:114` 硬编码 false |
| 2.1 | MiuixTheme 用手动值 | ✅ 存在 | `MainActivity:710, 786` |
| 2.1 | `resolve()` 传手动值 | ✅ 存在 | `HomeScreen:232` / `SettingsPages:79` |
| 2.2 | 快捷按钮翻手动值 | ✅ 存在 | `SettingsStore:607` |
| 3.1 | 取色盘只按横竖屏猜数值 | ✅ 存在 | `OverlayContent:166-167` |
| 3.2 | 工具栏单行无自适应 | ✅ 存在 | `OverlayContent:363-408` |
| 3.3 | `MIN_VISIBLE_PX=200` 像素 | ✅ 存在 | `OverlayWindow:233` |
| 4 | 通知回调主线程 Binder | ✅ 存在 | `MediaNotificationListener:64,109,116` |
| 5 | ticker gate 在锁外 | ✅ 存在 | `startTicker` 第 3-4 行 |
| 6 | OverlayController 线程 | 🟡 **大部分已修**，需逐路径核实 | 已有 `withContext(Main.immediate)` |
| 7 | `sourceCookies` 死字段 | ✅ 存在 | 字段在、零读取 |

**未发现"已经修好却被重复列出"的项**（除第 6 项需核实）。