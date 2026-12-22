# AutoLyrics 全项目改造方案

> 编写时间：2026-12-21
> 统计基线：主源码 36,603 行 / 测试 16,449 行 / 53 个全局单例 / 71 字段 Settings
> **本文件只做方案，不含任何代码改动**

---

## 0. 先说结论：这个项目的问题不在「代码质量」

我统计完整个项目后，判断和你可能预期的不一样。

这个项目的**逻辑层质量很高**：
- 16,449 行测试，覆盖了所有容易出错的纯逻辑（解析、缓存、匹配、状态机）
- 零 `TODO` / `FIXME` / `HACK`（我 grep 过，一条都没有）
- 每个反直觉的实现都有注释解释「为什么不能那样做」
- 一个 36,603 行的个人项目有 60 个测试文件，这个比例不低

**真正的问题有三个，都不是「写得烂」，而是「规模越过了某个临界点」：**

| # | 问题 | 量化证据 | 后果 |
|---|---|---|---|
| 1 | **测试与代码量的错位** | 最大的 3 个模块（ui/screen 7,802 + util 4,200 + media 4,052）合计 16,054 行，测试覆盖接近于零 | 任何视觉/编排改动都无法自动验证 |
| 2 | **注释记录了修复史而非当前契约** | 注释 18,334 行 = 代码的 100%；其中 1,210 处引用 151 个不同版本号 | 改动前必须考古，而考古结论常常是错的 |
| 3 | **53 个全局可变单例 + 71 字段 Settings** | `PlaybackMonitor` 一个对象 30 个可变状态；24 处订阅整个 Settings | 改动的影响面无法静态确定 |

这三条互相放大：**因为没有测试保护，所以每次改动都要在注释里详细记录「为什么这么改」；
注释越写越多，下次改动前的考古成本越高；考古成本越高，越倾向于「整体重写」而不是「局部修改」。**

这个循环必须打断，否则任何新功能（AMLL 那批动效）加进来都会加速它。

---

## 1. 现状测绘

### 1.1 规模分布

```
模块                    行数     占比    测试文件
ui/screen               7,802    21.3%     0
lyric                   5,803    15.9%    21
util                    4,200    11.5%     5
media                   4,052    11.1%     8
ui/components           3,979    10.9%     1
lyric/source            2,216     6.1%     3
ui/overlay              2,156     5.9%     3
lyric/parser              961     2.6%     2
ui (root)               3,408     9.3%     8
ui/notify                 605     1.7%     1
data                      611     1.7%     0
ui/theme                  488     1.3%     3
i18n                      107     0.3%     0
App.kt                    215     0.6%     0
─────────────────────────────────────────────
主源码                 36,603   100%      60
```

### 1.2 单文件风险热区（>800 行）

| 文件 | 行数 | 职责 | 被测 |
|---|---|---|---|
| `MediaSessionWatcher.kt` | 1,630 | MediaSession 建链 / 重连 / 状态 | 部分 |
| `HomeScreen.kt` | 1,581 | 主页面（状态汇总 + 歌词列表 + 背景） | **无** |
| `LyricRepository.kt` | 1,457 | 取词编排 / 候选打分 / 缓存决策 | 21 个 |
| `AlbumBackdrop.kt` | 1,252 | 封面 / 取色 / 流光背景 | **无** |
| `PlaybackMonitor.kt` | 1,201 | 播放状态 + 位置 + 封面上报 | 部分 |
| `LyricEngine.kt` | 1,197 | 歌词加载 + 下标循环 | 部分 |
| `MainActivity.kt` | 1,135 | 壳层 / 转场编排 | 部分 |
| `DebugScreen.kt` | 1,101 | 诊断页 | **无** |
| `CustomFont.kt` | 965 | 可变字体解析 / 字重覆盖 | 部分 |
| `SettingsStore.kt` | 954 | 71 字段持久化 | 部分 |
| `OverlayContent.kt` | 916 | 悬浮窗内容 | **无** |
| `LyricText.kt` | 803 | 逐字擦除渲染 | **无** |

### 1.3 依赖方向的实际状况

理想的分层是 `ui → lyric/media → data/util`。实际有**两处反向依赖**：

```
media/PlaybackMonitor.kt      → import ui.components.AlbumArt   ← 反向
media/MediaSessionWatcher.kt  → import ui.components.AlbumArt   ← 反向
media/LyricsForegroundService → import ui.notify.NotifyLyrics   ← 反向
media/MediaNotificationListener → import ui.notify.NotifyLyrics ← 反向
media/*                       → import ui.overlay.OverlayController ← 反向
util/CacheCleaner.kt          → import lyric.LyricRepository     ← 反向
util/Permissions.kt           → import media.MediaNotificationListener ← 反向
```

