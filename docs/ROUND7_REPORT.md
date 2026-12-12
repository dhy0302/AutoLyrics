# 第七轮综合整改报告

> **修改前 HEAD：`8df9c4c`**（= `origin/master`）
> 任务书基线 `5af9ef7` 是它的父提交；`8df9c4c` 只多一个文档提交（无代码差异）
> **修改后 HEAD：`779dd7a`**
> 版本 **v1.19.99** / build **177**
> CI Run：**`49000566738`** — **success**
> 测试：**301 项**（JVM **277** + Instrumentation **24**），起点 276 → **+25**

---

## 一、环境与验证边界（必须先声明）

| 能力 | 状态 |
| --- | --- |
| JDK | ❌ 无（`java` 不在 PATH，`JAVA_HOME` 空） |
| Android SDK | ❌ 无 |
| 模拟器 / 真机 | ❌ 无 |
| **CI（GitHub Actions）** | ✅ 可用，emulator 为 **Android 11** |

**因此**：
- 所有编译与测试**只在 CI 上执行**，本机没有运行过任何 Kotlin 代码
- **Android 15 / 16 / 17 的行为完全未验证** —— CI 只有 Android 11
- WindowManager 真实测量、TalkBack 实操、真机 ROM 观感 **全部未验证**
- 报告中的"已修复"= 代码已改 + 有测试（或静态分析）支撑，**不等于真机通过**

---

## 二、逐项状态

| 编号 | 问题 | 状态 | 测试证据 |
| --- | --- | --- | --- |
| **2.1** | MIUIX/M3 风格分派丢失 | ✅ **已修复** | `miuixStyle_*` 2 项 |
| **2.2** | 固定 500ms 与动画时长不匹配 | ✅ **已修复** | 同上 + 6 项原有 |
| **2.3** | 无障碍语义点击绕过锁 | ✅ **已修复** | `semanticsClick*` 2 项 |
| **2.4** | 保留并扩展交互测试 | ✅ **已修复** | 6 → **11** 项 |
| **3.1** | dataSync 6h 限制 / 无 onTimeout | 🟡 **部分修复** | 无自动化（见下） |
| **3.2** | 后台启动 FGS 异常被吞 | ✅ **已修复** | 无自动化（需实机） |
| **3.3** | startForeground 晚于 Binder | ✅ **已修复** | 无自动化 |
| **3.4** | Android 15+ 验收 | ⛔ **无法验证** | CI 只有 Android 11 |
| **4** | RefreshCoordinator lost-wakeup | ✅ **已修复** | `RefreshCoordinatorTest` 20 项 |
| **5** | 部分搜索失败丢候选 | ✅ **已修复** | `SourceFetchDecisionTest` 17 项 |
| **6** | MusicHapticsService 资源/状态 | ⛔ **未修复** | 见第四节 |
| **7** | ScoreLadderFallbackTest 自实现循环 | ⛔ **未修复** | 见第四节 |
| **8** | CustomFont 先删后拷 | ✅ **已修复** | 无自动化（需 Context） |
| **9** | FlowingLightFrames 墙钟 | ✅ **已修复** | 无自动化（纯替换） |
| **10.1** | 空悬浮窗 | ✅ **已修复** | 无自动化（需 WindowManager） |
| **10.2** | 横屏色轮真实测量 | ⛔ **无法验证** | 需真机 |
| **11** | MediaSessionWatcher 主线程 Binder | ✅ **已修复** | 无自动化 |
| **12.1–12.4** | 文档/死代码/冗余配置 | ✅ **已修复** | 静态 |

---

## 三、阶段一：导航与交互完整性（最高优先级）

### 3.1 风格分派丢失（2.1）

**原理**：v1.19.84 把转场逻辑从 `MainActivity` 抽到 `ShellTransitionHost` 时，
`when (uiStyle)` 那段**没有一起搬**。

**原始位置**：`ShellTransitionHost.kt:105-108` 硬编码 `m3eSpringOffset()` / `m3eSpring()`。

