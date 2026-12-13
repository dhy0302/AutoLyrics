# 第二轮深度复审 —— 审计报告（第一轮，未改代码）

> **HEAD：`d29cab8`**（= `origin/master`，工作区干净）
> 版本 `1.19.102` / build `180`
> 最近 CI：**success**
> 本报告**不含任何生产代码修改**。所有结论标注证据位置与类别。

---

## A. 审计基线

| 项 | 值 |
| --- | --- |
| HEAD | `d29cab807e2e651ad0ee41a05cabf6250751859f` |
| 分支 | `master`（跟踪 `origin/master`） |
| 工作区 | 干净（`git status --short` 无输出） |
| 版本 | `1.19.102` / `180` |
| CI | 最近一次 success |
| tag 数 | 138（GitHub API 100 + 38） |
| Release 数 | **100** |
| CHANGELOG 段数 | **150** |
| BUILD.md | **3,774 行** |
| docs/ 报告 | **24 份** |
| 仓库 | `has_issues: false`、`forks: 0`、`stars: 7`、`feat/*` 分支 4 个 |

---

## B. 对《锐评》的逐项裁决

分类符号：✅ 采纳 / 🟡 部分采纳 / ❌ 不采纳 / ⏳ 需进一步验证

### B-1 QQSource 双通道失败语义（锐评 P0-1）

**✅ 采纳（确认存在，P0）**

| 项 | 内容 |
| --- | --- |
| 文件 | `lyric/source/QQSource.kt` |
| 函数 | `fetchQrc()` / `fetch()` |
| 当前实现 | `fetchQrc(): FetchOutcome?`，内部 **5 处 `return null`**；`fetch()` 里 `if (qrc != null) return@withContext qrc`，否则 `fetchPlain(candidate)` |
| 触发条件 | QRC 通道网络失败 / 风控 / 解密失败 / 结构异常 —— 全部塌缩成 `null`，然后明文通道的结果**完全覆盖**这个信号 |
| 用户影响 | 若明文通道也返回 `none`，本次取词结论是"确实没有歌词" → 写 3 天负缓存 → **三天内不再试 QRC**。README 承诺的"解密不通时回退明文 LRC"实际是"降级了，且从此记为没有逐字歌词" |
| 证据 | `grep -c "return null"` 在 `fetchQrc` 体内 = **5**；`QQSource.kt:108-110` |
| 修复 | `fetchQrc` 返回 `FetchOutcome`：网络/解密/结构失败 → `failed()`；确认无内容 → `none()`；`fetch()` 仅在 `none()` 时降级 |
| 风险 | 低（约 10-15 行，局部改动，不动其他源） |
| 验收 | 新增测试：QRC 失败 + 明文成功 → 成功；QRC 失败 + 明文 none → **failed**（不进负缓存） |

### B-2 全部歌词源契约一致性（锐评 P0-2 / P1-11）

**🟡 部分采纳**

锐评说"酷我是干净的模板"。**核实后不成立**：

```kotlin
// KuwoSource.fetch
val encrypted = KuwoLyricCodec.fetchEncrypted(candidate.id)
if (encrypted != null && encrypted.isNotBlank()) { ... return of(raw) }
fetchPlain(candidate)          // ← 加密通道失败静默退回，原因同样丢失
```

`fetchEncrypted` 返回 `String?`，**同样不区分"网络失败"与"确实没有加密歌词"**。酷我只是把降级写在 `fetch()` 里显式判断，**信号层同样丢失**。

真正的模板应该是：**通道返回 `FetchOutcome`，在 `fetch()` 里合并语义**（任一成功 → 成功；全部 none → none；无成功且任一 failed → failed）。

- **风险**：中（需改 2-3 个源，且要逐个确认 `Http` 层能否区分失败类型）
- **补充**：`Http.getOrNull()` 是否把 404/超时/风控都吞成 null —— **需进一步验证**（本轮未追到底）

