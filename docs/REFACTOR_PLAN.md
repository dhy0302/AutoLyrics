# AutoLyrics 整改计划

> 依据：`docs/QUALITY_AUDIT.md`（审计对象 `c175f3a` / v1.19.67）
> 原则：先建安全网，再动结构；每批独立可回滚。

---

## 分批总览

| 批次 | 主题 | 风险 | 可回滚 |
| --- | --- | --- | --- |
| B1 | 异常处理规范化 | 低 | ✅ |
| B2 | 测试体系（含接入 CI） | 低（只增不改） | ✅ |
| B3 | 文档与构建配置一致性 | 无（只改文档/脚本） | ✅ |
| B4 | 歌词核心补测试 | 低（只增不改） | ✅ |
| B5 | 音乐触感状态层次补全 | 中（动状态机） | ✅ |
| B6 | CI/CD 完善 | 低 | ✅ |

**不做的**（已在审计报告说明理由）：`LyricRepository` 拆分、`HomeScreen` 拆分、version catalog。

---

## B1　异常处理规范化

### B1-1　修复歌词辅助循环吞取消信号

**文件**：`music/haptics/MusicHapticsService.kt:139`

**改法**：
```kotlin
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e          // 取消必须放出去，否则 stopLyricFallback 停不掉
} catch (_: Throwable) {
    // 歌词引擎未就绪等：静默跳过，不中断循环
}
```

**原因**：`catch (Throwable)` 覆盖 `CancellationException`，使 `job.cancel()` 语义失效。
**影响范围**：仅该循环的停止路径。
**测试**：无法用 JVM 单测覆盖（依赖 Android 服务）；改由代码审查 + 真机验证。
**兼容性风险**：无。停止更及时，不改变正常路径行为。

### B1-2　保留 `AudioRecord` 的原始错误原因

**文件**：`music/haptics/capture/AudioCaptureSession.kt`

**改法**：
- 新增 `@Volatile var lastReadError: String?`
- `read()` 捕获时记录异常类名与消息
- 服务读取循环在 `n < 0` 时把 `lastReadError` 写进 `captureDetail`

**原因**：当前所有读取异常折叠成 `ERROR_INVALID_OPERATION`，诊断页无法区分「设备掉线」与「权限被撤」。
**影响范围**：诊断信息，不改变控制流。
**测试**：无法 JVM 覆盖，人工验收项。
**兼容性风险**：无。

### B1-3　复核 `AudioCaptureSession` 的 Throwable 捕获

**文件**：同上

**改法**：逐处判断——
- `getMinBufferSize` / `AudioRecord.Builder` / `startRecording`：捕获 `Throwable` 合理（第三方 API 边界，可能抛 `IllegalArgumentException` / `IllegalStateException` / `SecurityException` / `UnsupportedOperationException`），保留但补注释说明为何不窄化。
- `stop()` / `release()` 里的 `runCatching`：合理（释放不能抛）。
- **不机械替换**为 `Exception`（任务书明确禁止）。

---

## B2　测试体系

### B2-1　新建歌词核心测试（纯 JVM）

**新建文件**（`app/src/test/java/.../lyric/`）：

| 文件 | 覆盖内容 |
| --- | --- |
| `CandidateMatcherTest.kt` | 权重组合、繁简双路取优、别名不参与认定、时长缺失容错 |
| `TextMatchTest.kt` | 标题归一化（feat./括号/大小写/全角）、歌手归一化、相似度边界 |
| `LyricParserTest.kt` | LRC/LRC8 解析、时间轴排序、空行过滤、异常格式不崩 |

**原因**：审计 P1-3。这三个模块是"拿错歌词"的第一道闸门，当前零覆盖。
**影响范围**：无（只新增测试）。
**测试方案**：本身即测试。
**兼容性风险**：无。

### B2-2　新建缓存测试

**新建文件**：`lyric/LyricDiskCacheTest.kt`

**覆盖**：写入→读回一致性、过期判定、容量淘汰、损坏文件容错。

**前置**：该测试需要临时目录，用 JUnit `TemporaryFolder` 或 `java.nio.file.Files.createTempDirectory`。若 `LyricDiskCache` 强依赖 `Context`，则不写此测试并如实标注（不伪造）。

### B2-3　把纯逻辑测试接入 CI

**文件**：`.github/workflows/build.yml`

**改法**：在「校验三语齐全」之后、编译 APK 之前插入：

```yaml
- name: 运行单元测试（纯逻辑，无网络）
  run: ./gradlew testDebugUnitTest
```

**关键约束**：
- 若测试需网络（`NeteaseSourceTest` / `NewSourcesTest` 可能真连网），必须加 `@Ignore` 或分组排除，**不能因为网络波动让 CI 变红**；
- 需先确认这 10 个测试是否真无网络依赖（读代码判断）。

**原因**：审计 P0-1。CI 不跑测试 = 测试投入归零。
**影响范围**：CI 时长 +1~2 分钟。
**兼容性风险**：若测试实际依赖网络，会导致 CI 不稳定。必须先核实。