**证据**：`grep styleSpringOffset()` 全库只有 `StyleTokens.kt:49` 的**定义**，
零调用者；`MainActivity` 里 `val uiStyle = LocalUiStyle.current` 读了不用。

**不只是观感**：两种弹簧时长不同，直接决定交互锁是否覆盖完整动画。

| 风格 | dampingRatio | stiffness | 大致时长 |
| --- | --- | --- | --- |
| M3E | 0.8 | 380 | ≈350~420ms |
| MIUIX | 0.75 | `StiffnessMediumLow`(400) | ≈450~700ms |

**修复**：`shellTransitionSpec(style)` 按 `LocalUiStyle.current` 分派；
删掉 `MainActivity` 的悬空 `uiStyle`。

### 3.2 固定 500ms（2.2）—— 与 2.1 强耦合

**关键判断**：如果只恢复 2.1 而不改 2.2，MIUIX 会在动画结束前撤掉屏蔽 →
**串页复活**。所以两者必须一起修。

**修复方案的核心**：`Transition<T>.AnimatedContent(...)` ——
`AnimatedContent` 的**扩展函数重载**，接受调用方提供的 Transition。

```kotlin
val transition = updateTransition(target, label = "shell")
transition.AnimatedContent(transitionSpec = { shellTransitionSpec(uiStyle) }) { content(it) }
if (transition.isRunning) { 屏蔽层 }   // ← 同一个 transition
```

**为什么这是对的**（官方文档已核对，API 1.5.0 起）：
> *All the animations created inside of AnimatedContent for size change,
> enter/exit will be added to the Transition.*

于是"动画结束"与"撤屏蔽层"是**同一个事实**，没有时长常量需要维护，
中断/反向/连续切换全由动画系统处理。

**仍保留一条兜底子动画**：`isRunning` 是**唯一**判定，一旦失效串页立刻回来
（v1.19.84 发生过）。留一条自己完全掌控的 `animateFloat`（同套 spring）几乎零成本。
取值用 `ordinalNormalized()` 纯函数 —— 不同 target 得不同值（必触发动画），
同一 target 恒得同值（不因重组重启动画）。

### 3.3 无障碍语义隔离（2.3）

**原理**：`performClick()` 走 `SemanticsActions.OnClick`，**不经过指针命中测试**
（项目自己的测试注释就写过这点）。所以只有 `pointerInput` 的屏蔽层拦不住 TalkBack。

**修复**：屏蔽层加 `.clearAndSetSemantics { }` —— 清空自身语义子树，
同时占据语义层最上层，下面旧内容不可被语义命中。
转场结束该层整个不渲染，无障碍立即恢复。

### 3.4 测试（2.4）：6 → 11 项

CI 实际结果（`TEST-test(AVD) - 11.xml`，`tests=24 failures=0`）：

```
ok  clickDuringTransition_doesNotReachOldPage        原有
ok  blocker_removedAfterTransition_newPageClickable  原有
ok  noBlocker_onFirstComposition                     原有
ok  rapidTargetChanges_alwaysEndOnLatestPage         原有（20 轮）
ok  interruptedTransition_stillEndsClean             原有
ok  clicksDuringTransition_notReplayedLater           原有
ok  miuixStyle_blocksClicksDuringTransition          新增 ⭐
ok  miuixStyle_allowsClicksAfterTransitionEnds       新增 ⭐
ok  semanticsClickDuringTransition_isBlocked         新增 ⭐
ok  semanticsClickAfterTransition_works              新增 ⭐
ok  reverseTransition_alsoBlocks                     新增
```

关键设计：**不用 `performClick` 测指针拦截**（它绕过命中测试，测不出东西），
用 `performTouchInput { down(center); moveTo(center); up() }`；
但**语义拦截必须用 `performClick`** 才能触发 `SemanticsActions.OnClick` —— 两条路径都测。

