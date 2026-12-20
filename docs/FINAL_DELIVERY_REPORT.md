# AutoLyrics 整改最终交付报告

> **版本：v1.19.199 · build277**
> **HEAD：`f52b7cc`（master，工作区干净，与远程同步）**
> **报告日期：2026-12-20**
>
> 本报告对应任务书《第十二部分：最终交付报告格式》的 A–H 八章。
> 所有数字均为本机脚本实测，不是从历史报告复制的。

---

## A. 实际仓库基线

| 项 | 实测值 |
| --- | --- |
| HEAD | `f52b7cc`（完整：`f52b7ccf…`，见 `git rev-parse HEAD`） |
| 分支 | `master`，与远程同步，工作区干净 |
| 版本 | `versionName = "1.19.199"` |
| build | `versionCode = 277` |
| 主源码 | **127 文件 / 18,416 行代码 / 18,959 行注释**（合计 39,874 行） |
| JVM 测试 | **58 文件 / 716 个 `@Test`** |
| Instrumentation | **6 文件 / 45 个 `@Test`** |
| docs | **45 个 .md**（含索引 `README.md`，报告 44 份） |
| CHANGELOG | 244 个版本段 |
| 顶层 object | 60 个 |
| CI 状态 | **success**（run `50619097893`，对应本 HEAD） |
| 本地环境 | **无 JDK、无 Android SDK、无 adb**。只有 Python / Node / Git |

### 起点与终点

| | 值 |
| --- | --- |
| 基线（任务书指定） | `5fd52f5` / v1.19.188 / build266 |
| 终点 | `f52b7cc` / v1.19.199 / build277 |
| 改动规模 | 60+ 文件，+6,600 / −800 行 |
| 提交数 | 18 个（每个功能独立提交） |
| 版本跨度 | build266 → 277（11 个 build，每个对应一批可发布的改动） |

### 测试规模变化

| 时点 | JVM | Instrumentation |
| --- | --- | --- |
| 基线 v1.19.188 | 591 | 49 |
| 终点 v1.19.199 | **716** | **45** |

Instrumentation 从 49 降到 45 是**删掉了 3 条纯反射测试 + 1 条结构调整**，
不是丢失覆盖 —— 详见 E 章。

---

## B. 原报告（任务书）逐项复审

判定标准：`确认` = 任务书说得对且确实存在；`部分确认` = 大方向对但细节有偏差；
`不成立` = 核实后认为任务书判断有误；`已修复` = 本轮已处理；`暂缓` = 未处理但有理由。

### B.1 第 3 章（歌词取词与缓存）

| 编号 | 原报告判断 | 最终判断 | 证据 | 是否修复 | 测试 |
| --- | --- | --- | --- | --- | --- |
| 3.1 | forced 缓存路径绕过 `CacheEpochGuard` | **确认** | `LyricRepository.kt:470` 裸 `memoryPut`，同文件 `:534` 自动路径有 `writeIfCurrent`。且另查出两处同形态（forced 命中磁盘回填、自动命中磁盘回填） | **已修复** | `CacheAdmissionTest` +6 |
| 3.2 | Lrclib 畸形响应被当成 empty | **确认** | `LrclibSource.kt:72` `if (body == null) return empty()`；精确接口有响应但解析失败时该行仍执行 | **已修复**（v1.19.199） | `SourceFetchDecisionTest` +6 |
| 3.3 | `LyricPerfTrace.recordParse` 零调用 | **确认** | 全仓库 1 处定义、0 处调用；DebugScreen 该字段恒为 `-` | **已修复**（接入真实解析点 + 新增 `beginLoad()` 清陈旧值） | 新建 `LyricPerfTraceTest` 5 条 |
| 3.4 | 手动重取闪空（重取时清空旧歌词） | **确认** | `fetch()` 无条件把 state 置为不含旧歌词的 LOADING | **暂缓**（用户明确要求保持现状） | — |
| 3.5 | 全部源失败语义审计 | **部分确认** | QQ/Netease/Kugou/Kuwo 的 `failed`/`none` 分支数分别为 13/3/8/5，均已区分；Lrclib 是唯一有缺陷的（见 3.2） | **已随 3.2 修复** | 同上 |

**3.4 暂缓的理由**：改成「保留旧歌词 + 显示刷新中」会改变用户可见行为，
且带来「刷新失败时旧歌词还在，用户以为更新了」的新问题。
任务书第十三部分要求「可能改变用户已习惯的产品行为时先给方案等确认」，
用户在阶段二明确选择保持现状。

### B.2 第 4 章（转场与导航）

| 编号 | 原报告判断 | 最终判断 | 证据 | 是否修复 | 测试 |
| --- | --- | --- | --- | --- | --- |
| 4.1 | `ShellTransitionController` 的 handoff 是死机制 | **部分确认** | handoff 确实只剩清理用途（主判据早已改为舞台结构证据），但它**不是 bug** —— 注释与实现一致。真正的问题是留下了三层死残留且注释仍把它写成关键判据 | **已修复**（删 `HANDOFF_TTL_MS`/`handoffAt`/`snapToRest`，`consumeHandoff()` 改 `clearGestureHandoff()`） | 阶段一已核实零引用 |
| 4.2 | 多指穿透（第二指继承第一指放行资格） | **确认** | `ShellTransitionHost.kt:460` 用 `changes.firstOrNull()` + 单个 `passThrough` 布尔 | **已修复**（新增 `ShellPointerOwnership` 按 PointerId 独立记账） | 新建 17 条 |
| 4.3 | 导航状态清理散落 | **确认** | `gotoLyricsTick` 只清 `overlay`/`subPage`，**漏 `subPageOrigin`** → 层级差一格 | **已修复**（`NavState.resetToLyricsRoot()`） | 新建 `NavStateResetTest` 7 条 |

