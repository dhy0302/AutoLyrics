# AutoLyrics 工程质量审计报告

> 审计对象：`master` @ `c175f3a`（v1.19.67 / build145）
> 审计时间：2026-12-12
> 审计方式：静态代码分析 + 构建配置核对 + CI 配置核对
> **本报告不含猜测**：每条结论都标注了文件与行号，可复核。

---

## 0. 审计范围与限制

### 已核实的事实

| 项目 | 实测值 | 来源 |
| --- | --- | --- |
| 当前分支 | `master` | `git branch --show-current` |
| 工作区 | 干净（无未提交修改） | `git status --porcelain` |
| HEAD | `c175f3a` v1.19.67 build145 | `git log --oneline -1` |
| versionName / versionCode | `1.19.67` / `145` | `app/build.gradle.kts` |
| minSdk / targetSdk | `26` / `35` | 同上 |
| compileSdk | `37.1`（`release(37) { minorApiLevel = 1 }`） | 同上 |
| AGP | `9.4.1` | 根 `build.gradle.kts` |
| Kotlin | `2.4.21` | 同上（compose 插件版本即 Kotlin 版本） |
| Gradle | `9.6.0` | `gradle/wrapper/gradle-wrapper.properties` |
| Java 编译目标 | `VERSION_21` | `app/build.gradle.kts` |
| 源文件总数 | 93 个 `.kt` | 文件遍历 |
| 现有测试 | 4 个文件 / 31 个 `@Test` | `app/src/test` |
| CI 是否跑测试 | **否** | `.github/workflows/build.yml` 无任何 test 任务 |

### 本审计**无法**确认的事项（如实声明）

- **真机行为**：所有运行时结论来自代码阅读，未经设备验证。
- **编译是否通过**：本机无 JDK、无 Android SDK，无法本地编译。CI 是唯一编译验证手段。
- 因此本报告中所有"修复"在 CI 通过前都只能称为**待验证的改动**。

---

## 1. P0 级问题

### P0-1　CI 从不执行任何测试

**位置**：`.github/workflows/build.yml`（全文）

**证据**：
```
$ grep -n "testDebugUnitTest\|gradlew test" .github/workflows/build.yml
（无输出）
```

**事实**：仓库存在 31 个单元测试（4 个文件），但 CI 流水线只在编译前跑 `check_version.py` 与 `check_i18n.py` 两个文本脚本，**从未调用 Gradle 测试任务**。

**原因分析**：历史上用户明确要求"测试不进 CI"（因早期测试依赖网络、失败率高）。v1.19.61 之后新写的测试全部是纯 JVM、无网络依赖，但这条约定没有随之调整。

**影响**：任何会破坏算法正确性的修改都能顺利通过 CI 并发布。这是本次审计中**风险最高**的一项——它让其余所有测试投入归零。

**建议**：把纯逻辑测试（无网络、无 Android 运行时）纳入 CI，网络相关测试保持本地执行。这是对原约定的收窄而非推翻。

---

### P0-2　协程取消信号被吞（音乐触感歌词辅助循环）

**位置**：`app/src/main/java/org/eu/dinghongyu/autolyrics/music/haptics/MusicHapticsService.kt:139`

```kotlin
} catch (_: Throwable) {
    // 歌词引擎未就绪等情况：静默跳过，不中断循环
}
delay(120)
```

**问题**：该 `catch` 位于 `ioScope.launch { while (isActive) { ... } }` 内。`CancellationException` 是 `Throwable` 的子类，会被这里吞掉，导致：

1. `stopLyricFallback()` 里的 `lyricFallbackJob?.cancel()` 无法真正终止循环；
2. 循环继续运行到下一次 `delay(120)` 才发现已取消；
3. 最坏情况下，切歌/停止后仍有一次多余的触感输出。

**严重程度**：中（不崩溃，但资源释放不干净、可能产生幽灵振动）。