**屏蔽层作用范围**已写进 KDoc：整屏拦截（含底板拖动/seek），
**悬浮窗是独立 Window 不受影响**。

---

## 四、⛔ 未修复项（诚实列出）

### 6. MusicHapticsService 资源释放与状态一致性

**未修复。** 四小项（captureLoop 清理、主动停止 vs 系统撤销、开关状态一致、
单声道回退）都没动。

**原因**：这一块需要同时改 `MusicHapticsService` / `MusicHapticsManager` /
`AudioCaptureSession` 三个文件的**服务生命周期 + AudioRecord + MediaProjection**
三条真机路径。任务书要求"每个资源生命周期修复都必须覆盖正常、异常和系统撤销路径"——
而我**没有设备去验证任何一条**。

在这种前提下改这类代码，风险是"改完编译通过，但真机上音频捕获/资源释放
变得更糟且无从发现"。我选择**先不改**，把问题原样留在报告里。

如果用户希望推进，建议顺序：先做 6.1（try/finally 清理，纯结构改动、
可静态审查）→ 6.3（开关回滚，纯状态逻辑）→ 6.2/6.4（涉及时序与设备特性，
必须真机）。

### 7. ScoreLadderFallbackTest 自实现循环

**未修复。** 测试里 `runEightRounds()`（第 240 行）仍是复制品。

**原因**：抽取 `ScoreLadderCoordinator` 需要把八轮循环从
`fetchFromNetwork` 里剥离，而它深度耦合 `LyricSource` / `CandidateMatcher` /
`LyricResultSelector` / 繁简变体展开。这不是"挪一段代码"，是**重新划分职责边界**。
任务书自己说「如果某个问题需要先完成架构研究才能安全修改，应先提交分析结论」。

本轮没有做这个研究。**没有把它假装成"顺手改了"。**

### 10.2 横屏色轮真实 WindowManager 测量

**无法验证。** `WHEEL_FIXED_OVERHEAD_DP = 170` / `TOOLBAR_SINGLE_ROW_MIN_DP = 310`
仍是静态估算。

任务书明确要求"不要仅仅把 170dp 或 310dp 改成另一个数字就宣布修复"，
并"至少增加真实 WindowManager 环境下的 instrumentation 测试"。
**本轮没有动这些常数**，也没有新增该测试。

### 3.4 Android 15+ 验收

**无法验证。** CI 只有 Android 11 emulator。
`adb shell am compat enable FGS_INTRODUCE_TIME_LIMITS` 与
`data_sync_fgs_timeout_duration` 都需要 Android 15+ 环境。

---

## 五、阶段二：服务生命周期

### 3.3 启动顺序（已修复）

**原始代码**（`LyricsForegroundService.onCreate`）：

```kotlin
onCreate() {
    MediaSessionWatcher.ensureStarted(this)   // ← 含 getActiveSessions
    OverlayController.attach(this)
    NotifyLyrics.attach(this)
}
onStartCommand() { startForegroundCompat() }  // ← startForeground 在这里
```

`MediaSessionWatcher.start()` 末尾同步调 `refresh()` →
`getActiveSessions()`（跨进程 Binder）+ 每个会话 `new MediaController` +
`registerCallback`，全在**主线程**、且在 startForeground **之前**，
吃掉系统给的 5 秒预算。

**修复**：`onCreate` 只留轻量 attach；`MediaSessionWatcher` 移到
`onStartCommand` 的 `startForeground` **之后**。

### 11 MediaSessionWatcher 主线程 Binder（已修复）

**关键发现**：`ensureStarted` 有 **5 个调用点**，全在主线程
（`App.onCreate`、服务 onCreate/看门狗、`MediaNotificationListener`、
`MainActivity`、`HomeScreen` ×2）。

**修复位置选择**：把异步放在 **`ensureStarted` 内部**，而不是逐个改调用点 ——
5 个点容易漏，未来新增入口还会犯同样错误。