**根因不是「分层没想清楚」，而是 `AlbumArt` 被放错了层。**
它是一个纯数据加载器（Coil 取图 + Bitmap 缩放），没有任何 UI 逻辑，
但因为它「服务于封面显示」，被放进了 `ui.components`。
`media` 层需要用它的那一刻，反向依赖就产生了。

同理 `NotifyLyrics` / `OverlayController`：它们被 `media` 层调用，
说明它们的本质是「输出端」而不是「UI 组件」。

### 1.4 全局单例的实际形态

53 个 `object`，其中 20 个带可变状态。最重的三个：

```
PlaybackMonitor        30 个可变状态（含 4 个仅诊断用的 @Volatile）
KaraokeDiagnostics     20 个
MediaSessionWatcher    18 个
```

**注意 `PlaybackMonitor` 里有 4 个字段的注释明确写着「只用于诊断，不参与任何生产计算」。**
这说明诊断代码正在向生产对象里渗透——这是一个可识别的腐化信号。

### 1.5 Settings 的结构问题

`Settings` 是 71 字段的 data class，`SettingsStore.settings: StateFlow<Settings>`。
`MutableStateFlow` 按 `equals` 去重，所以**只有值真的变了才发射**，这点设计是对的。

但问题在订阅端：**24 处 `collectAsState()` 拿的是整个 Settings 对象**。
改任何一个字段，这 24 个订阅者全部收到新对象、全部重组。

`HOMESCREEN_SPLIT_ASSESSMENT.md` 里算过：页面级重组约 0.2 次/秒，所以**现在的性能不是问题**。
但如果改造后要做「设置项实时预览」（改一个滑块立刻看到效果），
这个结构会让每一次拖动都重组整页。

---

## 2. 改造的三个目标

不要一次追求「架构完美」。设三个可验收的目标：

### 目标 A：让视觉改动能被验证

**验收标准**：AMLL 那批动效（辉光 / 亮度层 / 逐词遮罩）落地后，
任一改动能在 **30 秒内**判断「有没有破坏别的东西」，而不是靠肉眼逐项点。

**手段**：
- 把渲染里的**纯计算**抽出来（边界位置、透明度曲线、弹簧位置、断行结果、编舞时间）
- 建立**截图基线**（golden test）：一组固定的歌词 + 固定的时间点 → 截图 → 像素对比

**为什么这是第一目标**：没有它，后面所有改造都是盲改。

### 目标 B：让「改一处」的影响面可静态确定

**验收标准**：改 `AlbumArt` 不需要 grep 全项目找谁在用；
改 `PlaybackMonitor` 的一个字段，能说清哪些 UI 会重组。

**手段**：
- 修正 3 处分层错误（`AlbumArt` / `NotifyLyrics` / `OverlayController` 的归属）
- 把 `Settings` 的订阅从「整个对象」改成「按字段 selector」
- 把诊断字段从生产对象里挪出去

### 目标 C：让注释回到「当前契约」

**验收标准**：打开任一文件，先看到的是「这个函数现在保证什么」，
需要历史时才去 CHANGELOG 查。

**手段**：不是删注释（那会丢掉真正的知识），而是**分类**：
- 保留：「为什么必须这样」（反直觉的约束、踩过的坑、性能取舍）
- 搬到 CHANGELOG：「v1.19.203 改了什么、为什么改」
- 删除：「改前的代码长什么样」（版本控制里有）

---

## 3. 改造的六个阶段

### 阶段 0 — 建立安全网（**必须最先做**）

这一阶段**不改任何生产代码**。它只增加验证能力。

| 任务 | 内容 | 产出 |
|---|---|---|
| 0.1 | 抽出纯计算并补测：`computeRowProgress`、`FlowingLightFrames.alphaStep`、`ContrastColor`、`AlbumTextColor` | 4 个测试文件 |
| 0.2 | 建立「歌词渲染」的测试夹具：一组固定的 `Lyric`（含逐字、含长句、含译文）+ 一组固定的时间点 | `TestLyrics.kt` |
| 0.3 | 截图基线：用 `Paparazzi` 或 `Roborazzi`（JVM 上的 Compose 渲染） | 基线图 + 对比脚本 |
| 0.4 | 接线：让 `./gradlew test` 同时跑逻辑测试与截图对比 | CI 可用 |

