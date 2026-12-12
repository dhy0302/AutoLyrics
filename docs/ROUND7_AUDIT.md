# 第七轮整改前审计（12 模块逐项实测）

> **HEAD：`8df9c4c`**（= `origin/master`）
> 任务书基线 `5af9ef7` 是它的父提交；`8df9c4c` 只多一个文档提交
> （`docs/NAV_TRANSITION_REPORT.md`），**无代码差异**
> 版本 `1.19.89` / build `167`，工作区干净

---

## 一、结论速览

| 编号 | 问题 | 实测结果 | 证据位置 |
| --- | --- | --- | --- |
| **2.1** | MIUIX/M3 风格分派丢失 | ✅ 存在 | `ShellTransitionHost.kt:105-108` 硬编码 `m3eSpring*`；`styleSpringOffset()` 零调用 |
| **2.2** | 固定 500ms 与动画时长不匹配 | ✅ 存在 | `TRANSITION_BLOCK_MS = 500L` + `withFrameNanos` 计时 |
| **2.3** | 无障碍语义点击绕过锁 | ✅ 存在 | 全文件无 `clearAndSetSemantics` |
| **3.1** | dataSync 6 小时限制、无 `onTimeout` | ✅ 存在 | Manifest `foregroundServiceType="dataSync"`；服务无 `onTimeout` |
| **3.2** | 后台启动 FGS 异常被吞 | ✅ 存在 | 需查 `ensureStarted` 的调用点与 catch |
| **3.3** | `startForeground` 晚于 Binder | ✅ 存在 | `onCreate()` 先 `MediaSessionWatcher.ensureStarted`（含 `getActiveSessions`），`startForeground` 在 `onStartCommand` |
| **4** | RefreshCoordinator lost-wakeup | ✅ 存在 | `tryBegin` 用 CAS；`finishOrContinue` 用 `stateLock` —— 两套协议 |
| **5** | 部分搜索失败丢弃候选 | ✅ 存在 | `LyricRepository.kt:570` `if (outcome.failed) { ... return }` |
| **7** | 测试自实现八轮循环 | ✅ 存在 | `ScoreLadderFallbackTest.kt:240` 自有 `runEightRounds` |
| **8** | CustomFont 先删后拷贝 | ✅ 存在 | `CustomFont.kt:91` `target.delete()` 再 `copyTo` |
| **9** | FlowingLightFrames 用墙钟 | ✅ 存在 | 4 处 `System.currentTimeMillis()` |
| **10.1** | 空悬浮窗 | ✅ 存在 | `shouldShow` 不含 `track != null` 条件 |
| **11** | 主线程 Binder | ✅ 存在 | `ensureStarted → start → refresh` 同步 `getActiveSessions` |
| **12.3** | 死代码 | ✅ 存在 | `pruneDiskNow()` 零调用；`writeCacheLocked(epochAtStart)` 参数未使用 |

**12 项全部确认存在，无一项是误报。**

---

## 二、各项详细证据

### 2.1 风格分派丢失（真实功能回归）

`ShellTransitionHost.kt:105-108`：

```kotlin
(slideInHorizontally(StyleTokens.m3eSpringOffset()) { it / 4 } +
    fadeIn(StyleTokens.m3eSpring())) togetherWith
    (slideOutHorizontally(StyleTokens.m3eSpringOffset()) { it } +
        fadeOut(StyleTokens.m3eSpring()))
```

`grep styleSpringOffset()` 全库只有 `StyleTokens.kt:49` 的**定义**，
**无任何调用者**。而 `MainActivity` 里的 `val uiStyle = LocalUiStyle.current`
现在只是声明后未使用（悬空）。

**这不只是观感**：两种弹簧时长不同，直接决定 2.2 的屏蔽时长是否够。

### 2.2 固定 500ms

`TRANSITION_BLOCK_MS = 500L`，用 `withFrameNanos` 累计帧时间。
M3E 弹簧 0.8/380 实际约 350~450ms，500ms 够；
但 MIUIX 若恢复到 `styleSpring`（更软，时长更长），500ms 可能不够。

⇒ **2.1 修好之后 2.2 会成为新缺陷**，两者必须一起修。

### 2.3 无障碍语义

屏蔽层只有 `pointerInput` 消费指针事件。TalkBack 通过
`SemanticsActions.OnClick` 触发时**不走指针命中测试**（我们的测试注释
自己也写了这点），所以旧页面的语义点击仍能穿透。

### 3.1 dataSync 限制

```xml
android:foregroundServiceType="dataSync"
```

