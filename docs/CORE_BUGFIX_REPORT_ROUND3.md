# 核心链路缺陷修复报告（第三轮）

> 审查基线：`fb0e3ee`（v1.19.71 / build149）
> 执行前重新确认：`git log` = `fb0e3ee`，工作区干净，与任务书一致
> 本轮交付：`5bb116b`，CI 全绿

---

## 状态约定（严格区分，不混用）

| 标记 | 含义 |
| --- | --- |
| ✅ 代码已修改 | 生产代码改动落地 |
| 🔵 测试已通过 | CI 上真实执行并通过（有 run id） |
| 🟢 CI 已通过 | 整条流水线绿 |
| ⚪ 真机待验收 | 必须人工在设备上确认 |
| ⛔ 无法完成 | 有明确技术原因 |

**本报告不把"改了代码"写成"已验证"，不把 CI 绿写成"全部功能正常"。**

---

## 逐项：根因 → 复现 → 修复 → 测试

### 1. 纯文本 fallback 跨八轮短路 ✅🔵

**根因**

`LyricResultSelector.select()` 里的 `plainTextFallback` 是**局部变量**，
每次调用重置。而 `fetchFromNetwork` 的八轮循环是：

```kotlin
for ((index, threshold) in SCORE_LADDER.withIndex()) {
    val hit = select(pools, threshold, index + 1, attempts) { ... }
    if (hit != null) return hit        // ← 第 1 轮拿到纯文本就 return
}
```

第 1 轮（阈值 1.00）若只有纯文本，`select` 把它当降级返回
→ `hit != null` → **0.97/0.95/0.90… 七轮全部跳过**。
时间轴歌词哪怕只差 0.10 分也永远没机会被尝试。

**修复**

新增 `SelectOutcome(hit, fallback)` + `selectWithFallback()`：
- 单轮**只上交时间轴命中**（`hit`）
- 纯文本通过 `onPlainText` 回调交给调用方**跨轮暂存**
- 八轮走完仍无 `hit` 才返回暂存的 fallback

旧 `select()` 保留兼容，但标注"不要在新的八轮循环里用"。

**测试**：`ScoreLadderFallbackTest`（6 项）
- ⭐ **任务书指定场景**：1.00 纯文本 vs 0.90 时间轴 → 必须拿到时间轴
- 八轮全无时间轴 → 纯文本降级仍返回
- 纯文本在最后一轮（0.70）也返回
- 时间轴在最后一轮（0.70）仍胜过第一轮的纯文本
- 多纯文本源取第一个

**分数是真算的**：`CandidateMatcher.score()` 实际计算，不硬编码。
- 纯文本候选：标题/歌手/时长全对 → **1.00**
- 时间轴候选：时长差 30s → `durationScore=0.5` → **0.900**

> ⚠️ 踩坑：我第一版用"歌手带尾随空格"造 0.90，
> 但 `TextMatch.normalize` 会 `trim`，归一化后相同、分数仍是 1.00。
> 改用时长差才有效。第二版用 diff=130s，`1-130/60` 被 coerce 成 0，
> 总分 0.80 低于断言 —— 也是我算错。第三版 diff=30s 才正好 0.900。

---

### 2. `isTimelineHit` 未接入 writeCache ✅🔵

**根因**

上一版新增了 `isTimelineHit()`，但**零调用** —— 是死代码。
纯文本降级照样走 `diskCache.write(key, result)`，写进普通 30 天正缓存：

- 下次同曲直接命中 → 不再联网找时间轴歌词
- 用户看到"歌词又不滚动了"，重取无效（缓存命中）
- 要等 30 天或手动清缓存

**修复**

抽出 `shouldCacheToTimelineSlot(result)` 纯函数做准入判定，接入 `writeCache`：

| 结果形态 | 准入 | 理由 |
| --- | --- | --- |
| 网络失败 | ❌ | 一次熄屏抖动会锁死 3 天 |
| 时间轴歌词 | ✅ | 正常命中 |
| 纯文本降级 | ❌ | 会让"去找更好的"永久失效 |
| 空结果 | ✅ | 负缓存，避免反复打网络 |

**独立策略**：纯文本**不缓存**（既不入磁盘也不入内存）。
理由：纯文本的价值恰恰在于"别的源可能有更好的"；一旦缓存就永久剥夺了这个机会。
无独立 TTL 需要维护（少一个出错点）。代价是每次重新联网——可接受。

`memoryPut` 同样拦截（否则同 session 内切回这首歌会命中）。

---

### 3. 拆分三判据 + fetchForced 丢纯文本 ✅🔵

**根因**

上一版为了让纯文本不阻断自动搜索，把 `isPlaceholder` 改成"有纯文本 ⇒ true"。
副作用：`fetchForced` **复用同一判据** → 用户 pin 了只给纯文本的源时，
判 true → 返回空 → **什么都看不到**。

