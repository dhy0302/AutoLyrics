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
---

# 附录：补充任务闭环（v1.19.70）

> 追加于 2026-12-12。本附录闭环上文第 11 节"未完成事项"清单。
> 主报告保持原文不动——它记录的是 v1.19.69 时点的真实状态。

**状态约定**（全篇严格区分）：

| 标记 | 含义 |
| --- | --- |
| ✅ 已完成 | 改动落地且下列某种验证已通过 |
| 🔵 CI 验证通过 | GitHub Actions 绿，有可查证据 |
| 🟢 模拟器验证通过 | 在 Android 模拟器上真实执行通过 |
| 🟡 已修改未验证 | 代码改了但没有可用的验证手段 |
| ⚪ 真机待验收 | 必须人工在设备上确认 |
| ⛔ 环境限制无法完成 | 有明确技术原因，附证据 |

---

## 附-1　HomeScreen 性能论证：✅ 已完成（含一处自我纠错）

**先纠正主报告 P1-3 的因果错误。** 我写过"复杂度主要来自刻意的性能优化，
盲拆会破坏这些优化"。后半句对，但**因果不成立**。

### 证据：页面级重组仅 ~0.2 次/秒，与 ticker 档位无关

`scripts/homescreen_recompose_model.py`（可重复运行）：

```
精度档             tick/s  isPlaying    caps   track   cover   index   state     合计/s
power_saving       5.0      0.008   0.004   0.004   0.004   0.167   0.008     0.20
balanced          10.0      0.008   0.004   0.004   0.004   0.167   0.008     0.20
high              20.0      0.008   0.004   0.004   0.004   0.167   0.008     0.20
```

7 处 `collectAsState` 全部来自 `MutableStateFlow`，按 `equals` 去重 →
发射次数 = 值真实变化次数。**tick 从 5/s 到 20/s，重组频率不变。**

### 真正的高频源只有一个，且已正确处理

`lyricPosition` 是 `remember { { LyricEngine.lyricPositionSample() } }` 得到的
**lambda**（`HomeScreen.kt:200`），值不进重组树。这是 v1.12.1 的正确设计。

### 本轮找到并修掉的真实问题

`SettingsStore.settings` 被订阅了**两次**：`HomeScreen.kt:213` 与
`AppleLyricList` 内部原 `:785`。第二次让**整个 451 行歌词列表子树**
在每次改设置时重组。已改为 `centered: Boolean` 参数由父层下发，**订阅数 2 → 1**。

这是本轮唯一触及生产行为的改动，改的是订阅数量，非视觉/交互/逻辑。
**⚪ 真机待验收**：改设置时歌词列表是否不再整列表重组。

### 组件可抽离性（按全局单例引用数排序）

| 组件 | 行数 | 全局引用 | 判定 |
| --- | --- | --- | --- |
| `CornerIcon` | 37 | 0 | ✅ **已抽**（验证流程可行） |
| `CornerActions` | 31 | 0 | 可抽但**不抽**（31 行单调用者，只增文件数） |
| `AppleLyricLine` | 143 | 0 | 可抽但**不抽**（12 参数，动画核心，风险>收益） |
| `EmptyHint` | 31 | **4** | ❌ 不可直接抽（耦合全局，参数化=改行为） |
| `AppleLyricList` | 451 | 1（已修） | 慎抽（持有 LazyListState 与拖拽） |

### 拆分的正确方向（本轮未做）

不是抽 UI 组件，而是**把纯计算逻辑提成可测函数**（主题解析、歌词颜色派生、
沉浸式边距）。纯函数可 JVM 单测（UI 层当前零测试），不改布局→视觉零风险。

未做的原因：需精确理解 `playerThemeMode.resolve()`、`AlbumBackdrop` 取色契约、
`inAppTextColor` 的 0 值语义，理解偏差会改视觉 → 需单独一轮 + 真机比对。

详见 `docs/HOMESCREEN_SPLIT_ASSESSMENT.md`。

### ⛔ 无法完成的测量

Compose 编译器指标（需本地 JDK）、Macrobenchmark（需真机）、手动埋点（需用户配合）。

**模型局限**：算的是"状态发射次数"，真重组次数受 Compose 智能重组影响，
**只会更少**。场景参数是假设，写在脚本 `SCENE` 字典里。

---

## 附-2　Instrumentation 可行性：✅ **可行，已跑通 8/8**

**这是本轮最重要的结果，推翻了主报告第 11 节的判断。**

### 上一轮为什么错了

我写"本机无 JDK/无 SDK 无法评估"。**真实原因不是环境**：