**关于 0.3 的技术选择**

| 方案 | 是否需要模拟器 | 速度 | 风险 |
|---|---|---|---|
| `Paparazzi` | 不需要（JVM + layoutlib） | 快 | 对 `BlurMaskFilter` / `RenderEffect` 支持有限 |
| `Roborazzi` | 需要 Robolectric | 中 | 同样对原生 Canvas 支持有限 |
| 仪器化截图 | 需要真机/模拟器 | 慢 | 覆盖最全 |

**建议：Paparazzi 起步**，只覆盖「文字布局 + 颜色 + 位置」这类能用 layoutlib 渲染的部分。
辉光一旦用 `BlurMaskFilter`（原生 Canvas），Paparazzi 拍不出来——**这一块仍要靠真机**。
但即使只有 60% 的 UI 能自动对比，也已经把「盲改」变成「半盲改」。

**工期**：约 3 天。**收益**：后面所有阶段都受益。

> ⚠️ 如果这一阶段不做，后面所有阶段都必须「一次只改一处、每处单独发版」。
> 那是可行的，但总工期会更长（因为每项都要你实测一次）。

---

### 阶段 1 — 分层修正（低风险，纯搬迁）

**这一阶段不改变任何行为**，只移动文件和改 import。

#### 1.1 `AlbumArt` 迁到 `media`

```
ui/components/AlbumBackdrop.kt（object AlbumArt 部分）
  → media/AlbumArtLoader.kt
```

理由：它是 Coil 取图 + Bitmap 缩放，零 UI 逻辑。
迁走后，`PlaybackMonitor` 和 `MediaSessionWatcher` 的反向依赖自动消失。

**注意**：`AlbumBackdrop.kt` 1,252 行里同时有 `AlbumArt`（数据）和 `FluidBackdrop`（渲染）
两个 object。这一步只搬 `AlbumArt`，渲染部分不动。

#### 1.2 `NotifyLyrics` / `OverlayController` 的归属重新判定

这两个不是「UI 组件」，而是「**输出端**」——它们把歌词推送到通知栏/悬浮窗。
`media/LyricsForegroundService` 需要调它们，说明它们和 `media` 是同一层。

三个选项：

| 方案 | 做法 | 评价 |
|---|---|---|
| A | 迁到 `ui/output/`，`media` 依赖它 | 仍然是反向依赖，只是换了个名字 |
| B | 迁到 `media/` | 消掉反向依赖，但 `OverlayController` 确实含 Compose 代码 |
| C | 定义 `LyricOutput` 接口在 `media`，实现留在 `ui`，由 `App.kt` 注入 | **最干净**，但要引入一个接口层 |

**建议 C，但分两步**：先加接口（`media` 只依赖接口），实现先不动位置。
这样反向依赖立刻消失，物理搬迁可以延后。

#### 1.3 `util` 层的业务依赖

`util/CacheCleaner` 依赖 `lyric/LyricRepository`、`util/Permissions` 依赖
`media/MediaNotificationListener`——这两个是「工具类里塞了业务编排」。

`CacheCleaner` 本质是「缓存清理的编排」，应该属于 `lyric`；
`Permissions` 是「权限判定」，它读 `MediaNotificationListener` 只是为了知道「要不要请求通知权限」。
后者可以改成传参（`fun notificationListenerGranted(context, listenerClass: Class<*>)`），
或者干脆把 `Permissions` 留在 `util` 但只保留纯判定。

**工期**：约 2 天。**收益**：依赖图变单向，后续改动的影响面可静态推导。

---

### 阶段 2 — Settings 订阅改造（中风险）

#### 2.1 问题精确定位

现在：
```kotlin
val settings by SettingsStore.settings.collectAsState()   // 拿 71 个字段
// 然后只用 settings.fontSizeSp
```

改任一字段 → 整个 Settings 对象变化 → 所有 24 处订阅者重组。

#### 2.2 三个可选粒度

| 方案 | 做法 | 改动量 | 收益 |
|---|---|---|---|
| A | 引入 `SettingsSelector`，`select { it.fontSizeSp }` | 每个字段一个 selector | 最精确，但要写 71 个 |
| B | 拆成多个 `StateFlow`：`AppearanceSettings` / `PlaybackSettings` / `CacheSettings` / `UiSettings` | 改 `SettingsStore` 与所有读取点 | 中等，24 处订阅按用途分组 |
| C | 保持单一 Settings，但在 UI 层用 `derivedStateOf` 包一层 | 只改订阅端 | 最小，也最不彻底 |

