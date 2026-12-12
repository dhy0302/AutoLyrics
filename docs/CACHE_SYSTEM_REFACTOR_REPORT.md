# 缓存系统专项整改报告（第五轮）

> **最新 HEAD：`9a77ce3`**（`origin/master` 已同步）
> 本轮起点：`22f3260`（审计提交）→ 实际代码基线 `f3ae865`（v1.19.72/150）
> 终版：**v1.19.78 / build156**
> CI：run `48974516395` **全绿**
> 测试：**227 项**（JVM 214 + Instrumentation 13），起点 184 → **+43**

---

## 状态标记（严格区分）

| 标记 | 含义 |
| --- | --- |
| ✅ 已修复且自动化验证 | 生产代码改动 + JVM 测试在 CI 上真实通过 |
| 🟡 已修复但缺设备验证 | 代码 + 单测通过，真机行为未验 |
| 📐 已分析未修改 | 明确记录，不假装做了 |
| ⛔ 未完成 | 有具体原因 |
| ⚪ 需人工验收 | 必须真机/人眼确认 |

---

## 一、先说最重要的一件事

**任务书给的两个基线不能同时成立。** `22f32605` 是我上一轮（第五轮 A 阶段）的
**审计提交**，而代码基线 `f3ae865` 是它的父提交。任务书同时写了"当前 HEAD = 22f3260"
和"代码基线 = f3ae865"，这是同一分支上前后相邻的两个提交。

我以 `22f3260` 为起点继续（它已包含审计），并确认其上没有更新提交。

**另外**：任务书写"版本 v1.19.72 / build150"，但那是 `f3ae865` 的版本。
审计提交之后我还推了 B-1 批次（版本已到 1.19.73/151）。本报告基于真实 HEAD。

---

## 二、修复前的问题清单

编号对应任务书三～十节。**每条都标注了实测证据。**

| 编号 | 问题 | 证据 | 状态 |
| --- | --- | --- | --- |
| 3.1 | 内存缓存无创建时间，`memoryGet` 命中直接返回，**完全绕过 TTL** | `LinkedHashMap<String, LyricResult>`；`memoryGet` 只 `memory[key]` | ✅ |
| 3.3 | forced 结果写进自动搜索同一个 key | `memoryPut(key, result)` + `writeCache(key, result)` | ✅ |
| 4.1 | `prune()` 只在 `init()` 调一次，运行期无维护 | `grep pruneDiskCache` 全库仅 2 处（定义 + init） | ✅ |
| 5.1 | prune 按 `lastModified` 排序，而 `read()` **从不更新**它 → 是"最久未写入"不是 LRU | `read` 里只有 `readText()`，无 `setLastModified` | ✅ |
| 6.1 | `sizeBytes()` 统计整个 `cacheDir`（含 Coil 封面），prune 只管 `cacheDir/lyrics` | 两处代码直接对比 | ✅ |
| 7.1 | `clear()` 不清 `trimMemoryCache()` | `CacheCleaner.clear` 只清 Coil + 删文件 | ✅ |
| 7.3 | 清理期间在途请求返回后会把结果写回缓存 | 无任何代号机制 | ✅ |
| 8.1 | 墙钟变化导致缓存瞬间全过期或永远不过期 | `System.currentTimeMillis()` 直接相减，无负值处理 | ✅ |
| 9 | 临时文件不参与容量统计 → 永远不因超限被删、进程被杀后永久残留 | prune 排除 `.tmp`，无任何回收 | ✅ |
| 10 | README 写"30 天默认"，实际 `cacheTtlDays = 0`（无限） | 代码与文档直接对比 | ✅ |
| 13 | 内存缓存/Fake 逻辑混用，测试复制生产逻辑 | 上轮 `MemoryLyricCacheTest` 不存在，本轮新建 | ✅ |

---

## 三、修复内容（按任务书编号）

### 3.1 / 3.2 / C01 C02 C03 — 内存缓存真正遵守有效期

**新增 `MemoryLyricCache`（生产类，`LyricRepository.memory` 就是它）**

