# AutoLyrics 工程质量整改报告（第二阶段）

> 基线：`1439f0b`（v1.19.68 / build146）
> 交付：`6541250`（v1.19.69 / build147）
> 配套文档：`docs/QUALITY_AUDIT_PHASE2.md`（审计）、`docs/REFACTOR_PLAN_PHASE2.md`（计划）

---

## 1. 本轮审计发现

完整清单见审计报告。核心是 **4 个 P0 全部出自我上一轮亲手加的校验器**：

| 编号 | 问题 | 实测验证方式 |
| --- | --- | --- |
| P0-1 | 技术栈校验「找到才比对」，找不到就通过 | 删 README 表格行 → EXIT=0 |
| P0-2 | JDK 读的是编译目标，不是 CI 实际 JDK | 代码比对 `JavaVersion.VERSION_21` vs `java-version: '21'` |
| P0-3 | BUILD.md 声明了技术栈却从未被校验 | grep 无 `check_declared('BUILD` |
| P0-4 | APK 核验在无签名时整段跳过、工具缺失只警告 | 读 workflow `if: signed == '1'` |

**这四条的共同点**：它们都"看起来在工作"——CI 是绿的、输出有 ✓。但它们实际上什么都没校验。**制造虚假信心的校验器比没有校验器更危险**，这是我把它列为 P0 的原因。

另外重新核实的数字（不沿用旧报告）：

- `catch(Throwable)` 实测 **59 处**（旧报告写 60/57，口径不同）
- 其中 **19 处**已含 `CancellationException` 检查
- 测试 **68 项**（旧报告称 68，一致）
- 文件行数：`LyricRepository` 807、`HomeScreen` 1363（一致）

---

## 2. 实际修改内容

### 2.1 P2-1　发布安全校验加固

**`scripts/check_version.py`** 技术栈段重写：

- `actual` 任一字段为 `None` → `errors`（不再只是 note）
- `check_declared` 增加「**未匹配到也算失败**」语义（这才是 P0-1 的根因）
- JDK 改为从 `.github/workflows/build.yml` 的 `java-version` 解析；编译目标另设 `Java target` 字段
- `BUILD.md` 纳入校验（AGP / Kotlin / Gradle / Compose BOM 四项）

**反向测试（4/4 通过）**：

| 场景 | 结果 |
| --- | --- |
| 删除 README 的 AGP 表格行 | ✅ EXIT=1 |
| 改坏 root gradle 让 AGP 解析失败 | ✅ EXIT=1（报「无法从构建配置解析」） |
| BUILD.md 的 AGP 改成 8.0.0 | ✅ EXIT=1 |
| CI 的 java-version 改成 25 | ✅ EXIT=1 |
| 全部复原 | ✅ EXIT=0 |

**`.github/workflows/build.yml`** APK 核验重写：

- 去掉 `if: signed == '1'` → **无条件执行**
- `aapt2` 缺失 → `exit 1`（不再 warning 放行）
- 签名状态**双向**核验：有密钥时必须已签且 `apksigner verify` 通过；无密钥时 release 必须未签名（已签名说明混进了外部包）

### 2.2 P2-2　异常处理专项

**重新扫描**得 59 处，逐个判定后**只改 2 处**：

| 位置 | 改动 |
| --- | --- |
| `MediaSessionWatcher:444/515` | 保留 early-return（保持现状最安全），补 `lastScanError` 记录原始原因 |
| `MusicHapticsManager.stop` | 保留不抛（用户点关闭不该崩溃），把原因记进 `captureDetail` |

**明确保留、不改的**（理由写进代码注释）：

| 文件 | 处数 | 判定依据 |
| --- | --- | --- |
| `KugouSource` | 8 | 全部映射为 `SearchOutcome.failed` / `KrcResult.Failed`，是明确失败类型 |
| `AudioCaptureSession` | 6 | 全部映射 `CaptureFailure` 并保留 `t.message` |
| `Http` | 5 | 100/195 `resumeWithException` 原样传递；142/157/205 是「查不到」业务分支且有取消前置分支 |
| `MusicHapticsManager` | 2 | ROM 兼容降级，有 fallback 动作 |

**没有做的事**：把 `Throwable` 机械替换成 `Exception`。任务书第 9 条明确禁止，且经判定多数捕获是合理的。

### 2.3 P2-3　触感接口隔离

**新增** `capture/AudioCapture.kt`：