**4.1 的一处「不成立」**：任务书暗示这是缺陷。核实后确认手写判据已被结构证据取代，
注释也已说明「不能用它当主判据」。所以**不是 bug**，是遗留垃圾。
清理理由是注释与实现自相矛盾，不是「零引用所以删」。

### B.3 第 5 章（字体、测试、触感、死代码）

| 编号 | 原报告判断 | 最终判断 | 证据 | 是否修复 | 测试 |
| --- | --- | --- | --- | --- | --- |
| 5.1 | 字体恢复阻塞主线程 | **确认** | `App.kt:42` 主线程调 `CustomFont.restore()`，`readWeightRange` 用 `readBytes()` 读整个字体（中文可变字体 16–24MB）。注释还谎称「只读一个小文件」 | **已修复**（`RandomAccessFile` 按偏移读，24MB → 396 字节） | 18 条 fvar 测试 |
| 5.2 | 字体 ID 应改用 UUID | **不成立** | 见下方专门说明 | **改用单调时间戳** | 13 条 |
| 5.3 | 清理镜像测试 | **确认** | 5 个文件独立复刻生产公式，其中 `ShellTransitionDirectionTest` 断言的 `pushOldLeft = -(W*0.3*p)` 是**已废弃的行为** | **已修复**（抽出 `ForegroundServiceTypeRule`/`SlotBook`/`TransitionGeometry`） | 变异测试 4 种 |
| 5.4 | 触感服务测试只靠反射 | **确认** | `MusicHapticsServiceTest` 3 条 `getDeclaredField`，自承「结构护栏，不是行为测试」 | **已修复**（删 3 条反射，抽出 `ProjectionRevokeDecision`/`CleanupGate`） | +14 条行为测试 |
| 5.5 | 触感资源释放可能吞异常 | **确认** | `AudioCaptureSession.stop()` 先 `record = null` 再 release，release 抛异常则对象不可达 → **真实泄漏**；`releaseCapture()` 同形态 | **已修复**（先释放再清引用；`ReleaseLedger` 分步记录，一步失败不中止其余） | +8 条 |
| 5.6 | 死代码审计 | **确认** | 7 项全仓库零调用 | **已修复**（删 6 项，保留 2 项并写明理由） | — |

#### 5.2 为什么没换 UUID

任务书建议改用 UUID。核实后判断**会让情况变差**。

字体 id 同时是文件名、`SettingsStore.customFontId` 的值、以及**排序键**
（列表按安装时间倒序，没有独立的「安装时间」字段）。

换 UUID 的代价：重命名每个 `f-<ts>.ttf`、改写 `customFontId`、新增专用于排序的字段、
迁移失败即「用户字体消失」。收益只是「不再依赖时钟」。

**而时钟本身不是缺陷 —— 它只是排序键。** 真实缺陷是**缺少单调保证**：
时钟回拨时新字体拿到更小的 id，排到列表最末。

修复：`FontIdAllocator.next(now, existingMax) = now > existingMax ? now : existingMax + 1`。
零迁移、零重命名。

**顺带查出两个必须一起处理的点**：
1. `install()` 必须**先迁移再分配** —— 老用户的字体在迁移时才拿到 id，先分配会让它不可见
2. `next()` 在 `Long.MAX_VALUE` 处**饱和而非溢出** —— `max+1` 溢出成负数会排到最末，
   恰好是要修的病

### B.4 第 6 章（文档与体验）

| 编号 | 原报告判断 | 最终判断 | 证据 | 是否修复 |
| --- | --- | --- | --- | --- |
| 6.1 | README 对 QQ 优先级描述矛盾 | **确认** | 表格写 QQ「First by default」，紧接着引用块写「sits at the end of the chain」。中文版同样。**还发现更深的错误**：README 说「不合格就回退到下一个源」，实际是八档阈值、全局最高分优先 | **已修复** |
| 6.2 | docs 索引落后 | **确认** | 索引写 26 份，实际 44 份；且其中 `[xxx](xxx.md)` 形式的链接一个都没有（不是 Markdown 链接） | **已修复**（重建 + 新增 `check_docs_index.py` 并接入 CI） |
| 6.3 | workflow 注释与实际不符 | **部分确认** | 头部注释基本正确，但**从未说明**哪些步骤无条件执行、哪些受 `SHOULD_RELEASE` 控制；且测试汇总缺 `notRun` 维度 | **已修复**（补三分类章节；`T=0` 改为失败） |
| 6.4 | 连续重复 KDoc | **部分确认** | 跨文件扫描后，唯一的大面积重复是许可证头（必须保留）。真正的「同一符号被解释两遍」有 8 处 | **已修复**（合并 8 处） |
| 6.5 | 缓存时间源需区分内存/磁盘 | **部分确认** | 内存用 `elapsedRealtime`、磁盘用墙钟 + `age<0` 判失效，设计**已经是对的**。但 `cleanupStaleTempFiles` 用单边比较，**未来时间戳的 .tmp 永不删除** | **已修复**（`CacheTimeRules`，16 条确定性测试） |
| 6.6 | 悬浮窗布局需验证 | **部分确认** | `WHEEL_FIXED_OVERHEAD_DP` 已从 110 修正为 170（含实测明细），滚动兜底**始终存在**，阈值算错问题已从结构上消失 | **已验证，未改布局** |
| 6.7 | HIG 方案逐项分类 | **确认** | 三份清单确实需要分类而非直接实施 | **已处理低风险项**（见 C.7） |