**建议**：`catch` 内先判 `CancellationException` 并重抛。项目里 `Http.kt:142`、`LyricRepository` 已有正确范例可参照。

---

### P0-3　`AudioRecord` 异常路径未区分「可恢复」与「不可恢复」

**位置**：`app/src/main/java/org/eu/dinghongyu/autolyrics/music/haptics/capture/AudioCaptureSession.kt:11-15`（类级）、`MusicHapticsService.kt` 读取循环

**问题**：
- `AudioCaptureSession.read()` 把所有 `Throwable` 折叠成 `AudioRecord.ERROR_INVALID_OPERATION`：

```kotlin
return try {
    rec.read(buffer, 0, buffer.size)
} catch (t: Throwable) {
    AudioRecord.ERROR_INVALID_OPERATION
}
```

- 上层只看返回值 `< 0` 就停止服务，**丢失了原始错误原因**（任务书要求"诊断信息应尽可能保留原始错误原因"）。

**影响**：用户看到"捕获异常"但不知道为什么；开发者无法定位。

**建议**：让 `read()` 返回一个封装了错误码与原始异常的 sealed 类型，或至少记录 `lastReadError` 供诊断页读取。

---

## 2. P1 级问题

### P1-1　README 技术栈信息严重过时

**位置**：`README.md:504-509`、`README.md:550`

| 项目 | README 声明 | 实际（`app/build.gradle.kts`） | 偏差 |
| --- | --- | --- | --- |
| Kotlin | 2.0.21 | **2.4.21** | 落后 2 个 minor |
| AGP | 8.6.1 | **9.4.1** | 落后 1 个大版本 |
| Gradle | 8.7 | **9.6.0** | 落后 1 个大版本 |
| compileSdk | 34 | **37.1** | 落后 3 个版本 |
| targetSdk | 34 | **35** | 落后 1 个版本 |
| CI JDK | 17 | **21** | 落后 1 个 LTS |

**原因**：v1.19.47 做过 compileSdk 34→37.1 的升级（代码里有注释），但 README 的技术栈表格没有同步。后续 AGP/Kotlin/Gradle 升级同样没有更新文档。

**影响**：新开发者按 README 配置环境会直接失败（AGP 9 需要 JDK 21 + Gradle 9.x）。

**建议**：从 Gradle 配置**自动读取**版本信息写入文档，或至少加校验脚本比对。

---

### P1-2　`check_version.py` 不做技术栈一致性校验

**位置**：`scripts/check_version.py`

**现状**：脚本只校验版本号（gradle / CHANGELOG / README / BUILD.md）与体积数字、targetSdk 字面量。**不校验** Kotlin / AGP / Gradle / compileSdk 是否与文档一致。

**为什么这是问题**：P1-1 的过时信息正是因为缺少自动校验而长期未被发现。人工检查在多次升级后必然失效。

**建议**：新增技术栈校验段，从 `build.gradle.kts` + `gradle-wrapper.properties` 读出实际值，与 README/BUILD.md 中声明的值比对，不一致则失败。

---

### P1-3　歌词核心链路零测试覆盖

**位置**：`app/src/test/java/org/eu/dinghongyu/autolyrics/lyric/`

**现状**：只有 2 个文件、10 个 `@Test`，且都针对**网络源解析**（`NeteaseSourceTest`、`NewSourcesTest`）。

**完全无测试的核心逻辑**：

| 模块 | 职责 | 风险 |
| --- | --- | --- |
| `CandidateMatcher` | 候选评分（0.55/0.25/0.20 权重） | **拿错歌词**的直接原因，最需回归保护 |
| `TextMatch` | 标题/歌手归一化与相似度 | 影响所有匹配 |
| `LyricParser` | LRC/LRC8/QRC/YRC/KRC 解析 | 格式兼容性 |
| `LyricDiskCache` | 磁盘缓存读写与淘汰 | 数据一致性 |
| `LyricRepository` | 多源检索与八轮递降 | 复杂时序 |