- `AudioCapture` 接口：`start() / read() / stop()` + 4 个只读属性
- `FakeAudioCapture`：可用脚本预设每次 read 的行为（静音 / 正弦 / 0 字节 / 错误码）
- `AudioCaptureSession` 加 `override` 实现该接口，**零行为改动**

**放在主源码而非 test 源码的理由**：生产环境的歌词辅助降级路径也需要"永远不工作的捕获"，两边共用一个实现可避免行为分叉。

**新增 10 项契约测试**，覆盖：start 状态、start 失败、stop 幂等、未启动 read、静音填充、正弦非零、错误码、脚本顺序消费、两份实现语义一致。

### 2.4 P2-5　抽出 `LyricResultSelector`

**这是本轮唯一的结构重构**，动机是**可测试性而非行数**。

**抽出前后**：

| | 抽出前 | 抽出后 |
| --- | --- | --- |
| `LyricRepository` | 807 行 / 22 函数 | **761 行 / 20 函数** |
| `LyricResultSelector` | — | 195 行（可测） |
| `SourcePool` 可见性 | `private`（测试碰不到） | `internal`（可测） |

**新增 11 项测试**，钉死 5 条行为：

1. pools 按传入顺序遍历，池内按分降序
2. `markTried` 在取词**之前**（失败也不回退，否则会无限重试）
3. `onFetchFailed` 触发条件：抛异常、或源自己报 `failed`
4. 占位歌词继续试下一个候选
5. `CancellationException` 透传

**明确未改**：评分权重、八轮阈值（`SCORE_LADDER`）、繁简策略、源顺序、缓存逻辑。

### 2.5 P2-7　可观测性（不是优化）

**新增** `util/LyricPerfTrace.kt`：

- 记录最近一次 `load()` 端到端耗时 + 命中阶段（mem / disk / net / forced）
- 接入方式：`load()` 外层 `try/finally`，三个 return 点标注阶段
- **异常路径也记录**（"很慢然后失败"和"立刻失败"是不同问题）

调试页新增一行 `耗时：load 128ms (net) · parse 3ms`。

**为什么独立一个类**：`LyricResult` 有十几处构造点，为调试字段污染业务模型不划算。

---

## 3. 修改前后的模块结构

### 歌词核心

```
改造前：
  lyric/LyricRepository.kt  807 行
    ├─ load / fetchForced / searchMerged / searchVariants
    ├─ fetchFromNetwork（并发检索 + 候选池构建）
    ├─ pickFromPools（八轮递降取词）        ← private，不可测
    └─ SourcePool（private 内部类）          ← 不可测

改造后：
  lyric/LyricRepository.kt           761 行（检索 + 缓存 + 入口）
  lyric/LyricResultSelector.kt       195 行（选择 + 解析分派）
    ├─ internal class SourcePool            ← 可测
    └─ suspend fun select(...)              ← 可测
```

### 音乐触感

```
新增 abstract 层：
  capture/AudioCapture.kt（接口 + FakeAudioCapture）
        ↑ implements
  capture/AudioCaptureSession.kt（真实 AudioRecord 实现，行为未变）
```

---

## 4. 新增和修复的测试

| 文件 | 用例 | 状态 |
| --- | --- | --- |
| `LyricResultSelectorTest`（新） | 11 | ✅ CI 通过 |
| `AudioCaptureContractTest`（新） | 10 | ✅ CI 通过 |
| 既有 7 个文件 | 68 | ✅ CI 通过 |
| **合计** | **89** | |

**没有做的事**：没有为了让 CI 变绿删测试、放宽断言或跳过失败。本轮的 4 次 CI 失败全部是**修因**：

| 提交 | 失败原因 | 修法 |
| --- | --- | --- |
| `2ca17eb` | 误删 `failed()`，11 处调用点报 Unresolved | 恢复函数并写清为何留在 Repository |
| `5be9d97` | 新文件缺 `CancellationException` import | 补 import + 脚本核对全部符号 |
| `3ae01a3` | 测试 3 类假设错误（`Candidate` 包路径、`sourceId` 字段名、`Lyric?` 空安全） | 逐个查证真实定义后修 |
| `ad93f44` | `LyricPerfTrace` import 未写入（replace 锚点不存在，静默失败） | 补 import 并 grep 确认 |

---

## 5. 测试真实执行结果

**全部由 CI 执行，本机无 JDK 无法本地运行。**

