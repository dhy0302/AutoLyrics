# 第六轮整改前审计（A–N 逐项实测）

> **基线：`63c3750`**（= `origin/master`，`git fetch` 后确认无更新提交）
> 版本 `1.19.78` / build `156`，工作区干净
> 本报告所有行号与结论来自本轮实际读取，未沿用旧审计

---

## 一、结论速览

| 编号 | 问题 | 是否真实存在 | 严重度 |
| --- | --- | --- | --- |
| **A** | 容量防抖 prune **永不触发** | ✅ **确认，且是完全失效** | P0 |
| **B** | forced 内存缓存只写不读 | ✅ 确认（`memoryGet(forcedKey)` 零调用） | P1 |
| **C** | 清理后统计不刷新 | ✅ 确认（`MaintenanceSection()` 无回调） | P1 |
| **D** | RefreshCoordinator lost-wakeup | ✅ 确认（`consumePending` 与 `finish` 非原子） | P1 |
| **E** | epoch 在 `awaitReady` 之后才取 | ✅ 确认（344 行等待，356 行取 epoch） | P1 |
| **F** | MemoryLyricCache 过期删除竞态 | ✅ 确认（锁外判过期、无条件按 key 删） | P2 |
| **G** | 横屏色轮溢出 + 手势冲突 | ✅ 确认（`WHEEL_FIXED_OVERHEAD_DP=110` 低估 ≥56dp；scroll 与 pointerInput 同节点） | P1 |
| H | locks 无界增长 | 待核实 | P2 |
| I | `isValidTimelineLyric` 死函数 | 待核实 | P2 |
| J | `CacheAdmissionTest` 幽灵引用 | 待核实 | P2 |
| K | `select()` 旧接口 | 待核实 | P2 |
| L | `translation!!` 两处 | 待核实 | P2 |
| M | `isPlainTextFallback` 重复实现 | 待核实 | P2 |
| N | `writeCounter` 计数语义 | 待核实 | P2 |

---

## 二、A：容量防抖 prune 永远不执行（P0，比预期更严重）

**代码**（`AdvancedPage.kt:60-69`）：

```kotlin
LaunchedEffect(s.cacheMaxFiles, s.cacheMaxMegabytes) {
    snapshotFlow { s.cacheMaxFiles to s.cacheMaxMegabytes }
        .drop(1)
        .debounce(400)
        .collect { ... prune ... }
}
```

**为什么彻底失效**（三步推导）：

1. 用户改容量 → `s` 变化 → `LaunchedEffect` 的 **key 变化** → **旧 Effect 被取消**
2. 新 Effect 重建 `snapshotFlow`，它**立即发射当前值**（此时已是新值）
3. 这个首次发射被 **`drop(1)` 丢弃** → 之后状态不再变 → **没有第二次发射**

结果：`collect` 的 lambda **从头到尾一次都没执行过**。

不是"有时触发"，是**从来没有触发过**。第五轮我写这段时没意识到
`LaunchedEffect` 的 key 与 `snapshotFlow` 监听同一组状态会产生这个冲突。

**修复方向**：把监听与 key 解耦（`LaunchedEffect(Unit)` + 在 flow 内自行去掉首次值，
或干脆不在 flow 里 drop，改用"记住上次已处理的值"）。

---

## 三、B：forced 内存缓存只写不读

**证据**（`LyricRepository.kt`）：

| 行 | 调用 |
| --- | --- |
| 412 | `memoryPut(forcedKey, result)` |
| 435 | `writeCache(forcedKey, result, epochAtStart)` |
| 439 | `memoryRemove(forcedKey)` |
| — | **`memoryGet(forcedKey)` 全库零调用** |

`load()` 的 forced 分支读的是 `readCache(forcedKey)`（磁盘），
**从不读内存**。所以 forced 结果写进 64 槽 LRU 后只占位、永不复用。

**修复方向**：在 `readCache(forcedKey)` 之前先 `memoryGet(forcedKey)`。
这道缓存本来就有价值（pin 状态切歌回来省一次磁盘读 + 解析）。

---

## 四、C：清理后统计不刷新

**证据**：`AdvancedPage.kt:249` 是 `MaintenanceSection()` —— **无参数、无回调**。
而第 85 行注释写着「清理全部缓存后（由 MaintenanceSection 回调）」—— **注释是假的**。

`statsVersion` 唯一的自增点在容量防抖的 collect 里，而那个 collect **永不执行**（见 A）
→ 清理后统计既没被容量路径刷新、也没被清理路径刷新。

另：`CacheCleaner.lyricCacheStats(context)` 零调用者，且内部 `LyricDiskCache(context.cacheDir)`
新建实例 —— 需确认删除。

---

## 五、D：RefreshCoordinator lost-wakeup

**代码**（`PlaybackMonitor.requestRefresh`）：

```kotlin
if (!refreshCoordinator.tryBegin()) {
    refreshCoordinator.markPending()
    return
}
AppScope.io.launch {
    try {
        do { runCatching { update() } } while (refreshCoordinator.consumePending())
    } finally { refreshCoordinator.finish() }
}
```

**交错时序**：

```
A: consumePending() → false          ← 循环判定退出
B: tryBegin() → false                ← 看到 inFlight 仍为 true
B: markPending()                     ← pending = true
A: finish()                          ← inFlight = false
   ↑ pending=true，但已无执行者 → 最后一次请求永久丢失
```

`consumePending()` 与 `finish()` 是两个独立原子操作，**中间没有交接协议**。

