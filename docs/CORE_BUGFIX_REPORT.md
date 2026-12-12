# AutoLyrics 核心链路缺陷修复报告

> 基线：`ba06df2`（v1.19.70 / build148）
> 最新：`d5e7c37`（CI 全绿）
> 本报告覆盖两批工作：第三阶段整改 + 核心链路 P0/P1 专项修复

---

## 状态约定（全篇严格区分，不混用）

| 标记 | 含义 |
| --- | --- |
| ✅ 已完成 | 代码改动落地 |
| 🔵 CI 验证通过 | GitHub Actions 绿，有可查证据 |
| 🟢 模拟器验证通过 | Android 模拟器上真实执行通过 |
| ⚪ 真机待验收 | 必须人工在设备上确认 |
| ⛔ 无法完成 | 有明确技术原因，附证据 |

---

## 1. 缺陷复现条件与根因

### P0-1　无时间轴纯文本冒充有效命中

**复现条件**：

1. 某个歌词源返回**没有任何时间戳**的内容（用户上传的无时间轴歌词、源的降级返回）
2. `LyricParser.parse` 在没有时间戳时把内容塞进 `Lyric.plainText`（`LyricParser.kt:53`）
3. `LyricRepository.isPlaceholder` 第一行是：
   ```kotlin
   if (!lyric.plainText.isNullOrBlank()) return false   // ← 有纯文本 ⇒ 不是占位 ⇒ 算命中
   ```
4. 于是这个纯文本结果被**立刻返回**，不再尝试后面的源
5. 并被写进**普通正缓存（30 天）**

**用户可见症状**：歌词不滚动、永远停在同一屏；重取也命中缓存，换不到别的源。

**根因**：该类自己的 KDoc 写的是「只有**有时间轴且 ≥2 行**才算命中」，
**实现与文档不一致**。

> ⚠️ **任务书提到 `LrclibSource.kt` 是缺陷来源 —— 核实后不成立**：
> `LrclibSource` 里根本没有 `plainText` 字样。真实来源是 `LyricParser`，
> 任何源返回无时间戳内容都会走到。

**附带发现的独立缺陷**：`LyricDiskCache.serialize` 只写 `lyric.lines`。
纯文本歌词的 `lines` 是**空的**（内容在 `plainText` 里）→ 序列化成空字符串 →
下次读缓存解析出空 Lyric → 界面"没有歌词"，但缓存 30 天不过期。

---

### P0-2　下标心跳谎报健康

**复现条件**：`LyricParser.indexAt` 每次都抛异常（歌词行被中途换掉、边界异常等）。

**根因**（三个独立缺陷）：

| # | 缺陷 | 后果 |
| --- | --- | --- |
| 1 | `indexHeartbeatAt = ...` 与 `indexHeartbeatCount++` 写在 `runCatching{}.onFailure{}.onSuccess{}` **之后**（无条件执行） | 计算每帧失败，心跳照样每帧更新 → 看门狗只看心跳 → 永远认为健康 |
| 2 | `onSuccess { lastIndexError = null }` | 一次成功就抹掉之前的错误，即使之后连续失败 |
| 3 | 换代只做 `++generation` + 旧协程 `return@collect` | `Flow.collect` 仍在运行，旧协程每帧被唤醒、判断一次、什么都不做。**每次 startIndexLoop 泄漏 1 个协程 = 3 个 Flow 订阅** |

**用户可见症状**：歌词卡住不滚动，但诊断页一切正常（缺陷 1+2）；
长时间使用后积累空转协程（缺陷 3）。

---

### P0-3　generation 非原子

**复现条件**：`fetch()` 被并发触发（切歌 + 手动重取 + 服务重启恢复）。

**根因**：`++loadGeneration` 是「读-改-写」三步。两个请求交错时可能拿到**相同代号**
→「过期结果保护」（`if (generation != loadGeneration) return`）失效
→ 旧请求的结果覆盖新请求。

**用户可见症状**：明明切了歌，歌词却是上一首的。

---

### P0-5　强制来源污染负缓存 + 缓存写入非原子

**缺陷 1 复现条件**：