```
$ grep -n "testInstrumentationRunner" app/build.gradle.kts
（无输出）
```

项目**从未声明 `testInstrumentationRunner`** → 即使写了 androidTest，
`connectedDebugAndroidTest` 会被 Gradle **静默跳过**。这是评估的第一个发现。

### 三次 CI 实测（证据链）

| 尝试 | 提交 | 结果 | 原因 |
| --- | --- | --- | --- |
| #1 | `2d964aa` | run 结论 **success**，日志 `Timeout waiting for emulator to boot` | 我设了 `continue-on-error: true` → **假绿** |
| #2 | `310029d` | ❌ KVM 检查失败 | `/dev/kvm` 权限 `crw-rw---- root:kvm`，runner 用户不在 kvm 组 |
| #3 | `e75f2d8` | ❌ 模拟器启动成功、测试真的执行、断言失败 | 1 个产品缺陷 + 1 个测试假设错误 |
| #4 | `2905cd4` | 🟢 **Instrumentation 通过 8/8** | 失败转移到证书指纹闸门（预期） |

### 关键证据：JUnit XML artifact 实际内容

```xml
<testsuite tests="8" failures="0" errors="0" skipped="0">
  PASS  stopSetsEnabledFalse
  PASS  stopClearsRuntimeFields
  PASS  startWithoutProjectionDoesNotCrash
  PASS  serviceIntentTargetsDeclaredComponent
  PASS  repeatedStopDoesNotAccumulateDetail
  PASS  stopResetsStateToDisabledEvenFromError
  PASS  stopWithoutStartDoesNotThrow
  PASS  serviceActuallyAcceptsStartIntent
</testsuite>
```

CI 日志同时有 `Running tests on devices: test(AVD) - 11` 与
`68 actionable tasks: 49 executed` —— **真的在模拟器里跑，不是空跑。**

### 最终配置

| 项 | 值 | 理由 |
| --- | --- | --- |
| runner | `ubuntu-latest` | 暴露 `/dev/kvm`，比 mac/win 快 3~5 倍 |
| KVM | `usermod -aG kvm` + `chmod 666 /dev/kvm` | 实测权限 660 root:kvm |
| API | **30** | minSdk 26，但 26/27 镜像极慢；30 是"够低且够稳"折中 |
| target | `default` | 不依赖 Play 服务，启动更快 |
| boot timeout | 900s | 首次拉 image，600s 不够（实测） |
| 失败行为 | **job 变红** | 移除 `continue-on-error` |

### 覆盖任务书要求的 5 项

| 要求 | 测试 |
| --- | --- |
| Service 生命周期 | `serviceActuallyAcceptsStartIntent` |
| 重复启动和停止 | `stopWithoutStartDoesNotThrow`、`repeatedStopDoesNotAccumulateDetail` |
| 状态转换 | `stopResetsStateToDisabledEvenFromError`、`stopSetsEnabledFalse` |
| 异常退出 | `startWithoutProjectionDoesNotCrash` |
| 资源释放 | `stopClearsRuntimeFields` |

### ⚪ 仍须真机验收

- `MediaProjection` 真实授权弹窗（含用户点"取消"）
- API 34+ 的"单选应用"投影（本测试跑 API 30，**不覆盖**）
- `AudioRecord` 能否真从某播放器捕获到音频
- 各播放器 `allowAudioPlaybackCapture` 策略（Spotify 禁捕获）
- 振动马达实际输出与厂商差异

---

## 附-3　性能基准：✅ 已完成 8 项；**性能未优化，也不宣称优化**

新建 `PerformanceBaselineTest`（纯 JVM，🔵 CI 通过）：

| 基准 | 对象 | 上限 | 性质 |
| --- | --- | --- | --- |
| `benchParseLrc200Lines` | 200 行 LRC | 50ms | 防 O(n²) |
| `benchSerializeRoundTrip` | 100 行序列化 | 20ms | 缓存写入路径 |
| `benchCandidateScoring` | 500 次评分 | 200ms | 实际单曲 ~50 次 |
| `benchNormalize` | 5000 次归一化 | 100μs/次 | **最热路径**，曾因重编译正则变慢 |
| `benchSimilarity` | 2000 次 Levenshtein | 200μs/次 | — |
| `benchFftFrame` | FFT 2048 × 500 帧 | **11.6ms/帧** | **唯一硬实时约束**（86帧/秒） |
| `benchFullAnalysisFrame` | 完整链路 | 11.6ms/帧 | 解码+加窗+FFT+频段+瞬态 |
| `documentedLimitations` | 说明性 | — | 把"测不了什么"带进报告 |