```kotlin
fun ensureStarted(context: Context) {
    initExecutor.execute { runCatching { ensureStartedBlocking(app) } }
}
fun ensureStartedBlocking(context: Context) { ... }   // 测试/诊断用
```

用**单线程**而非线程池：init/refresh 涉及共享状态，串行保证"先建链后刷新"。
`linked` 已是 `@Volatile`。

### 3.1 dataSync 6 小时限制（部分修复）

**研究结论**（官方文档 + 已核对）：

| 类型 | 24h 限额 | 说明 |
| --- | --- | --- |
| `dataSync` | **6 小时** | 超时回调 `onTimeout`，不 stopSelf 则**崩溃** |
| `mediaProcessing` | 6 小时 | 同上 |
| **`specialUse`** | **无限制** | 但 Play Console 审核需书面说明理由 |
| `mediaPlayback` | 无限制 | **本项目不播放音频，不能用** |

**已做**：实现 `onTimeout(startId, fgsType)` —— 记录 `SYSTEM_TIMEOUT`、
`stopForeground(STOP_FOREGROUND_REMOVE)` + `stopSelf()`。
**不在超时后重启**（系统禁止，重试只是把问题推给下一个崩溃点）。

**未做**：切换到 `specialUse`。理由：它是唯一"无时长上限 + 仍如实描述业务"的类型，
但**需要 Play 政策评估**。那是产品决策，不是代码决策。
我不能擅自替用户承担审核风险，也不愿虚报成 `mediaPlayback`（任务书明确禁止）。

**建议给用户**：若长期后台监控是核心场景，走 `specialUse` + 审核说明；
否则接受"6 小时后降级为前台可见才工作"。

### 3.2 后台启动异常（已修复）

修复前是裸 `runCatching { startForegroundService(intent) }` ——
`ForegroundServiceStartNotAllowedException` 完全消失。

现在 `try/catch` 记录 `lastStartError`（类型 + message）+ `Log.w`。
**刻意不重试**：拒绝是系统策略，立刻重试只会被再拒
（任务书禁止"无意义循环重试制造后台启动问题"）。恢复点是用户下次打开 App。

### 附带：`StopReason` 枚举

`NONE` / `USER` / `SYSTEM_TIMEOUT` —— 让 UI 能区分"用户关了"与"被系统限流了"。
`ACTION_STOP` 直接走 `USER` 分支。

---

## 六、阶段三：并发与检索正确性

### 4 RefreshCoordinator（已修复）

**原始代码**（三套不同步协议）：

```kotlin
fun tryBegin(): Boolean = inFlight.compareAndSet(false, true)   // CAS，不持锁
fun markPending() { pending.set(true) }                          // 原子写，不持锁
fun finishOrContinue() = synchronized(stateLock) { ... }         // 唯一持锁
```

**交错窗口**：
```
A: finishOrContinue 持锁，读到 pending = false
B: tryBegin() → inFlight 仍 true → 失败
B: markPending() → pending = true   ← 落在"判定"之后、"释放"之前
A: inFlight = false，返回 false     ← A 退出
   ⇒ pending = true，无执行者 → 最后一次刷新永久丢失
```

**注意**：v1.19.79 的注释声称"把两步合并成一次 CAS 循环"已修好 ——
但 `finishOrContinue` 里**没有任何 CAS**。注释描述的是意图，不是实现。

**修复**：单一入口 `requestBegin()` + 单一锁。

**状态机不变量**（写进 KDoc 并逐条测试）：
1. `inFlight == true` ⟺ 有且只有一个执行者
2. `pending == true` ⟹ 一定会有人消费它
3. `inFlight == false` ⟹ `pending == false`

**不变量 2 的证明**：`markPending` 只在 `requestBegin` 看到 `inFlight==true` 时发生；
执行者退出必经 `finishOrContinue`，在**同一把锁**内检查。
标记与检查互斥 ⇒ 要么标记在前（被消费），要么标记在释放后
（此时 `requestBegin` 会**成功取得执行权**而非标记）。

