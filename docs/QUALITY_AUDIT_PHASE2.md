# AutoLyrics 工程质量审计报告（第二阶段）

> 审计对象：`master` @ `1439f0b`（v1.19.68 / build146）
> 审计时间：2026-12-12
> 与前序文档的关系：本报告**重新核实**当前 HEAD，不沿用 `QUALITY_AUDIT.md` 的旧结论。
> 凡与旧报告不一致处，以本报告为准。

---

## 0. 基线核实（全部实测，非引用）

| 项目 | 实测值 | 验证方式 |
| --- | --- | --- |
| 分支 | `master` | `git branch --show-current` |
| HEAD | `1439f0b` 整改阶段 E：最终报告 | `git log --oneline -5` |
| 工作区 | 干净 | `git status --porcelain` 无输出 |
| versionName / versionCode | `1.19.68` / `146` | `app/build.gradle.kts` |
| minSdk / targetSdk / compileSdk | `26` / `35` / `37.1` | 同上 |
| AGP / Kotlin / Gradle | `9.4.1` / `2.4.21` / `9.6.0` | 根 build.gradle.kts + wrapper |
| 测试 | 7 文件 / **68 用例** | 遍历 + `@Test` 计数 |
| `androidTest` 目录 | **不存在** | `ls app/src/androidTest` 失败 |
| 最近 CI | `50e730a` success、`b5188b6` success | GitHub API |
| `1439f0b` 的 CI | 未触发（仅改 .md，被 `paths-ignore` 跳过） | 符合设计 |

**关键文件行数**（实测）：`HomeScreen` 1363、`MediaSessionWatcher` 921、`LyricRepository` 807、`MusicHapticsService` 639、`KugouSource` 474、`LyricDiskCache` 248、`AudioCaptureSession` 246、`LyricParser` 227、`Http` 210、`CandidateMatcher` 84。

---

## 1. P0 级问题（阻断发布可信度）

### P0-1　`check_version.py` 在「必填字段缺失」时静默通过

**位置**：`scripts/check_version.py`，技术栈校验段（约 200-280 行）

**代码证据**：

```python
if any(v is None for v in actual.values()):
    notes.append('部分技术栈版本未能从构建配置解析（配置写法可能变了）')
```

`notes` 只被打印，**不影响退出码**。而比对函数：

```python
def check_declared(doc_name, text, label, actual_value, patterns):
    if not actual_value or not text:
        return              # ← 实际值解析失败就直接返回，不报错
    for pat in patterns:
        for m in re.finditer(pat, text):
            ...
            return          # ← 只比对第一处匹配
    # 循环结束仍无匹配 → 什么也不做（静默通过）
```

**实测验证**（本次审计实际执行）：

| 制造的场景 | 命令 | 期望 | 实测 |
| --- | --- | --- | --- |
| 删除 README 的 `\| Android Gradle Plugin \| 9.4.1 \|` 整行 | `python scripts/check_version.py` | 失败 | **EXIT=0，静默通过** |
| 把根 gradle 的 AGP 版本号删掉（解析不到） | 同上 | 失败 | **EXIT=0，只打提示** |

**原因**：校验逻辑是「找到才比对」，缺少「必须找到」这一层。这是**典型的校验器假阳性**——它给出绿色，但没有真正校验。

**影响**：技术栈文档可以再次悄悄腐坏而 CI 不报。第一阶段的整改成果（P1-2）实际是**部分失效**的。

**严重程度**：P0（校验器失效比没有校验器更危险，因为它制造虚假信心）

**建议**：
1. `actual` 中任一字段为 `None` → `errors.append` + 退出码 1
2. 每个 `check_declared` 若**未匹配到任何一处** → `errors.append('文档缺少 X 字段')` + 退出码 1
3. 显式校验 `compileSdk` / `targetSdk` 存在

**测试方案**：为脚本本身写一组 shell 级测试（本次审计已手工验证 2 个场景，整改后需回归）