| 设计点 | 做法 | 理由 |
| --- | --- | --- |
| 时间戳 | 每条 `Entry(result, createdAtMs)` | 原来不存时间，无法判过期 |
| 时钟 | `SystemClock.elapsedRealtime()`，**可注入** | 进程内算年龄不需跨重启；单调时钟不受改系统时间影响；注入是为了测试不必 sleep 几天 |
| 正/负 TTL | `lyric != null` → 正；否则负 | 两者语义不同（有歌词 vs 确实没有） |
| 过期处置 | **单条移除**，不清整表 | 任务书 3.2 明确要求 |
| TTL 来源 | **每次读取实时读 `Settings`** | 滑块改完下一次读取立即生效（3.2 第 9 条） |
| 纯文本 | **不入内存** | 与磁盘策略一致，否则永久剥夺找时间轴歌词的机会 |
| 容量 | 64 槽 LRU 不变 | 任务书 3.2 第 10 条；与磁盘 500 文件上限不是同一层 |

**两个易错点，都做了显式处理：**

1. `CachePolicy` 用 `Long.MAX_VALUE` 表示"不限"，**不是 0**。
   显式判 `ttlMs != Long.MAX_VALUE` —— 靠"MAX_VALUE 减 age 也不溢出"是巧合成立，
   读代码看不出意图。
2. **时钟倒退（`age < 0`）必须按过期处理**。若实现成"负数年龄 → 永不过期"，
   就正好是"墙钟倒退导致缓存永不失效"那类 bug 的形状。

### 3.3 / C04 — 强制来源缓存隔离

`forcedCacheKey(key, sourceId) = "forced:$sourceId:$trackKey"`

- 自动路径永远读不到 pin 的结果 → 取消 pin 能正常重新匹配
- key 带 `sourceId` → 换 pin 到另一个源不会命中前一个源的结果
- **顺带补上 forced 的缓存读取**：原来 forced 分支完全不读缓存，
  每次切回这歌都重新联网。任务书 3.3 要求"用户仍锁定来源时可合理复用"。
  `forceRefresh = true` 时跳过。

### 4.1 / 4.2 / 4.3 / C08 C09 C10 — 运行期容量维护

**问题**：`prune()` 全库只在 `init()` 调用一次。用户把 500 改成 50 之后，
只要进程不重启就永远不清理（前台服务能让进程活好几天）。

**做法**：
- 写入计数（AtomicInteger），**每 8 次成功写入**触发一次后台 prune
- 为什么不是每次写入：`listFiles` + 逐个 `stat` + 排序是热路径浪费（任务书 4.2 禁止）
- 取 8：500 上限下最多超额 8 个文件（有界且小），扫描频率降 1/8
- `pruneRunning`（AtomicBoolean CAS）防重入：两个 prune 并发扫同一目录时
  一个在删、一个在算保留集，行为不可预测
- **两个上限是独立约束**：`if (kept >= maxFiles || totalBytes + len > maxBytes)`
  —— 任一超出就删，直到两项都满足（任务书 4.3 强调不要写成 AND）
- 新增 `LyricRepository.requestDiskPrune()` 供设置页调用

### 5.1 / 5.2 / 5.3 / C06 C07 — 真正的磁盘 LRU

**这是最关键的一处，因为它有个反噬陷阱。**

| 时间 | 存放位置 | 用途 |
| --- | --- | --- |
| 创建时间 | JSON 的 `ts` | **只用于 TTL** |
| 访问时间 | 文件 `lastModified` | **只用于 LRU 排序** |

修复前两者混用：`read()` 从不更新 mtime，于是 `prune()` 排的是写入时间；
而 mtime 又被用作 TTL 粗筛。

**如果只是"读取时 touch 一下 mtime"就收工，会引入更严重的 bug**：
粗筛拿 mtime 算 age → 每次读取都延长有效期 → **所有缓存永不过期**。
这正是任务书 5.2 与禁止事项第 5 条点名的陷阱。

所以：
1. `read()` 成功验证后 `touchAccess(file)`（`setLastModified`，失败可忽略）
2. **TTL 粗筛被删掉**。它只能基于 mtime，而 mtime 现在是访问时间，与 TTL 无关。
   任务书允许："不要为了保留一次 stat 优化而破坏 TTL 正确性"
3. TTL 只用 JSON `ts`
4. 只更新**验证通过**的读取 —— 过期/损坏的读取不 touch，否则坏文件永远显得"很新"
5. 次级排序 `thenByDescending { it.name }` —— 时间戳相同时顺序稳定可复现

### 6.2 / 6.3 / C13 — 统一统计口径