1. 用户 pin「酷狗」源
2. 酷狗对这个候选返回「无搜索结果」→ `networkFailed = false`（真没有，非网络问题）
3. 旧代码照样 `writeCache` → 写进**负缓存（默认 3 天）**
4. 用户取消 pin → 自动多源搜索 → `readCache` **命中那条负缓存** → 直接返回"没有歌词"，根本不去联网

**用户可见症状**：取消 pin 后反而彻底没歌词，只能等 3 天或清缓存。

**缺陷 2 复现条件**：缓存写入过程中进程被杀（强杀 / 系统回收 / 断电）。

**根因**：`fileFor(key).writeText(...)` 直接覆盖目标文件。写到一半被杀 →
文件截断成半个 JSON，而**原来那份完整的旧缓存已被覆盖**，无法恢复。

---

### 时长缺失导致权重惩罚（第四阶段）

**复现条件**：歌词源返回的候选缺少时长（或歌曲本身没时长）。

**根因**：`durationScore` 在时长未知时返回 **0.5**（中性分），但权重仍按 0.20 参与：

```
标题全对 + 歌手全对 + 时长未知 = 0.55 + 0.25 + 0.20×0.5 = 0.90
```

而 `SCORE_LADDER` 首轮阈值是 **1.00** → 正确的歌在首轮被直接淘汰。

**竞争场景更糟**：同名不同版本，时长已知匹配的得 1.00、时长未知的得 0.90，
后者被系统性排到后面——即便它才是对的。

---

### 导航串页（用户报告）

**复现条件**：歌词页 → 点「设置」→ 进「关于」页 → 返回 → 点「歌词源」→ **有概率**进「实验室」。

「关于」与「实验室」在枚举里**相邻**（LAB 第 140 行、ABOUT 第 149 行）—— 典型错位一位。

**根因**：`AnimatedContent` **缺 `contentKey`**。过渡期间它同时持有新旧两个 content；
`ShellTarget.Sub(page)` 是 data class，equals 能区分不同 page（targetState 判断对），
但 **content lambda 的槽位复用按类型来**：`Sub(ABOUT)` → `Sub(LAB)` 都是 `ShellTarget.Sub`，
复用同一槽位 → `SettingsSubPageContent(page)` 的 `page` 读到**上一个**枚举值。

---

## 2. 修复方案

### P0-1

1. `isPlaceholder`：纯文本不再判为"非占位"，改为返回 true（不满足有效命中）
2. 新增 `isTimelineHit()`：显式判据 = 有行 + 行数达标 + 非纯文本。**唯一**允许写正缓存的形态
3. `LyricResultSelector` 加 `plainTextFallback` 暂存位：
   - 纯文本不阻断后续源，继续找时间轴歌词
   - 全部池/全部阈值都试完仍无时间轴 → 返回第一个纯文本作**降级**
   - 真占位（暂无歌词/纯音乐）**不**作为降级返回
4. `LyricDiskCache.serialize`：纯文本时把原文写进 `main`，读回时 `LyricParser` 自动重新识别
   - **不需要改缓存格式版本**：旧缓存里 `main=""` 的记录读出来是空歌词，
     会被当作无内容重新联网（安全降级，不会错误命中）

### P0-2

1. 心跳只在**计算成功**后更新；失败只写 `lastIndexError`
2. `lastIndexError` 只在成功时清空
3. 新增 `indexJob` 字段，`startIndexLoop` **先 cancel 旧 Job 再启动新的**
   - 保留 `return@collect` 分支作为双保险
   - 注释说明为何不能写 `return@launch`（`Flow.collect` 的 lambda 是 `crossinline`）

### P0-3

`loadGeneration` / `indexGeneration` 从 `Int + ++` 改为 `AtomicInteger.incrementAndGet()`。

### P0-5

1. pin 路径只在 `result.lyric != null` 时写盘；空结果不写盘**且从内存缓存移除**
2. 缓存写入改为 `.tmp` + `renameTo`（POSIX 同文件系统 rename 原子）
   - rename 失败时退回直写并清理临时文件
   - **不加 fsync**：缓存目录允许极端情况丢数据，fsync 每文件会显著拖慢取词

### 时长缺失

时长未知（任一方 <= 0）时重新归一化权重：`0.55/0.80`、`0.25/0.80`。
标题+歌手全对仍是 1.00。
**「有时长但不匹配」不变** —— 那是有信息的负面证据。