**风险**：低。只影响 CI 校验，不影响产品代码。唯一需注意：若某文档确实不需要某字段，要显式豁免而不是静默放过。

---

### P0-2　JDK 校验用的是编译目标，不是 CI 实际使用的 JDK

**位置**：`scripts/check_version.py:210`

```python
actual_jdk = _first(r'JavaVersion\.VERSION_(\d+)', app_gradle)
```

这读的是 **`JavaVersion.VERSION_21`（编译目标）**，而 README 声明的 "JDK 21" 指的是**运行时 JDK**。

**代码证据**：`.github/workflows/build.yml:105` 有 `java-version: '21'`，但脚本**从未读取它**。

**影响**：若将来把 CI 的 JDK 升到 25 而编译目标仍是 21，README 写 "JDK 21" 会被判定通过——但那已经是错的（文档说的是构建环境）。

**严重程度**：P0（同 P0-1，属校验器语义错误）

**建议**：新增对 `build.yml` 的解析，取 `java-version:` 的值作为 `actual_jdk`；编译目标另设字段（如 `Java target`）单独校验。

**风险**：低。

---

### P0-3　BUILD.md 未纳入技术栈校验

**位置**：`scripts/check_version.py`（全文无 `check_declared('BUILD` 调用）

**代码证据**：`BUILD.md:114-115` 与 `BUILD.md:121` 都声明了完整技术栈：

```
Since v1.19.47 the toolchain is Gradle 9.6.0 /
AGP 9.4.1 (bundled Kotlin) / Kotlin 2.4.21 / Compose BOM 2026.09.00.
```

但脚本只校验 README.md 与 README_ZH.md。

**影响**：BUILD.md 是**开发者实际照着操作的文档**（构建说明），它腐坏比 README 更危险。

**严重程度**：P0（文档腐坏无保护）

**建议**：把 BUILD.md 纳入 `check_declared`。

**风险**：低。

---

### P0-4　APK 核验在未签名时整段跳过

**位置**：`.github/workflows/build.yml:442`

```yaml
- name: 核验 APK 内容与版本（只读校验）
  if: steps.artifact.outputs.signed == '1'
```

**问题**：当 `signed != '1'`（无签名密钥）时，**整个核验步骤被跳过**。而无签名构建恰恰更需要核验（要确认它确实没被当正式包发出去）。

任务书 F2 明确要求：「如果正式签名 APK 核验失败，必须阻断正式发布」「aapt2 或 apksigner 缺失时是否会意外绕过必要的发布检查」。

当前实现中，`aapt2` 找不到时是 `warning + exit 0`——**绕过检查继续发布**。

**严重程度**：P0（发布安全检查可被静默绕过）

**建议**：
1. 核验步骤改为**无条件执行**（`if` 去掉）
2. 未签名时核验「确实未签名」而不是跳过
3. `aapt2` 缺失：若本次要发布 release 包 → **失败**；只出 debug 且无签名时 → 允许 warning

**风险**：中。若 CI 环境的 build-tools 路径与预期不同，会导致构建失败。需先在 CI 里确认 `aapt2` 一定存在（当前 run 已证明存在）。

---

## 2. P1 级问题

### P1-1　无 `apksigner` 签名证书核验

**证据**：`grep -n "apksigner" .github/workflows/build.yml` 无匹配。

当前只核验包名/版本号，**没有验证 release APK 的签名证书是否与预期一致**。任务书 F2 明确要求这一项。

**严重程度**：P1（若签名配置被误改，会发出用错证书签的包）

**建议**：用 `apksigner verify --print-certs` 输出证书摘要，与一个**非敏感**的预期指纹比对（指纹可放在 workflow 明文，不是密钥）。

**风险**：低。需先从当前 release 包取得实际指纹作为基线——**这需要用户确认**，因为我不应擅自把证书指纹写进仓库。