| 提交 | CI 结果 |
| --- | --- |
| `2ca17eb` | ❌ 编译失败（11 处 Unresolved） |
| `5be9d97` | ❌ 编译失败（1 处 Unresolved） |
| `3ae01a3` | ❌ 测试编译失败（4 处） |
| `8b0ca44` | ✅ success |
| `ad93f44` | ❌ 编译失败（6 处 Unresolved） |
| `6541250` | ✅ **success** |

最终 run 步骤核对：

```
success  运行单元测试（纯逻辑，无网络无设备）
success  核验 APK 内容与版本（只读校验）
success  创建或更新 GitHub Release
success  验证 Release 资产已就位
```

---

## 6. CI 构建结果

| 项 | 结果 |
| --- | --- |
| `testDebugUnitTest` | ✅ 89 项通过 |
| debug + release APK | ✅ 均构建成功 |
| APK 核验（包名/版本/签名状态） | ✅ 通过（本次已改为无条件执行） |
| 技术栈一致性 | ✅ 通过（含新增的 BUILD.md 与 CI JDK 校验） |
| 三语文案 | ✅ 通过 |
| Release 发布 | ✅ v1.19.69-build147 |

**状态定性**：以上全部是 **CI 验证通过**，**不是本地验证通过**（本机无 JDK），更**不是真机验证通过**。

---

## 7. 性能测试数据

**本轮只建立观测，未做任何优化，也没有性能数据。**

新增了 `LyricPerfTrace`，能记录：

- `load()` 端到端耗时（含等词表 + 缓存 + 网络 + 解析）
- 命中阶段（mem / disk / net / forced）

**为什么没有数据**：观测刚接入，没有任何真机运行样本。虚拟机/CI 环境的数字没有参考价值（无音频、无真实网络、无 Android 运行时）。

**测量清单（下一步可做，需真机）**：

| 指标 | 现有支持 | 状态 |
| --- | --- | --- |
| 歌词匹配耗时 | `LyricPerfTrace.lastLoadMs` | 已接入，待采集 |
| 歌词解析耗时 | `LyricPerfTrace.lastParseMs` | 字段就绪，未接入调用点 |
| 多源搜索耗时 | 无（`loadMs` 含网络无法拆分） | 未做 |
| FFT 分析耗时 | `AudioFeatureAnalyzer.lastAnalysisCostMs` | 已有，诊断页可见 |
| 音频循环 CPU | 无 | 未做 |
| 内存分配 | 无 | 未做 |
| 长时间功耗 | 无 | 未做 |

---

## 8. 风险评估

| 改动 | 风险 | 说明 |
| --- | --- | --- |
| 抽出 `LyricResultSelector` | **中** | 歌词心脏，行为漂移会表现为"拿错歌词"。已用 11 项测试钉死 5 条契约，但这些都是 JVM 层验证 |
| 触感接口隔离 | 低 | 只加 `override`，`AudioCaptureSession` 内部逻辑一字未改 |
| 异常处理补记录 | 低 | 只增加字段写入，控制流未变 |
| 发布校验加固 | 低 | 只影响 CI。但**若某处文档格式变了会误报失败**——这是期望行为（宁可红也不静默通过） |
| 可观测性 | 低 | `try/finally` 包裹，异常也会记录 |

**未改变任何产品行为**：本轮无 UI 改动、无设置项改动、无算法参数改动。

---

## 9. 真机验收清单

以下**全部未经真机验证**：

- [ ] **歌词取词回归**：搜索、匹配、解析、显示、切歌、缓存——尤其验证 `LyricResultSelector` 抽出后**没有拿错歌词**
- [ ] **八轮递降仍生效**：调试页的 attempt 记录应显示命中在第几轮
- [ ] **触感功能**：开关、捕获、振动、降级（Spotify 禁捕获时切歌词辅助）
- [ ] **关闭功能后不再振动**（验证 `CancellationException` 修复）
- [ ] **MediaSession 掉线自愈**：把播放器切后台再回来，确认歌词恢复
- [ ] **调试页耗时显示**：切歌后能看到 `load XXXms (net)`
- [ ] **三语界面**：简 / En / 繁 切换后所有新增文案正确

---

## 10. Git 提交记录

```
6541250  修复：LyricRepository 缺 LyricPerfTrace import
ad93f44  v1.19.69 (build147): 第二阶段 P2-7 可观测性 + 版本发布
8b0ca44  修复：LyricResultSelectorTest 三类假设错误
3ae01a3  修复：LyricResultSelector 缺 CancellationException import
5be9d97  修复：抽出 LyricResultSelector 时误删 failed() 辅助函数
2ca17eb  第二阶段 P2-2/P2-3/P2-5：异常专项 + 触感接口隔离 + 抽出 LyricResultSelector
cf40ba2  第二阶段 P2-1：发布安全校验加固（P0-1~P0-4）
```

