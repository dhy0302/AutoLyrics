# 第五轮整改前审计报告

> **实际最新 HEAD：`f3ae865`**（`git fetch` 后确认，与 `origin/master` 一致，
> `f3ae8657` 无更新提交，`git rev-list --count f3ae865..origin/master` = **0**）
> 版本：`1.19.72` / build `150`
> `targetSdk = 35`、`minSdk = 26`、`compileSdk = 37.1`
> 工作区：干净

**本报告所有行号来自本次实际读取，未沿用任何旧审计。**
旧审计提到的 `3c8c95d` 是第四轮起点，`f3ae865` 是终版 —— 本轮以 `f3ae865` 为准。

---

## 关键发现：上一轮有一处「假实现」

### R5-01 · P0 · requestRefresh 的代号机制**完全没接入写回**

| 项 | 内容 |
| --- | --- |
| 模块 | `media/PlaybackMonitor.kt` |
| 严重程度 | **P0** |
| 证据 | `isStale()` 定义在 424 行，**全文件零调用**（`grep -n isStale` 只有定义处）；`currentRefreshGen` 在 398 行写入、417 行定义，**从不被读取**；`applySession()` 内 `grep gen/isStale` **无任何匹配** |
| 实际缺陷 | 第四轮我加了 `refreshGeneration` / `currentRefreshGen` / `isStale(gen)` 三件套，并在注释里写「旧结果会被丢弃」。**实际上 `applySession` 从不校验代号** → 旧查询结果照样覆盖新状态。这不是"未完善"，是**注释与实现不符** |
| 影响 | 慢的旧 Binder 查询（切歌瞬间）可能把上一首的 `_track` / `_albumArt` / `positionMs` 写回去。用户看到的正是「切歌后短暂显示上一首」这类症状 |
| 修复方案 | 见下方「阶段 B」：把代号校验放到**最终写回点**，并区分"可丢弃的状态刷新"与"不可丢弃的独立事件" |
| 验收标准 | 集成测试：A 先发起、B 后发起，B 先返回、A 后返回 → 最终状态必须是 B 的 |

> 我在第四轮报告里把这项写成「🔵 机制通过」。**那个说法是错的** ——
> 当时测的是我自己写在测试里的镜像机制，不是生产代码。任务书第九.2 条
> 「禁止测试复制生产逻辑」正是针对这种情况。

---

## P0：横屏 / 极端窗口下的色轮布局

### R5-02 · P0 · 取色盘高度约束依赖未经验证的 `maxHeight`

| 项 | 内容 |
| --- | --- |
| 模块 | `ui/overlay/OverlayContent.kt`（BoxWithConstraints）、`ui/overlay/OverlayWindow.kt` |
| 严重程度 | **P0** |
| 证据 | **已确认**：`OverlayWindow.kt:82-84` 是 `LayoutParams(MATCH_PARENT, WRAP_CONTENT, ...)`。`OverlayContent.kt` 用 `BoxWithConstraints` 的 `maxHeight` 算 `wheelSize` |
| 实际缺陷 | **逻辑闭环但无强制**：`WRAP_CONTENT` 下 `maxHeight` = 父约束上限（≈ 屏高减 insets），数值上可用。但 `WRAP_CONTENT` 意味着**窗口可以长过这个高度** —— 没有任何东西强制 Column 不许超出。`wheelSize` 只是把圆盘算小了，其余控件（标题/预览/工具栏/两滑条/按钮行）叠加后仍可能超；超出部分会被 `FLAG_LAYOUT_NO_LIMITS` 画到屏幕外，用户看不到也点不到 |
| 需实测 | 任务书第八部分要求 instrumented 测量。**本轮必须先确认 `maxHeight` 的真实值**，不能凭注释 |
| 复现 | 20:9 横屏 / 21:9 / 32:9 / 分屏 / 自由窗口，展开色轮 |
| 修复方案 | 见「阶段 B」：① 窗口改 `WRAP_CONTENT` 但内容强制 `heightIn(max = maxHeight)`；② 滚动**始终可用**（不是只在阈值下）；③ 显式协调 scroll 与色轮/滑条手势 |
| 验收标准 | instrumented：色轮的取消/确定/两条滑条在 5 种窗口下 `assertIsDisplayed()` 且坐标在窗口矩形内 |

### R5-03 · P0 · 滚动只在 `needScroll` 阈值下启用

