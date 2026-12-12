# AutoLyrics 整改计划（第二阶段）

> 依据：`docs/QUALITY_AUDIT_PHASE2.md`（审计对象 `1439f0b` / v1.19.68）
> 核心原则：**质量优先于代码量，稳定优先于重构速度**

---

## 批次总览

| 批次 | 主题 | 触及生产代码 | 风险 | 可回滚 |
| --- | --- | --- | --- | --- |
| P2-1 | 发布安全校验加固（P0-1~4） | 否（脚本/CI） | 低 | ✅ |
| P2-2 | 异常处理专项（逐个判定） | 是（少量） | 低 | ✅ |
| P2-3 | 触感可测试性：接口隔离 | 是（重构） | 中 | ✅ |
| P2-4 | 歌词核心：先补行为测试 | 否 | 低 | ✅ |
| P2-5 | 歌词核心：抽 `LyricResultSelector` | 是 | 中 | ✅ |
| P2-6 | Android 平台测试可行性评估 | 是（试配置） | 中 | ✅ |
| P2-7 | 可观测性增强（非优化） | 是（少量） | 低 | ✅ |

**明确不做**：`HomeScreen` 拆分、算法调优、依赖升级、Kotlin/Rust 混合。

---

## P2-1　发布安全校验加固

### P2-1a　必填字段缺失必须失败（P0-1）

**文件**：`scripts/check_version.py`

**改法**：
1. `actual` 任一字段为 `None` → `errors.append('无法解析 X')`
2. `check_declared` 增加返回值语义：**未匹配到**即失败
3. 新增 `require_declared()` 包装，用于"必须存在"的字段

**测试**：改造后重跑本次审计的两个失败场景，必须都 EXIT≠0。

**风险**：低。但需注意：若某文档确实合理地不含某字段，要显式豁免（写成白名单注释），而不是靠"没找到就算了"。

### P2-1b　JDK 取自 CI 配置（P0-2）

**改法**：解析 `.github/workflows/build.yml` 的 `java-version: '(\d+)'`；编译目标另设 `Java target` 字段单独校验。

**风险**：低。若 workflow 格式变动会解析失败 → 按 P2-1a 规则报错（这是期望行为）。

### P2-1c　BUILD.md 纳入校验（P0-3）

**改法**：对 `BUILD.md:114-115` 与 `:121` 两处格式各加一个 pattern。

**风险**：低。若 BUILD.md 格式变化，校验失败——正确行为。

### P2-1d　APK 核验无条件执行（P0-4）

**改法**：
- 去掉 `if: signed == '1'`
- 未签名时：核验「release APK 确实未签名」→ 通过；若意外已签名 → 失败
- 已签名时：核验包名/版本 + 签名存在性
- `aapt2` 缺失：若本次要发布 release → **失败**

**风险**：中。需先确认 CI 环境下 `aapt2` 路径稳定（上次 run 已证明存在）。

### P2-1e　apksigner 证书核验（P1-1）

**状态**：⏸ **待用户授权**

需要现有 release APK 的证书 SHA-256 指纹。这是公开信息（不含密钥），但写入仓库需要用户确认，因为不是我能单方面决定的事。

**若用户拒绝**：退化为"核验签名存在但不比对指纹"，并在报告中如实标注这个缺口。

---

## P2-2　异常处理专项

**方法**：不按数量改，按**是否丢失信息/是否影响状态一致性**改。

**已完成的判定**（审计阶段）：`KugouSource` 8 处**全部合理，不改**。

**本轮要判定的**：

| 文件 | 处数 | 重点看什么 |
| --- | --- | --- |
| `AudioCaptureSession` | 6 | 是否丢失原始错误（已在 P1 阶段加 `lastReadError`，需复核是否覆盖全部路径） |
| `MediaSessionWatcher` | 5 | 是否在异常后仍认为链路健康（状态不一致） |
| `MusicHapticsManager` | 3 | 是否把"启动失败"当"启动成功" |
| `AboutPage` / `DebugScreen` | 各 2-3 | UI 层兜底，通常合理 |

**输出**：每个 catch 在最终报告中给出「保留 / 修改 / 待确认」三选一 + 理由。

**风险**：低。只改真正有害的。

---

## P2-3　触感可测试性：接口隔离

**目标**（任务书 D1）：把系统 API 包成接口，用 Fake 测状态机。

**设计**：

```
capture/AudioCaptureAdapter      interface { start(): Failure?; read(): Int; stop() }
capture/ProjectionAdapter        interface { getProjection(...): MediaProjection? }
output/HapticOutputAdapter       interface { play(event); cancel() }
```

**关键约束**：**不得改变真实系统 API 的使用方式**。适配器只是薄包装，真实实现里仍是原来的 `AudioRecord` / `MediaProjection` / `Vibrator` 调用。

**可测内容**（JVM 可测，无需 Android）：
- 状态机迁移（DISABLED → STARTING → CAPTURING → NO_AUDIO_DATA → ...）
- 资源释放顺序（stop 是否一定调 release）
- 错误分类映射（Failure → CaptureState）
- 切歌时分析器重置

**不可测**：真实 `AudioRecord` 行为、MediaProjection 系统弹窗——仍需真机。

**风险**：中。需保证薄包装不引入行为差异（例如不能在 adapter 里加缓冲）。

---

## P2-4　歌词核心：先补行为测试

**必须先于 P2-5**。测试对象是**现有行为**，不是理想行为。

**新建**：`app/src/test/java/.../lyric/LyricRepositoryBehaviorTest.kt`

**难点**：`LyricRepository` 是 `object` 且依赖 `allSources`（全局列表）+ `SettingsStore` + `Context`。