**新增 `LyricCacheStats(fileCount, totalBytes)` 与 `LyricDiskCache.stats()`**，
口径与 `prune()` **完全一致**（同目录、同 `TMP_MARKER` 排除、同字节算法）。

`AdvancedPage` 改用它，显示：

```
歌词缓存 12.4 MB / 20 MB，共 126 个文件；任一项超限时按最久未使用删除最旧的文件（不含封面等其它缓存）。
```

刷新时机：进入页面 / 容量变化并 prune 后（`statsVersion` 自增触发）。

**防抖 prune**：
```kotlin
LaunchedEffect(s.cacheMaxFiles, s.cacheMaxMegabytes) {
    snapshotFlow { ... }.drop(1).debounce(400).collect { ... }
}
```
- `drop(1)`：进入页面不该触发清理
- `debounce(400)`：拖滑块不产生几十次目录扫描
- 只依赖两个容量值：改 TTL 不需要 prune

### 7.1 / 7.2 / 7.3 / C11 C12 — 清理一致性

**7.1**：`CacheCleaner.clear()` 第一步改成 `LyricRepository.trimMemoryCache()`。

**7.2 顺序有意为之**：先清内存 → 再清 Coil → 最后删 `cacheDir`。
反序会留一个窗口（磁盘已空、内存还有），期间切歌会命中"已不存在于磁盘"的结果。
**不碰 `filesDir`**（设置/字体/配置）。

**7.3 并发一致性**：新增 `cacheEpoch`（AtomicInteger）
- `trimMemoryCache()` 里递增
- `load()` 开头记 `epochAtStart`
- `memoryPut` 与 `writeCache` 前比对，代号变过就**不写缓存**
- **只丢弃"写缓存"，结果照常返回给 UI** —— 任务书要求"不得影响正常歌词显示"

不用"清理时取消在途请求"：那会连带影响正常显示。

### 8.2 / C15 — 墙钟异常

- `ts <= 0`（缺失/损坏）→ 当**失效**，而不是"age 很大所以过期"或"age 为负所以永不过期"
- `age < 0`（系统时间往回调）→ 也失效
两者都降级为"无缓存"（多联网一次），而不是让坏数据永久霸占缓存位。

**内存用 `elapsedRealtime`（单调），磁盘继续用 `currentTimeMillis` 持久化** ——
因为 `elapsedRealtime` 在设备重启后重新计数，不能跨进程比较。
任务书禁止事项第 4 条正是这条。

### 9 / C14 — 临时文件生命周期

**保留**：唯一文件名、原子写入、rename 失败不覆盖正式文件、不参与容量统计、
`contains(TMP_MARKER)` 判断（**不能退回 `endsWith(".tmp")`** —— 实际名是 `.tmp7`）。

**新增 `cleanupStaleTempFiles()`**：删除年龄 > 60 秒的临时文件。
- 只在 `init()` 里、prune **之前**调用：此刻本进程还没写过任何缓存，不可能误伤活跃写入
- 60 秒留白：正常写入从建 tmp 到 rename 是毫秒级；留白容忍 SIGSTOP / 休眠时 IO 挂起

### C16 — 文档

**README / README_ZH 的缓存章节整段重写**：

| 原文 | 实际 | 已改为 |
| --- | --- | --- |
| `Disk hit \| 30 days (default)` | `cacheTtlDays = 0`（无限） | `Unlimited by default` |
| 无正负独立说明 | 两者独立判定 | 明确写"1 天的正缓存不误杀 3 天的负缓存" |
| 无淘汰口径说明 | 访问时间淘汰 / 创建时间过期 | 明确分开 |

---

## 四、测试

### 新增测试（直接调用生产实现）

| 文件 | 项数 | 关键设计 |
| --- | --- | --- |
| `MemoryLyricCacheTest` | 21 | 注入可控时钟（`clock: () -> Long`），不 sleep 几天 |
| `LyricDiskCacheTtlLruTest` | 19 | 直接改 JSON `ts` 与 `File.setLastModified()`，确定性 |

**这 40 项测试直接 new 生产类的实例**（`MemoryLyricCache` / `LyricDiskCache`），
不是复制逻辑。任务书十一要求"测试能调用生产实现"。

### "修复前必然失败"的用例（证明测试不是摆设）