**为什么危险**：`CandidateMatcher` 的权重是"拿错歌词 vs 拿不到歌词"的唯一闸门。任何调参都无回归保护。

**建议**：优先补 `CandidateMatcher` / `TextMatch` / `LyricParser` 三个纯函数模块的测试。

---

### P1-4　`LyricRepository` 职责过多

**位置**：`app/src/main/java/org/eu/dinghongyu/autolyrics/lyric/LyricRepository.kt`（807 行、22 个函数）

**实际承担的职责**（按代码阅读）：

1. 多源并发检索（`fetchFromNetwork`）
2. 八轮分数递降比对（`SCORE_LADDER`）
3. 候选评分（已部分委托 `CandidateMatcher`）
4. 检索变体生成（`searchVariants`：繁简 + 别名）
5. 磁盘缓存读写（`LyricDiskCache` 调用）
6. 负缓存与网络失败判定
7. 序列化（`serialize` 统一写 KRC 风格）
8. 调试信息组装（`SourceAttempt`）

**已做的拆分**（v1.19.61）：`CandidateMatcher` 已抽出纯评分。这是正确方向。

**建议**：本轮**不再大拆**。理由：
- 该文件是歌词功能的心脏，一切改动都在"可能拿错歌词"的高风险区；
- 任务书要求"不允许未经论证就大规模重写"；
- 当前瓶颈是**没有测试保护**，而不是结构不清晰（KDoc 非常详尽）。

**正确顺序**：先补测试 → 有测试保护后再考虑抽 `LyricSearchCoordinator`。

---

### P1-5　`HomeScreen` 承担展示以外的逻辑

**位置**：`app/src/main/java/org/eu/dinghongyu/autolyrics/ui/screen/HomeScreen.kt`（1363 行，全项目最大）

**观察**：需要进一步确认其中有多少是可抽离的业务逻辑，还是纯粹因为 Compose 组合函数多（手势、动效、布局）。**在未逐段阅读前不应断言"逻辑过多"**。

**本轮处理**：列为待办，先不拆。理由同 P1-4——无测试保护下拆分大型 Compose 文件，收益不确定而回归风险高。

---

## 3. P2 级问题

### P2-1　`catch (Throwable)` 数量偏高

**统计**：60 处（不含注释）。

**分布**：

| 文件 | 数量 |
| --- | --- |
| `lyric/source/KugouSource.kt` | 9 |
| `util/Http.kt` | 7 |
| `music/haptics/capture/AudioCaptureSession.kt` | 6 |
| `media/MediaSessionWatcher.kt` | 5 |
| `lyric/LyricRepository.kt` | 5 |

**需要区分的情况**（不能一刀切）：

- **合理**：网络层把"查不到"当业务分支（`Http.getOrNull`），且已单独放行 `CancellationException`；
- **合理**：字节解码、`JSONObject` 解析等第三方 API 边界；
- **不合理**：协程内吞掉取消信号（见 P0-2）；
- **待确认**：`KugouSource` 的 9 处是否都在合理边界。

**结论**：数量本身不是问题，**是否区分了取消信号**才是。本轮只修真正有害的。

---

### P2-2　音乐触感的多层状态未完全对用户可区分

**位置**：`music/haptics/model/CaptureState.kt`

**现状**：定义了 9 档状态（`DISABLED` / `WAITING_PERMISSION` / `STARTING` / `CAPTURING` / `NO_AUDIO_DATA` / `CAPTURE_NOT_ALLOWED` / `PROJECTION_REVOKED` / `ERROR` / `STOPPING`），已经比"播放器不支持"这种笼统说法好得多。

**仍缺**：任务书要求的 8 个层次里，"分析失败"与"触感输出不可用"没有独立状态：
- 分析异常会走 `ERROR`，与初始化失败混在一起；
- 振动器不可用只在 `deviceCapability` 字符串里体现，不参与状态机。