### B.5 第 7 章（测试与验收）

| 编号 | 要求 | 状态 |
| --- | --- | --- |
| 7.1 | 测试真实性复审 | **已完成**（见 E.1） |
| 7.2 | 执行 `testDebugUnitTest` | **本地无法执行**（无 JDK），CI 已执行 |
| 7.3 | 执行 `assembleDebug` / `assembleRelease` | **本地无法执行**，CI 已执行（两包均产出） |
| 7.4 | 执行 `connectedDebugAndroidTest` | **本地无法执行**（无 adb/模拟器），CI 已执行 |
| 7.5 | 真机验收清单 | **已输出**（见 E.5），**未执行** |

---

## C. 本次实际修复

按模块列出。每项格式：旧行为 → 根因 → 新行为 → 代码 → 兼容性 → 副作用 → 测试。

### C.1 缓存写入的 epoch 保护（3.1）

- **旧行为**：pin 状态下取词时清理缓存，在途请求返回后结果仍留在内存缓存
- **根因**：磁盘侧走 `writeCache → writeIfCurrent` 有保护，forced 分支的 `memoryPut` 是裸写。
  同一清理动作，磁盘遵守、内存忽略。另有两处同形态（磁盘回填）
- **新行为**：4 处内存写入全部走 `cacheEpoch.writeIfCurrent`
- **代码**：`LyricRepository.kt`；新增 `memoryAdmission(result, forced)` 统一两条路径的准入规则
- **兼容性**：不改变任何用户可见行为；结果照常返回并显示，只影响「要不要进缓存」
- **副作用**：无。清理永远不会打断当前画面
- **测试**：`CacheAdmissionTest` +6，全部直接调生产 `memoryAdmission`

### C.2 Lrclib 失败语义（3.2）

- **旧行为**：精确接口返回 body 但解析失败 + 模糊接口请求失败 → 判 `empty`（「库里确实没有」）
- **根因**：`if (exactBody == null && body == null) return failed()` 只在两次**都没响应**时判失败；
  第二行 `if (body == null) return empty()` 在「精确有响应但畸形」时也执行
- **新行为**：判据抽到 `dualChannelFallback(exactAnswered, fuzzyBody, fuzzyParsed)`，
  精确通道没给出**可解析结果**时，模糊失败一律 `failed`
- **代码**：`SourceFetchDecision.kt`（新增纯函数 + `DualChannelVerdict` 枚举）、`LrclibSource.kt`
- **兼容性**：正常路径（有候选/确实为空）行为不变
- **副作用**：解析畸形时会多一次重试机会，不再写 3 天负缓存 —— 这是期望行为
- **测试**：`SourceFetchDecisionTest` +6，含 8 种组合穷举 + 两条不变量

> ⚠️ **我在这一项上第一版修复是错的**：引入了 `exactUsable = exactHit != null` 当判据，
> 而它**恒为 false**（精确命中会提前 return，走不到回退分支）。靠穷举组合才发现。
> 最终版更简单，也已写进注释防止后人重犯。

### C.3 诊断指标接入（3.3）

- **旧行为**：`LyricPerfTrace.lastParseMs` 永远 `-1`，DebugScreen 显示 `parse -`
- **根因**：v1.19.69 加了字段但没接入任何解析入口
- **新行为**：在唯一真正把网络载荷解析成 `Lyric` 的位置（`RawFormat` 分派）记录耗时；
  新增 `beginLoad()` 在每次 load 入口清掉上一轮的值
- **代码**：`LyricPerfTrace.kt`、`LyricRepository.kt`、`DebugScreen.kt`
- **兼容性**：纯诊断字段，不影响取词
- **副作用**：无。`beginLoad()` 是必需的 —— 否则缓存命中会显示上一次的 `parse 40ms`，
  声称一个这次没付出的成本
- **测试**：新建 `LyricPerfTraceTest` 5 条

### C.4 多指穿透（4.2）

- **旧行为**：转场中第一指从边缘按下 → `passThrough = true`；第二指按中央也被放行 → 点击落到旧页
- **根因**：`event.changes.firstOrNull()` + 单个 `passThrough` 布尔 + `sampled` 布尔
- **新行为**：`ShellPointerOwnership` 按 `PointerId` 逐根记账，谁从边缘起手谁有资格
- **代码**：新建 `ShellPointerOwnership.kt`；`ShellTransitionHost.kt` 改用 `blockedIds()`
- **兼容性**：单指行为完全不变
- **副作用**：**开发中发现第二个坑** —— 要消费的集合必须覆盖「当前按着的全部手指」，
  不只是本帧 `changes`。手指按住不动不产生 change，逐帧判会漏拦那一帧