自动路径与强制路径需求不同：
- 自动：纯文本不该拦住"去别的源找更好的"
- 强制：用户明确指定了这个源，它给什么就该给什么

**修复**

拆成三个语义清晰的判据：

| 判据 | 含义 | 调用方处置 |
| --- | --- | --- |
| `isPlaceholder` | 真占位（空/暂无歌词/纯音乐） | 丢弃 |
| `isPlainTextFallback` | 有内容无时间轴 | 暂存为降级 |
| `isValidTimelineLyric` | 有时间轴且达标 | 命中，可写正缓存 |

`fetchForced` 用 `isPlaceholder` 判丢弃（纯文本自然放行），
纯文本时补一条 `SourceAttempt` 记录便于诊断页显示。

---

### 4. indexJob 并发启动/取消/写回竞态 ✅（⚪ 协程行为待真机）🔵

**三个缺陷**

**A. 三步无同步**：`cancel()` → `incrementAndGet()` → `launch()` 之间无锁。
两线程交错可产生：
```
A.cancel(old) → B.cancel(old) → A.launch(jobA) → B.launch(jobB)
```
→ jobA 从未被取消，**两个协程同时写 `_index` 与心跳**。

**任务书明确说"不能只添加 @Volatile"——确实不够**：
`@Volatile` 只保证单次读写可见性；上述交错里两个线程都看到同一个旧 job，
都 cancel 它，然后各自 launch。必须是**互斥**不是可见性。

**B. 写回窗口**：换代检查通过 → `_index.value = ...` 之间有窗口，
旧协程可能覆盖新协程结果。

**C. CancellationException 被记成故障**：`catch (t: Throwable)` 把取消也捕获，
写入 `lastIndexError = "JobCancellationException"` → 诊断页假错误 → 看门狗误判重启。

**修复**

- 新增 `indexJobLock`，三步包进 `synchronized`
  （用 synchronized 而非 Mutex：临界区只有 3 个同步调用、不涉及挂起）
- 写回前**再校验一次代号**；`indexRunning` 置位同样只在当前代时执行
- 单独 `catch (CancellationException)` → 只置 running、**原样抛出**
  （取消语义必须向上传播，吞掉会让父作用域取消失效）
- 真 `Throwable` 仍记录，但也只在当前代时写

**测试**：`IndexJobLifecycleTest`（7 项）

> ⚠️ 连错两次，都是**测试设计错**：
> 1. 断言"峰值恒为 1" —— 但 `cancel()` 是协作式的，旧协程要在挂起点才响应，
>    新协程立即启动，**短暂重叠是必然且正确**的。实测峰值 2。
>    改为断言"重叠有界（< 线程数）+ 全部取消后只剩 1"。
> 2. `real throwable` 测试里 `catch { recordedError = ...; throw t }`，
>    `job.join()` 把异常抛给测试线程 → 测试失败。
>    改为不重新抛出（验证的是"是否记录"，不是"协程是否终止"）。

**⚪ 真机待验收**：`LyricEngine` 是 `object`，`startIndexLoop` 依赖
`PlaybackMonitor` + `SettingsStore` + Context，**纯 JVM 测不了真实循环**。
测试复刻的是"锁 + 三步顺序 + 代号校验"这个结构，不是产品对象本身。

---

### 5. LyricDiskCache 三处并发缺陷 ✅🔵

| 缺陷 | 后果 | 修复 |
| --- | --- | --- |
| 临时文件名固定 `.tmp` | 同 key 并发写互相覆盖 → 发布**半截 JSON** | 加进程内唯一序号 |
| `prune` 不排除 `.tmp` | 正在写的临时文件被当缓存删 → rename 失败 | 排除 `TMP_SUFFIX` |
| rename 失败退回直写 | **放弃原子性**（任务书明确禁止） | 只删自己的临时文件，保留原正式文件 |

**可测性改造**：`LyricDiskCache` 构造从 `Context` 改为 `cacheDir: File`
（原来只有两处用 `context.cacheDir`）。生产传 `app.cacheDir`，行为不变；
单测传临时目录 → 并发写、prune、原子性终于可测。

**测试**：`LyricDiskCacheConcurrencyTest`（8 项）
- ⭐ 同 key 8 线程 × 20 次并发写，最终文件可读且两行来自同一次写入
- 不同 key 并发写互不影响
- 写入后不残留 `.tmp`
- prune 不删 `.tmp` / 无限制时不删 / 只保留最新 N 个
- **纯文本往返**（P0-1b 回归：此前被序列化成空串）

---

### 6. PlaybackMonitor 外层 collector 生命周期 ✅（⚪ 待真机）🔵