**建议**：补两个字段或状态，让用户能区分"听得到但分析不出节奏"和"分析出了但马达不响应"。

---

### P2-3　依赖与版本管理散落

**位置**：根 `build.gradle.kts`、`app/build.gradle.kts`

**现状**：无 `gradle/libs.versions.toml`（version catalog），依赖版本直接写在 `app/build.gradle.kts` 里。

**影响**：版本升级需要全文搜索；无法集中审查依赖。

**建议**：**本轮不动**。引入 version catalog 需要改动所有依赖声明，属于"为了整洁而增加风险"，与任务书第 1 条原则冲突。记录为后续可选改进。

---

## 4. 已确认**不是**问题的项（避免重复排查）

以下在历史交流中被怀疑过，经本次代码核实已排除：

| 曾经的怀疑 | 核实结论 |
| --- | --- |
| `Http.kt` 吞掉取消信号 | **误报**。`postJsonOrNull` / `getOrNull` 都有独立的 `catch (e: CancellationException) { throw e }` 前置分支（`Http.kt:130-160`） |
| `LyricRepository` 吞掉取消信号 | **误报**。`fetchFromNetwork` 等三处均有 `if (t is CancellationException) throw t` |
| `LyricEngine` 吞掉取消信号 | **误报**。`catch (t: Throwable)` 末尾有 `throw t`（`LyricEngine.kt:255`） |
| 设置页图标重复 | 已在 v1.19.61 修复（新增 `ic_cat_alias` / `ic_cat_advanced`） |
| README 体积数字不一致 | 已在 v1.19.60 修复，且 `check_version.py` 已加校验 |
| `BUILD.md` 版本明示行过时 | 已在 v1.19.60 修复，且已加校验 |

---

## 5. 问题清单汇总

| 编号 | 级别 | 问题 | 是否本轮修复 |
| --- | --- | --- | --- |
| P0-1 | P0 | CI 从不执行测试 | ✅ 计划修复 |
| P0-2 | P0 | 歌词辅助循环吞取消信号 | ✅ 计划修复 |
| P0-3 | P0 | `AudioRecord` 错误原因丢失 | ✅ 计划修复 |
| P1-1 | P1 | README 技术栈过时 | ✅ 计划修复 |
| P1-2 | P1 | 缺技术栈一致性校验 | ✅ 计划修复 |
| P1-3 | P1 | 歌词核心零测试 | ✅ 计划补测试 |
| P1-4 | P1 | `LyricRepository` 职责多 | ⚠️ 本轮只补测试，不拆分 |
| P1-5 | P1 | `HomeScreen` 1363 行 | ⚠️ 本轮不拆，理由见正文 |
| P2-1 | P2 | `catch(Throwable)` 60 处 | ⚠️ 只修有害的 |
| P2-2 | P2 | 触感状态层次不全 | ✅ 计划补 |
| P2-3 | P2 | 无 version catalog | ❌ 本轮不做（风险 > 收益） |

---

## 6. 对任务书中"拆分"要求的差异化处理说明

任务书要求拆分 `LyricRepository` 和 `HomeScreen`。本次审计的结论是**这两项应当延后**，理由如下：

1. **任务书自身的原则优先级**：第 1 条"优先保证现有功能稳定"、第 2 条"不允许未经论证就大规模重写"。在零测试覆盖的情况下拆分 807 行的歌词心脏，正是"未经论证的大规模重写"。
2. **瓶颈判断**：`LyricRepository` 的问题不是"看不懂"（KDoc 密度极高，每个决策都有原因记录），而是"改坏了没人发现"。补测试的收益远高于拆分。
3. **可逆性**：补测试不改变行为，可逆；拆分改变调用结构，不可逆。

因此本轮采取**"先建立安全网，再谈结构"**的顺序。这符合任务书最终评价标准中"有足够的自动化测试保护现有能力"这一条。

若需要，可在测试覆盖建立后单独立项拆分，那时风险可控。