**方案**（按可行性排序）：
1. **优先**：测 `pickFromPools` / `searchVariants` / `scoreMerged` 这类**纯函数**——需要先把它们变成可注入的（这本身就是 P2-5 的准备工作）
2. **次选**：为 `LyricSource` 写 Fake 实现，通过 `order` 参数注入 Fake 源（需 `allSources` 可注入）
3. **若 1、2 都不可行**：如实报告"该模块因全局单例依赖无法在 JVM 测试"，不写假测试

**要覆盖的**（任务书 B2 清单，按可实现性取舍）：
- 多源并发返回 / 单源失败 / 全源失败
- 八轮阈值递降命中
- 候选排序与截断
- 占位歌词过滤
- 空数据 / 异常数据

**风险**：低（只增测试），但如果 `LyricRepository` 的单例结构导致无法注入，需先做最小改动让 `allSources` 可替换——那属于生产代码改动，要单独评估。

---

## P2-5　歌词核心：抽 `LyricResultSelector`

**只抽一个职责**，不贪多。

**为什么选 `pickFromPools`**：
- 它是纯流程（输入 pools + threshold → 输出 LyricResult?）
- 无全局依赖（只需 `LyricSource` 与已算好的 `ranked`）
- 不涉及并发
- 行为最容易用测试钉死

**接口设计**（草案）：

```kotlin
internal class LyricResultSelector(
    private val isPlaceholder: (Lyric) -> Boolean,
    private val parse: (RawLyric, String) -> Lyric,
) {
    suspend fun select(
        pools: List<SourcePool>,
        threshold: Double,
        roundNo: Int,
        attempts: MutableList<SourceAttempt>,
        onFetchFailed: () -> Unit,
    ): LyricResult?
}
```

**必须保持**：
- 遍历顺序（pools 顺序 → 每池内按分数降序）
- `markTried` 时机
- `onFetchFailed` 触发条件（网络异常、`fetched.failed`）
- 占位歌词继续试下一个候选
- 取消透传

**验证方式**：抽出前后跑同一组测试，**结果必须完全一致**。

**风险**：中。`pickFromPools` 内部有 `attempts` 累积与 `onFetchFailed` 回调，抽象边界若划错会让调用方难以使用。若抽出后调用点变复杂，**回滚**。

---

## P2-6　Android 平台测试可行性评估

**任务书要求"评估"，不是"必须做"**。

**约束**：本机无 Android SDK、无模拟器。只能通过**在 CI 里试探性配置**来验证。

**评估路径**：
1. 先确认 GitHub Actions 上 `reactivecircus/android-emulator-runner` 的可用性
2. 试跑一个最小的 instrumentation 测试（如"Service 能启动并停止"）
3. 若失败（超时、KVM 不可用、启动过慢）→ **不强行保留**，删除配置并在报告说明

**如果不可行**：明确列出必须真机验收的清单，**不写不可执行的空测试**。

**风险**：中。模拟器 runner 常因 KVM 不可用而失败，且会显著拉长 CI 时间。若试探失败要果断回滚。

---

## P2-7　可观测性增强（不是优化）

**任务书 G 阶段要求先建基准，不改算法。**

**本轮只做**：
- 把 `AudioFeatureAnalyzer.lastAnalysisCostMs` 这类已有指标在诊断页展示得更完整（已有部分）
- 增加**耗时统计**（不改变逻辑）：歌词匹配总耗时、各类解析耗时，仅在 Debug 页显示

**不做**：任何算法参数调整、FFT 优化、缓冲策略改动。

**理由**：无基准数据时优化等于猜测，违反任务书第 8 条"每项修改必须有明确问题依据"。

---

## 执行顺序与提交策略

```
1. P2-1  发布安全校验加固      → commit（脚本/CI，零产品风险）
2. P2-2  异常处理专项判定      → commit（少量生产代码）
3. P2-3  触感接口隔离          → commit（重构，需 CI 验证）
4. P2-4  歌词核心行为测试      → commit（只增测试）
5. P2-5  抽 LyricResultSelector → commit（重构，需前后行为一致）
6. P2-6  平台测试可行性        → commit 或明确回滚
7. P2-7  可观测性              → commit
8. 最终报告
```

每批提交前：`check_kotlin.py` + `check_i18n.py` + `check_version.py` + 字节体检 + CI。

---

## 关于「不做 HomeScreen 拆分」的论证

任务书 C 阶段要求拆分，我建议**本轮不做**，理由：

1. **该文件的复杂度主要来自刻意的性能优化**，不是混乱。`HomeScreen.kt:160-215` 有大量注释记录每次状态订阅的重组范围分析（例如刻意让 `lyricPosition` 不 `collectAsState`，因为每秒变 10~20 次会让整页重组）。
2. **盲拆会破坏这些优化**：把 `lyricPosition` 提升到新的子组件，很可能让它重新变成 `collectAsState`，直接退回旧 bug。
3. **UI 无自动化测试保护**：拆分后无法验证"重组次数没变差"，只能靠真机手感。
4. **任务书自身的原则**：第 2 条"不为了代码整洁而盲目重构"、第 6 条"不得擅自改变产品行为"。

**替代方案**：先做**可测性改造**（把纯计算逻辑从 Composable 里提取成可测函数），有测试后再考虑物理拆分。这需要先分析 518 行主函数里到底有多少是可提取的纯逻辑——本轮没做这个分析（时间/风险），列为下一阶段首要任务。

如果用户坚持本轮拆，我建议**只抽一个最独立的组件**（如 `EmptyHint` 或 `CornerActions`），验证流程可行后再逐步推进。