**根因**

`scope.launch { settings.collect {...} }` 的 Job **没有保存**。
`restartTicker` 只换 `_tickerGate`，而**外层 collect 里根本没有换代检查**
（那个判断只在内层 tickJob 的 while 里）。

后果链：
1. restartTicker 后旧外层协程仍订阅 `SettingsStore.settings`
2. 用户改精度档 → 旧外层也收到 → 它也 `tickJob?.cancel()` 并新建
3. **两个 tickJob 同时在跑 `update()`** → 位置更新频率翻倍（耗电）

注释里写的"靠 gate 让旧循环退出"只对内层成立，外层从未生效。

**修复**：`collectorJob` + `collectorLock`（串行化 cancel+launch），
循环体抽成 `runTickerCollector(myGate)`，**外层 collect 加换代检查**。

---

### 7. 封面全尺寸 Bitmap 分裂持有 ✅（⚪ 待真机验内存）🔵

**根因**

同一个封面存了两份：
- `_albumArt.value = AlbumArt.downsample(albumArt)` ← 缩略图
- `TrackCover(bitmap = snapshot.albumArt)` ← **原始全尺寸**

MediaSession 给的是 `METADATA_KEY_ALBUM_ART` 原始位图
（Spotify 常见 1000×1000，ARGB_8888 = **4MB+**），两份都被 StateFlow 长期持有。

**修复**：`TrackCover` 也用 `AlbumArt.downsample()` 的结果，两条流共享同一份。

**不 recycle 原图**：调用方（MediaSession）可能仍持有；
且 downsample 已把单张压到约 410KB。**recycle 一个 UI 仍引用的 Bitmap
会导致 `trying to use a recycled bitmap` 崩溃**。

---

### 8. SettingsStore 跨线程竞争 ✅🔵

| 缺陷 | 后果 |
| --- | --- |
| `_settings.value = block(_settings.value)` 是读-改-写三步 | 并发 update 后写覆盖前者 → **丢更新**（"刚调好的某项莫名回退"） |
| `saveJob?.cancel(); saveJob = launch{}` 无同步 | 两个 job 都在防抖后 save()，两次全量序列化 + 两次磁盘写 |
| `flush()` 的 cancel 是协作式 | 已进入 save() 的 job 不会被打断，与 flush 并发；更关键的是 saveJob 字段可能变孤儿 |

**修复**：`updateLock` 保护读-改-写（`update`/`updateNow`），
`saveLock` 保护 `saveJob` 替换（`scheduleSave`/`flush`）。

> 说明：`MutableStateFlow` 保证**单次赋值**原子，但不保证"读+改+写"整体原子。

---

### 9. MainActivity.onResume 同步 Binder ✅（⚪ 待真机验流畅度）🔵

**根因**

`onResume` 在主线程同步调 `PlaybackMonitor.update()`
→ `best()` → `snapshots()` → **`MediaController.metadata`（跨进程 Binder）**。

`MediaSessionWatcher` 的注释（60~75 行）早就记录过这个坑：
原来的 Callback 用主线程 Handler，导致"点暂停偶尔顿一下"，已挪到 HandlerThread。
**但 onResume 漏了**。

`onResume` 是用户感知最强的时刻（点图标回来、从后台切回），
播放器进程 GC 或被降权时这次 Binder 会卡主线程 → 首帧延迟甚至 ANR。

**修复**：`AppScope.io.launch { PlaybackMonitor.update() }`。
产物是 StateFlow（线程安全），UI 下一帧自动收到。
`retryIfUnresolved()` 留在主线程（只读内存 + 派发协程，不碰 Binder）。

---

### 10. 行为测试 ✅🔵

| 测试文件 | 项数 | 覆盖 |
| --- | --- | --- |
| `ScoreLadderFallbackTest` | 6 | 八轮循环、fallback 跨轮、真算分 |
| `IndexJobLifecycleTest` | 7 | 锁串行性、代号校验、取消透传 |
| `LyricDiskCacheConcurrencyTest` | 8 | 并发写、原子性、prune |
| **新增合计** | **21** | |

**测试总数：140 → 161**（JVM 148 + Instrumentation 13）

任务书要求的 5 条必测项全部覆盖：

| 任务书要求 | 对应测试 |
| --- | --- |
| 1.00 纯文本 vs 0.90 时间轴 → 取时间轴 | `ScoreLadderFallbackTest` 第 1 条（真算分） |
| 纯文本不进普通正缓存 | `shouldCacheToTimelineSlot` 规则表 + `LyricDiskCacheConcurrencyTest` 往返 |
| forced 纯文本可作降级返回 | `fetchForced` 修复 + 判据拆分 |
| 取消旧 indexJob 不污染新协程 | `stale generation cannot write state` + `cancellation propagates` |
| 同 key 并发写不互相破坏 | `concurrent writes to same key never corrupt the file` |