| 项 | 内容 |
| --- | --- |
| 模块 | `ui/overlay/OverlayContent.kt` |
| 严重程度 | P0 |
| 证据 | `.then(if (needScroll) Modifier.verticalScroll(...) else Modifier)`，`needScroll` 由 `maxHeight < (MIN_WHEEL_DP + WHEEL_FIXED_OVERHEAD_DP + OVERLAY_TOOLBAR_ALLOWANCE_DP)` 判定，即 **< 310dp** |
| 实际缺陷 | 阈值算错时会**完全没有兜底**（例如实际需要 350dp 但 maxHeight=330dp → `needScroll=false` → 直接溢出）。而 `WHEEL_FIXED_OVERHEAD_DP = 110f` 是**估算**（注释自称"从结构读出来的"，未实测） |
| 修复 | 滚动**始终存在**（作为外层兜底），用 `heightIn` 控制可见区；或改用 `Box` + `verticalScroll` + 内部 `wrapContentHeight` |
| 验收 | 同 R5-02 |

### R5-04 · P1 · scroll 与色轮/滑条手势竞争未验证

| 项 | 内容 |
| --- | --- |
| 证据 | 同一 `Column` 上同时挂 `verticalScroll` 与 `pointerInput { detectDragGestures }`（拖窗口），且子级 ColorWheel 也消费拖动 |
| 缺陷 | 三者在同一手势轴（纵向）上竞争。我在注释里断言"Compose 子节点优先所以没问题"，**这是推理，不是测试** |
| 修复 | 见「阶段 B」：色轮/滑条区域用 `pointerInput` 显式 consume，或给滚动容器设 `userScrollEnabled` 与手势区域的边界 |
| 验收 | instrumented 拖动测试 |

---

## P0：统一后台刷新入口

### R5-05 · P0 · `MediaSessionWatcher:515` 在回调线程直接 `update()`

| 项 | 内容 |
| --- | --- |
| 模块 | `media/MediaSessionWatcher.kt` |
| 证据 | 第 515 行 `PlaybackMonitor.update()` 位于 `OnActiveSessionsChangedListener` 路径 |
| 缺陷 | `update()` → `best()` → `snapshots()` → `MediaController.metadata` = **Binder**。该监听器在部分 ROM 上被频繁回调（`MediaSessionWatcher:522` 注释自己说了这点） |
| 影响 | 主线程（或该监听器所在线程）反复做全量 IPC |
| 修复 | 改走 `requestRefresh()` |

### R5-06 · P0 · `refreshArtwork()` 同步执行 Binder

| 项 | 内容 |
| --- | --- |
| 模块 | `media/PlaybackMonitor.kt:307-310`；调用方 `ui/components/AlbumBackdrop.kt:245` |
| 证据 | `fun refreshArtwork() { MediaSessionWatcher.invalidateArtworkCache(); update() }` —— `update()` 是同步的 |
| 缺陷 | 被 Compose `LaunchedEffect` 调用 → **在组合/主线程同步跑 Binder**。任务书 4.2 点名要求查这个 |
| 修复 | 改走 `requestRefresh()`，并让封面失效标记与状态刷新解耦 |

### R5-07 · P1 · `update()` 仍是公开入口，调用方可绕过统一调度

| 项 | 内容 |
| --- | --- |
| 证据 | `fun update(mode: ...)` 是 public；`MainActivity:260` 自己用 `AppScope.io.launch { update() }` 绕过了 `requestRefresh` 的合并/代号 |
| 修复 | 把 `update()` 降为 private（或 `internal`），只留 `requestRefresh` 一个入口；ticker 内部保留直接调用（它是自己的循环） |

---

## P0：Android 15+ 前台服务

### R5-08 · P0 · `dataSync` + `targetSdk 35` 无 `onTimeout()` 处理

| 项 | 内容 |
| --- | --- |
| 模块 | `AndroidManifest.xml:79`、`media/LyricsForegroundService.kt` |
| 严重程度 | **P0** |
| 证据 | Manifest: `android:foregroundServiceType="dataSync"`；gradle: `targetSdk = 35`；Service: `START_STICKY`（112 行），`startForegroundCompat()` 用 `FOREGROUND_SERVICE_TYPE_DATA_SYNC`（220 行）。**全文件无 `onTimeout`**（`grep -n onTimeout` 零命中） |
| 平台行为 | Android 15（API 35）对 `dataSync` 类型：**24 小时内累计运行上限 6 小时**。超时后系统回调 `Service.onTimeout(startId, fgsType)`，应用**必须在数秒内调用 `stopSelf()`**，否则抛 `ForegroundServiceDidNotStopInTimeException`（ANR 级） |
| 实际影响 | 用户长时间后台听歌（>6h 累计）→ 服务被系统超时 → **当前代码不实现 onTimeout → 崩溃/ANR** |
| 修复方案（需先分析再定） | 见下方「阶段 B 的服务方案分析」。**不得**改为 `mediaPlayback`（AutoLyrics 不播放音频） |
| 验收 | instrumented 无法模拟 6h；改为**单测 onTimeout 回调行为** + 真机待验收 |