**离线验证**（无 JDK，Python 复刻状态机）：新实现跑 300 轮随机操作
**不变量 2/3 零违例**；旧实现构造交错后孤儿 pending = True，**bug 确认**。

**测试**：20 项，含单线程确定性交错 + `CountDownLatch` 固定的真线程版。

### 5 部分搜索失败丢候选（已修复）

**原始代码**（`LyricRepository.kt:890`）：
```kotlin
if (outcome.failed) { attempts += failed(...); continue }   // ← 先看完整性
val candidates = outcome.candidates                          // ← 到不了
```

但 `searchMerged`（689-701）明确会返回「**候选非空 + failed=true**」：
```kotlin
for (o in outcomes) { anyFailed = anyFailed || o.failed; acc += o.candidates }
return SearchOutcome(merged, anyFailed)
```

⇒ "简体名搜到 3 个候选、繁体名超时" → **整个源被丢弃**。
其他源恰好返回空时 → 判"没有歌词" → **写负缓存** → 用户被锁死数天。

**修复**：判据反转为"**先看候选，再看完整性**"，抽成纯函数：

```kotlin
fun classifySourceOutcome(failed, candidateCount): SourceFetchDecision
// 有候选+完整 → Usable
// 有候选+failed → UsableButIncomplete（候选照用，只记诊断）
// 无候选+完整 → NoCandidates
// 无候选+failed → IncompleteNoCandidates（没查成 ≠ 没有）
```

生产代码（`when (classifySourceOutcome(...))`）与测试（17 项）**共用同一份**。

**附带**：`allSearchFailed` 判据也修 —— 原来"有候选但 failed"的源被算作失败。

**未做**：`Http.getOrNull()` 仍把 404/超时/风控都吞成 `null`。
区分需要改整个 HTTP 层，任务书说"不要求大规模重构"。
**标为"部分修复：候选不再丢，但失败原因仍不可区分"**。

---

## 七、阶段四：用户数据与布局

### 8 CustomFont（已修复）

**原始代码**（`CustomFont.kt:91`）：
```kotlin
target.delete()                             // ① 先删旧字体
target.outputStream().use { input.copyTo }  // ② 再拷新
```
①② 之间任何失败都丢字体：SAF 读失败 / 磁盘满 / 进程被杀 / 改名 zip 解析失败。

**修复（三级保护）**：
1. 拷到 `custom_font.tmp`，不碰正式文件
2. 校验存在 + 非空 + `Typeface.createFromFile` 能解析
3. 旧字体**改名**成 `.bak`（不是删）→ 新文件就位 → 删 `.bak`
   就位失败 → `.bak` 改回去

每个失败点都能回到原状态。rename 失败**不 fallback 覆盖**（那会退回破坏性行为）。

### 9 FlowingLightFrames（已修复）

4 处 `System.currentTimeMillis()` → `SystemClock.elapsedRealtime()`。
全部用于**测量间隔**（帧节流、elapsed 累加），从不显示绝对时间 —— 单调时钟是正确语义。

墙钟的问题：自动校时/手改/时区 → `now-last` 跳几小时（动画瞬移）或变负（倒退）。

### 10.1 空悬浮窗（已修复）

`shouldShow` 不含 `track` 条件，而 `OverlayContent:121` 在 `track == null` 时
直接 `return` → 窗口建了但不画任何东西。

**修复**：`combine` 加第 4 个流 `PlaybackMonitor.track`，`shouldShow` 加 `hasTrack`。
（3 流用 `Triple`，4 流加了私有 `data class OverlayInputs` ——
比 `List<Any>` 清楚，字段名能表达含义。）
只影响"建不建窗口"，不改用户设置。

---

## 八、阶段五：文档与清理

### 12.3 死代码

| 项 | 核实 | 处置 |
| --- | --- | --- |
| `pruneDiskNow(): Boolean` | 全库**零调用**（只有定义） | **删除** |
| `writeCacheLocked(epochAtStart)` | 参数**只声明未使用** | **删除参数** |
| `styleSpringOffset()` | 已恢复调用（2.1） | ✅ |
| `subPageOrigin` | 见下 | 无需改 |