### 导航串页

1. `AnimatedContent` 加 `contentKey`：`Sub → "sub:" + page.name`，其余各自独立
2. `SettingsScreen` 的 `remember { }` 补 key
3. 设置一级目录的 `onOpenPage` 显式传 `from = null`（原默认参数在过渡期间可能读到旧值）

---

## 3. 修改文件

| 文件 | 改动 |
| --- | --- |
| `lyric/LyricRepository.kt` | `isPlaceholder` 语义修正、新增 `isTimelineHit`、`memoryRemove`、pin 缓存隔离 |
| `lyric/LyricResultSelector.kt` | `plainTextFallback` 降级机制 |
| `lyric/LyricDiskCache.kt` | 纯文本序列化、原子写入 |
| `lyric/LyricEngine.kt` | 心跳逻辑、`indexJob`、`AtomicInteger` × 2 |
| `lyric/CandidateMatcher.kt` | 时长缺失权重归一化 |
| `ui/MainActivity.kt` | `AnimatedContent` `contentKey`、`from = null` |
| `ui/screen/SettingsScreen.kt` | `remember` 补 key |
| `music/haptics/MusicHapticsService.kt` | `CaptureFactory` 注入点、`captureSession` 类型 |
| `music/haptics/capture/AudioCapture.kt` | 新增：接口 + `FakeAudioCapture` |
| `ui/theme/LyricTheme.kt` | 新增：配色纯函数 |
| `util/LyricPerfTrace.kt` | 新增：耗时观测 |
| `.github/workflows/build.yml` | `SHOULD_RELEASE`、产物复核、KVM、模拟器 |

---

## 4. 新增测试

| 测试文件 | 项数 | 覆盖 |
| --- | --- | --- |
| `PlainTextFallbackTest` | 11 | **P0-1 核心回归**：纯文本不阻断后续源、降级返回、占位不降级 |
| `GenerationAtomicityTest` | 5 | **P0-3**：非原子必然撞号、原子无重复、过期拒绝 |
| `LyricThemeTest` | 12 | 配色纯函数（提取前行为作 expected） |
| `CandidateMatcherTest`（扩充） | +4 | **时长缺失**：未知得满分、已知不匹配仍扣分 |
| `PerformanceBaselineTest` | 9 | 中位数断言 + 8 项基准 |
| `CaptureFactoryTest` | 5 | 工厂契约（instrumentation） |

**测试总数：JVM 97 → 127，Instrumentation 8 → 13，合计 140。**

### 核心回归测试（证明缺陷不再发生）

```kotlin
@Test
fun `plain text from earlier source does not block later timeline source`() = runBlocking {
    val plainSource = FakeSource("plain", raws = mapOf("p1" to plainRaw()))
    val goodSource = FakeSource("good", raws = mapOf("g1" to timelineRaw()))
    val pools = listOf(pool(plainSource, "p1"), pool(goodSource, "g1"))

    val result = selector().select(pools, 1.0, 1, mutableListOf<SourceAttempt>()) {}

    assertEquals("应来自有间轴的源", "good", result!!.fromSourceId)  // 修复前是 "plain"
    assertNull("返回的不能是纯文本", result.lyric?.plainText)
}
```

---

## 5. 实际测试结果

### 🔵 CI 验证通过（run `48951524710`，提交 `d5e7c37`）

```
success   校验版本一致性（gradle / CHANGELOG / README / BUILD）
success   校验界面文案三语齐全（简 / En / 繁）
success   运行单元测试（纯逻辑，无网络无设备）      ← 127 项
success   运行 Instrumentation 测试（Android 模拟器）  ← 13 项
success   核验 APK 内容与版本（只读校验）
success   复核发布产物清单
success   创建或更新 GitHub Release
success   验证 Release 资产已就位
```

### ⛔ 本地无法执行

本机**无 JDK、无 Android SDK**。以下命令**全部无法本地执行**：

```bash
./gradlew testDebugUnitTest          # ⛔ 无 JDK
./gradlew connectedDebugAndroidTest  # ⛔ 无 SDK/模拟器
./gradlew assembleDebug              # ⛔ 无 JDK
./gradlew assembleRelease            # ⛔ 无 JDK
```

所有测试结论来自 **CI**，不是本地。