方法：预热一轮 + 多轮取最快 + 上限放宽 5~10 倍（目标"别退化"而非精确卡点）。

### ⚠️ 真实陷阱

`AudioFeatureAnalyzer.analyzeAll` 用 `android.os.SystemClock`。项目已配
`unitTests.isReturnDefaultValues = true`，JVM 里返回 0 **不抛异常**——
掩盖了问题，但也意味着 `lastAnalysisCostMs` 恒为 0，**不能用来测耗时**。
已在代码注明，耗时一律由测试自己用 `System.nanoTime()` 量。

### ⛔ 无法测量的项

| 项目 | 原因 |
| --- | --- |
| 歌词冷/热缓存 | 依赖 `Context` + 真实磁盘 |
| 多源并发搜索 | 依赖真实网络，CI 不可重复 |
| 高频歌词状态更新 | 需 Compose 运行时 + 帧回调 |
| 长时间功耗 | 需真机 + 电量计 |
| 内存分配/GC | 需 profiling agent |

**没有真实数据，所以不说"性能已优化"。**

---

## 附-4　APK 签名核验：✅ 已完成，🔵 **实测证明闸门真的阻断**

### 配置（不硬编码敏感信息）

新增 secret `RELEASE_CERT_SHA256`，与既有 4 个签名 secret 同一套机制。
指纹本身是公开信息，放 secret 的理由不是保密，而是避免随 fork/PR 泄露后
被用于伪造"看似合法"的包，且不引入第二种配置方式。

### 缺失时的分档（任务书要求"不得静默跳过"）

| 触发 | `IS_RELEASE_BUILD` | 缺 secret |
| --- | --- | --- |
| push 到 `master` | `1` | **失败**，阻断发布，日志给可照做的修复指引 |
| `workflow_dispatch` | `0` | warning + 写进 job summary 明确声明未校验 |

### 🔵 实测证据

`2905cd4` 的 run：Instrumentation 通过，但 **APK 核验失败**，
报错 `正式发布缺少 RELEASE_CERT_SHA256 secret`。
**这就是任务书要的行为**——配置缺失时正式发布被阻断，而非静默放行。

### 工具缺失不再可绕过

| 情况 | 修复前 | 修复后 |
| --- | --- | --- |
| `aapt2` 缺失 | warning + `exit 0` | **失败** |
| `apksigner` 缺失且应签名 | warning 放过 | **失败** |

### 指纹的两种独立验证（互证）

| 方法 | 结果 |
| --- | --- |
| Python 解析 APK Signing Block（`0x669` v3.1） | `C4:B5:0D:2E:39:54:03:E7:6B:57:14:05:D4:E7:B6:54:7B:E3:7E:5D:9B:B0:52:5B:63:E8:EB:D5:77:2E:D6:E0` |
| CI 的 `apksigner --print-certs`（前 16 位） | `C4B50D2E395403E7…` |

**完全一致**。证书主体为 `Ding Hongyu`。不是靠猜。

### ⚪ 需要用户操作

下次 push 前配置（否则正式发布会一直被阻断，这是设计意图）：

```
名称：RELEASE_CERT_SHA256
值：  C4:B5:0D:2E:39:54:03:E7:6B:57:14:05:D4:E7:B6:54:7B:E3:7E:5D:9B:B0:52:5B:63:E8:EB:D5:77:2E:D6:E0
```

详见 `docs/APK_SIGNING_VERIFICATION.md`。

---

## 附-5　修复过程质量复盘

### 上轮 7 提交中 4 个失败（逐个根因）

| 提交 | 现象 | 根因 | 防再犯 | 本轮是否再犯 |
| --- | --- | --- | --- | --- |
| `2ca17eb` | 11 处 Unresolved `failed` | 按「函数名」批量删码，但该符号被两阶段共用 | 改按「所有调用点」判断 | 未再犯 |
| `5be9d97` | 缺 `CancellationException` import | 搬代码没带 import | 脚本核对新文件全部符号 | 未再犯 |
| `3ae01a3` | 4 处测试编译错 | **凭印象**写 import/字段名 | 写前 grep 定义位置 | 未再犯 |
| `ad93f44` | 6 处 Unresolved `LyricPerfTrace` | `str.replace()` 锚点错时**静默失败** | 替换后必须 grep 确认 | 未再犯 |

### 本轮失败（同样记录，不隐瞒）