`epochAtStart` **不是"为消警告而删"**：它的职责在调用方
`cacheEpoch.writeIfCurrent(epochAtStart)` 已完成（同一临界区，v1.19.79 的核心修复），
`writeCacheLocked` 内部确实不需要。

### 12.4 冗余配置

`networkSecurityConfig` + `usesCleartextTraffic="false"` **保留两者**，已加注释：
- config 存在时优先于 `usesCleartextTraffic`
- 但后者仍是平台层默认值，是第二道兜底
- 两者都是"禁止"，删任一个都不会更安全

（一度加了 `tools:ignore="UnusedAttribute"`，撤掉了 —— 那会掩盖 lint 判断，
宁可让它报警也不主动压制。）

---

## 九、修改文件清单

**新增（4）**
| 文件 | 目的 |
| --- | --- |
| `lyric/SourceFetchDecision.kt` | 源检索结果处置的纯函数（5） |
| `test/.../SourceFetchDecisionTest.kt` | 17 项 |
| `docs/ROUND7_AUDIT.md` | 整改前审计 |
| `docs/ROUND7_REPORT.md` | 本报告 |

**修改（12）**
| 文件 | 改动 |
| --- | --- |
| `ui/ShellTransitionHost.kt` | 共享 transition + 风格分派 + 语义隔离（2.1/2.2/2.3） |
| `ui/MainActivity.kt` | 删悬空 `uiStyle` |
| `ui/theme/StyleTokens.kt` | 无改动（`styleSpringOffset` 恢复被调用） |
| `androidTest/.../ShellTransitionHostTest.kt` | 6 → 11 项 |
| `media/LyricsForegroundService.kt` | `onTimeout` + 启动顺序 + `StopReason`（3.1/3.2/3.3） |
| `media/MediaSessionWatcher.kt` | `ensureStarted` 内部异步（11） |
| `media/RefreshCoordinator.kt` | 单一入口 + 单一锁（4） |
| `media/PlaybackMonitor.kt` | 改用 `requestBegin`/`abandon` |
| `test/.../RefreshCoordinatorTest.kt` | 重写为 20 项 |
| `lyric/LyricRepository.kt` | 候选不再丢 + 删死代码（5/12.3） |
| `util/CustomFont.kt` | 备份-恢复式替换（8） |
| `ui/components/FlowingLightFrames.kt` | 单调时钟（9） |
| `ui/overlay/OverlayController.kt` | `track` 纳入判定（10.1） |
| `AndroidManifest.xml` | 配置说明（12.4） |
| `docs/NAV_TRANSITION_AUDIT.md` | 计划 vs 实现差异（12.2） |

---

## 十、构建与发布

| 项 | 值 |
| --- | --- |
| 修改前 HEAD | `8df9c4c` |
| 修改后 HEAD | `779dd7a` |
| 版本 / Build | `1.19.99` / `177` |
| CI Run ID | `49000566738` |
| CI 状态 | **success** |
| Release | `v1.19.99-build177` |
| Release APK | `AutoLyrics-1.19.99-build177-779dd7a-release.apk`（2,391,504 字节） |
| Debug APK | `AutoLyrics-1.19.99-build177-779dd7a-debug.apk`（19,211,209 字节） |
| **Release APK SHA-256** | `be05373faa6d9ef66b93c5c9e19716f368f7cd13757f60b0dc244da6005fb660` |

CI 步骤：版本一致性 ✓ / 三语 ✓ / **JVM 277** ✓ / **Instrumentation 24** ✓ /
APK 核验 ✓ / Release ✓ / 资产验证 ✓

### Android 版本覆盖

| 版本 | 状态 |
| --- | --- |
| Android 11 | ✅ CI emulator 实测（301 项） |
| **Android 15+** | ⛔ **完全未验证** |
| Android 16/17 | ⛔ **完全未验证** |

