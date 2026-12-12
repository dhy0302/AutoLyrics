# AutoLyrics 工程质量审计报告（第三阶段）

> 审计对象：`master` @ `ba06df2`（v1.19.70 / build148）
> 审计时间：2026-12-12
> 方式：静态代码核对 + CI 记录核对。**本机无 JDK / 无 Android SDK，无法本地构建。**

---

## 0. 基线核实（全部实测）

| 项目 | 任务书给出的基准 | 实测 | 一致 |
| --- | --- | --- | --- |
| HEAD | `ba06df2` | `ba06df2` | ✅ |
| versionName / versionCode | 1.19.70 / 148 | 1.19.70 / 148 | ✅ |
| 工作区 | — | 干净（`git status --porcelain` 无输出） | ✅ |
| JVM 测试 | **89 项** | **97 项** | ❌ **不一致** |
| Instrumentation | 8 项 | 8 项 | ✅ |
| `catch(Throwable)` | 未给数 | **59 处** | — |
| 最近 CI | — | `ba06df2` success（第 2 次尝试）、`2905cd4` failure | — |
| Release | v1.19.70 build148 | 已发布，2 个 APK 资产 | ✅ |

**关于 89 vs 97**：89 是 v1.19.69 时的数字。v1.19.70 补充任务新增了
`PerformanceBaselineTest`（8 项）+ `AudioCaptureContractTest` 等，
累计到 97。**任务书的基准数字已过时，本报告以 97 为准。**

---

## 1. P0 级问题

### P0-1　手动触发的构建会被发布为正式 Release

**位置**：`.github/workflows/build.yml` 的 `创建或更新 GitHub Release` 步骤

**代码证据**：

```yaml
- name: 创建或更新 GitHub Release
  # ← 没有 if: 条件
  with:
    tag_name: ${{ github.event.inputs.release_tag || steps.artifact.outputs.tag }}
    draft: false
    prerelease: false
```

**问题**：该步骤**无任何前置条件**。只要构建成功，就会创建/更新 GitHub Release。
包括：

- `workflow_dispatch` 手动触发的调试构建
- 任何分支上（若未来新增分支触发）的构建

**这恰好是任务书第七节特别警告的情形**：

> "不能仅凭触发事件类型判断一个产物是否可以发布。应当确保最终进入 GitHub
> Release 的产物经过完整的正式发布校验。"

**当前的矛盾状态**：

| 环节 | 判定依据 | 后果 |
| --- | --- | --- |
| 证书指纹校验 | `IS_RELEASE_BUILD`（由 `github.event_name` 推导） | 手动触发时**降级为 warning**，不校验证书 |
| Release 发布 | **无任何条件** | 手动触发时**照常发布** |

两者组合的结果：**手动触发的构建不做证书指纹校验，却仍然会被发布**。
这正是任务书要消除的风险。

**实际影响**：若维护者用手动触发排查问题（例如临时改动代码验编译），
产物会直接覆盖/追加到正式 Release 上。

**严重程度**：P0（发布安全）

**建议**：
1. Release 步骤加 `if: env.IS_RELEASE_BUILD == '1'`，手动触发默认不发布；
2. 若手动触发**明确要求**发布（传了 `release_tag`），则应走完整校验，
   而不是按"非正式"降级；
3. 更根本的：**校验强度应由"是否要发布"决定，而不是由"谁触发的"决定**。

**测try方案**：在 CI 里模拟两种触发，确认"不发布的构建绝不进 Release，
要发布的构建必定经过完整校验"。

**修改风险**：低。只影响 CI 流程，不改产品代码。但需确保正常发布路径仍能出包。

---

### P0-2　性能基准的方法学有缺陷（任务书第三节已指出）

**位置**：`app/src/test/java/.../perf/PerformanceBaselineTest.kt`

**当前实现**：