**建议 B**。理由：
- A 的 71 个 selector 是维护负担，且大部分字段很少变
- C 只是把重组延后一层，`equals` 仍会比较整个对象（71 字段的 equals 每次订阅都跑，虽然不贵但不是零）
- B 让「哪一类设置影响哪个模块」变成**类型上的事实**，而不是靠人记

**拆法建议**（按变化频率与消费方分组）：

| 新类 | 字段示例 | 消费者 |
|---|---|---|
| `AppearanceSettings` | fontSize、darkMode、uiStyle、accentColor、oledBlack、customFont* | Theme / 各设置页 |
| `LyricSettings` | wordByWord、showTranslation、lyricCentered、inAppTextColor、globalOffset、precisionMode | HomeScreen / Overlay |
| `OverlaySettings` | overlayEnabled、overlayY、overlayLocked、overlayTextColor、overlayLineMode、blockedPackages | OverlayController |
| `SourceSettings` | sourceOrder、enabledSources、sourceOverride、sourceOverrideCandidate、artistAliases | LyricRepository |
| `CacheSettings` | cacheTtlDays、cacheNegativeTtlDays、cacheMaxFiles、cacheMaxMegabytes | CacheCleaner |
| `MiscSettings` | 其余 | 零散 |

**关键设计**：`Settings` 仍保留为**持久化层**的聚合对象（写盘时一次性写全），
但 `SettingsStore` 对外暴露的是 6 个分组的 `StateFlow`。
这样持久化格式不变，缓存与迁移逻辑不用改。

#### 2.3 迁移策略（必须能滚动发布）

```
第 1 步：新增 6 个分组 StateFlow，与旧 settings 并存（双写）
第 2 步：逐个把订阅点迁到新 flow，迁移完一个删一个旧引用
第 3 步：全部迁完后删掉旧的 settings StateFlow
```

每一步都能单独发版、单独回滚。

**风险**：中。`Settings` 有 71 个字段，双写期间可能漏字段。
**缓解**：加一个测试，断言「6 个分组的所有字段并集 == 原 Settings 的字段集」。
这个测试可以自动发现漏掉的字段。

**工期**：约 4 天。

---

### 阶段 3 — 诊断代码剥离（低风险）

`PlaybackMonitor` 里有 4 个字段的注释写着「只用于诊断」。
`KaraokeDiagnostics` 837 行、`KaraokeTimelineRecorder` 也在生产路径上。

**目标**：生产对象只保留生产状态，诊断数据从旁路采集。

#### 3.1 具体做法

```
新建 lyric/diagnostics/ 包
  PlaybackDiagnostics.kt     ← rawPosition / positionUpdatedAt 等挪进来
  KaraokeDiagnostics.kt      ← 搬迁
  KaraokeTimelineRecorder.kt ← 搬迁
```

生产对象只在**关键点**发出事件（`PlaybackMonitor` 推位置时调一次 `diagnostics.onPosition(...)`），
诊断对象自己维护历史。`DebugScreen` 只读诊断对象。

**收益**：
- `PlaybackMonitor` 的 30 个可变状态会降到 26 个左右
- 诊断开关关闭时，生产路径只多一次空函数调用（可以内联掉）
- 诊断代码可以独立演进，不必担心影响生产

**工期**：约 2 天。

---

### 阶段 4 — 注释分类与迁移（**工作量最大，但可分批**）

#### 4.1 分类规则

对每一段注释，问三个问题：

1. **它描述的是「当前必须这样」吗？** → 保留，精简到 3 行以内
2. **它描述的是「以前怎样、为什么改」吗？** → 搬到 `CHANGELOG.md`（如果还没有）
3. **它描述的是「改前的代码长什么样」吗？** → 删除（git 里有）

#### 4.2 具体例子（从真实注释改写）

**改前**（`LyricText.kt` 的实际风格，约 300 字）：
```
 * ## v1.7.0 那版为什么不满足
 * 旧实现给每个字各挂一条自己的横向渐变...
 * 三个问题：
 * 1. 时间分辨率不够（主因）...
 * 2. 字与字之间没有连续过渡...
 * 3. 粗细会跳...
```

**改后**（约 40 字）：
```
 * 擦除边界必须是**整行累计量**，不能每个字各挂一条渐变：
 * 后者的边界在字与字之间是硬的，且时间分辨率受轮询频率限制。
```