- **测试**：新建 `ShellPointerOwnershipTest` 17 条

### C.5 导航状态清理（4.3）

- **旧行为**：点通知回歌词页只清 `overlay`/`subPage`，`subPageOrigin` 残留
- **可见后果**：停在「设置→外观→歌词页」时点通知，之后从设置一级页进任意二级页被当成
  「从外观进来的」，返回跳到外观页而非一级页 —— **层级差一格**
- **根因**：清理是手写赋值，每加一个子页状态就要调用方记得清一次
- **新行为**：`NavState.resetToLyricsRoot()` 统一清三字段；明确**不清** `lastNavWasForward`
- **代码**：`MainActivity.kt`；`NavState`/`Overlay`/`ShellTarget` 由 `private` 改 `internal`
- **兼容性**：正常导航路径不变
- **副作用**：可见性放宽（不扩大公开 API，仅模块内）
- **测试**：新建 `NavStateResetTest` 7 条，含「陈旧 origin 会让返回跳错层级」的对照用例

### C.6 字体主线程 IO（5.1）

- **旧行为**：`readWeightRange` 用 `file.readBytes()` 读整个字体，在 `App.onCreate` 主线程执行
- **实测**：`NotoSerifSC-VF` 24.0MB → 实际只需 **396 字节**；`NotoSansSC-VF` 16.9MB → 396 字节
- **新行为**：`RandomAccessFile` 按偏移 seek，代价与文件大小无关
- **代码**：`CustomFont.kt`
- **兼容性**：语义完全不变。验证分两层：本机 **214 个系统字体**新旧实现 100% 一致；
  18 条合成字体测试覆盖边界
- **副作用**：无。**为什么仍同步调用**：异步要付两次可见代价（首帧字体跳变 + 恢复完成时整树重组）。
  IO 降到 396 字节后同步更划算；降低代价与挪出主线程是两件事，同时做就分不清卡顿由哪一半造成
- **测试**：`CustomFontFvarTest` 18 条（含 TTC 集合字体支持，v1.19.193）

### C.7 字体 id 单调性（5.2）

- **旧行为**：`System.currentTimeMillis()` 直接当 id
- **根因**：时钟回拨时新字体 id 比现存更小 → 排到列表最末 → 用户以为没装上 → 再装一遍
- **新行为**：`FontIdAllocator.next()` 保证严格大于现存最大 id
- **代码**：新建 `FontIdAllocator.kt`；`CustomFont.install()` 先迁移再分配；`installedIds()` 只读文件名
- **兼容性**：不重命名任何已有文件，无迁移步骤
- **副作用**：时钟落后时会少量偏离真实时间（可接受，顺序正确优先）
- **测试**：新建 `FontIdAllocatorTest` 13 条，含「回拨后仍排第一」+ 反向对照

### C.8 镜像测试改造（5.3）

| 抽出 | 取代 | 关键点 |
| --- | --- | --- |
| `ForegroundServiceTypeRule` | 测试里抄的 `when(sdk)` | 那段分流写错的后果是**设备崩溃**（build249→255 六版未发现） |
| `SlotBook` | 抄的槽位分配 | 搬家一次就闪一次 |
| `TransitionGeometry` | 四个位移公式，散在三个文件 | 见下方 |

**最严重的一处**：`ShellTransitionDirectionTest` 断言
`pushOldLeft(p) = -(W * 3 / 10) * p`（「旧页左退 30%」），而生产实际是**旧页完全不动**。
那个 `-300` 来自早已废弃的版本 —— 谁照着它去「修」生产，会把废弃动画改回来而测试仍绿。

`TransitionGeometry` 故意留两个入口（`offsetOf` 裸公式 / `offsetOfRendered` 带 `running`）：
有一条测试专门用来展示**去掉那个判据会怎样**（前进方向新页被推到 `+W`，正是 v1.22.1 的整屏空白）。

**变异测试**：4 种变异全部被抓住（改回 `-0.3W`、返回方向公式对调、删 `running` 短路、`zOf` 层级反转）。
**修改前这四种改动全都会通过。**

### C.9 触感资源释放（5.5）

- **旧行为**：`record = null` 在 `release()` 之前；`release()` 抛异常则对象不可达 → **永久泄漏**
- **表现**：「关掉再开就采集不到」；音频通路占到进程结束
- **新行为**：先释放再清引用；`stop()` 与 `release()` 各自独立尝试；失败文本写进 `lastReadError`
- **代码**：`AudioCaptureSession.kt`、`MusicHapticsService.kt`（改走 `ReleaseLedger`）
- **兼容性**：正常释放路径不变
- **副作用**：**发现二阶 bug** —— `stopEverything()` 在 `releaseCapture()` 刚写入诊断后，
  紧接着无条件 `captureDetail = null` 把它抹掉。已改为先读走再写回
- **测试**：`ReleaseLedgerTest` 8 条

### C.10 死代码清理（5.6）

删除 6 项（全仓库零调用，每项都查过反射/序列化/Manifest/文档）：
`WEIGHT_STEPS`、`installedName`、`hasAlias`、`toggleTarget`、`toggleDarkMode`、`hasRecentPermission`。