```kotlin
private inline fun bench(name: String, rounds: Int = 5, block: () -> Unit): Long {
    block()                       // 预热 1 轮
    var best = Long.MAX_VALUE
    repeat(rounds) {
        val t0 = System.nanoTime()
        block()
        val elapsed = System.nanoTime() - t0
        if (elapsed < best) best = elapsed     // ← 取最快值
    }
    println("[bench] $name: best=...")
    return best
}
```

**问题**（与任务书第三节的批评一致）：

1. **只取最快值**。最快值反映的是"最理想调度"，会**系统性低估**真实耗时，
   且丢失分布信息。若某一轮被 GC/调度打断，取 min 就把这次噪音"藏起来"了
   ——代价是 5 轮样本里只用了 1 轮。
2. **无中位数、无 P90/P95**。无法判断"偶发慢"。
3. **预热次数未记录**（实际 1 次），**测量次数未记录**在输出里。
4. **未标注运行环境**（CI 共享 runner，负载不可控）。
5. **回归门槛的含义被夸大**：代码注释写「防止 O(n²)」，但 min-of-5 在
   共享 runner 上**可能偶然取到一次极快值**，从而掩盖中位数已经退化。

**严重程度**：P0（证据口径错误——任务书明确要求纠正）

**建议**：
1. 保留现有 `bench()`（不删），新增 `benchStats()` 输出 **min / median / P90 / P95 / max**；
2. 明确打印 `warmup=N rounds=M env=...`；
3. 断言改为**基于中位数**（比 min 稳定，比 mean 抗离群）；
4. 把整套测试明确标注为 **regression guard**，不叫"性能基准报告"；
5. 显式声明：CI 数字不能代表真机性能。

**测试方案**：改造后跑一次，对比新旧输出的量级是否一致（若差一个数量级说明改造引入错误）。

**修改风险**：低（只改测试代码）。

---

## 2. P1 级问题

### P1-1　Instrumentation 只覆盖 API 30，不覆盖 Android 14+

**证据**：`.github/workflows/build.yml` 中 `api-level: 30`。

**任务书 2.1 明确要求**：

> "不能假设 API 30 测试结果可以代表 Android 14、15 及更高版本。"

**为什么重要**（技术事实）：

- **Android 14 (API 34)** 引入 MediaProjection 的**单应用捕获**选项：
  授权弹窗从"整个屏幕"变成"单个应用 / 整个屏幕"二选一。
- **Android 14** 还收紧了前台服务启动限制：`mediaProjection` 类型的前台服务
  必须在获得投影授权**之后**启动，否则抛 `SecurityException`。
- **Android 15 (API 35)** 进一步限制后台启动前台服务。

这些变化**直接影响本项目核心链路**（`MusicHapticsService` 正是
`foregroundServiceType="mediaProjection"`），而 API 30 上这些限制都不存在。

**严重程度**：P1（平台兼容性盲区）

**建议**：新增 API 34 的模拟器 job（不替换 30，两者并存），
或在同一 job 里跑两个 API 等级。重点补：
- 前台服务启动时机（先授权后启动）
- 单应用捕获的行为差异（模拟器能覆盖 UI 流程，但真实播放器不行）

**风险**：中。API 34 镜像更大、启动更慢，CI 时长会显著增加。
若超时不稳定，应降级为"仅在发布前手动触发"而非每次 push 跑。

---

### P1-2　`AudioRecord` 层缺少可测的失败路径覆盖

**位置**：`music/haptics/capture/AudioCaptureSession.kt`

**现状**：v1.19.70 已抽出 `AudioCapture` 接口 + `FakeAudioCapture`，
并有 10 项契约测试。**但这些测试验证的是 Fake 自身的行为，不是服务的容错逻辑。**

**具体缺口**（对应任务书 2.2 清单）：