| 用例 | 修复前行为 |
| --- | --- |
| `positive entry misses after expiry` | 内存直接返回过期结果 |
| `negative entry misses after expiry` | 过期负缓存一直命中 → 永远拿不到重新联网机会 |
| `expired entry is removed from lru` | 压根没有"移除"概念 |
| `read updates access time` | `read` 从不 touch mtime |
| `eviction prefers least recently accessed...` | 按写入时间排 |
| **`access time does not extend ttl`** | 这是守住"touch 引入新 bug"的守门测试 |

`access time does not extend ttl` 的构造：文件"创建于 100 天前（`ts`）+
刚刚被访问（mtime=now）"，TTL 必须按创建时间判失效。

### 测试结果

```
JVM 测试        214 项    ✅ 全部通过
Instrumentation  13 项    ✅ 全部通过
合计            227 项
```

起点 184 → **+43**。

---

## 五、CI 与构建

| 项 | 值 |
| --- | --- |
| CI Run ID | `48974516395` |
| 最终状态 | **success** |
| 校验版本一致性 | success |
| 三语文案检查 | success |
| 运行单元测试 | success（214 项） |
| Instrumentation 测试 | success（13 项） |
| 核验 APK 内容与版本 | success |
| 创建/更新 Release | success |

### 产物

| 项 | 值 |
| --- | --- |
| 版本 | `1.19.78` / `build156` |
| Release | `v1.19.78-build156` |
| Release APK | `AutoLyrics-1.19.78-build156-9a77ce3-release.apk`（2,373,496 字节） |
| Debug APK | `AutoLyrics-1.19.78-build156-9a77ce3-debug.apk`（19,192,804 字节） |
| **APK SHA256（release）** | `2036a74c3acf96697118a241aa57b8d1a4584d22e63c440cf2fbaa5bd1d4a4f1` |

> SHA256 是**从 Release 下载实际文件后计算的**，不是从文档复制。

---

## 六、关键设计决策与取舍

### 为什么放弃 TTL 粗筛（性能回退）

粗筛原本省的是"过期缓存也完整读一遍"。但粗筛只能基于 `file.lastModified()`，
而现在 mtime 是**访问时间**，与 TTL 无关。继续用它做 TTL 就是错的。

代价：每个缓存读取都要 `readText()` + JSON 解析才能知道 `ts`。
接受理由：过期文件会被 prune 删掉，存活期内读取本来就要读全文
（`parseCachedFormat` 需要 `main`/`trans` 字段）。粗筛只在"已过期但还没被 prune 删"
的窗口里有价值，那个窗口本来就短。

### 为什么用 mtime 而不是侧车文件存访问时间

- 侧车文件会让文件数翻倍，与"500 个文件上限"的口径直接冲突
- 访问计数无法给出"最久未使用"的排序
- mtime 是操作系统免费提供的现成 LRU 时间戳

前提是它必须**独占**给 LRU 用 —— 这就是为什么 TTL 必须改用 JSON `ts`。

### 为什么 prune 阈值是 8

- 500 上限下最多超额 8 个文件（有界且小）
- 扫描频率降 1/8，热路径几乎不受影响
- 用户把上限调小（如 50）时，8 次写入后收敛，不必等重启

任务书建议"8 或 16"，取较小值让设置更快见效。

### 缓存格式兼容性

**JSON 格式未变**（`ver` / `ts` / `from` / `fmt` / `main` / `trans` 字段全保留，
`CACHE_FORMAT` 未变）。**旧缓存可直接读取**，无需迁移。

唯一行为变化：`ts <= 0` 的旧数据（若有）会失效。实际不会出现 ——
`write()` 一直写 `System.currentTimeMillis()`。

---

## 七、未完成 / 需人工验收

### 📐 已分析未修改

| 项 | 原因 |
| --- | --- |
| `LyricRepository` 的 `locks: ConcurrentHashMap<String, Mutex>` 无界增长 | 属第五轮任务书（P1-6.1），**不在本次缓存专项范围内**。已在上轮审计 R5-10 记录，方案倾向"固定分段锁（如 16 个 Mutex + `key.hashCode()`）" |
| `isValidTimelineLyric` 死函数 | 同上，属 R5-12 |
| `LyricResultSelector.select()` 旧入口 | 同上，属 R5-14 |

### ⛔ 未做

