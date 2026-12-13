# 音乐触感资源生命周期审计（第八轮 第六阶段）

> **HEAD：`d38f7d6`**（审计时）
> 本轮**只审查、不改代码**。所有结论标注证据行号与类别。
> **真机音频捕获、MediaProjection 授权、振动输出均未验证**（无设备）。

---

## 一、审查范围

| 文件 | 行数 |
| --- | --- |
| `MusicHapticsService.kt` | 688 |
| `MusicHapticsManager.kt` | 203 |
| `MusicHapticsState.kt` | 123 |
| `engine/` · `fallback/` · `output/` · `model/` | 约 600 |
| 现有测试 | 4 个文件（`MusicHapticsServiceTest` / `CaptureFactoryTest` / `AudioCaptureContractTest` / `HapticEngineTest`） |

---

## 二、确认的问题

### M-1 ⭐⭐⭐ 用户主动关闭被标记成"授权失效"（A 类，已确认 Bug）

**证据链路**：

```
onStartCommand(ACTION_STOP)                       // :179
  → stopEverything()                              // :180, :544
    → releaseCapture()                            // :548, :534
      → projection?.stop()                        // :539
        → 系统回调 MediaProjection.Callback.onStop()  // :238-239
          → MusicHapticsStatus.update {
              captureState = PROJECTION_REVOKED   // :244
              captureDetail = "投影授权已失效，需重新授权"  // :245-248
            }
          → stopSelf()
```

**用户影响**：点「关闭音乐触感」→ 通知栏/设置页显示**「投影授权已失效，需重新授权」**。用户以为是自己权限出问题，实际是刚主动关掉的。

**为什么会这样**：`MediaProjection.stop()` 会**主动触发**自己注册的 `onStop` 回调（Android 文档明确：`stop()` "Stops projection" 并回调）。注册时本意是捕获"用户撤销/系统终止"，但它**无法区分"外部撤销"与"我们自己调的 stop"**。

**修复建议**（三选一，需先确认设计意图）：

1. **加"主动停止"标记**（最小改动）：
   ```kotlin
   @Volatile private var stoppingByUser = false
   // releaseCapture 里：stoppingByUser = true; projection?.stop()
   // onStop 里：if (stoppingByUser) { releaseCapture(); return }  // 不写 REVOKED
   ```
2. `ACTION_STOP` 路径不调 `projection.stop()`，只 `releaseCapture` 的其余部分 + 依赖 GC
3. 把 `onStop` 的状态更新改为"仅当 `CaptureState` 不是 `DISABLED` 时才写 `REVOKED`"

**风险**：改错会把"真撤销"也忽略掉。必须保留真撤销路径（用户从系统 UI 撤销投影）。

**验收**：点关闭 → 状态应为 `DISABLED`，不是 `PROJECTION_REVOKED`；从系统投屏指示器撤销 → 状态才是 `PROJECTION_REVOKED`。

---

### M-2 `onDestroy()` 漏了 `stopLyricFallback()`（A 类，已确认 Bug）

**证据**：

```kotlin
override fun onDestroy() {          // :561
    releaseCapture()                 // :562
    runCatching { fallback.release() }  // :563
    serviceJob.cancel()              // :564
    super.onDestroy()                // :565
}
```

对比 `stopEverything()`（:544-548）：
```kotlin
stopLyricFallback()      // ← onDestroy 没有
fallback.cancel()        // ← onDestroy 没有（只 release）
fallback.release()
releaseCapture()
```

**漏掉的两个**：
- `lyricFallbackJob` 未取消 → 协程继续持有 `ioScope` 引用，可能继续读歌词状态
- `lastLyricIndex` / `lyricFallback` 内部状态未重置

**用户影响**：服务销毁后若 `ioScope` 未随服务销毁（核实中），辅助循环可能残留。即使不残留，也属于"两处清理逻辑分叉"，下游改动容易只改一处。

**修复建议**：`onDestroy()` 直接调 `stopEverything()`（它已经包含全部清理），而不是重复实现。

**风险**：极低。`stopEverything()` 会写 `MusicHapticsStatus`，服务销毁时写状态是符合预期的。

**验收**：JVM/Instrumented 测试断言 `onDestroy` 后 `lyricFallbackJob == null`。

---

### M-3 `stopEverything()` 不幂等（B 类，高风险隐患）

**证据**：`stopEverything()`（:544）依次调 `stopLyricFallback()` / `fallback.cancel()` / `fallback.release()` / `releaseCapture()`，**没有任何"已经停过"的标记**。

**触发条件**：
1. `ACTION_STOP` 到达 → `stopEverything()` → `projection.stop()` 触发 `onStop` → `onStop` 里又 `releaseCapture()` + `stopSelf()`
2. `stopSelf()` → `onDestroy()` → 第三次 `releaseCapture()`
3. 若 `releaseCapture()` 内部某步不是幂等的（`captureSession.stop()` 抛异常已被 `runCatching` 兜住），行为尚可；但 `fallback.release()` 被调两次需要核实