「v1.7.0 那版的三个问题」搬进 CHANGELOG 的 v1.8.3 条目。

#### 4.3 分批策略（按文件风险从低到高）

| 批 | 文件 | 行数 |
|---|---|---|
| 1 | `ui/theme/`、`i18n/`、`data/` | 1,206 |
| 2 | `lyric/parser/`、`lyric/source/` | 3,177 |
| 3 | `util/`（除 CustomFont） | 3,235 |
| 4 | `lyric/`（除 parser/source） | 5,803 |
| 5 | `media/` | 4,052 |
| 6 | `ui/components/` + `ui/overlay/` | 6,135 |
| 7 | `ui/screen/` + `ui/` root | 11,210 |

**每批的风险**：几乎为零（只改注释），但**必须保证不改变可编译性**。
建议加一个静态检查：注释迁移后 `./gradlew assembleDebug` 必须通过。

**工期**：每批 0.5~1 天，合计约 5 天。

#### 4.4 不要做的事

**不要**「为了简洁而删掉所有教训」。
这个项目最有价值的资产就是那些「为什么不能那样做」的记录——
例如「不能对词文本做 trim」（英文粘连）、「不能用低饱和度识别占位图」（logo 会被误判）、
「24fps 推进不够细」（量化误差）。

这些**必须保留**，只是要压缩到能一眼看完的长度。

---

### 阶段 5 — 渲染层重构（**与 AMLL 动效合并做**）

这部分与 `p0-p1-p2-implementation-plan.md` 重叠。这里只补充**架构视角**的调整：

#### 5.1 `HomeScreen` 的拆分（第三次评估）

`HOMESCREEN_SPLIT_ASSESSMENT.md` 结论是「不拆」，理由是「拆出去收益小」。
那个结论在当时是对的，但**如果要做 AMLL 的动效，前提变了**：

- 辉光、亮度层、逐词遮罩都要改 `AppleLyricLine`
- 如果 `AppleLyricLine` 还在 1,581 行的 `HomeScreen.kt` 里，每次改都要在巨型文件里找

**建议**：把歌词渲染相关整体抽成 `ui/lyric/` 包：

```
ui/lyric/
  LyricList.kt          ← 列表容器（现在的 AppleLyricList）
  LyricLine.kt          ← 单行（现在的 AppleLyricLine）
  LyricText.kt          ← 逐字渲染（现在在 ui/components）
  LyricEmphasis.kt      ← 新增，辉光
  LyricBrightness.kt    ← 新增，亮度层
  LyricLayoutEngine.kt  ← 新增，布局计算（纯函数）
```

抽完后 `HomeScreen.kt` 预计从 1,581 降到 **600~700 行**（只剩状态汇总 + 页面骨架）。
这个规模才是「可读」的。

#### 5.2 布局计算的分离（为 ⑦ 铺路）

不管最终做不做「放弃 LazyColumn」，**都应该把布局计算从 UI 里抽出来**：

```
LyricLayoutEngine（纯函数）
  输入：行高数组、焦点行索引、容器高度、对齐锚点
  输出：每行的目标 Y、可见范围
```

这个函数：
- 现在可以让 LazyColumn 用它算 `scrollOffset`（行为不变）
- 将来如果换绝对定位，直接复用它
- 可以完整单测（给定输入数组，断言输出数组）

这是 `p0-p1-p2-implementation-plan.md` 里 C0-a 的内容，
但从**架构角度**看，它属于「阶段 5 的前置」，而不是「⑦ 的前置」。

---

## 4. 阶段之间的依赖与推荐顺序

```
阶段 0（安全网）
   ↓ 必须最先，否则后面全在盲改
阶段 1（分层修正）──────┐
   ↓                    │ 可与阶段 0 并行（不冲突）
阶段 3（诊断剥离）──────┤
   ↓                    │
阶段 2（Settings 拆分）──┘
   ↓
阶段 4（注释迁移）← 可分 7 批，任意时刻插入
   ↓
阶段 5（渲染重构）← 与 AMLL 动效合并
```

**关键路径**：0 → 1 → 2 → 5。
阶段 3 和 4 是「并行支线」，可以在任何时候做。

---

## 5. 工期与取舍

| 阶段 | 内容 | 工期 | 用户可见变化 |
|---|---|---|---|
| 0 | 安全网 | 3 天 | 无 |
| 1 | 分层修正 | 2 天 | 无 |
| 2 | Settings 拆分 | 4 天 | 无 |
| 3 | 诊断剥离 | 2 天 | 无 |
| 4 | 注释迁移 | 5 天 | 无 |
| 5 | 渲染重构 + 动效 | 15~20 天 | **有** |
| | **合计** | **31~36 天** | |

