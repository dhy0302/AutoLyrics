# versionCode CI 派生迁移方案（第十轮 · 任务四）

> **基线：`b84bf2c`（v1.19.115 / build193）**
> **本轮不修改任何生产发版配置**（任务书 7.1）。本报告只提供方案，等待确认。

---

## 一、现状分析

### 1.1 版本号的四个落点

当前 `versionCode` 与 `versionName` 是**手改一行**：

```kotlin
// app/build.gradle.kts:39-40
versionCode = 193
versionName = "1.19.115"
```

这一个值被用在四处，**但没有单一事实来源**：

| # | 位置 | 当前如何得到 |
| --- | --- | --- |
| 1 | Gradle（编译进 APK） | 手改 `build.gradle.kts` |
| 2 | `check_version.py` | 正则从 gradle 读 → 校验其余三处 |
| 3 | CHANGELOG 段标题 `## v1.19.115 · build193` | **人写**，靠脚本比对 |
| 4 | GitHub Release tag `v1.19.115-build193` | CI 从 gradle 派生（`steps.artifact.outputs.tag`） |

**3 是唯一"人写但必须与 1 一致"的地方。** 2 只是个校验器。

### 1.2 现有保护（已相当完整）

| 保护 | 位置 | 行为 |
| --- | --- | --- |
| 四处一致 | `check_version.py` 第 1-5 项 | 不一致 → exit 1 |
| 单调递增 | `check_version.py` 第 8 项 | `HEAD~1` 比较，回退 → exit 1 |
| tag 冲突 | `build.yml`「检查 tag 是否已被其他提交占用」 | tag 指向非 HEAD → exit 1 |
| 无法确认 | 同上（v1.20.5 三态判定） | fetch/API 都失败 → exit 1 |
| CHANGELOG 缺失 | `build.yml` | 正式发布 → exit 1 |

**缺口只有一个**：人忘记改 `versionCode` 时，第 8 项只会 `notes.append`（警告），
真正的拦截靠 Release 步骤的 tag 检查 —— 而那一步在**构建之后**，
意味着白跑一轮 20 分钟的 CI。

### 1.3 fetch-depth 已就绪

```yaml
- uses: actions/checkout@v5
  with:
    fetch-depth: 0   # 完整历史
```

⇒ **git tag 派生方案在 CI 里可行**（不需要额外 fetch）。

---

## 二、四种版本来源比较

### 方案 A：`GITHUB_RUN_NUMBER`（锐评建议过）

```kotlin
versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "193").toInt()
```

| 维度 | 评价 |
| --- | --- |
| 唯一性 | ✅ 每次 workflow 运行必不同 |
| 单调性 | ✅ 全局递增（**同一仓库所有 workflow 共享**） |
| **与历史衔接** | ❌ **致命**：当前是 193，而 run number 早已 700+ |
| 重跑行为 | ⚠️ `re-run` **保持同一 run number**（好），但 `workflow_dispatch` 新建 run 会跳号 |
| 不同分支 | ⚠️ 共享计数器 —— 一个 debug 分支的构建也会推高它 |
| Android 上限 | 21 亿，无风险 |
| 本地构建 | 需 fallback（`?: 193`），fallback 会导致本地与 CI 不同号 |
| check_version 兼容 | ❌ 第 8 项会失效（本地读到的始终是 fallback） |

**结论：不推荐。** 与 build193 的衔接需要一次"N 到 run number"的跳跃，
会让 `versionCode` 失去"构建次数"这个可读含义，且本地/CI 分叉。

### 方案 B：从 **git tag 最大值**派生（推荐）

```kotlin
// app/build.gradle.kts
fun deriveVersionCode(): Int {
    // CI 里显式传入时优先（便于 workflow_dispatch 指定）
    System.getenv("AUTOLYRICS_VERSION_CODE")?.toIntOrNull()?.let { return it }
    // 否则读最新 tag 的 build 号 + 1
    return runCatching {
        val p = ProcessBuilder("git", "tag", "--sort=-v:refname", "-l", "v*-build*")
            .redirectErrorStream(true).start()
        val tags = p.inputStream.bufferedReader().readLines()
        p.waitFor()
        tags.firstNotNullOfOrNull { Regex("""-build(\d+)$""").find(it)?.groupValues?.get(1)?.toIntOrNull() }
            ?.plus(1)
    }.getOrNull() ?: 193   // 本地无 git 时的兜底
}
```