### B-3 CandidateMatcher 歌手缺失语义（锐评 P0-3）

**✅ 采纳（确认存在，但锐评的算术低估了严重性）**

| 项 | 内容 |
| --- | --- |
| 文件 | `lyric/CandidateMatcher.kt` / `util/TextMatch.kt` |
| 当前实现 | `TextMatch.similarity("", "")` → **`return 1.0`**；`CandidateMatcher.score` 时长未知时重归一化为 `W_TITLE=0.6875 / W_ARTIST=0.3125` |
| 锐评的算术 | "歌手空 → `0.55+0.25=0.80`，第 5 轮命中" |
| **实测算术** | 时长未知 + 双方歌手都空 → `0.6875×1.0 + 0.3125×1.0 = **1.0**` → **首轮（1.00）立即命中**，不是第 5 轮 |
| 触发条件 | 候选源不返回歌手字段（如部分源的 `cloudsearch` 兜底路径），且曲目时长未知 |
| 用户影响 | 同名不同歌的歌会被高分采纳；与 README"宁可漏也不配错"的承诺冲突 |
| 另一个真实风险 | `similarity` 对包含关系给 `0.85~1.0`，所以"晴天/周杰伦" vs "晴天/某翻唱" 歌手相似度可能 ≥0.85 → `0.55+0.25×0.85=0.7625` → **过 0.70 线**，翻唱被采纳 |

**但任务书明令禁止直接加硬阈值。** 本轮**只记录，不修改**。正确做法是先建样本集、量化误匹配率与漏匹配率，再决定。

### B-4 悬浮窗顶部拖动边界（锐评 2.7 / P0-8）

**✅ 采纳（确认存在，P0）**

| 项 | 内容 |
| --- | --- |
| 文件 | `ui/overlay/OverlayWindow.kt` |
| 函数 | `clampWithinScreen()` / `visibleRect()` |
| 当前实现 | `clampedY = params.y.coerceIn(visible.top, maxY)`；`visible.top` = `insets.top`（状态栏 + 挖孔） |
| **同函数内语义不一致** | 纵向要求**整窗落在安全区**；横向 `minX = visible.left - (screenWidthPx() - minVisible)` 只要求**留 48dp 可点** |
| 触发条件 | 任何设备。全面屏手势下状态栏几乎不显示内容，视觉上是空白，但代码判为禁区 |
| 用户影响 | 用户看到上方有空隙却拖不上去（已有真机截图） |
| 放大因素 1 | `addOnLayoutChangeListener { clampWithinScreen() }` —— 工具栏展开导致 `viewHeight` 变大 → `maxY` 变小 → **用户刚拖好的位置被向下推** |
| 放大因素 2 | `SettingsStore.overlayY = 120` 是**裸像素**，而 `MIN_VISIBLE_DP = 48f` 是 dp。同一条位置链一半 px 一半 dp |
| 放大因素 3 | `visibleRect()` 从 `(0,0)` 构造，忽略 `currentWindowMetrics.bounds.left/top`；分屏/折叠屏/横屏侧栏下坐标系可能不共面 |
| 测试覆盖 | **零**。`grep OverlayWindow\|clampWithinScreen\|overlayY` 在 `app/src/test` 与 `app/src/androidTest` **无任何命中** |

**不直接照抄 `coerceIn(0, maxY)`** —— 任务书 3.2 要求先核实坐标系。`bounds.left/top` 在分屏下非零，硬写 `0` 会在分屏左边栏场景变成负值区域。

**推荐方案（需先做坐标验证）**：拆成 `drawableRect = bounds`（物理可画范围，作上下限）与 `interactiveRect = bounds - insets`（仅用于保证 48dp 可点），并把计算抽成 `OverlayBounds.compute(...)` 纯函数 + 参数化单测。**注意此方案本身也需验证，不是已批准方案。**

### B-5 "通知兜底只能撑 2 分钟"（锐评 2.1 / P1-9）

**❌ 不采纳 —— 锐评结论错误**