**用户影响**：目前看是"多调几次但不崩"（因为都有 `runCatching`）。但这是**靠防御式编程掩盖的设计缺陷** —— 任何新增清理步骤都必须自己保证幂等。

**修复建议**：加 `@Volatile private var stopped = false`，`stopEverything()` 开头 `if (stopped) return; stopped = true`。**注意**：`ACTION_START` 要重置 `stopped = false`。

**风险**：若重置点漏了，功能会"关一次后再也开不起来"。

---

### M-4 `CaptureState` 与真实资源状态可能不一致（B 类）

**证据**：`MusicHapticsStatus` 是独立的状态容器，而资源（`projection` / `captureSession` / `captureLoop`）是服务私有字段。两者**没有强制同步机制**。

**触发路径**：
- `releaseCapture()` 里 `runCatching { captureSession?.stop() }` 失败被吞（:537）→ 资源可能仍活着，但 `captureSession = null`（:538）→ 状态显示"已停止"，实际 AudioRecord 可能仍在录
- 这是任务书第六阶段点名的"**服务仍显示运行但实际没有捕获**"的反向：**显示已停止但实际还在录**

**用户影响**：如果 AudioRecord 真的没释放，会持续占用麦克风/音频通路（Android 会在状态栏显示录音指示）。用户会看到"已关闭却还在录音"。

**修复建议**：`releaseCapture()` 的 `captureSession?.stop()` 失败时**记录**（现在是静默 `runCatching`），并在诊断页暴露。不要因为"stop 失败"就当成已释放。

**风险**：低（只加日志/字段）。真正的修复需要 `AudioRecord.release()` 的确认机制，但 `AudioCaptureSession` 的封装决定了能不能做到 —— **需进一步核实 `AudioCaptureSession.stop()` 是否真的 release 了 AudioRecord**（本轮未追到底）。

---

### M-5 `ioScope` 生命周期未核实（⏳ 需验证）

**证据**：`lyricFallbackJob = ioScope.launch`（:98）、`captureLoop` 在 `ioScope` 上。

**需确认**：`ioScope` 是服务实例字段还是全局？若是全局（如 `AppScope`），`serviceJob.cancel()` 与 `ioScope` 无关，那么 `onDestroy` 后子协程不会被自动取消 —— 与 M-2 叠加会更严重。

**本轮未追到底**，标为待验证。

---

## 三、经审查**确认没有问题**的部分（避免误判）

| 项 | 结论 |
| --- | --- |
| `MediaProjection.Callback.onStop` 注册 | ✅ 存在且处理了"真撤销"（写 `PROJECTION_REVOKED` + `stopSelf`） |
| `MediaProjection.stop()` 有 `runCatching` 保护 | ✅ 不会因 stop 抛异常中断清理 |
| `ACTION_STOP` 返回 `START_NOT_STICKY` | ✅ 不会被系统重启 |
| 无 action 的系统重启 | ✅ 直接 `stopSelf`，符合"禁止用定时器无限重启已被用户关闭的功能" |
| `YrcParser` 式的静默 catch | 触感模块**没有**这类问题，异常都有兜底或状态更新 |

---

## 四、优先级与建议

| # | 问题 | 类别 | 优先级 | 改动量 |
| --- | --- | --- | --- | --- |
| M-1 | 主动关闭被标记为授权失效 | A | **P1** | ~10 行 |
| M-2 | `onDestroy` 漏 `stopLyricFallback` | A | **P1** | ~3 行 |
| M-3 | `stopEverything` 不幂等 | B | P2 | ~5 行 |
| M-4 | 状态与资源可能不一致 | B | P2 | ~10 行（仅诊断） |
| M-5 | `ioScope` 生命周期 | ⏳ | 待查 | — |

**建议顺序**：M-2（最安全）→ M-1（需确认"真撤销"判据）→ M-3 → M-4。

---

## 五、本轮**未做**的验证

| 项 | 原因 |
| --- | --- |
| 真机音频捕获 | 无设备 |
| MediaProjection 真实授权/撤销 | 无设备 |
| 振动输出 | 无设备 |
| `AudioCaptureSession.stop()` 是否真 release AudioRecord | 未读实现，标 M-4 待查 |
| `ioScope` 是否全局 | 未查 |

**因此本报告不构成"音乐触感完整可用"的结论。** 上表 M-1 / M-2 是**代码级确认的缺陷**，其余是隐患或未验证。

---

## 六、是否值得修

| 问题 | 值得修吗 |
| --- | --- |
| M-1 | **值得**。用户主动关闭却被告知"授权失效"，是明确的错误信息，且会诱导用户去重新授权（无效动作） |
| M-2 | **值得**。3 行改动，消除两处清理逻辑分叉 |
| M-3 | 值得，但优先级低（当前靠 `runCatching` 侥幸不出事） |
| M-4 | 只加诊断字段值得；真正的资源释放确认需要看 `AudioCaptureSession` |
| M-5 | 先查清楚再决定 |

**音乐触感本身是「实验室」功能**（`SettingsPage.LAB`，摘要写"测试中"），所以 M-1 那个错误提示的实际影响面有限 —— 但它恰恰会让正在测试这个功能的用户困惑，所以仍然建议修。