**故意保留 2 项**（理由写进代码）：
- `EDGE_LEFT`/`EDGE_RIGHT` —— 定义了 `EDGE_NONE = 2` 为何不是 0，删了那个 2 成魔数
- `ContrastColor.foregroundFor` —— 可指定基准色的通用能力，不是冗余

**附带发现**：`MusicHapticsManager.lastResultData` 只写不读。注释称「供服务重建时复用授权」，
但 `MediaProjection` 凭据**本来就不能跨会话复用**（Android 10+ 每次投屏须重新授权）——
那是平台不允许的功能，不是缺失的功能。已写进注释防止后来者做无用功。

### C.11 文档与 CI（6.1–6.4）

| 项 | 改动 |
| --- | --- |
| README（中英） | 修正 QQ 优先级矛盾；把五种概念分开写（默认顺序 / 可配置顺序 / 启用源 / **回退链** / 锁定源）；修正「回退到下一个源」的错误描述；文件树里 `QQSource.kt` 的 `plaintext LRC` 改为 `QRC 逐字 + LRC` |
| `QQSource.kt` KDoc | 「本源放在默认顺序最末尾」是错的，实际是**首位** |
| docs 索引 | 44 份重建，七档状态；新增 `scripts/check_docs_index.py` 并接入 CI |
| `build.yml` | 补「实际做了什么」三分类章节；测试汇总改六维口径；**`T=0` 改为失败** |
| 重复 KDoc | 合并 8 处（`MEMORY_CACHE_SIZE`、`Overlay`、`ShellTarget`、`releaseCapture`、`refresh()`、位置外推、`ContrastColor`、`OverlayWindow` 孤块） |

**`T=0` 改失败是最重要的一条**：原先 `test-results` 目录不存在时 `exit 0`，
让「测试没跑」与「测试全过」在 Actions 页面上长得一模一样。
本项目历史上出现过模拟器测试长期跑 0 条的阶段，期间真实崩溃全被判通过。

### C.12 缓存时间异常（6.5）

- **旧行为**：`cleanupStaleTempFiles()` 用 `mtime < now - 60s`，单边比较
- **缺口**：`mtime` 在未来时该表达式恒为 false → 文件**永不删除**
- **为什么是真实场景**：设备曾被校准到错误时钟后又校正回来、备份从时钟更快的机器还原、时区切换留下偏移
- **为什么危害大**：`.tmp` 被 `stats()`/`prune()` 排除，既不占容量上限、界面也不显示 → **一直躺到卸载**
- **新行为**：`CacheTimeRules.isStaleTemp` 比较两个方向的距离
- **代码**：新建 `CacheTimeRules.kt`（同时提供 `isFresh` 取代两处已分叉的手写比较）
- **实现细节**：用显式正负判断而非 `abs()` —— `abs(Long.MIN_VALUE)` 仍是负数，会把最异常的文件判成最新
- **测试**：新建 `CacheTimeRulesTest` 16 条，时间戳全部写字面量
- **变异测试**：改回单边比较、换成 `abs()`，两种都被抓住

### C.13 触控目标（6.7）

全仓库**没有任何地方**声明 `minimumInteractiveComponentSize`（已 grep 确认），
所以 <48dp 的裸 `clickable` 都缺热区下限。

| 改动 | 视觉 | 热区 |
| --- | --- | --- |
| `CornerIcon`（歌词页右上角） | 44dp 不变 | **48dp** |
| `ThemeToggleButton`（设置页） | 36dp 不变 | **48dp** |

**故意不改 `OrderArrow`（28dp）**：密集列表行的内联控件，补到 48 会撑高行高
（5 个源多占约 40dp），且上下箭头热区几乎零间距，**误触率反而上升**。
理由写进代码，防止后来者「顺手」扩大。

### C.14 测试真实性（7.1，v1.19.198）

| 改动 | 内容 |
| --- | --- |
| `CustomFontWeightTest` | 4 个函数从「复刻」改为转调生产。`CustomFont` 是公开 object，四个函数都是公开的 —— 复刻没有任何技术理由 |
| `PlaybackDetectionStateTest` | 3 条 `getDeclaredField` 改为编译期断言。字段都是 `var ... private set`，读取本来就公开 |
| `TrackDisplaySyncTest` | 判据改用已存在的生产函数 `shouldKeepLyricDuringLoad` |

**明确不改**：`InitGenerationTest`（2 处）与 `MediaSessionWatcherThreadingTest`（4 处）
也用反射，但它们是**合格的行为测试** —— 反射只用来拿 private 对象，
断言的是真实运行时行为（`stop()` 推进代次、executor 单线程用 `CountDownLatch` 验并发）。
「查字段存在」与「拿字段后调真实方法断言真实变化」是两件事。

---

## D. 架构变化

### 新增模块（8 个生产类）

| 文件 | 职责 | 为什么需要独立 |
| --- | --- | --- |
| `ForegroundServiceTypeRule` | 前台服务类型的 SDK 分流 | 写错等于设备崩溃，必须可测 |
| `SlotBook` | 两个物理槽的住户簿记 | 决定页面会不会重建，搬一次闪一次 |
| `TransitionGeometry` | 位移 / 层级 / 是否绘制 | 转场几何的唯一实现 |
| `ShellPointerOwnership` | 按 PointerId 独立记账 | 多指穿透的判据必须可测 |
| `FontIdAllocator` | 字体 id 的单调分配 | 排序键的正确性 |
| `CacheTimeRules` | 缓存 TTL 与陈旧文件的时间判据 | 时间异常必须可穷举 |
| `ReleaseLedger` | 资源释放的分步记录 | 一步失败不能中止其余 |
| `ProjectionRevokeDecision` + `CleanupGate` | 撤销判定 / 清理幂等 | 判错直接对用户说错话 |