| 维度 | 评价 |
| --- | --- |
| 唯一性 | ✅ 每个 tag 用完即 +1 |
| 单调性 | ✅ 天然单调（tag 排序取最大） |
| **与历史衔接** | ✅ **天然连续**：`v1.19.115-build193` → 194 |
| 重跑行为 | ✅ **同一个 tag 重跑不会跳号**（tag 已存在 → 仍是 194） |
| 不同分支 | ✅ 分支不产 tag，不影响 |
| 本地构建 | ✅ 本地有 git → 读最新 tag + 1（与 CI 一致）|
| **风险** | ⚠️ **多处修改共用一个提交会跳号**（见 3.2）|
| check_version 兼容 | ✅ 第 8 项仍可用（gradle 里的值是派生出来的具体数字） |

**关键优点：与 build193 无缝衔接，且"重跑不跳号"。**

### 方案 C：保留手写 + 把第 8 项从警告改为错误

| 维度 | 评价 |
| --- | --- |
| 改动量 | **最小**（`check_version.py` 改 3 行） |
| 唯一性 | 仍靠人 |
| 单调性 | ✅ 但不改也拦 —— **在构建前就红**，省一轮 CI |
| 与历史衔接 | ✅ 无影响 |
| check_version 兼容 | ✅ 无影响 |

**这是"低成本高收益"的最小方案**：不解决"人可能忘"，但把发现时机从"构建后"提前到"构建前"。

---

## 三、必须回答的问题（任务书 7.3）

### A. 版本号来源的比较结论

见上。**推荐方案 B**，理由：
1. 与 build193 **天然衔接**（不像 `GITHUB_RUN_NUMBER` 需要跳跃）
2. **重跑不跳号**（`GITHUB_RUN_NUMBER` 在 `workflow_dispatch` 会跳）
3. 本地构建与 CI **同源**（都读 git tag）
4. 不依赖任何 GitHub 专有变量

### B. 四处一致性如何保证

**核心设计：只保留一个"人写"的地方（CHANGELOG 标题），其余全部派生。**

```
git tag 最大值 ──(派生)──> gradle versionCode ──(CI 读)──> Release tag
                                       │
                                       └─(check_version 校验)─> CHANGELOG 标题
```

| 位置 | 派生方式 | 人写? |
| --- | --- | --- |
| Gradle `versionCode` | 从 tag 派生（方案 B） | ❌ |
| Gradle `versionName` | 仍需人写（语义版本，无法派生） | ✅ |
| CHANGELOG 标题 | 脚本写入 / 人写 | ✅ |
| Release tag | CI 从 gradle 读 | ❌ |
| README/BUILD 版本串 | `check_version.py` 校验 | ✅（但漏了会红） |

**注意**：`versionName` 无法派生（1.19.116 → 谁是下一个？只有产品决定）。
所以**"人写"无法完全消除**，但可以从"手改两行"降到"手改一行 + 写 CHANGELOG"。

### C. 本地构建必须有明确行为

```bash
# 没有 CI 环境变量时
./gradlew assembleDebug          # → 从 git tag 派生，与 CI 同号
python3 scripts/check_version.py # → 正常校验（读 gradle 里的派生结果）
```

**关键：方案 B 的派生逻辑在 gradle 里，不依赖 CI 变量。**
本地有 git 就能算出与 CI 相同的号。无 git（源码压缩包）时兜底 193 并打警告。

### D. 第 8 项单调性检查如何兼容

**方案 B 下第 8 项仍然有效**，因为：
- gradle 里写的是 `deriveVersionCode()`，但 `git show HEAD:app/build.gradle.kts`
  读到的是**源码文本**（`deriveVersionCode()`），**不是**求值结果。

⚠️ **这是方案 B 的真实缺陷**：第 8 项会读不到具体数字 → 退化成"跳过并提示"。

**修法（必须同时做）**：第 8 项改为读 **`git tag`** 而非 gradle：

```python
# 改为：HEAD 的 versionCode 由 tag 推导，比较 tag 最大值是否 == 当前 tag
# 若当前提交已有 tag，其 build 号必然 == 派生结果 → 天然单调
```

或者更简单：**保留第 8 项，但数据源改为"CI 传入的 AUTOLYRICS_VERSION_CODE"**。

**不建议**删除第 8 项（任务书 7.3 D 明确）。

### E. 文档哪些字段静态、哪些生成

| 文档 | 字段 | 处理 |
| --- | --- | --- |
| `README.md` | `Size` 两值 | 保留手写，**CI 用 `--verify-sizes` 校验**（v1.20.4 已有） |
| `README.md` | tag 格式示例 / APK 文件名示例 | **建议改为占位符** `v{version}-build{build}`，避免每次手改 |
| `README_ZH.md` | 同上 | 同上 |
| `BUILD.md` | 产物表 / 当前版本行 | 保留手写，`check_version.py` 校验 |
| `docs/README.md` | "最后更新" | 保留手写（已纳入校验） |
| `CHANGELOG.md` | 段标题 | 保留人写（无法生成） |