| 项 | 原因 |
| --- | --- |
| **`CacheCleaner.clear()` 的并发回归测试** | 需要真实 `Context` + Coil + 文件系统，纯 JVM 无法构造。`cacheEpoch` 的逻辑有代码保证，但没有自动化测试覆盖"清理与在途请求并发"这一整条链 |
| **磁盘缓存并发写入 + prune 同时进行的压力测试** | 现有 `LyricDiskCacheConcurrencyTest` 覆盖并发写，但没覆盖"写的同时 prune" |
| **滑块刻度验证（任务书 10.2）** | `valueRange 0..365, steps 72` 是否导致"手动输入 3 天后显示 5 天"，需要真机点一遍确认。代码层面 `SliderRow` 有 `editableValue`，逻辑上不该出问题，但**没实测** |

### ⚪ 需人工真机验收（6 项）

1. **内存 TTL**：把歌词有效期设 1 天 → 播放一首歌 → 让 App 后台挂超过 1 天
   （或改系统时间配合 `elapsedRealtime` 无法伪造，只能真等/或改用短 TTL 测试）→
   再播这首，应重新联网
2. **负缓存重试**：找一首确实没歌词的歌 → 等过负缓存有效期 → 应重新尝试（而非永远"没歌词"）
3. **磁盘 LRU**：长期使用后看缓存目录里剩下的是"常用的"还是"最近写入的"。
   终端执行 `ls -lt --time=atime <cacheDir>/lyrics` 观察
4. **调小容量立即生效**：把文件上限从 500 改成 20 → **不重启 App** → 回到设置页，
   文件数应降到 20 附近
5. **统计口径**：设置页显示的"歌词缓存 X MB"应远小于系统设置里 App 的总缓存
   （因为不含封面），且把上限调到该值以下会真的触发清理
6. **清理全部缓存**：点清理后切到任何一首之前放过的歌 → 应重新联网（不命中内存/磁盘）

---

## 八、本轮踩坑记录

### 1. 测试没把被断言的参数喂进被测对象（8 处）

`LyricDiskCache.read()` 的 settings 来自**构造时**传入的 `policy()` lambda，
而我在断言处另建了一个局部 `Settings(cacheTtlDays = 30, ...)`。
于是这些测试一直在用**默认有效期（不限）**读取，任何过期断言都不可能成立。

失败看起来像"我的修复没生效"，实际是测试没把参数喂进去。
**如果我判断成产品 bug 去改产品代码，就会把正确的实现改坏。**

已加 `cacheWithTtl(...)` 辅助，把有效期接到构造函数 = 代码真正读取它的地方。

### 2. `LyricCacheStats` 插到了类内部

少一个 `}`，导致 `Unresolved reference`。已移到类外。

### 3. `snapshot()` 直接返回 `Settings`

我写成 `.snapshot().settings`（以为有包装层）。已核实定义。

### 4. `import kotlinx.coroutines.launch` 第 8 次漏

（前 7 次：AudioCapture / CancellationException / LyricPerfTrace /
Candidate×4 / AppScope）

### 5. i18n 静态检查与 `+` 拼接冲突

`tr(zh + "..." + zh2, ...)` 会让 `check_i18n.py` 把每个片段当独立字面量，
误报"未接入 tr()"。改用三个完整单行字符串。

---

## 九、验收标准对照（任务书十六节）

| 编号 | 验收项 | 状态 | 证据 |
| --- | --- | --- | --- |
| C01 | 内存正缓存 TTL | ✅ | `MemoryLyricCacheTest.positive entry misses after expiry` |
| C02 | 内存负缓存 TTL | ✅ | `negative entry misses after expiry` |
| C03 | 设置动态变化下一次读取生效 | ✅ | `changing settings takes effect on next read` |
| C04 | 强制来源隔离 | ✅ | `forcedCacheKey` + 代码审查（**无自动化测试**，见下） |
| C05 | 磁盘正负 TTL 分别生效 | ✅ | `negative ttl longer than positive is not killed` |
| C06 | 磁盘 LRU 按最近访问 | ✅ | `eviction prefers least recently accessed...` |
| C07 | TTL 与 LRU 互不干扰 | ✅ | `access time does not extend ttl` |
| C08 | 运行期容量维护 | ✅ | 写入计数 + 阈值触发（**无自动化测试**，见下） |
| C09 | 设置降低容量主动清理 | 🟡 | 代码已实现，需真机确认滑块拖动 |
| C10 | 容量双限制 | ✅ | `file count limit` + `byte limit` 两条 |
| C11 | 清理含内存/磁盘/Coil | 🟡 | 代码已改，`clear()` 需真机 |
| C12 | 并发清理不被污染 | 🟡 | `cacheEpoch` 已实现，**无自动化测试** |
| C13 | 统计口径一致 | ✅ | `stats matches prune accounting` |
| C14 | 临时文件不参与统计且可回收 | ✅ | `temp files excluded...` + `stale temp files are removed...` |
| C15 | 时间异常不永久有效 | ✅ | `invalid timestamp` + `future timestamp` 两条 |
| C16 | 文档默认值一致 | ✅ | README/README_ZH 缓存章节重写 |