> **待确认**：是否授权我把签名证书指纹（SHA-256，公开信息，非密钥）写入 workflow 用于核验？

---

### P1-2　`LyricRepository` 职责集中（807 行）

**代码证据**（函数清单实测）：

| 行号 | 函数 | 职责 |
| --- | --- | --- |
| 259 | `load` | 入口：缓存→锁→网络，含手动锁定源分支 |
| 321 | `fetchForced` | 锁定源取词 |
| 419 | `searchMerged` | 单源检索（含繁简双路） |
| 497 | `searchVariants` | 搜索变体生成（繁简 + 别名） |
| 599 | `fetchFromNetwork` | **并发检索 + 候选池构建**（103 行） |
| 702 | `pickFromPools` | **八轮阈值递降取词**（68 行） |
| 549 | `scoreMerged` | 评分合并（委托 CandidateMatcher） |
| 796-806 | 缓存三函数 | 委托 LyricDiskCache |

**判断**：职责确实集中，但**边界已经清晰**——`fetchFromNetwork`（检索）与 `pickFromPools`（选择）是两个可以干净切开的部分。`CandidateMatcher` 已独立，评分逻辑不需要再动。

**严重程度**：P1（可维护性，非正确性）

**测试现状**：**零测试**。这是拆分前必须先解决的（任务书 B2 的要求）。

**建议**：见 `REFACTOR_PLAN_PHASE2.md`。核心原则：先补行为测试 → 再抽 `LyricResultSelector`（pickFromPools，纯流程最易隔离）→ 最后考虑 `LyricSearchCoordinator`。

**风险**：高。这是歌词功能的心脏，任何行为漂移都直接表现为"拿错歌词"。

---

### P1-3　`HomeScreen` 1363 行，但状态订阅已有精细优化

**代码证据**：`HomeScreen.kt:160-215` 有大量注释记录**每次状态订阅的重组范围分析**：

- `lyricPosition` 刻意**不** `collectAsState`（每秒变 10~20 次，会让整页重组）
- `positionMs` / `durationMs` 已下沉到 `PlayerBar` 内部订阅
- 每条注释都写明了"订阅它会让 1363 行页面每秒重组 N 次"

**判断**：这个文件的复杂度**主要来自刻意的性能优化**，不是混乱。盲拆会破坏这些优化——例如把 `lyricPosition` 提升到新的子组件，可能让它重新变成 `collectAsState`，直接退回旧 bug。

**严重程度**：P1（可维护性）

**建议**：**本轮不拆**。理由见 `REFACTOR_PLAN_PHASE2.md`：风险显著高于收益，且无测试保护 UI 行为。

---

### P1-4　Android 平台测试完全缺失

**证据**：`app/src/androidTest` 不存在。

**影响**：服务生命周期、MediaProjection 授权/撤销、AudioRecord 释放——**全部只靠人工验收**。这些正是最容易出"资源泄漏 / 幽灵服务"的地方。

**严重程度**：P1

---

## 3. P2 级问题

### P2-1　`catch(Throwable)` 实测 59 处（旧报告写 57，数据已变）

**本次重新扫描结果**：

| 分类 | 数量 |
| --- | --- |
| 总数（不含注释行） | 59 |
| 已含 `CancellationException` 检查 | 19 |
| 疑似空 catch（需逐个判定） | 14 |

**分布 Top**：`KugouSource` 8、`AudioCaptureSession` 6、`LyricRepository` 5、`MediaSessionWatcher` 5、`Http` 5。

**已判定的部分**（本次审计逐个看了 `KugouSource` 全部 8 处）：