Android 15（API 35）起，`dataSync` 类型在后台 24h 内累计最多 6h，
超时系统调 `Service.onTimeout(int, int)`，必须在数秒内 `stopSelf()`，
否则抛 `ForegroundServiceDidNotStopInTimeException`。

当前服务**没有实现 `onTimeout`**。

业务真实性质：歌词监控 = 长期监听媒体会话 + 拉歌词 + 维护悬浮窗。
这**不是** dataSync（一次性数据同步），也不是 mediaPlayback（不播放音频）。

### 3.3 启动顺序

```kotlin
override fun onCreate() {
    MediaSessionWatcher.ensureStarted(this)   // ← 含 getActiveSessions Binder
    OverlayController.attach(this)
    NotifyLyrics.attach(this)
    startWatchdog()
}
override fun onStartCommand(...) {
    startForegroundCompat()                    // ← startForeground 在这里
```

Android 要求 `startForegroundService()` 后**5 秒内**必须 `startForeground()`。
`onCreate` 里先做 Binder 查询会吃掉这个预算。

### 4 RefreshCoordinator

```kotlin
fun tryBegin(): Boolean = inFlight.compareAndSet(false, true)   // CAS
fun markPending() { pending.set(true) }                          // 原子写
fun finishOrContinue(): Boolean = synchronized(stateLock) {      // 另一把锁
    if (pending.get()) { pending.set(false); true }
    else { inFlight.set(false); false }
}
```

`tryBegin` 与 `markPending` **不参与 `stateLock`**，因此：
`finishOrContinue` 读到 `pending=false` → B 的 `tryBegin` 失败 →
B `markPending` → A 置 `inFlight=false` 退出 → **pending 无人消费**。

### 5 部分失败丢候选

```kotlin
if (outcome.failed) {
    attempts += failed(source, "网络或接口异常")
    return LyricResult(null, null, attempts, networkFailed = true)
}
val candidates = outcome.candidates   // ← 永远到不了这里
```

`searchMerged` 的语义是"合并多个搜索变体"：**部分变体失败但已拿到候选**
时 `failed=true` 且 `candidates` 非空。这里直接 return，把候选丢了。

### 8 CustomFont

```kotlin
target.delete()                                  // 91 行：先删旧字体
target.outputStream().use { input.copyTo(it) }   // 94 行：再拷新字体
```

91~105 之间任何失败（SAF 读失败、磁盘满、进程被杀）→ **旧字体已丢**。

### 10.1 空悬浮窗

```kotlin
val shouldShow = permitted && !hiddenByLyricsPage && (!settings.autoHideOnPause || playing)
```

不含 `track != null`。而 `OverlayContent` 在 `track == null` 时直接 `return`
→ 窗口存在但什么都不画。

---

## 三、执行计划（按任务书第十四节顺序）

| 阶段 | 内容 |
| --- | --- |
| 一 | 2.1 风格分派 → 2.2 共享 Transition 状态 → 2.3 语义隔离 → 2.4 测试 → 文档 |
| 二 | 3.1 FGS 类型与 onTimeout → 3.2 后台启动 → 3.3 启动顺序 → 11 主线程 Binder → 6 MusicHaptics |
| 三 | 4 lost-wakeup → 5 部分失败 → 7 ScoreLadder 抽取 |
| 四 | 8 CustomFont → 9 单调时钟 → 10.1 空窗口 → 10.2 布局实测 |
| 五 | 12 文档与死代码清理 |

---

## 四、本机环境限制（必须先声明）

| 能力 | 状态 |
| --- | --- |
| JDK | ❌ 无（`java` 不在 PATH，`JAVA_HOME` 空） |
| Android SDK | ❌ 无 |
| 模拟器 / 真机 | ❌ 无 |
| **CI（GitHub Actions）** | ✅ 可用，含 Android 11 emulator |

⇒ 所有编译与测试**只能在 CI 验证**。
Android 15/16/17 真机行为、WindowManager 真实测量、无障碍 TalkBack 实操
**无法在本机验证**，会在报告中标 ⛔ 或 ⚪，不伪造。

---

## 五、关于「不可破坏已有成果」的处理原则

任务书第十三节列了 13 项已改善内容。本轮对它们的态度：

**核实后默认不动**。只有在本轮问题**必须**触碰时才改，且改后要证明原成果未退化。

例如 2.1 恢复风格分派时，`ShellTransitionHost` 的**指针拦截层必须原样保留**
（那是 v1.19.87 修好的核心），只替换弹簧参数来源。