### R5-09 · P1 · `START_STICKY` 与"半初始化状态"

| 项 | 内容 |
| --- | --- |
| 证据 | 112 行 `return START_STICKY`；`onCreate` 里注册监听、`startForegroundCompat` |
| 缺陷 | 进程被杀后系统重建 Service，但 `AppScope` / `MediaSessionWatcher.linked` / `SettingsStore.prefs` 可能未初始化 → 需要确认 `onStartCommand` 前的初始化顺序 |
| 修复 | 加"重建后自检"：若依赖未就绪则重新 `ensureStarted` 而不是崩溃 |

---

## P1：LyricRepository 并发与缓存

### R5-10 · P1 · `locks` 映射永不回收

| 项 | 内容 |
| --- | --- |
| 模块 | `lyric/LyricRepository.kt:238-252` |
| 证据 | `private val locks = ConcurrentHashMap<String, Mutex>()`<br>`private fun lockFor(key: String): Mutex = locks.computeIfAbsent(key) { Mutex() }`<br>**全文件无 `locks.remove`** |
| 缺陷 | 每首歌留一个 `Mutex` 对象，永不释放。长期使用（几千首）会持续增长。虽然单个 Mutex 很小（几十字节），但这是**无界增长**，属真实泄漏 |
| 为什么不能简单 remove | `withLock` 结束后 remove 会让"等待中的协程"与新来的协程拿到**两把不同的锁** → 同一个 key 被并发处理 |
| 候选方案 | ① 固定分段锁（如 64 个 `Mutex`，`key.hashCode() % 64`）—— 最简单、无泄漏、可验证；代价是不同 key 偶发串行（概率 1/64，对本项目可接受）<br>② 引用计数锁管理（复杂，易错）<br>③ in-flight `Deferred` 复用（合流语义，改动大） |
| 倾向 | **方案 ①**：本项目并发量极低（同一时刻基本只有一首歌在取词），分段锁的"偶发串行"完全无感，而它**结构上不可能泄漏、不可能出现双锁** |
| 验收 | 高并发测试：同 key 只执行一次；不同 key 能并行；`locks.size` 有上界 |

### R5-11 · P1 · forced 结果无条件写入共享 key 的内存缓存

| 项 | 内容 |
| --- | --- |
| 模块 | `lyric/LyricRepository.kt:308` |
| 证据 | forced 分支内 `memoryPut(key, result)`（第 308 行），key 为曲目 key |
| 缺陷 | 用户 pin 了某个源，拿到结果写入 `key`；之后自动搜索读 `memoryGet(key)` 会**命中这条 forced 结果**，从而跳过八轮匹配。若该源的结果质量差（例如只有纯文本），自动路径再也没机会找更好的 |
| 需明确的产品语义 | ① forced 结果是否该被自动路径复用？<br>② forced 失败是否污染自动缓存？ |
| 倾向方案 | forced 结果写**独立前缀的 key**（如 `forced:$sourceId:$key`），与自动路径隔离；同时保留"用户 pin 后切歌回来仍然快"的体验（pin 状态下本来就走 forced） |
| 验收 | 测试：forced 写入后，自动搜索不命中它；pin 状态再次请求仍快 |

### R5-12 · P1 · `isValidTimelineLyric` 仍是死函数

| 项 | 内容 |
| --- | --- |
| 证据 | 定义在 `LyricRepository.kt:866`；`grep` 全文只有定义与注释提及，**无调用**。894 行注释甚至写明"上一版加了它但从未被调用" |
| 缺陷 | 死代码 + 误导性注释（`writeCache` 注释说"接入 isValidTimelineLyric"，实际接入的是 `shouldCacheToTimelineSlot`） |
| 修复 | 删除 `isValidTimelineLyric`，并把 `writeCache` 注释改准确 |

### R5-13 · P2 · `CacheAdmissionTest` 是幽灵引用

| 项 | 内容 |
| --- | --- |
| 证据 | `LyricRepository.kt:939` 注释「`CacheAdmissionTest` 可以精确断言…」；`app/src/test/` 下**无此文件** |
| 修复 | 补一个真实测试（测 `shouldCacheToTimelineSlot`），或删掉注释里的引用 |

### R5-14 · P1 · `LyricResultSelector.select()` 旧入口仍在