---

## 十一、本轮 6 次 CI 失败（全部同类根因）

| # | 失败 | 根因 |
| --- | --- | --- |
| 1 | `UiStyle` Unresolved + when 不穷尽 | `UiStyle` 在 `data` 包，我写成 `theme` |
| 2 | `label` 参数不存在 | `Transition.AnimatedContent` 无 `label`（顶层版才有） |
| 3 | `combine` 实参位置非法 | 把 `val trackFlow = ...` 写进参数列表 |
| 4 | `TrackInfo` Unresolved | 新增字段没加 import |
| 5 | `pruneDiskNow` 语法错 | 删函数只删签名，**函数体留原地** |
| 6 | — | （推送 SSL，非代码问题） |

**共同根因：凭印象写 API，而不是先核对真实签名。**
第 5 条更严重 —— 它是**上一轮已经记录过的教训**（`isValidTimelineLyric` 同样删法），
写了却没用上。这次改完用 `sed` 肉眼确认了周边结构。

---

## 十二、⚪ 真机验收清单（AI 未执行，不得视为通过）

1. **M3 Expressive 导航快速切换**（歌词源↔设置↔返回）
2. **MIUIX 导航快速切换**（同上，重点看动画是否真的有区别）
3. **转场期间连续点击旧页面**（动画未结束就点，应无反应）
4. **转场期间无障碍语义操作**（开 TalkBack，在转场中尝试点击）
5. **Android 15+ 服务后台启动**（后台唤起场景是否被拒、是否有日志）
6. **Android 15+ 长时间运行/超时**（`adb shell am compat enable
   FGS_INTRODUCE_TIME_LIMITS` + 缩短 `data_sync_fgs_timeout_duration`）
7. **音乐触感开启/关闭/异常退出**（本项**代码未改**，仅验证现状）
8. **MediaProjection 被系统撤销**（本项**代码未改**）
9. **横屏悬浮窗色轮完整滚动**（本项**代码未改**，仅验证现状）
10. **自定义字体安装失败时旧字体保留**（选一个改名的 zip 试装）

---

## 十三、尚存风险

| 风险 | 说明 |
| --- | --- |
| **Android 15+ 完全未验证** | 3.1/3.2 的所有结论都基于文档阅读，非实测 |
| **`specialUse` 未切换** | 长期后台运行仍受 6h 限制；需产品决策 |
| **MusicHaptics 未修** | 4 个已知缺陷原样存在（资源泄漏风险） |
| **八轮循环仍是测试自实现** | `ScoreLadderFallbackTest` 无法证明生产逻辑 |
| **布局常数仍是估算** | 170dp / 310dp 未实测 |
| **HTTP 失败原因不可区分** | 5 的附带项未做 |
| **6 次编译失败** | 说明"凭印象写 API"的问题还没根治 |

---

## 十四、总结

**做到**：
- 2.1 + 2.2 一起修，用 `Transition<T>.AnimatedContent` 让锁与动画**同源**，
  彻底移除时长常量
- 2.3 补上语义隔离 —— 这是原审计**完全没考虑**的入口
- 4 把"注释声称修好"变成"代码真的修好"，并给出状态机不变量与证明
- 5 把判据抽成纯函数，生产与测试共用
- 8 从"先删后拷"改为"备份-恢复"，每个失败点可回滚

**没做到（不掩饰）**：
- **6 和 7 完全没碰** —— 一个需要真机验证三条资源路径，一个需要重新划分职责边界
- **10.2 与 3.4 无法验证** —— 无 SDK/设备
- **6 次 CI 失败** 里有 1 次是上轮已记录教训的重犯

**最重要的一句**：本报告的"已修复"全部是**代码层 + 自动化测试层**的结论。
Android 15 行为、真机布局、TalkBack 实操、音频资源释放 —— 一个都没验过。
第十二节那 10 项必须由你在设备上完成，不能由这份报告替代。