**"改为占位符"是本方案里唯一值得做的文档收敛**：现在的 `v1.19.115-build193`
只出现在**示例**里，学生成却要手改，是纯粹的手工作业。

⚠️ 但 `check_version.py` 第 3 项要求"当前版本串必须出现"——
改为占位符会让它失效。**需要同时调整第 3 项**（只校验 CHANGELOG 与 BUILD）。

### F. 回滚

| 场景 | 发现方式 | 处理 |
| --- | --- | --- |
| 重复 versionCode | `check_version.py` 第 8 项 / tag 冲突检查 | 升号后重提 |
| 派生逻辑 bug | APK 的 versionCode 与预期不符（`aapt2 dump`） | 修复后重跑；已发 tag **不改** |
| 已发布 tag 有问题 | 用户反馈 | **不删 tag、不改 tag**，发一个新号 |
| 需要回退到旧实现 | — | revert 提交即可（派生逻辑在 gradle 里，回退即恢复手写） |

**禁止**：修改已发布 tag、改 CHANGELOG 历史段（任务书 2.4）。

---

## 四、推荐方案与最小改动集

### 推荐：**C 先做，B 后做**

| 阶段 | 内容 | 风险 | 收益 |
| --- | --- | --- | --- |
| **立即** | 方案 C：第 8 项从 `notes` 改 `errors` | **极低**（3 行） | 忘改号在**构建前**就红，省 20 分钟 CI |
| 之后 | 方案 B：tag 派生 | 中（改 gradle + 第 8 项数据源） | 彻底消除手改 |

**理由**：C 是纯粹的"收紧现有检查"，与任何派生方案都不冲突；
先做 C 可以立刻拿到收益，同时为 B 留出观察期。

### 阶段 1（方案 C）最小改动

```python
# scripts/check_version.py，第 8 项
elif _cur_vc == _prev_vc:
-   notes.append('versionCode 未变（...）')
+   errors.append(
+       f'versionCode 未变（{_cur_vc}）。改了生产代码就必须升号；'
+       f'只改文档时请用 [skip-version] 标记'
+   )
```

⚠️ **但"只改文档"是合理场景**（如本轮的 `docs/ROUND10_CANDIDATE_AUDIT.md`）。
需要一条逃生通道：commit message 含 `[skip-version]` 时放行。

### 阶段 2（方案 B）改动清单

| 文件 | 改动 | 行数 |
| --- | --- | --- |
| `app/build.gradle.kts` | `versionCode` 改为 `deriveVersionCode()` | ~20 |
| `scripts/check_version.py` | 第 8 项数据源改为 tag | ~15 |
| `.github/workflows/build.yml` | 显式传 `AUTOLYRICS_VERSION_CODE`（可选） | ~3 |
| `README.md` / `README_ZH.md` | 示例改占位符 + 调整第 3 项 | ~10 |

**总计约 50 行**，但涉及发版链 —— **风险高于收益，建议观察一段时间再做**。

---

## 五、风险评估

| 风险 | 方案 C | 方案 B |
| --- | --- | --- |
| 首次引入破坏现有流程 | 低（只收紧） | **中**（派生逻辑一旦有 bug，全量构建挂） |
| 本地构建失败 | 无 | 中（无 git 环境需兜底） |
| 派生号与历史断裂 | 无 | 低（tag 派生天然连续） |
| check_version 失效 | 无 | **中**（第 8 项数据源必须同步改） |
| 已发布 tag 受影响 | 无 | 无（派生只看已有 tag） |

---

## 六、结论

| 项 | 结论 |
| --- | --- |
| 现状分析 | ✅ 四处落点已梳理，唯一缺口是第 8 项只警告 |
| 方案比较 | ✅ 四种方案已比较 |
| **推荐** | **先 C（3 行，立即可做），后 B（50 行，需观察期）** |
| 版本号计算示例 | `v1.19.115-build193` → 下一个 tag 基数是 193 → `build194` |
| 本地兼容 | 方案 B 的派生在 gradle，本地有 git 即同源；无 git 兜底 193 |
| check_version 兼容 | 方案 B **必须**同时改第 8 项数据源，否则退化 |
| 回滚 | revert 提交；已发 tag 不动 |
| **是否已实施** | ❌ **未实施**（任务书 7.1） |

**等待用户确认后再进入实施。**