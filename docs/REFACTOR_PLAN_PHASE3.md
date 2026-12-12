# AutoLyrics 第三阶段整改计划

> 依据：`docs/QUALITY_AUDIT_PHASE3.md`（对象 `ba06df2` / v1.19.70）
> 原则：稳定性优先，实测数据优先于推测

---

## 批次总览

| 批次 | 主题 | 触及生产代码 | 风险 | 可回滚 |
| --- | --- | --- | --- | --- |
| P3-1 | 发布安全：Release 必须经过完整校验（P0-1） | 否（CI） | 低 | ✅ |
| P3-2 | 性能基准方法学改造（P0-2） | 否（测试） | 低 | ✅ |
| P3-3 | HomeScreen 纯计算提取（P2-3） | **是** | 中 | ✅ |
| P3-4 | AudioRecord 容错测试（P1-2） | 是（注入点） | 中 | ✅ |
| P3-5 | API 34 测试环境（P1-1） | 否（CI） | 中 | ✅ |
| P3-6 | throwable 最终审查（P2-1） | 少量 | 低 | ✅ |
| P3-7 | 工具缺失阻断实测（P2-2） | 否（CI） | 低 | ✅ |
| P3-8 | 文档口径纠正（P1-3） | 否 | 无 | ✅ |

**明确不做**：`fetchFromNetwork` 抽离（先补测试，本轮评估后另议）、
`HomeScreen` 物理拆分（继续按"提纯函数"路线）。

---

## P3-1　发布安全：产物校验与发布决策解耦

### 问题

当前两个环节的判定标准不一致：

| 环节 | 依据 |
| --- | --- |
| 证书指纹校验强度 | `IS_RELEASE_BUILD`（由 `github.event_name` 推导） |
| 是否发布到 Release | **无条件** |

结果：手动触发 → 不校验证书 → 照样发布。

### 改法

引入**"本次是否发布"**与**"校验必须多严"**两个独立概念，且前者决定后者：

```yaml
env:
  # 是否发布到 GitHub Release。只有**明确要求发布**时为 1。
  # - push 到 master：发布（正常发版流程）
  # - workflow_dispatch 且传了 release_tag：发布（手动发版，走完整校验）
  # - workflow_dispatch 未传 release_tag：**不发布**（调试构建）
  SHOULD_RELEASE: ${{ (github.event_name == 'push' && github.ref == 'refs/heads/master') || github.event.inputs.release_tag != '' ? '1' : '0' }}
```

然后：

1. **所有校验的严格度统一由 `SHOULD_RELEASE` 决定**（取代 `IS_RELEASE_BUILD`）
2. **Release 步骤加 `if: env.SHOULD_RELEASE == '1'`**
3. 新增「发布前最终复核」步骤：在 Release 之前，用产物清单确认
   进入 Release 的文件**正是**通过核验的那几个（按文件名+大小+数量比对）

### 为什么这样更安全

任务书要求"确保最终进入 GitHub Release 的产物经过完整的正式发布校验"。
当前实现里，校验和发布之间**没有强绑定**——校验通过与否只是决定 job 是否失败，
而 job 失败只是让后续步骤不执行（`needs` 语义）。

新设计把绑定显式化：
- 不发布 → 不校验（省时间，且明确不产出正式资产）
- 发布 → **必须**通过全部校验，且复核产物一致性

### 风险

低。但需确保正常 push 流程不受影响。测法：push 一次看是否正常出包。

---

## P3-2　性能基准方法学改造

### 保留

现有 `bench()` 与 8 项测试**全部保留**（任务书要求不删）。

### 新增

```kotlin
private data class Stats(
    val name: String, val warmup: Int, val rounds: Int,
    val minMs: Double, val medianMs: Double, val p90Ms: Double,
    val p95Ms: Double, val maxMs: Double,
)

private inline fun benchStats(name: String, warmup: Int = 3, rounds: Int = 15, block: () -> Unit): Stats
```

- 预热 **3** 轮（记录在输出里）
- 正式测量 **15** 轮
- 输出 **min / median / P90 / P95 / max**
- 断言用 **中位数**（比 min 稳定，比 mean 抗离群）

### 输出格式

```
[bench-stats] name=parse200Lrc warmup=3 rounds=15
              min=2.10ms median=2.35ms p90=2.80ms p95=3.10ms max=4.20ms
              env=CI-ubuntu-latest-jdk21 (regression guard, NOT device perf)
```

### 明确标注

把整个类改名为 `PerformanceRegressionGuard`（或保留类名但加醒目注释），
并在每个断言消息里写 "regression guard"。

**不宣称**：这不是设备性能报告，只是"别退化一个数量级"的门槛。

### 风险

低。只改测试代码。需注意 P95 在 15 轮样本下意义有限（样本太少，
P95 约等于第 15 个值），需在输出里注明"样本量小，P95 仅供参考"。

**更诚实的做法**：rounds 提到 30，P95 才有统计意义。

---

## P3-3　HomeScreen 纯计算提取

### 先读代码，再动手

需要先精确理解：