---

## B3　文档与构建配置一致性

### B3-1　更新 README 技术栈表

**文件**：`README.md:504-509`、`README_ZH.md`、`BUILD.md`

**改法**：按实测值更正

| 项 | 改前 | 改后 |
| --- | --- | --- |
| Kotlin | 2.0.21 | 2.4.21 |
| AGP | 8.6.1 | 9.4.1 |
| Gradle | 8.7 | 9.6.0 |
| compileSdk | 34 | 37.1 |
| targetSdk | 34 | 35 |
| CI JDK | 17 | 21 |

**原因**：审计 P1-1。**影响**：新开发者环境配置。 **风险**：无（仅文档）。

### B3-2　`check_version.py` 增加技术栈校验

**文件**：`scripts/check_version.py`

**改法**：
1. 从 `build.gradle.kts` 读 AGP 版本、Kotlin 版本、compileSdk、targetSdk、Java 目标
2. 从 `gradle/wrapper/gradle-wrapper.properties` 读 Gradle 版本
3. 从 README.md / README_ZH.md / BUILD.md 用正则提取声明值
4. 不一致 → `errors.append(...)` → 退出码 1

**关键**：必须**从配置文件读取**真实值再比对，**不允许在脚本里硬编码第二套版本号**（任务书明确要求）。

**原因**：审计 P1-2。

### B3-3　核对构建命令可执行性

**改法**：逐条核对 README / BUILD.md 里的命令（`./gradlew assembleDebug` 等）与 `app/build.gradle.kts` 的 task 名一致。CI 里实际跑的任务是权威依据。

---

## B4　歌词核心补测试（承接 B2）

在 B2 基础上补齐：

- `LyricParser` 多格式矩阵（LRC / LRC8 逐字 / 异常时间戳 / 空歌词）
- `TextMatch` 繁简等价（依赖 `ChineseConverter`，需先初始化词表；若无法在 JVM 测试中加载 raw 资源，则只测不依赖词表的纯归一化）

**若某测试因 Android 依赖无法在 JVM 跑，如实记录为"无法覆盖"，不写成已覆盖。**

---

## B5　音乐触感状态层次补全

### B5-1　区分「分析失败」与「初始化失败」

**文件**：`music/haptics/model/CaptureState.kt`、`MusicHapticsService.kt`

**改法**：`ERROR` 拆为两个语义（保留 `ERROR` 以免破坏已有引用，新增 `ANALYSIS_FAILED`）：
- 初始化/配置失败 → `ERROR`
- 运行中分析异常 → `ANALYSIS_FAILED`

**原因**：审计 P2-2 / 任务书第五阶段第 4 条要求 8 个层次可区分。

### B5-2　触感输出不可用应参与状态

**改法**：`MusicHapticsState` 增 `outputAvailable: Boolean`，由 `VibratorCapabilities.hasVibrator` 决定；界面在无振动器时明确提示「设备无振动能力，分析仍在运行」。

**原因**：用户需要能区分「分析出了但马达不响应」与「分析就没成」。

**风险**：中——动状态机需确保 `when` 穷尽（历史上加枚举值漏改 `when` 已踩过两次）。

---

## B6　CI/CD 完善

### B6-1　测试失败阻断发布

在 B2-3 插入测试步骤后，Gradle 非零退出码本身就会中止 job。需**确认**后续 Release 步骤没有 `if: always()` 之类的写法绕过。

### B6-2　Release APK 签名校验

**改法**：在发布前加一步，用 `apksigner verify` 或 `aapt2 dump badging` 确认：
- release APK 确实已签名（现有 `signed` 输出已有类似判断，复核即可）
- versionName / versionCode 与 gradle 一致

**原因**：任务书第四阶段第 2、4 条。

### B6-3　mapping 与版本匹配

**现状**：artifact 名为 `mapping-<version>-<sha>`，已含版本。
**改法**：无（已满足）。仅在报告中确认。

---

## 预期影响与风险汇总

| 批次 | 触及生产代码 | 风险等级 | 主要风险 |
| --- | --- | --- | --- |
| B1 | 是（3 处） | 低 | 停止路径更严格，可能暴露此前被吞的异常 |
| B2 | 否 | 低 | CI 时长增加；若测试依赖网络会不稳定 |
| B3 | 否 | 无 | — |
| B4 | 否 | 低 | 部分模块可能因 Android 依赖无法覆盖 |
| B5 | 是 | 中 | 枚举变更需同步所有 `when` |
| B6 | 否（工作流） | 低 | YAML 语法 |

---

## 执行顺序与提交策略

按 B1 → B2 → B3 → B4 → B5 → B6 顺序，**每批一个独立 commit**，每个 commit 必须：
1. 通过 `check_kotlin.py` / `check_i18n.py` / `check_version.py`
2. 通过 CI 编译
3. 在最终报告中记录 commit hash

若某批次 CI 失败且无法在合理时间内定位，**回滚该批**而不是用降低标准的方式让它变绿。