| 项 | 内容 |
| --- | --- |
| 证据 | `LyricResultSelector.kt:125 suspend fun select(...)` 保留，注释写「不要在新的八轮循环里用」 |
| 缺陷 | 它是"纯文本当命中返回"的旧语义。留着 = 将来有人误用就复现 P0-1 缺陷 |
| 修复 | 若无调用方则删除（需全局搜索）；有则改为 `@Deprecated(level=ERROR)` 强制编译失败 |

---

## P1：主题系统

### R5-15 · P1 · `ThemeCombinationTest` 是镜像实现（任务书明确禁止）

| 项 | 内容 |
| --- | --- |
| 证据 | 测试内 `private fun effectiveDark(systemDark, followSystem, manualDark) = if (followSystem) systemDark else manualDark`；生产侧**没有对应函数**（`grep "fun effectiveDark" app/src/main` 零命中），逻辑内联在 `MainActivity:152` |
| 缺陷 | 测试验证的是**测试自己写的规则**，生产改了它不会失败。这正是任务书九.2 禁止的 |
| 修复 | 把解析逻辑抽成生产函数（如 `util/ThemeResolution.effectiveDark(follow, systemDark, manual)`），`MainActivity` 与测试**都调它** |
| 验收 | 改错生产函数 → 测试必须失败（可用变异测试思路验证一次） |

---

## P1：MediaSessionWatcher 深度检查（待逐条核实）

以下**尚未核实完**，本轮需逐项确认（不预设结论）：

| 检查项 | 状态 |
| --- | --- |
| 跨线程 HashMap 读写（`controllers`/`callbacks`/`metaCache`） | 待查 |
| 锁范围是否含 Binder | 待查 |
| 锁获取顺序一致性 / 死锁 | 待查 |
| 重复注册 `MediaController.Callback` | 待查 |
| HandlerThread 长期占用 | 待查 |
| 封面缓存是否可能永久保存无效图 | 待查 |
| 多播放器会话选择稳定性 | 待查 |

---

## P2：遗留清理清单

| 编号 | 项 | 现状 | 处置 |
| --- | --- | --- | --- |
| R5-16 | `usesCleartextTraffic="true"`（Manifest:40） | 存在 | **已查全部 5 个源的所有 URL**：`c.y.qq.com`/`shu6.y.qq.com`/`music.163.com`/`krcs.kugou.com`/`lyrics.kugou.com`/`m.kuwo.cn`/`newlyric.kuwo.cn`/`search.kuwo.cn`/`lrclib.net`/`github.com` —— **全部 https，无一例 http**。<br>但**不能据此直接删**：还需确认 ① 是否有源用了 302 跳到 http（需要在真实网络下测）② `github.com` 那个是 OSS 许可链接还是运行时请求。本轮先做静态确认 + 加 `networkSecurityConfig` 白名单方式，不改行为 |
| R5-17 | `translation!!`（OverlayContent:673、HomeScreen:1290） | 2 处 | 改为安全调用（需确认非空前提） |
| R5-18 | `toggleDarkMode()` deprecated 入口 | 仅注释引用，无实际调用 | 删除 |
| R5-19 | `sourceCookies` 残留 | 已删字段，仅 NeteaseSource 注释提及 | 保留注释（有解释价值） |
| R5-20 | `README_EN.md` | 第四轮已改为 `README_ZH.md` | 已修，复核 |
| R5-21 | 历史报告过期状态 | 多份 | 加状态标注，不删除 |

---

## 阶段计划

| 阶段 | 内容 | 产出 |
| --- | --- | --- |
| **A**（已完成） | 本审计 | `docs/ROUND5_AUDIT.md` |
| **B** | P0：色轮布局、代号接入、统一刷新入口、前台服务 | 4 项 + 测试 |
| **C** | P1：Repository 锁/forced、主题抽取、MediaSession 深查、集成测试 | |
| **D** | P2：死代码、文档、cleartext 评估 | |
| **E** | 全量验收 + 报告 | `docs/ROUND5_REPORT.md` |

---

## 本轮的工作方式声明

1. **每修一项，先写能失败的测试**（或至少先确认修复前行为）。
2. **测试必须调生产代码**。若生产代码不可测，先做**最小可测化改造**（抽函数/注入依赖），
   而不是在测试里写一份镜像。
3. **instrumented 测试本机跑不了**（无 Android SDK）。所有布局类验收，
   我会写出测试代码并在 CI 上跑；**CI 跑不了的部分明确标 ⛔**，不假装。
4. 不把「CI 绿」写成「功能正常」。