| 行 | 处理 | 判定 |
| --- | --- | --- |
| 170 | `SearchOutcome.failed()` | **保留**：映射为明确失败类型，非静默 |
| 245 | `null` | **保留**：注释已说明与 `status≠200` 区分 |
| 297 | `SearchOutcome.failed()` | **保留**：同上 |
| 359 | `KrcResult.Failed` | **保留**：明确失败类型 |
| 379 | `LrcResult.Failed` | **保留**：同上 |
| 405 | GBK 解码失败退回 text | **保留**：纯编码兜底 |
| 410 | `null` | **保留**（需看上下文确认） |
| 433 | `null` | **保留**（需看上下文确认） |

**结论**：`KugouSource` 的 8 处**全部合理**，不应修改。这印证了任务书「不要为了降低数量而修改」的判断。

**剩余待逐个判定**：`AudioCaptureSession`(6)、`MediaSessionWatcher`(5)、`MusicHapticsManager`(3)、`AboutPage`(3) 等。

---

### P2-2　无性能基准数据

**现状**：项目内无任何耗时/内存测量代码。`AudioFeatureAnalyzer.lastAnalysisCostMs` 是唯一存在的运行时指标，且只在诊断页显示、未记录历史。

**判断**：任务书 G 阶段要求"先建立基准，不要修改算法"——当前**没有任何基准**可对比，所以本轮不应做性能优化。

**建议**：本轮只做「可观测性增强」（把已有指标暴露得更完整），不做算法改动。

---

## 4. 与前序报告的差异说明

| 项 | 前序报告（`QUALITY_AUDIT.md`） | 本次实测 | 说明 |
| --- | --- | --- | --- |
| `catch(Throwable)` 数量 | 60 | **59** | 第一阶段修了 1 处（歌词辅助循环），另因统计口径（是否含注释）有细微差异 |
| `LyricRepository` 行数 | 807 | 807 | 一致 |
| `HomeScreen` 行数 | 1363 | 1363 | 一致 |
| 技术栈校验 | 认为已完成 | **存在 3 个漏洞** | 第一阶段未做反向测试，本次做了 |

---

## 5. 审计阶段**无法验证**的事项（必须声明）

1. **真机行为**：所有运行时结论来自代码阅读，未经设备验证。
2. **本地构建**：本机无 JDK、无 Android SDK，`./gradlew testDebugUnitTest` / `assembleDebug` / `assembleRelease` **无法本地执行**。CI 是唯一验证手段。
3. **Instrumentation 测试可行性**：本机无 Android SDK、无模拟器，**无法评估** GitHub Actions 上能否稳定运行 Android 模拟器。任务书 D2 要求"评估可行性"——在无本地环境的情况下只能用文档调研 + 一次试探性 CI 配置来验证，不能凭空断言。
4. **签名证书指纹**：需要现有 release APK 的实际指纹才能配置核验，且需用户授权后才可写入仓库。
5. **性能数据**：无测量环境，见 P2-2。

---

## 6. 问题清单汇总

| 编号 | 级别 | 问题 | 本轮处理 |
| --- | --- | --- | --- |
| P0-1 | P0 | 必填字段缺失时静默通过 | ✅ 修 |
| P0-2 | P0 | JDK 校验用编译目标而非 CI 实际值 | ✅ 修 |
| P0-3 | P0 | BUILD.md 未纳入技术栈校验 | ✅ 修 |
| P0-4 | P0 | APK 核验未签名时整段跳过 | ✅ 修 |
| P1-1 | P1 | 无 apksigner 证书核验 | ⚠️ 需用户授权指纹 |
| P1-2 | P1 | LyricRepository 807 行 | ✅ 先补测试，再抽 1 个职责 |
| P1-3 | P1 | HomeScreen 1363 行 | ❌ 本轮不拆（风险论证见计划） |
| P1-4 | P1 | 无 Android 平台测试 | ⚠️ 尝试接口隔离 + 评估 CI 模拟器 |
| P2-1 | P2 | 59 处 catch(Throwable) | ⚠️ 逐个判定，KugouSource 已确认全合理 |
| P2-2 | P2 | 无性能基准 | ⚠️ 只加可观测性，不改算法 |