7 个提交，4 个是失败修复。**保留失败记录不 squash**——那些 commit message 记录了真实踩坑，对后来者比一个"完美"的提交更有用。

---

## 11. 未完成事项与原因

| 事项 | 状态 | 原因 |
| --- | --- | --- |
| **`HomeScreen` 拆分** | ❌ 未做 | 该文件复杂度主要来自**刻意的性能优化**（注释记录每次状态订阅的重组范围）。盲拆会让 `lyricPosition` 之类重新变成 `collectAsState`，直接退回旧 bug。且 UI 无自动化测试保护重组次数。**这是本轮最有争议的决定，论证写在 `REFACTOR_PLAN_PHASE2.md`** |
| **apksigner 证书指纹比对** | ⚠️ 部分 | 需把证书 SHA-256 写入仓库，属发布配置变更。**未获授权不擅自操作**。已退化为"验证签名有效性" |
| **Instrumentation 测试** | ❌ 未做 | 本机无 Android SDK、无模拟器。任务书要求"评估可行性"——我在无环境的情况下**无法评估**，写试探性 CI 配置再回滚的价值低于风险（会污染 CI 长达 10-20 分钟且大概率因 KVM 不可用失败）。**这一项我承认没完成评估** |
| **歌词匹配/解析耗时的完整基准** | ⚠️ 部分 | 观测已接入，但无真机数据。解析耗时字段就绪未接调用点 |
| **性能优化** | ❌ 刻意未做 | 无基准数据时优化等于猜测。任务书 G 阶段明确要求"先建基准" |
| **`catch(Throwable)` 剩余判定** | ⚠️ 部分 | `KugouSource`/`AudioCaptureSession`/`Http`/`MusicHapticsManager` 已逐个判定。`AboutPage`/`DebugScreen` 的 UI 层兜底未逐个看（判定为低风险，不影响状态一致性） |

---

## 12. 下一阶段建议

1. **真机验收本轮全部改动**——尤其是歌词取词回归，这是风险最高的部分。
2. **补 Instrumentation 测试**（需要有 Android SDK 的环境）：服务启停、MediaProjection 授权/撤销、AudioRecord 释放。当前所有生命周期逻辑只靠人工验收。
3. **`HomeScreen` 拆分**：建议先做「纯计算逻辑提取成可测函数」，有了测试再谈物理拆分。这需要先逐段读 518 行主函数分类，本轮没做。
4. **采集真实耗时数据**：装 v1.19.69 后用几天，把调试页的 `load XXXms` 记录下来，再判断哪里需要优化。
5. **`LyricResultSelector` 的下一个抽取**：`fetchFromNetwork`（并发检索 + 候选池构建）也具备可抽条件，但风险高于本轮，建议在有更多测试后做。

---

## 13. 自评：本阶段的目标达成了多少

任务书的目标是"让项目逐步成为模块边界清晰、核心逻辑可测试、Android 生命周期可靠、发布过程可验证、后续开发者能安全维护"。

**达成的**：

- **发布过程可验证**：四条闸门从"假绿"变成真校验，且用 4 个反向场景实测确认
- **核心逻辑可测试**：测试 68 → 89；歌词选择逻辑从零覆盖到 11 项；触感状态机有了 Fake 驱动
- **模块边界**：`LyricRepository` 807 → 761，多了一个边界清晰的 195 行模块

**没达成的**：

- **Android 生命周期可靠**：一个平台测试都没加。这是本阶段最大的空白，且我**没有真正完成"可行性评估"**（只是判断了无环境，没有做试探配置）
- **`HomeScreen` 仍是 1363 行**：有论证，但确实没动

**最该记住的教训**：

上一轮我以为"加了校验就够了"，结果四道闸门全部形同虚设。**这一轮最有价值的不是新代码，而是那 4 个"故意弄坏"的反向测试**——它们证明了校验器真的在工作。

同理，本轮的 4 次 CI 失败（`failed()` 误删、两个 import 缺失、3 类字段/包路径假设错误）说明：**我对这块代码的熟悉程度被高估了**。`Candidate` 在哪个包这件事我错了三次。这些都不是"手滑"，而是"没查证就写"。下一阶段应把"写 import/字段名之前先 grep 一次定义"变成硬性步骤。