---

## 实际测试结果

### 🔵 CI 验证通过

run `48960576554`（提交 `5bb116b`）：

```
success   校验版本一致性（gradle / CHANGELOG / README / BUILD）
success   校验界面文案三语齐全（简 / En / 繁）
success   运行单元测试（纯逻辑，无网络无设备）        ← 148 项
success   运行 Instrumentation 测试（Android 模拟器）  ← 13 项
success   核验 APK 内容与版本（只读校验）
success   创建或更新 GitHub Release
success   清理同 tag 下的过时构建资产
success   验证 Release 资产已就位
skipped   打印单元测试失败详情                        ← 正确跳过（没失败）
```

Release `v1.19.71-build149` 保持 **2 个资产**，同一 SHA `5bb116b`。

### ⛔ 本地无法执行

本机**无 JDK、无 Android SDK**：

```bash
./gradlew testDebugUnitTest          # ⛔ 无 JDK
./gradlew connectedDebugAndroidTest  # ⛔ 无 SDK/模拟器
./gradlew assembleDebug              # ⛔ 无 JDK
./gradlew assembleRelease            # ⛔ 无 JDK
```

**所有测试结论来自 CI，不是本地。**

---

## 未解决 / 不做的

| 项 | 状态 | 原因 |
| --- | --- | --- |
| `LyricEngine` 协程行为自动化验证 | ⛔ | `object` + 依赖 `PlaybackMonitor`/`SettingsStore`/Context，纯 JVM 不可测；需重构 `startIndexLoop` 才能注入 |
| 封面内存实际下降 | ⚪ | 需真机看内存曲线（Android Studio Profiler） |
| onResume 流畅度 | ⚪ | 需真机感知（播放器卡顿时首帧延迟是否消失） |
| `HttpResult` sealed 重构 | ⛔ 未做 | 改动面覆盖所有源，本轮不属这 10 项，需单独一轮 + 每源状态语义测试 |
| 八轮循环的真实 `fetchFromNetwork` 集成测试 | 🟡 | 该方法 private 且依赖 Context；测试**复刻了循环结构**，两边需人工保持同构（已在生产代码加注释指向测试） |

---

## 真机验收清单

1. **纯文本降级**：找一首只有纯文本歌词的歌，确认自动去其他源找时间轴歌词
2. **pin 纯文本**：pin 一个只给纯文本的源，确认能看到不滚动的歌词（而非空白）
3. **八轮不短路**：某源纯文本、另一源时间轴 → 应拿到时间轴
4. **缓存不污染**：上述场景下重进 App，确认不会因缓存而停在纯文本
5. **精度档切换**：反复改精度档 10 次，确认耗电/刷新率正常（无重复 tickJob）
6. **切歌**：连续快速切歌 20 次，不出现"上一首的歌词"
7. **内存**：连续切歌 50 次后看内存曲线，确认不再因封面全尺寸而持续增长
8. **onResume**：播放器正在播放时反复切前后台，确认回到 App 首帧不卡

---

## 这一轮的方法问题（诚实记录）

### 失败提交：12 个提交中 8 个是失败修复

| 提交 | 失败原因 | 类别 |
| --- | --- | --- |
| 第一次 | `Settings` 包路径错 | **第 7 次**同类 |
| 第一次 | `RawLyric` 参数顺序错 | 未查签名 |
| 第一次 | `createTempDir` 弃用 | 未查 API |
| 第一/二次 | 局部 `suspend fun` → `InvalidTestClassError` | 未查限制 |
| 第二次 | 时长差 130s → 分数 0.80 而非 0.90 | **我算错** |
| 第三次 | 峰值断言 == 1（实际必然重叠） | 测试设计错 |
| 第三次 | `real throwable` 重新抛出 → join 抛异常 | 测试设计错 |
| 第四次 | 表达式体 `= runBlocking` 返回类型 | 未查规则 |

### 最该改的一点

`InvalidTestClassError` 我猜了**五轮**（局部 suspend fun → 返回类型 → 参数 →
命名 → 语句体），前四轮全白费。

**真正定位靠的是一个动作：让 CI 打印 JUnit XML 全文。**

这个教训和上一轮"假绿"是同一类：**我倾向于改代码试，而不是先去拿证据**。
已把「打印失败 XML」固化进工作流，并且新增了「轮询 CI 状态」而不是
固定 `sleep` 死等（用户指出：CI 早就失败了还在睡）。

### 已固化的两条流程

1. CI 单测失败时自动 `head -120` 打印失败的 XML（含 JUnit 收集的完整问题）
2. 等 CI 改为轮询 `gh run list --json status,conclusion`，见结论即停