**前 16 天完全无视觉变化。** 这是这个方案最大的特点，也是它最大的风险——
你会连续两周看不到任何东西，只有测试在增加。

### 如果想缩短

三个可砍的：

1. **阶段 4（注释）整批砍掉**，保留现状。代价是长期可维护性，好处是立刻省 5 天。
2. **阶段 2 用方案 C**（`derivedStateOf` 包一层）代替 B。省 3 天，但如果做「设置实时预览」会不够。
3. **阶段 0 的截图基线只做 Paparazzi 部分**，跳过仪器化。省 1 天，辉光仍需真机验。

三个**不能砍**的：

1. **阶段 0.1（纯计算抽测）**：这是唯一能自动验证动效正确性的东西
2. **阶段 1（分层）**：不修，后面的改动影响面永远无法静态确定
3. **阶段 3（诊断剥离）**：不做，`PlaybackMonitor` 会继续膨胀

---

## 6. 我建议的实际推进方式

**不要按阶段顺序一条道走完。**建议这样：

### 第 1 周：只做阶段 0.1 + 0.2

抽 4 个纯计算 + 建测试夹具。**做完立刻发一版**（零行为变化）。

这一周的目的不是「修东西」，是**验证这个方案本身可行**：
如果你发现「抽纯计算」在实际代码里做不到（比如 `computeRowProgress` 严重依赖 Compose 的 `TextLayoutResult`），
那说明阶段 0 的设想需要调整，早发现比晚发现好。

### 第 2~3 周：阶段 0.3 + 1 + 3

截图基线 + 分层修正 + 诊断剥离。三件事互不冲突，可并行。

### 第 4~5 周：阶段 2

Settings 拆分。这是唯一有「数据迁移」风险的一步，要留足时间。

### 第 6 周起：阶段 5，按 `p0-p1-p2-implementation-plan.md` 的批次

到这里才开始动视觉。

### 阶段 4（注释）分散在每周做一批

不单独排期。每完成一个阶段顺手清一批相关的注释。

---

## 7. 三个必须提前确认的前提

### 7.1 这个项目会长期维护吗

如果答案是「不确定」，那这个方案不值得做。
31~36 天的投入是为了「后续改动更快」，如果后续没有改动，投入就白费。

如果只是「想把 AMLL 那批动效加完就收工」，那正确做法是：
**跳过阶段 0/1/2/3/4，直接做阶段 5，并且一次只改一处、每处单独发版。**

### 7.2 你能接受连续 16 天看不到变化吗

不能接受的话，把阶段 5 提前、阶段 0 缩小到只做 0.1。
那样前 16 天里会有一半是「能看到的」。

代价是：没有截图基线，动效改动仍然靠肉眼；分层没修，改动的影响面仍然不清楚。

### 7.3 「放弃 LazyColumn」这个决定现在要不要定

`p0-p1-p2-implementation-plan.md` 里说它是分叉点。
从架构角度看，我的建议不变：**分三步，先抽布局引擎（阶段 5.2），再决定要不要换容器。**
抽布局引擎这一步无论走哪条路都是必需的。

---

## 8. 这份方案与之前两份的关系

| 文档 | 范围 | 关系 |
|---|---|---|
| `amll-motion-audit-2026-12-21.md` | AMLL 机制测绘 | **输入**：说明「能抄什么」 |
| `p0-p1-p2-implementation-plan.md` | 具体动效的实施批次 | **子集**：等于本文档的阶段 5 |
| `qrc-krc-tag-field-plan.md` | 单个数据字段的排查 | **支线**：独立于本文档 |
| **本文档** | 全项目架构改造 | **上位**：定义阶段 5 之前该做什么 |

如果本文档与 `p0-p1-p2-implementation-plan.md` 冲突，
以本文档为准（因为它多考虑了「动效落地前需要什么前提」）。

---

## 9. 一句话总结

这个项目的代码质量不差，问题是**规模越过了「靠注释和记忆维护」的临界点**：

- 16,054 行最复杂的代码没有测试
- 18,334 行注释里 1,210 处是版本考古
- 53 个全局单例让改动的影响面无法静态确定

改造的核心不是「重写」，而是**把验证能力建起来，把影响面变成可推导的**。
前 16 天不会看到任何视觉变化——这是这个方案最大的代价，也是它唯一能成立的原因。