### 删除模块

| 项 | 理由 |
| --- | --- |
| `HANDOFF_TTL_MS` / `handoffAt` | 只服务于一个没人读的返回值 |
| `consumeHandoff(): Boolean` | 改为 `clearGestureHandoff(): Unit` |
| `snapToRest()` | 全仓库零调用 |
| 6 项死代码 | 见 C.10 |

### 职责调整

| 原职责 | 现归属 | 动机 |
| --- | --- | --- |
| `startForegroundCompat` 内联的 `when(sdk)` | `ForegroundServiceTypeRule.nameFor` | 测试可直接断言，而非抄一份 |
| `SideEffect` 里的槽位分配 | `SlotBook.assign` | 同上 |
| 三个测试文件里手写的位移公式 | `TransitionGeometry` | 公式不再有第二份拷贝 |
| `AudioCaptureSession.stop` 内的裸 `runCatching` | 先释放再清引用 + 失败记入 `lastReadError` | 原写法会泄漏且无法诊断 |

### 依赖变化

**无新增第三方依赖。** 所有新类都是项目内 Kotlin 代码，不引入任何库。

### 生命周期变化

| 位置 | 变化 |
| --- | --- |
| `AudioCaptureSession.stop()` | 顺序从「清引用 → 释放」改为「释放 → 清引用」；`stop()` 与 `release()` 独立尝试 |
| `MusicHapticsService.releaseCapture()` | 改为 `ReleaseLedger` 分步执行，一步失败不中止其余 |
| `MusicHapticsService.stopEverything()` | `captureDetail` 先读走再写回（否则诊断被立即抹掉） |
| `CustomFont.install()` | 新增 `migrateLegacy()` 前置调用（必须先于 id 分配） |

### 并发边界变化

| 位置 | 变化 |
| --- | --- |
| `LyricRepository` 的 4 处 `memoryPut` | 从裸写改为 `cacheEpoch.writeIfCurrent` —— 清理与在途写入的竞态被消除 |
| `ShellTransitionHost` 的事件消费 | 从「按本帧 changes 判」改为「按当前按着的全部手指判」—— 修掉了「按住不动那一帧漏拦」 |

---

## E. 测试结果

### E.1 测试真实性复审（7.1）

按任务书点名的六类逐一扫描（排除注释后的真实调用）：

| 类型 | 基线存量 | 处理 | 剩余 |
| --- | --- | --- | --- |
| 镜像实现 | 9 个文件 | 消除 6 处（`CustomFontWeight` 4、`TrackDisplaySync` 1、`TransitionGeometry` 系 1） | 2 处**已标注**（`Theme.tierOf` private、`syncTrackOnly` 状态组装依赖 Compose） |
| 只检查字段存在的反射 | 9 处 | 3 处改编译期断言 | **6 处保留**（已核实为合格行为测试，见 C.14） |
| 只检查类存在 | 0 | — | 0 |
| 只检查非空字符串 | 15 处 | 核实为端到端链路验证（搜索拿到候选 / 解析出歌词行），非弱断言 | 15 |
| 只检查节点存在的 UI 测试 | 0 | — | 0 |
| 默认跳过的网络测试 | 4 条（2 个文件） | **正确设计**：`Assume.assumeTrue(RUN_NETWORK_TESTS == "1")`，且统计口径已如实报「跳过 4」不计入通过 | 4 |
| 没触发生命周期的测试 | 0 | — | 0 |

**结论**：没有发现「零断言的假测试」。剩余的镜像/反射都有明确理由并已在代码中标注，
不再有「看起来测了、实际测的是拷贝」的情况。

### E.2 JVM 单元测试

```
发现=716  执行=712  通过=712  失败=0  错误=0  跳过=4  未跑=0
```

- 命令：`./gradlew testDebugUnitTest --no-daemon`
- 执行环境：**GitHub Actions**（本机无 JDK）
- run：`50619097893`（success）
- 「跳过 4」是两条网络测试的 `Assume`（`NeteaseSourceTest` 2、`NewSourcesTest` 2），
  **不计入通过** —— 它们没有验证任何行为

### E.3 Instrumentation

```
总计=45  实际执行=45  通过=45  失败=0  错误=0  跳过=0
```

- 命令：`scripts/run_instrumentation.sh`（`adb install -r -t` + `am instrument -w -r`）
- 执行环境：GitHub Actions，Android 模拟器 API 30 / x86_64 / pixel_2
- run：`50619097893`（success）

> 从 49 降到 45 是删掉 3 条纯反射测试 + 1 条结构调整，
> **不是丢失覆盖** —— 那 3 条只证明「字段还在」，替代它们的
> `ProjectionRevokeDecisionTest` 等 14 条在 JVM 层每次都跑。

### E.4 构建

| 产物 | 大小 | 状态 |
| --- | --- | --- |
| `AutoLyrics-1.19.199-build277-f52b7cc-release.apk` | 2.3 MB | R8 混淆，签名有效 |
| `AutoLyrics-1.19.199-build277-f52b7cc-debug.apk` | 18.4 MB | 未混淆 |