| 提交 | 现象 | 根因 | 处理 |
| --- | --- | --- | --- |
| `310029d` | run 结论 success 但模拟器未跑 | 我设了 `continue-on-error: true` | 移除；与上轮"假绿校验器"同类错误 |
| `e75f2d8` | KVM 权限不足 | 未预判 `crw-rw---- root:kvm` | 加 `usermod` + `chmod` |
| `2905cd4` | instrumentation 断言红 | ① 产品缺陷 `outputMode` 漏重置 ② 测试假设错 `resolveService` 对未导出组件返回 null | ① 修产品 ② 改测试 |

### 流程改进

- 每批独立提交 + **立即推送验证**（6 个提交各自触发 CI），不攒改动
- 不删测试、不放宽断言、不跳过检查——所有失败都是**修因**
- 未改写已推送历史，失败提交全部保留

### 核心教训

**"让失败看起来通过的机制"是本项目反复出现的同一类错误**：

1. 上轮 4 个静默通过的技术栈校验器
2. 本轮的 `continue-on-error: true`

两者都是"加了一个东西，它看起来在工作，实际什么都没做"。

**判据：任何校验/检查，都必须有一次「故意弄坏 → 确认它变红」的实测。**

---

## 附-6　交付状态总表

| 事项 | 状态 | 证据 |
| --- | --- | --- |
| HomeScreen 重组论证 | ✅ + 🔵 模型可重跑 | `homescreen_recompose_model.py` 输出 |
| HomeScreen 重复订阅修复 | ✅ → ⚪ 真机待验收 | 订阅数 2→1 |
| HomeScreen 拆分 | ⛔ 决定不拆（有论证） | `HOMESCREEN_SPLIT_ASSESSMENT.md` |
| Instrumentation 可行性 | ✅ **可行，已跑通** | XML `tests=8 failures=0` |
| 平台测试 5 项要求 | 🟢 模拟器验证通过 | 见附-2 表 |
| 平台行为真机验证 | ⚪ 真机待验收 | MediaProjection/振动/AudioRecord |
| 性能基准 8 项 | ✅ + 🔵 CI 通过 | 见附-3 |
| 性能优化 | ⛔ **未做**（无数据时优化=猜测） | — |
| 缓存/并发/功耗基准 | ⛔ 环境限制 | 见"无法测量"表 |
| 证书指纹核验 | ✅ + 🔵 实测阻断 | `2905cd4` run 失败于该闸门 |
| 配置 `RELEASE_CERT_SHA256` | ⚪ **待用户操作** | 指纹已给出 |
| 上轮失败复盘 | ✅ | 见附-5 |
| 产品缺陷 `outputMode` | ✅ + 🟢 模拟器验证 | instrumentation 抓到 |

**测试总数：JVM 97 项 + Instrumentation 8 项 = 105 项**

---

## 附-7　本轮 Git 提交

```
2905cd4  修复：模拟器已跑通，测试抓到 1 个真实产品缺陷 + 1 个测试假设错误
e75f2d8  修复：KVM 权限（实测 /dev/kvm 存在但 runner 用户不在 kvm 组）
310029d  补充任务四：APK 证书指纹核验 + 修掉模拟器步骤的假绿
2ad4d4e  补充任务三：性能基准测试（8 项，纯 JVM）
2d964aa  补充任务二：Instrumentation 测试落地 + CI 模拟器配置
f48f5c9  补充任务一：HomeScreen 重组压力论证 + 修掉重复订阅
```

6 个提交，3 个与失败修复相关。**全部保留，不 squash**——失败记录对后来者有用。

---

## 附-8　需要人工处理

1. **配置 `RELEASE_CERT_SHA256`**（否则正式发布一直被阻断）
2. **真机验收**：
   - MediaProjection 授权弹窗 + 用户取消分支
   - 各播放器 `allowAudioPlaybackCapture` 实际策略
   - 振动马达实际输出
   - 关闭功能后确实不再振动（验证 `CancellationException` 修复）
   - 改设置时歌词列表是否不再整列表重组

---

## 附-9　下一阶段建议

1. **HomeScreen 纯逻辑提取**：先只提 `lyricColor`/`lyricDim`，写测试，真机比对颜色
2. **Instrumentation 扩展**：基础设施已通，可加 `AudioRecord` 生命周期、
   `MediaProjection` 撤销（需 API 34 镜像覆盖单选应用）
3. **采集真实性能数据**：装 v1.19.70 用几天，看调试页 `load XXXms` 再定优化点
4. **`fetchFromNetwork` 抽取**：具备条件，但风险高于上轮，需更多测试兜底