**修复方向**：把"消费 pending"与"释放执行权"合并成一个原子操作，
例如 `finishAndCheckPending(): Boolean` —— 原子地 `inFlight = false` 并返回 pending 是否非空；
若返回 true，则由**同一个**执行者继续（而不是放手）。

---

## 六、E：epoch 捕获时机太晚

**证据**（`LyricRepository.load()`）：

| 行 | 语句 |
| --- | --- |
| 344 | `ChineseConverter.awaitReady()` ← **可能长期挂起** |
| 346 | `val key = track.key()` |
| **356** | `val epochAtStart = cacheEpoch.get()` ← **在等待之后** |

**问题**：若请求在 344 行等待词库期间用户点了「清理全部缓存」，
`cacheEpoch` 已递增；而 356 行读到的是**递增后**的新值 →
这个"清理之前发起"的旧请求被误判为"清理之后的新请求" → 清理后照样写缓存。

任务书 2.E 第 2 条正是这条：「捕获时间必须早于词库等待等可能长期挂起的操作」。

**另一个问题**：`writeCache` 里 `if (epochAtStart != cacheEpoch.get()) return`
然后**才**真正写盘 —— 检查与写入之间仍有窗口（虽然很小）。
任务书 5.E 第 5 条要求「epoch 检查与实际缓存写入之间必须有明确同步协议」。

---

## 七、F：MemoryLyricCache 过期删除误删新值

**代码**：

```kotlin
synchronized(lock) { entry = lru[key] ?: return null }     // ① 拿旧 Entry
// 锁外判过期
if (age < 0 || age > ttlMs) {
    synchronized(lock) { lru.remove(key) }                  // ② 无条件按 key 删
    return null
}
```

**交错**：
```
A: ① 拿到旧 Entry（已过期）
B: put(key, 新 Entry)        ← 有效新值写入
A: ② lru.remove(key)          ← 把 B 刚写的新值删掉
```

**修复方向**：② 处按**Entry 身份**条件删除（`lru[key] === entry` 才删），
或用 `remove(key, value)` 语义。不能在锁外拿到旧 Entry 后无条件删。

---

## 八、G：横屏色轮布局与手势

### G-1 `WHEEL_FIXED_OVERHEAD_DP = 110f` 严重低估

从 `ColorWheel.kt` 实际结构逐段读：

| 部分 | 行 | 高度 |
| --- | --- | --- |
| 顶栏（取消/确定，14sp 文本，**无固定高度**） | 292-316 | ≈20dp |
| 预览色块 + RGB 读数 | ~320-400 | ≈40dp |
| 明度滑条 | 418 | `24dp` |
| 透明度滑条 | 449 | `24dp` |
| 取消/确定按钮行 | 514 | `28dp` |
| 各段 Spacer / padding | 多处 | ≈30dp |
| **合计** | | **≈166dp** |

`110f` 低估 **≈56dp**（比任务书说的 22dp 更严重）。

### G-2 `needScroll` 判据不足

```kotlin
val needScroll = maxHeight <
    (MIN_WHEEL_DP + WHEEL_FIXED_OVERHEAD_DP + OVERLAY_TOOLBAR_ALLOWANCE_DP).dp
```
= `120 + 110 + 80 = 310dp`

因为 `WHEEL_FIXED_OVERHEAD_DP` 错了，这个阈值也错：实际需要
`120 + 166 + 80 = 366dp`。**310~366dp 之间的高度会误判为"不需要滚动"** → 直接溢出。

### G-3 手势冲突已确认

`OverlayContent.kt:269` 与 `272` **挂在同一个 Modifier 链**：

```kotlin
.then(if (needScroll) Modifier.verticalScroll(...) else Modifier)
.pointerInput(Unit) { detectDragGestures { ... } }
```

同一节点上的 `verticalScroll`（纵向）与 `detectDragGestures`（全方向）
必然抢同一次手势。我在注释里断言"子节点优先所以没问题"——**那是推理，不是测试**。

### G-4 `TOOLBAR_SINGLE_ROW_MIN_DP = 340f` 需复核

7 个控件 + 6 个 10dp 间隙，需按实际文本宽度重算。

---

## 九、第二轮阶段（H–N）待核实

以下需在执行对应修复前逐个确认实际状态（不预设）：

| 编号 | 项 | 核实方法 |
| --- | --- | --- |
| H | `locks: ConcurrentHashMap<String, Mutex>` 无界增长 | `grep locks`，确认无 remove |
| I | `isValidTimelineLyric` | `grep` 全文调用点 |
| J | `CacheAdmissionTest` | 检查该文件是否存在、是否测旧实现 |
| K | `select()` 旧接口 | `grep "\.select("` 调用点 |
| L | `translation!!` | `grep` 两处，判断 nullable 来源 |
| M | `isPlainTextFallback` | 比较两处实现语义 |
| N | `writeCounter` | 检查 rename 失败路径是否也递增 |

---

## 十、执行计划

| 阶段 | 内容 |
| --- | --- |
| 一 | A（防抖）、C（统计刷新）、E（epoch 时机） |
| 二 | B（forced 读）、D（lost-wakeup）、F（过期删除竞态） |
| 三 | G（横屏布局 + 手势） |
| 四 | H–N 逐项核实与清理 |
| 五 | 全量测试 + 版本 + CI + 报告 |

**测试原则**（沿用第五轮）：协调逻辑抽成可测生产类，测试直接调它；
可控时钟/屏障，不 sleep；并发用确定性手段（CAS 观察、Latch、Deferred）。

**本机限制**：无 JDK / 无 Android SDK / 无模拟器 →
instrumented 与真机布局测量**无法执行**，会在报告里明确标 ⛔，
不伪造结果。