| 任务书要求 | 当前覆盖 |
| --- | --- |
| AudioRecord 初始化失败 | ⚠️ 只测了 Fake 的 `startResult`，未测服务如何响应 |
| AudioRecord 状态异常 | ❌ 无 |
| read 返回错误值 | ⚠️ 只测 Fake 返回码，未测服务是否停止循环 |
| PCM 数据为空 | ⚠️ Fake 有 `ZeroBytes`，但无测试驱动服务 |
| 采样率不匹配 | ❌ 无 |
| 缓冲区大小不足 | ❌ 无 |
| 读取过程被中断 | ❌ 无 |
| stop/release 是否始终执行 | ⚠️ 只测 Fake 的调用计数 |
| 协程取消后是否仍有后台读取 | ❌ 无 |

**根本原因**：`MusicHapticsService` 的读取循环直接 `new AudioCaptureSession(...)`，
没有注入点，所以 Fake 无法注入进去。

**严重程度**：P1（可测性不足导致核心容错逻辑无保护）

**建议**：给 `MusicHapticsService` 加一个可注入的 `captureFactory`
（`internal var` 仅测试可改，或用 `@VisibleForTesting`），
然后用 Fake 驱动读取循环，断言：
- `n<0` 时循环终止且 `stop()` 被调用
- 协程取消时不再有 `read()` 调用
- `analyzeAll` 抛异常时归到 `ANALYSIS_FAILED` 且继续循环

**风险**：中。需改动生产代码引入注入点，但可保证默认行为不变
（默认仍是 `::AudioCaptureSession`）。

---

### P1-3　Compose 性能结论口径需要纠正

**位置**：`docs/HOMESCREEN_SPLIT_ASSESSMENT.md` + `scripts/homescreen_recompose_model.py`

**当前表述**（文档里）：

> "页面级重组约 **0.2 次/秒**"

**问题**：这个数字来自**静态状态变化建模**（假设场景下计算 StateFlow 发射次数），
**不是运行时测量**。虽然我在文档的「局限」一节写了说明，但结论句仍然容易被
读成"实际重组次数是 0.2 次/秒"。

**任务书第三节明确要求**：

> "不得再将约 0.2 次/秒描述为真实运行时重组次数。"

**严重程度**：P1（证据口径）

**建议**：
1. 把该数字明确改称"**状态发射次数模型估算**"；
2. 补充"真实重组次数必然 ≤ 该值（Compose 会跳过参数未变的子树），
   但具体值需运行时测量"；
3. 评估真实测量手段（见第三节 3.1）。

---

### P1-4　`fetchFromNetwork` 抽离可行性待评估

**位置**：`lyric/LyricRepository.kt:fetchFromNetwork`（约 100 行）

**任务书第四节要求先梳理、先补测试、再决定是否抽离。**

**初步观察**（详细分析见重构计划）：

- 它是 `LyricRepository` 里**唯一涉及并发**的部分（`coroutineScope` + `async` + `awaitAll`）
- 依赖 `allSources`（全局列表）、`scoreMerged`、`searchVariants`
- 产出 `List<SourcePool>`，正好是 `LyricResultSelector` 的输入

**抽离的天然边界**：`fetchFromNetwork` 的产出是 `pools + attempts + networkFailed`，
而 `pickFromPools` 已经抽走。理论上可以抽成 `LyricSearchCoordinator`。

**但风险高于上一轮**：并发语义（取消传播、`awaitAll` 的异常聚合）比顺序流程难测得多。

**严重程度**：P1（可维护性，非正确性）

---

## 3. P2 级问题

### P2-1　`catch(Throwable)` 剩余未审查位置

**实测总数 59 处**。已完成判定的：

| 文件 | 处数 | 状态 |
| --- | --- | --- |
| `KugouSource` | 8 | ✅ 已判定（全部合理） |
| `AudioCaptureSession` | 6 | ✅ 已判定（全部映射 CaptureFailure） |
| `Http` | 5 | ✅ 已判定（已有取消前置分支） |
| `MusicHapticsManager` | 3 | ✅ 已判定（2 保留 1 补记录） |
| `MediaSessionWatcher` | 5 | ✅ 已判定（2 处补 lastScanError） |
| `LyricRepository` | 5 | ✅ 已判定 |
| **`AboutPage`** | **3** | ❌ **未逐个审查** |
| **`DebugScreen`** | **2** | ❌ **未逐个审查** |
| 其余零散 | ~22 | ❌ 未逐个审查 |