```kotlin
fun setFallback(track: TrackInfo?) {
    fallback = track
    fallbackSince = SystemClock.elapsedRealtime()   // ← 每次通知都重置
}
```

`onNotificationPosted` 每次都会调 `setFallback` 并**重置时间戳**。所以 120 秒是"**多久没有新的通知更新就判为陈旧**"，不是"兜底总共只能活 2 分钟"。

对持续发进度通知的播放器（绝大多数），兜底可以**持续有效**。只有播放器停止更新通知超过 2 分钟才失效 —— 这是**合理的陈旧数据保护**。

**唯一成立的部分**：`FALLBACK_MAX_AGE_MS` 的取值在代码里**没有解释为什么是 120 秒**。这属文档/注释缺口（E 类），非功能缺陷。

### B-6 NeteaseSource 把 yrc 标成 QRC 是"格式混乱"（锐评 1.1 / P1-6）

**❌ 不采纳 —— 锐评误判**

`NeteaseSource.kt:196-206` 有完整注释与实现：

```kotlin
// yrc 字段：实测是**混排**——元信息行是 JSON，正文行却是 QRC 风格
// 所以先按「有没有 QRC 行」判格式，不能一律丢给 YrcParser
//（它只认 `{` 开头的行，会把正文整段丢掉 —— 这正是「网易云取不到歌词」的根因）
if (yrc.isNotBlank() && QRC_LINE.containsMatchIn(yrc)) {
    return ... RawFormat.QRC
}
```

这是**按内容探测**（不是按字段名），且**记录了根因**。把它判为"格式混乱"是把一个正确的、有据可查的修复当成了缺陷。

**成立的子项**：探测逻辑散在源里、**没有单一可测函数**，属**测试覆盖缺口（C 类）**，不是 Bug。

### B-7 YrcParser 吞掉整行（锐评 1.1 缺口一 / P1-7）

**✅ 采纳（P1）**

`YrcParser.kt:101` `catch (_: Throwable) { null }` —— 一行结构异常即整行丢弃，**无计数、无阈值**。

症状：网易云改字段类型 → "歌词只剩一半"，而不是"解析失败"。用户与作者都难归因。

**修复建议**：累计丢弃行数与总行数，超阈值（如 >30%）返回"解析失败"而非残缺歌词。

### B-8 KRC/QRC offset 重复（锐评 P2-9）

**🟡 部分采纳 —— 范围必须严格限定**

实测 `diff` 两份解析器：**只有 `OFFSET_TAG` 正则与那 2 行提取完全相同**，其余差异是**格式本身的必然差异**：

- `QrcParser` 有 `usesTextBeforeTag(content)`（整份文档判定「文字在时间标签前」）
- `KrcParser` 用 `stripMarkers`（内容标签 `<1>原词<2>译词<3>注音`）

⇒ 合并 **offset 提取**（3 行）成立；**绝不能**因为"减少重复"去合并主体逻辑。

### B-9 体积数字与 check_version.py（锐评 3.3 / P0-5）

**✅ 采纳**

| 文档 | 声称 | 实测（v1.19.102） |
| --- | --- | --- |
| `README.md:33` | `~2.2 MB release / ~18.1 MB debug` | **2.28 MB / 18.34 MB** |
| `README_ZH.md:31` | `release 约 2.2 MB / debug 约 18.1 MB` | 同上 |

`check_version.py:158-172` 只校验 `en_sizes == zh_sizes` —— **两份写同样的错，校验器给绿灯**。

锐评那句"验证的是两份手写文本是否一致，而非是否等于现实"**成立**。

### B-10 同一版本多 SHA 发布（锐评 3.2 / P1-3）

**⏳ 需进一步验证**

锐评说 v1.19.69 同页 3 个 SHA。实测最近 5 个 Release **都是 2 assets**（release + debug），没有复现。历史情况需逐个查，本轮**未验证**。

### B-11 compileSdk 37.1 是"未正式发布 SDK"（锐评 1.4 / P1-2）

**🟡 部分采纳 —— 表述需修正**

锐评说"未正式发布的 minor SDK"。**实测 CI 成功执行 `sdkmanager "platforms;android-37.1"`**（日志确认安装了 `android-37.0` 与 `android-37.1`），说明它是**官方 SDK 仓库里可安装的已发布平台**，不是 preview。

**成立的部分**：项目现在**依赖一个 minor 版本 SDK**（`.1`），CI 每次要单独装它；而触发这次升级的 Glasmio 已删除 —— 收益为零、风险非零。这是**设计取舍（F 类）**，不是说它"不能用"。

### B-12 has_issues: false（锐评 3.5 / P2-1）

**✅ 采纳（事实确认）**

`gh api` 实测 `has_issues: false`。对一个 GPL 项目、侧载分发、7 stars —— **关掉了唯一的缺陷上报入口**。这是**产品/治理问题（D 类）**，不是代码问题。

### B-13 其他锐评条目

| 条目 | 裁决 | 理由 |
| --- | --- | --- |
| README 缓存表头损坏 | ⏳ | 本轮未逐字核对 README 表格，需单独验证 |
| "只剩一个按钮"实为两个 | ⏳ | 需读 `NotifyLyrics.kt` 验证 |
| 30 天命中规则矛盾 | ⏳ | 需 grep 三份文档确认 |
| 138 tag / 100 Release | ✅ | `gh api` 实测确认 |
| `ui/screen` 6859 行 | 🟡 | 数量级可信，但拆文件属 P3 |
| `LyricRepository` 1301 行 | 🟡 | 同上 |
| GPL NOTICE 缺失 | 🟡 | 锐评自己也承认"取决于上游是否提供 NOTICE"，**不能认定违规** |
| 非官方接口风险 | ✅ | 这是最该写进 README"已知限制"的一条 |

---

## C. 本次新增问题（锐评未提，任务书第四阶段要求查）

### C-1 ⭐ `start()` / `stop()` 竞态 —— 真实存在（P1）

| 项 | 内容 |
| --- | --- |
| 文件 | `media/MediaSessionWatcher.kt` |
| 函数 | `ensureStarted()` / `stop()` / `start()` |
| 当前实现 | `ensureStarted` 投到 `initExecutor`；`stop()` 在任何线程直接改 `linked` / `listenerRegistered` / `publishState` |
| **竞态窗口** | `initExecutor` 线程正在执行 `start()`（Binder 慢）<br>→ 主线程 `stop()` 执行完，`publishState(NotStarted)`<br>→ `initExecutor` 继续执行完 `start()`，`publishState(Ready)`<br>→ **状态被回滚成 Ready，但监听已被 stop 移除** |
| 用户影响 | 权限撤销后 UI 仍显示"就绪"；或 stop 后仍尝试刷新 |
| 证据 | `stop()` 无 generation 校验；`start()` 无 in-flight 检查；两者不共享锁（`start()` 只在 `synchronized(lock)` 内改 `current`/`metaCache`，不改 `linked`） |
| 修复建议 | 引入单调递增 generation：`stop()` 自增；`start()` 提交结果前校验"我的代次是否仍是最新"，不是则丢弃结果 |
| 风险 | 中（改状态提交路径，但不动 Binder 逻辑） |
| 验收 | 测试：启动慢初始化 + 中途 stop → 最终状态必须是 `NotStarted` |

**这是本轮最值得修的新问题** —— 它是 P0 修复（v1.20.1）引入异步化后的**残余竞态**。

### C-2 Controller 注册可能"假成功"（P2）

`MediaSessionWatcher.kt:546` / `:628`：

```kotlin
if (runCatching { controller.registerCallback(callback, callbackHandler) }.isFailure) continue
```

失败时 `continue` **静默跳过该会话** —— 没有计数、没有错误字段。若所有会话都注册失败，`getActiveSessions` 仍返回成功、`activeSessionCount` 仍 >0、状态仍是 Ready，但**永远不会收到任何播放状态更新**。

**这是"看起来 Ready 但实际不工作"的另一条路径**，与已修的 P0 同类。

**建议**：加 `controllerRegistrationFailureCount` 与 `lastControllerRegistrationError`，并在全部失败时把扫描计为失败。

### C-3 状态流是否会被旧任务覆盖 —— 即 C-1

同一问题。**确认存在**。

### C-4 测试是否真正覆盖生产路径（P2）

| 测试 | 真实覆盖 | 问题 |
| --- | --- | --- |
| `RefreshCoordinatorTest` | ✅ 真调生产类 | 良 |
| `SourceFetchDecisionTest` | ✅ 真调纯函数 | 良 |
| `PlaybackDetectionStateTest`（上轮新增） | 🟡 **大量反射检查字段存在** | 属锐评批评的"只检查结构"，证明力弱 |
| `MediaSessionWatcherThreadingTest` | ✅ 真验证 Android Looper 约束 | 良，但**未验证真实 MediaSession 注册** |
| `NeteaseSourceTest` | 🟡 **打真实网络**，但有 `Assume.assumeTrue` **跳过** | 不假红，但也等于**从未在 CI 真正验证** |
| `OverlayWindow` / `clampWithinScreen` | ❌ **零覆盖** | B-4 的 bug 就落在这里 |
| 各源对 `FetchOutcome` 契约的遵守 | ❌ **零覆盖** | B-1 的漏洞正源于此 |

---

## D. 问题优先级（本轮建议）

### P0（影响用户正确性）

| # | 问题 | 类别 | 来源 |
| --- | --- | --- | --- |
| P0-1 | QQSource 双通道失败语义 | A 已确认 Bug | 锐评 + 本轮确认 |
| P0-2 | 悬浮窗顶部硬夹（含 x/y 语义不一致 + 布局回调覆盖） | A 已确认 Bug | 锐评 + 本轮确认 |
| P0-3 | 播放检测 P0 修复后的**真机**验收 | — | 任务书要求，未完成 |

### P1（稳定性与数据正确性）

| # | 问题 | 类别 | 来源 |
| --- | --- | --- | --- |
| P1-1 | **start/stop 竞态** | B 高风险隐患 | **本轮新增（C-1）** |
| P1-2 | Controller 注册假成功无诊断 | B 高风险隐患 | **本轮新增（C-2）** |
| P1-3 | 歌手缺失/包含关系导致误匹配 | B 高风险隐患 | 锐评 + 本轮修正算法 |
| P1-4 | YrcParser 吞行无计数 | C 测试/可观测缺口 | 锐评 |
| P1-5 | OverlayWindow 零测试 | C 测试覆盖缺口 | 锐评 + 本轮确认 |
| P1-6 | 歌词源契约零测试 | C 测试覆盖缺口 | 锐评 |
| P1-7 | 酷我加密通道同样丢信号 | A 已确认 Bug（锐评漏判） | **本轮新增** |

### P2（工程体系）

| # | 问题 | 类别 | 来源 |
| --- | --- | --- | --- |
| P2-1 | 体积数字与实物不符 + check_version 只查两文档一致 | E 文档不一致 | 锐评 + 本轮确认 |
| P2-2 | CHANGELOG 缺失只 warning | E/F | 锐评 |
| P2-3 | NeteaseSourceTest 用 Assume 跳过 → CI 从未真验 | C | 锐评（修正表述） |
| P2-4 | docs/ 24 份无索引 | E | 锐评 |
| P2-5 | has_issues: false | D 产品 | 锐评 |
| P2-6 | compileSdk 37.1 依赖（收益为零） | F 设计取舍 | 锐评（修正表述） |

### P3（可维护性，本轮不动）

`LyricRepository` 拆分、`ui/screen` 拆分、`util/` 拆包、`SettingsStore` 拆分、
KRC/QRC offset 合并、分支清理、CONTRIBUTING。

**任务书明确：P3 不得在 P0/P1 未验收前启动。**

---

## E. 最小整改方案（每条独立）

### E-1 QQSource 双通道（P0-1）

- **文件**：`lyric/source/QQSource.kt`
- **函数**：`fetchQrc()` 返回类型 `FetchOutcome?` → `FetchOutcome`；`fetch()` 合并语义
- **改法**：5 处 `return null` 分类 —— 网络/解密/结构 → `FetchOutcome.failed()`；确认无内容 → `none()`
- **可能回归**：若某处 `null` 实际是"这首歌不该有 QRC"，会从 none 变成 failed → 不写负缓存 → 每次切歌重试。**需逐个核对 5 处的语义**，不能机械替换
- **验收**：4 个新测试（QRC fail+LRC ok / QRC fail+LRC none→failed / QRC none+LRC ok / 双 fail）

### E-2 悬浮窗边界（P0-2）

- **文件**：`ui/overlay/OverlayWindow.kt`（+ 新建 `ui/overlay/OverlayBounds.kt` + 测试）
- **先做**：核实 `bounds.left/top` 在分屏/横屏下的实际值（**本轮未验证，必须补**）
- **改法**：抽纯函数 `OverlayBounds.compute(...)`；y 下限用物理顶而非 `insets.top`；x/y 统一"最小可见量"语义；`addOnLayoutChangeListener` 仅在完全出屏时拉回
- **可能回归**：窗口可能被拖到状态栏下方被系统栏遮挡（这是**用户要的行为**，但要在文档写清）
- **验收**：≥8 个参数化单测（挖孔/横屏/分屏/工具栏展开/density 3&4/API<30/非零 bounds.left/旧位置超屏）

### E-3 start/stop 竞态（P1-1）

- **文件**：`media/MediaSessionWatcher.kt`
- **改法**：加 `@Volatile var generation: Int`；`stop()` 与 `ensureStarted()` 各自 `incrementAndGet`；`start()` 在 `publishState` 前校验代次
- **可能回归**：若代次逻辑写错，可能**永久卡在 Initializing**
- **验收**：测试构造"慢初始化 + 中途 stop"，断言最终 `NotStarted`

### E-4 Controller 注册诊断（P1-2）

- **文件**：同上
- **改法**：加 `controllerRegistrationFailureCount` / `lastControllerRegistrationError`；全失败时 `lastScanError` 一并置位
- **可能回归**：无（纯增量字段）

### E-5 歌手匹配（P1-3）

- **本轮不改阈值**
- **先做**：建样本集（任务书 2.3 列的 11 类），输出每组的 title/artist/duration 相似度与总分，**量化误匹配率与漏匹配率**
- **再决定**是否加硬下限、阈值取多少

---

## F. 不建议修改的部分（明确列为设计取舍）

| 项 | 理由 |
| --- | --- |
| **`SearchOutcome.failed` 语义漂移** | 锐评建议区分 `FAILED_TOTAL` / `PARTIAL_INCOMPLETE`。但 `SourceFetchDecision` 已在消费侧正确处理部分失败。**再加一层类型会同时存在两套判据**，反而更容易错。**维持现状**，只在 KDoc 里写清"failed 可能只是部分不完整" |
| **KRC/QRC 主体逻辑合并** | 两份格式差异是本质的（`stripMarkers` vs `usesTextBeforeTag`）。只合并 offset 那 3 行 |
| **`FALLBACK_MAX_AGE_MS = 120_000`** | 已证明是陈旧数据保护（每次通知重置），不是功能上限。**不改数值**，只补注释说明为什么是 120 秒 |
| **`YrcParser` 宽容解析** | 一行坏就整份失败会伤害大多数正常场景。改为**统计+阈值**，不是改成严格 |
| **`ui/screen` / `LyricRepository` 拆分** | P3。P0/P1 未验收前不动 |
| **`overlayY` 改 dp/比例** | 会**改变已有用户的位置**。要做必须提供迁移，且是高风险的坐标改动 —— 与 E-2 合并考虑，不单独做 |
| **`versionCode` 改 CI 派生** | 锐评建议 `GITHUB_RUN_NUMBER`。但项目有手动发布、本地构建、重复运行多种场景，**直接改会破坏现有发版流程**。需先设计再动 |

---

## G. 测试计划

### JVM
- QQ 双通道 4 用例（E-1）
- `OverlayBounds.compute` ≥8 参数化用例（E-2）
- `start/stop` 竞态（E-3，用可控 Executor）
- 歌手匹配样本集量化（E-5，输出表格非断言）

### Instrumentation
- `MediaSessionWatcherThreadingTest` 已有 5 项，**补**：真实注册后 `listenerRegistered == true`（需要通知权限环境，可能不可得）
- **不伪造**："真实 MediaSession 注册成功"若不满足条件，明确标为未覆盖

### Android API
- 已有 Looper 约束测试保留

### 真机（**必须由用户完成**）
1. 悬浮窗：拖到贴状态栏、工具栏展开、横竖屏切换、分屏
2. 播放检测：连续切 3 首、暂停恢复、强杀重开、重启手机、关开权限
3. QQ 逐字：断网瞬间切歌，验证是否写负缓存

### CI
- 全量 test + connectedDebugAndroidTest + assembleDebug

### 手动
- `check_version.py` / `check_i18n.py` / `check_kotlin.py`

---

## H. 执行计划（按独立提交拆分）

| 提交 | 内容 | 依赖 |
| --- | --- | --- |
| 1 | `docs/ROUND8_AUDIT.md`（本报告） | — |
| 2 | E-1 QQ 双通道 + 4 测试 | — |
| 3 | E-2a 坐标核实（先只写结论与数据，不改代码） | 需真机/模拟器数据 |
| 4 | E-2b `OverlayBounds` 纯函数 + 8 测试 + 接入 | 依赖 3 |
| 5 | E-3 start/stop 代次 + 测试 | — |
| 6 | E-4 Controller 诊断字段 | — |
| 7 | E-5 匹配样本集量化报告（不改代码） | — |
| 8 | P2 文档修正（体积数字 + docs 索引） | 可与其他并行 |

**顺序理由**：E-1 与 E-3/E-4 互不重叠且都在 `media`/`lyric`；E-2 依赖真机数据所以往后。

---

## 九、本轮明确未做的事

| 项 | 原因 |
| --- | --- |
| 未修改任何生产代码 | 任务书第十四阶段：第一轮只审计 |
| 未验证 `bounds.left/top` 实际值 | 无设备。E-2 必须先拿到这个数据才能动手 |
| 未建匹配样本集 | 需要真实数据，且量化工作量大 —— 单独一轮 |
| 未逐字核对 README 全部数字 | 只核了体积（确认错）；表头/按钮数/30 天规则标 ⏳ |
| 未验证"同版本多 SHA"历史 | 最近 5 个 Release 都是 2 assets，未复现 |
| 未查 `Http.getOrNull` 失败分类 | 追到底需要读 `Http` 全实现，标 ⏳ |

---

## 十、一句话结论

**锐评的 3 个 P0 里，2 个成立（QQ 双通道、悬浮窗边界），1 个不成立（通知兜底 2 分钟 —— 那是陈旧数据保护）。**

**锐评漏掉了本轮最重要的发现：`start()` / `stop()` 竞态（C-1）与 Controller 注册假成功（C-2），两个都是"看起来 Ready 但实际不工作"的路径，与刚修的 P0 同类。**

**锐评把一个正确的实现（NeteaseSource 的内容探测）判成了缺陷** —— 这正说明为什么任务书要求逐条核实。

**最该先做的三件事**：E-1（10 行，收益最高）、E-3（竞态，与已修 P0 同类）、E-2a（先拿坐标数据再改代码）。