CI 步骤「核验 APK 内容与版本」通过：包名、`versionCode=277`、`versionName=1.19.199`、
签名证书 SHA-256 指纹全部匹配。

### E.5 三语 / 版本 / 索引

| 检查 | 结果 |
| --- | --- |
| 版本一致性 | ✓ `v1.19.199 · build277`（gradle / CHANGELOG / README×2 / BUILD / docs 六处） |
| 三语文案 | ✓ 1082 处中文字面量全部接入 `tr()` |
| docs 索引 | ✓ 44 份，`ACTIVE=9 / PARTIALLY_FIXED=6 / FIXED=1 / SUPERSEDED=9 / HISTORICAL=16 / NEEDS_REVIEW=3` |

### E.6 真机

**未执行。** 本机无 Android 设备、无 adb、无模拟器。
**不声称任何真机验证通过。** 验收清单见 F 章。

---

## F. 未完成事项

按任务书要求分类。

### F.1 需要用户确认

| 项 | 情况 | 选项 |
| --- | --- | --- |
| `SettingsPage.summary` 及 `summaryZh/En/ZhTw`（44 处文案） | 确认零使用（被 `summaryOf()` 的动态度取代）。**注意：阶段一我曾误报为「零调用」，实际它通过 `summaryOf` 在显示** —— 真正零使用的是这组静态文案 | A. 删除（彻底消除死代码，但 44 处文案消失）B. 保留（零风险，长期存在死赋值） |
| 3.4 手动重取闪空 | 按用户决定保持现状 | 若将来要改，需先讨论「刷新失败时旧歌词还在」的提示方案 |

### F.2 需要真机

见下方 F.6 完整清单。

### F.3 需要真实播放器

| 项 | 为什么需要 |
| --- | --- |
| 媒体会话发现（`PlaybackMonitor.track.value` 能否正确获得曲目） | 模拟器里没有真实播放器注册媒体会话 |
| 连续切歌 / 播放器退出重启 / 媒体会话重新注册 | 需要真实播放器行为 |
| 锁屏 / 后台 / 权限变化 | 需要真实系统状态机 |

### F.4 需要进一步设计

| 项 | 现状 | 为什么不能直接改 |
| --- | --- | --- |
| `Theme.tierOf` 仍是镜像 | private，纯 JVM 到不了 | 需改成 `internal`，属生产可见性变更 |
| `TrackDisplaySyncTest` 的状态组装仍是镜像 | 依赖 Compose `MutableStateFlow` 赋值顺序 | 纯 JVM 驱动不了 |
| `CustomFontCoverageTest` 的 Compose 结构约束 | 同上 | 需 Robolectric 或 instrumentation |
| `HAPTICS_LIFECYCLE_AUDIT` 的 M-4/M-5 | 未解决 | 需先明确设计意图（v1.19.195 只补了可诊断性） |
| `SettingsPage.summary` 的处置 | 见 F.1 | 需产品决策 |

### F.5 当前环境无法执行

| 项 | 缺失 |
| --- | --- |
| `./gradlew testDebugUnitTest` | **无 JDK**（实测报 `JAVA_HOME is not set`） |
| `./gradlew assembleDebug` | 同上 |
| `./gradlew assembleRelease` | 同上 |
| `./gradlew connectedDebugAndroidTest` | 同上 + 无 adb / 无模拟器 / 无 `ANDROID_HOME` |

四条命令**都实际尝试过**，报错一致。已搜索 `/c/Program Files/Java`、
`Eclipse Adoptium`、`Android` 等常见路径，全部不存在；
`~/.workbuddy/binaries` 下只有 PortableGit / node / python。

**替代验证**：全部编译与测试在 GitHub Actions 完成，结果见 E 章。

### F.6 风险较低但可以延后

| 项 | 说明 |
| --- | --- |
| `ContrastColor.textColorFor` 的 `compositeOver` 可疑 | 第 124 行把半透明色叠在**自己的纯色版本**上，结果等价于「alpha 变 255、颜色不变」。是否为缺陷需先确认设计意图 |
| `REFACTOR_PLAN_PHASE3` 未执行项 | `LyricRepository` 拆分、`ui/screen` 拆分 —— 明确延后，非遗漏 |
| 许可证头错位 | 44 个文件带「歌词解析参考了…」致谢，其中 **31 个不含任何解析逻辑**（如 `BitmapBlur.kt`）；而最需要的 4 个（`QQSource`/`KuwoSource`/`QqQrcCodec`/`KuwoLyricCodec`）反而没有。GPL-3.0 署名义务针对「作品整体」，LICENSE + `OssLicenses.kt` + README 已覆盖，所以不构成合规问题，只是可读性瑕疵 |

---

## G. 回归风险

按任务书点名的 12 个方面逐个评估。