1. `settings.playerThemeMode.resolve(settings.darkMode)` 的返回类型与语义
2. `backdropColor` 从哪来（`AlbumBackdrop` 的取色结果？）
3. `lyricColor`：`inAppTextColor != 0` 时用它，否则从 backdrop 派生
4. `lyricDim`：如何从 `lyricColor` 派生
5. 沉浸式边距：依赖哪些状态

### 提取目标（按风险从低到高）

| 顺序 | 函数 | 为什么这个顺序 |
| --- | --- | --- |
| 1 | `resolveLyricColor(inAppTextColor: Int, fallback: Color): Color` | 逻辑最简单，边界清楚（0 = 用 fallback） |
| 2 | `resolveLyricDim(lyricColor: Color): Color` | 纯派生，无分支 |
| 3 | `resolvePlayerTheme(mode, darkMode): PlayerTheme` | 需理解枚举 |
| 4 | 沉浸式边距 | 依赖多个布尔组合 |

### 验证方式

**关键**：抽离后必须用**原输入对比新旧输出**。

由于没有运行时，采用：
1. 提取前的代码逻辑写成 JVM 单测（用当前实现的行为作为 expected）
2. 提取后跑同一组测试，必须全绿
3. 颜色比较用 `Color` 的 channel 值（避免 equals 的浮点问题）

### 风险

中。颜色计算错了用户能一眼看出来，但**也可能"看起来差不多"而实际偏了几个色阶**
——所以测试必须断言精确的 channel 值，不能写"接近"。

---

## P3-4　AudioRecord 容错测试

### 需要先加注入点

`MusicHapticsService` 当前直接 `AudioCaptureSession(...)`。改为：

```kotlin
internal object CaptureFactory {
    /** 默认生产实现。仅测试可替换。 */
    @Volatile
    var create: (Context, Int, Int) -> AudioCapture = { ctx, rate, ch ->
        AudioCaptureSession(ctx, rate, ch)
    }
}
```

### 要覆盖的失败路径（任务书 2.2 清单）

| 场景 | 断言 |
| --- | --- |
| 初始化失败 | 状态 → ERROR，不进入读取循环 |
| read 返回负数 | 循环终止，`stop()` 被调用 |
| read 返回 0 | 继续循环（不当作错误） |
| PCM 全空 | 状态 → NO_AUDIO_DATA，不崩 |
| 协程取消 | 取消后 `read()` 调用次数不再增长 |
| analyzeAll 抛异常 | 状态 → ANALYSIS_FAILED，继续循环 |
| stop 幂等 | 重复 stop 不抛 |

### 风险

中。注入点是生产代码改动，需确保默认路径完全不变。

---

## P3-5　API 34 测试环境

### 方案

新增一个**独立 job**（不替换 API 30）：

```yaml
androidtest-api34:
  if: env.SHOULD_RELEASE == '1'   # 只在发布时跑，避免每次 push 都等
  ...
  api-level: 34
```

**为什么只在发布时跑**：API 34 镜像更大、启动更慢。若每次 push 都跑，
CI 时长翻倍且不稳定风险增加。发布前跑一次足够。

**若 API 34 也无法稳定启动**：如实记录，标记为"CI 环境限制"，
列入真机验收清单，**不假装已覆盖**。

### 要覆盖的内容

以**纯 Android 平台行为**为主（不依赖真实播放器）：

- `foregroundServiceType="mediaProjection"` 的服务在 API 34 上的启动行为
- 无投影授权时启动前台服务是否抛 `SecurityException`（API 34 收紧）
- `MediaProjection` 对象的生命周期回调

**不能覆盖**（必须真机）：真实授权弹窗的 UI 交互、单应用选择的实际效果。

---

## P3-6　throwable 最终审查

逐个看剩余未审查的约 22 处，输出 `docs/THROWABLE_AUDIT_PHASE3.md`，
每处给出「保留 / 修改 / 待确认」+ 理由。

重点：`AboutPage`(3)、`DebugScreen`(2)。

---

## P3-7　工具缺失阻断实测

在 CI 里加一个**独立 job**（或本地脚本），通过覆盖 `PATH` 让 `aapt2` 不可见，
然后确认核验步骤退出码非 0。

**这是"防止检查本身失效"的元检查。**

---

## P3-8　文档口径纠正

| 文档 | 改什么 |
| --- | --- |
| `HOMESCREEN_SPLIT_ASSESSMENT.md` | "0.2 次/秒" → 明确标注为"状态发射模型估算"，补充"真实重组必然 ≤ 该值" |
| `QUALITY_REPORT_PHASE2.md` 附录 | 同步纠正 |
| 新增 `COMPOSE_PERF_MEASUREMENT.md` | 评估 4 种真实测量手段的可行性 |

---

## 执行顺序

```
1. P3-1  发布安全        → commit（CI 改动，风险最低，先做）
2. P3-2  性能基准改造    → commit（纯测试）
3. P3-8  文档口径        → commit（纯文档）
4. P3-3  HomeScreen 提取  → commit（生产代码，需谨慎）
5. P3-4  AudioRecord 测试 → commit（生产代码注入点）
6. P3-5  API 34          → commit（CI）
7. P3-6  Throwable 审查   → commit（文档 + 少量代码）
8. P3-7  工具缺失实测     → commit（CI）
9. 最终报告
```

每批：`check_kotlin` + `check_i18n` + `check_version` + 字节体检 + 推送验证。