---

## 6. 未解决问题与原因

### ⛔ 无法完成（技术限制）

| 项目 | 原因 |
| --- | --- |
| P0-2 协程行为的自动化验证 | `LyricEngine` 是 object，`startIndexLoop` 依赖 `PlaybackMonitor` + `SettingsStore` + Context。**纯 JVM 测不了**；需 instrumentation 重构才能测 |
| P0-5 缓存行为验证 | 需真实文件系统 + Context + 驱动 `load()` 完整路径 |
| P0-4 封面降采样 | **本轮未做**：需先确认 `_albumArt` / `_albumArtOf` 是否真的存在"一条缩略图、一条全尺寸"的分裂。未核实前不擅自改 |
| 第三阶段 API 34 测试 | 未做：需新增独立 job，API 34 镜像更大更慢，本轮预算不够 |
| Compose 真实重组测量 | 无 Macrobenchmark 环境（需真机 + Android Studio） |
| HTTP sealed `HttpResult` 重构 | **本轮未做**：改动面覆盖所有源，风险高，应先补测试。已记录为下一阶段 |

### 🟡 已修改未验证

| 改动 | 缺什么验证 |
| --- | --- |
| P0-2 心跳 / indexJob | 只有代码审查，无自动化测试 |
| P0-5 缓存隔离 / 原子写 | 同上 |
| 导航串页修复 | 代码推理 + CI 编译，**未真机复现验证** |
| HomeScreen 配色提取 | JVM 测试通过，**未真机比对颜色** |

### ⚪ 真机验收项

- P0-1：找一首只有纯文本歌词的歌，确认会自动去其他源找时间轴歌词
- P0-2：播放中切歌数十次，确认歌词正常滚动、诊断页心跳正常
- P0-3：连续快速切歌，确认不会出现"上一首的歌词"
- P0-5：pin 一个源 → 造一次该源无结果 → 取消 pin → 确认能立刻拿到其他源的歌词
- 导航：歌词页 → 设置 → 返回 → 歌词源，反复 10 次，确认不再串页
- 配色：切换深浅主题 + 自定义字色，确认颜色与上一版一致

---

## 7. 这一轮暴露的方法问题

### 失败提交统计：13 个提交中 6 个是失败修复

| 提交 | 失败原因 | 根因类别 |
| --- | --- | --- |
| `4c72349` | 产物清单逗号分隔按空格遍历 | **未核实数据格式** |
| `50169be` | 缺 `AudioCapture` import | 漏 import |
| `e9e39bf` | `captureSession` 类型不匹配 | 未核对字段声明 |
| `0d77736` | `@Volatile` 用在 val 上 | 改 var→val 时忘删注解 |
| `2c72dba` | `Candidate` 包路径错 + `inline` 含局部函数 | **第 4 次**同错 + Kotlin 限制未查 |
| `d5e7c37` | 测试假设错（单行文字不是占位） | 未实测验证断言 |

### 最需要记的一条

**`Candidate` 在哪个包，我错了 4 次**（v1.19.61 / v1.19.68 / 第二轮 P2-5 / 本轮）。
它在 `lyric/LyricSource.kt`（**同包**），不在 `data` 包。

这已经不是"手滑"，是**没有形成"写 import 前先 grep 定义位置"的硬性步骤**。

### 校验器仍然是最容易出错的地方

- 第三阶段 P3-1 的 `SHOULD_RELEASE` 改造：一次 YAML 三元表达式错误 + 一次逗号分隔错误
- 上两轮：4 个静默通过的技术栈校验器 + `continue-on-error` 假绿

**判据不变**：任何校验/检查，都必须有一次「故意弄坏 → 确认它变红」的实测。

---

## 8. 下一阶段建议

1. **P0-4 封面降采样**：先核实是否存在分裂持有，再决定改不改
2. **`HttpResult` sealed 重构**：所有源需同步改，必须先为每个源补 HTTP 状态语义测试
3. **`LyricEngine` 可测性**：把 `startIndexLoop` 的协程体抽成可注入的 `IndexTick` 函数，
   才能真的测心跳与 Job 取消
4. **API 34 模拟器**：独立 job，只在 `SHOULD_RELEASE=1` 时跑
5. **真机验收**上面第 6 节的 6 项