**任务书第六节要求重点检查 `AboutPage`、`DebugScreen` 和剩余未审查位置。**

---

### P2-2　`aapt2` / `apksigner` 缺失的阻断逻辑正确但未实测验证

**当前实现**（v1.19.70）：

```bash
if [ -z "$AAPT" ]; then
  echo "::error::找不到 aapt2，无法核验 APK。发布前核验不可降级为警告。"
  exit 1
fi
```

逻辑正确。但**从未实测过"工具真的缺失时是否会阻断"**——CI 环境里这两个工具
一直存在。这属于"写了但没验证"的检查。

**建议**：用一个环境变量强制模拟缺失（如 `FORCE_MISSING_AAPT2=1`），
在专门的测试 job 里验证退出码非 0。

---

### P2-3　HomeScreen 纯计算逻辑仍未提取

**位置**：`ui/screen/HomeScreen.kt`（1344 行）

**任务书第五节明确要求本轮处理**：`lyricColor` / `lyricDim` / `playerTheme` /
`backdropColor` / 沉浸式边距。

**当前状态**：全部内联在 composable 里，无法单测。

**这是本轮的主要工作项之一**，详见重构计划。

---

## 4. 已确认**不是**问题的项（避免重复排查）

| 曾经的怀疑 | 核实结论 |
| --- | --- |
| mapping.txt 是否泄露到 Release | ✅ 只进 Actions artifact，`files:` 里只有 APK |
| 签名密钥/证书是否被改动 | ✅ 未改。证书指纹 `C4B50D2E…` 与 CI 实测一致 |
| Release 是否使用未验证的 APK | ⚠️ 当前是的（见 P0-1），但 APK 本身经过核验 |
| `RELEASE_CERT_SHA256` 是否被正确要求 | ✅ push 触发时缺失会阻断（已验证过 react 阻断 + 通过两个方向） |
| 三语文案是否完整 | ✅ CI 每次校验通过 |
| 版本号一致性 | ✅ 四条闸门（版本/三语/技术栈/APK）全部通过 |

---

## 5. 审计阶段**无法验证**的事项

1. **本地构建**：本机无 JDK、无 Android SDK。`./gradlew testDebugUnitTest` /
   `connectedDebugAndroidTest` / `assembleDebug` / `assembleRelease`
   **全部无法本地执行**。CI 是唯一验证手段。
2. **真机行为**：所有 Android 平台行为结论来自代码阅读 + 模拟器测试，
   **未经真机**。
3. **Android 14+ 行为**：当前 CI 只跑 API 30，API 34/35 的具体行为**未经验证**。
4. **真实 Compose 重组数据**：无 Macrobenchmark 环境。
5. **真实设备性能**：无真机，无法测帧耗时/功耗/内存。

---

## 6. 问题清单汇总

| 编号 | 级别 | 问题 | 本轮处理计划 |
| --- | --- | --- | --- |
| P0-1 | P0 | 手动触发构建会被发布为正式版 | ✅ 修 |
| P0-2 | P0 | 性能基准取 min、无中位数/P90 | ✅ 改造 |
| P1-1 | P1 | 只测 API 30，无 Android 14+ | ✅ 尝试新增 API 34 |
| P1-2 | P1 | AudioRecord 容错路径无测试（无注入点） | ✅ 加注入点 + Fake 驱动测试 |
| P1-3 | P1 | Compose 性能口径需纠正 | ✅ 改文档 + 评估真实测量 |
| P1-4 | P1 | `fetchFromNetwork` 抽离待评估 | ⚠️ 先补测试，抽离另议 |
| P2-1 | P2 | AboutPage/DebugScreen 等未审查 | ✅ 逐个判定 |
| P2-2 | P2 | 工具缺失阻断未实测 | ✅ 加模拟验证 |
| P2-3 | P2 | HomeScreen 纯计算未提取 | ✅ 本轮主要工作 |