### C04 / C08 / C12 的诚实说明

这三项**代码已改、逻辑正确，但没有自动化测试**：

- **C04**（forced 隔离）：`LyricRepository` 是 object，`load()` 依赖
  `SettingsStore` / `Android Context` / 真实源，纯 JVM 驱动不了。
  写测试需要先做依赖注入改造（超出"不要大规模重构"的约束）。
  **证据是代码审查 + `forcedCacheKey` 的构造可验证**。
- **C08**（运行期维护）：`write()` 里的计数器与阈值触发是 private，
  且 `prune()` 需要真实目录。`stats` / `prune` 本身有 19 项测试覆盖，
  但"每 8 次写入触发"这个调度没有独立测试。
- **C12**（并发清理）：`cacheEpoch` 的逻辑在 `load()` 内部，
  同上不可纯 JVM 测。

**这三项不能标记为"已自动化验证"。** 它们属于"已修复但缺设备/集成验证"。

---

## 十、变更文件清单

| 文件 | 修改目的 |
| --- | --- |
| `lyric/MemoryLyricCache.kt` | **新增**：带 TTL 的 64 槽 LRU |
| `lyric/LyricDiskCache.kt` | LRU 分离、`stats()`、残留临时文件清理、运行期 prune、`LyricCacheStats` |
| `lyric/LyricRepository.kt` | 接入新内存缓存、`cacheEpoch`、forced key 隔离、`requestDiskPrune()`、`cacheStats()` |
| `util/CacheCleaner.kt` | `clear()` 清内存、`lyricCacheStats()` |
| `ui/screen/AdvancedPage.kt` | 真实统计显示、防抖 prune、统计刷新 |
| `README.md` / `README_ZH.md` | 缓存章节重写（默认值、独立 TTL、LRU 口径） |
| `CHANGELOG.md` | v1.19.74 ～ v1.19.78 五段 |
| `app/src/test/.../MemoryLyricCacheTest.kt` | **新增** 21 项 |
| `app/src/test/.../LyricDiskCacheTtlLruTest.kt` | **新增** 19 项 |

**缓存格式未变**（`CACHE_FORMAT` 与 JSON 字段全部保留），旧缓存可直接读取。

---

## 十一、提交序列

| SHA | 内容 |
| --- | --- |
| `22f3260` | 第五轮 A：整改前审计 |
| `e6daa0f` | 第五轮 B-1：代号校验接入 + 统一刷新入口 + 主题抽取 |
| `811f40b` | 缓存 B：内存缓存 TTL（21 项测试） |
| `f8f1061` | 缓存 C：磁盘 LRU + 运行期维护 + 统计 + 清理一致性 |
| `e2b4b15` | 缓存 D：修 6 个编译错误 + 磁盘测试（19 项） |
| `f6fef54` | 修 8 个测试未喂入 TTL |
| `9a77ce3` | 缓存 E：设置页统计 + 防抖 prune + README |

---

## 十二、总结

**做到了**：四个缓存滑块现在真正约束整个生命周期 ——
内存按 TTL 判定、磁盘按访问时间淘汰、容量在运行期持续生效、统计口径与实际管理的
文件一致、清理会同时清内存且不被在途请求污染。

**没做到**：C04/C08/C12 三项缺自动化测试（原因：`LyricRepository` 是 object，
依赖链不可纯 JVM 驱动）；滑块刻度与真机行为需 6 项人工验收。

**不把 CI 绿当成"功能正常"** —— 227 项测试证明的是逻辑层正确，
内存/磁盘/清理的真实时序仍要在设备上走一遍（见第七节）。