| 功能 | 本轮是否触及 | 风险 | 说明 |
| --- | --- | --- | --- |
| **歌词获取** | 是（3.2 Lrclib） | **低** | 只改「两次都没成」时的返回值（`empty` → `failed`）。正常路径与「确实为空」不变 |
| **缓存** | 是（3.1 epoch、6.5 时间规则） | **低** | 只影响「要不要写入」，不影响读取与显示。时间规则的 `isFresh` 与原来逐字等价（边界已测） |
| **pin 来源** | 是（3.1） | **低** | 命中磁盘后的回填现在也走 epoch 校验。pin 的语义（跳过缓存直接取词）未变 |
| **手动刷新** | 否 | **无** | 其余 `refresh(force = true)` 调用点未动 |
| **媒体会话** | 否（只改测试） | **无** | `MediaSessionWatcher` 生产代码本轮未改 |
| **转场** | 是（4.2 多指、5.3 几何） | **中** | `ShellPointerOwnership` 是新增类，`TransitionGeometry` 是从内联抽出。几何值未变（变异测试验证），但事件消费路径变了 —— **建议真机重点验双指** |
| **返回手势** | 是（4.3） | **低** | `resetToLyricsRoot` 只在通知跳转时调用 |
| **字体** | 是（5.1 IO、5.2 id） | **中** | 改了启动路径（`readWeightRange` 读取方式）与 id 分配。214 个本地字体交叉验证过，但**TTC 与可变字体的真机行为建议实装确认** |
| **音乐触感** | 是（5.5 释放） | **中** | 释放顺序改变（先释放再清引用）。正常路径不变，但异常路径行为变了 —— **建议真机验「关闭再打开」** |
| **悬浮窗** | 是（6.6 只读验证、6.7 触控） | **低** | 布局代码未改；`CornerIcon` 热区从 44→48（视觉不变） |
| **三语** | 是（文案） | **低** | 1082 处校验通过；新增文案全部三语 |
| **主题** | 否 | **无** | `toggleDarkMode` 已删除（零调用），实际入口 `setDarkTheme` 未动 |

### 需要真机重点确认的三项

1. **转场双指**（4.2）：新增类改变了事件消费路径，单指行为理论不变但需实测
2. **字体冷启动**（5.1/5.2）：改了启动路径的 IO 方式
3. **触感关闭再打开**（5.5）：释放顺序改变

---

## H. 交付结论

逐条明确回答任务书要求的问题。

| 问题 | 回答 |
| --- | --- |
| **是否存在尚未修复的 P0？** | **否。** 本轮识别的 P0 只有 3.1（forced 缓存绕过 epoch），已修复并有测试 |
| **是否存在尚未修复的 P1？** | **是，1 项**：`SettingsPage.summary` 及 44 处文案的死代码处置 —— **需用户决策**（删 or 留），不擅自处理。<br>另有 2 处镜像测试因技术限制保留（`Theme.tierOf` private、`syncTrackOnly` 依赖 Compose），已在代码中标注，不算未修复缺陷。 |
| **当前是否可以正常编译？** | **是。** CI run `50619097893` success，debug + release 双包产出，APK 内容核验通过（包名/版本/签名指纹） |
| **当前是否完成自动化测试？** | **是。** JVM 716 条（712 通过 / 4 条件跳过 / 0 失败）、Instrumentation 45 条（45 通过 / 0 失败），全部在 CI 实际执行 |
| **当前是否完成真机验收？** | **否。** 本机无 Android 设备、无 adb、无模拟器。**不声称任何真机验证通过。** 清单见 F 章 |
| **是否适合发布？** | **技术上可以**（CI 全绿、APK 签名有效、已在 GitHub Releases 发布 v1.19.199）。但**建议先做一轮真机验收** —— 本轮改动了启动路径（字体）、转场事件消费路径（多指）、资源释放顺序（触感），这三处都属于「编译与单测通过但真机手感可能不同」的类型 |
| **是否还需要用户确认？** | **是，2 项**：① `SettingsPage.summary` 的处置；② 3.4 闪空是否维持现状（当前按决定保持，但可随时重议） |

### 本轮我自己犯的错（如实记录）

| 错误 | 怎么发现的 | 教训 |
| --- | --- | --- |
| 阶段一误报 `SettingsPage.summary` 零调用 | 阶段六复审时查 `summaryOf` | 只 grep 属性名会漏掉同名函数。**grep 要查词根，不是查全名** |
| `exactUsable` 判据恒为 false（死代码） | 穷举 8 种组合 | 「看起来能区分两种情形」的判据，要**穷举**验证它真的能区分 |
| `i32` 定义 / `int32` 调用笔误 | CI | 本机无编译器时，自定义辅助函数的定义名与调用名要**逐个人工比对** |
| 测试里 `ByteArray(40)` 应为 24 | CI | 等价验算只能证算法对，不能证两边喂的数据一样 |
| `private typealias` 写在类内 | 推送前自查 | Kotlin typealias 不能声明在类内部 |
| 推版本前漏升 versionCode | CI tag 检查 | 那个检查是对的，一个版本号只能对应一批源码 |

### 一句话总结

本轮从 `5fd52f5` 走到 `f52b7cc`，18 个提交、11 个 build，修掉了 3 个 P0/P1 级真实缺陷
（forced 缓存竞态、Lrclib 失败语义、触感资源泄漏）和一批 P2 级问题（多指穿透、
导航状态残留、字体 id 单调性、缓存时间异常、字体主线程 IO）。
测试从 591 增至 716 条，且**大幅减少了「测拷贝而非测生产」的假绿**。

**但这不等于真机可用。** 转场、字体、触感这三块的实际手感与稳定性，
仍需要你在真实设备上过一遍 —— 那是我在本机做不到的部分。