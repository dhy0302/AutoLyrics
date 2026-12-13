# docs/ 索引 —— 这些报告的用途与有效性

> **最后更新：v1.19.106 / build184**
>
> ## 为什么需要这个文件
>
> `docs/` 下积累了 26 份审计与整改报告，跨越 20 多个版本、三个多月。
> 文件名相近（`QUALITY_AUDIT` / `QUALITY_REPORT` / `REFACTOR_PLAN` 各有
> PHASE2、PHASE3 版本；`ROUND6_AUDIT` 与 `ROUND6_REPORT` 并存），
> **读者无法判断哪份是最终结论、哪份已被后续版本推翻**。
>
> 本索引解决三件事：**这份在说什么、对应哪个版本、现在还有效吗。**
>
> ## 状态标记约定
>
> | 标记 | 含义 |
> | --- | --- |
> | ✅ 现行 | 结论仍然有效，可作为决策依据 |
> | 📚 历史 | 记录当时的过程与判断，**结论可能已被后续版本改变**。读它要先看对应版本 |
> | ⚠️ 部分失效 | 主体结论仍成立，但有具体条目已过时（文件内通常已加注） |
> | 🗄️ 已归档 | 仅作存档，不应据此判断现状 |
>
> **本文件不删除任何报告。** 历史记录有价值 —— 尤其是"当时为什么判断错了"
> 这部分，是防止重复踩坑的唯一材料。过期就标注，不清理。

---

## 一、按轮次（最近在前）

| 报告 | 对应版本 | 状态 | 内容 |
| --- | --- | --- | --- |
| `ROUND8_AUDIT.md` | v1.19.102 / 180 | ⚠️ 部分失效 | 第二轮深度复审。对另一份《锐评》逐条核实（3 条不采纳）。**其中 P0-1 QQ 双通道、P1 start/stop 竞态、Controller 诊断已在 v1.19.103 修复**，E-2 悬浮窗已在 v1.19.105 修复 |
| `HAPTICS_LIFECYCLE_AUDIT.md` | v1.19.106 / 184 | ⚠️ 部分失效 | 音乐触感资源生命周期。**M-1/M-2/M-3 已在 v1.19.106 修复**；M-4/M-5 仍未解决 |
| `ROUND7_REPORT.md` | v1.19.99 / 177 | ✅ 现行 | 第七轮综合整改最终报告。14 项逐项状态、4 项明确未做（含 MusicHaptics、ScoreLadder 抽取） |
| `ROUND7_AUDIT.md` | v1.19.89 / 167 | 📚 历史 | 第七轮整改前审计 |
| `ROUND6_REPORT.md` | v1.19.86 | ✅ 现行 | 第六轮整改报告。RefreshCoordinator lost-wakeup 等 |
| `ROUND6_AUDIT.md` | v1.19.78 | 📚 历史 | 第六轮审计 |
| `ROUND5_AUDIT.md` | v1.19.73 | 📚 历史 | 第五轮审计（RefreshCoordinator 首次抽取） |
| `CACHE_SYSTEM_REFACTOR_REPORT.md` | v1.19.72 / 150 | 📚 历史 | 缓存系统专项（第五轮）。三层缓存、`CacheEpochGuard`、64 锁分片 |
| `APPEARANCE_IA_AUDIT.md` | v1.19.100 / 178 | ✅ 现行 | 外观页信息架构重构。三个分类子页 + 三个自绘图标 |

## 二、质量整改（v1.19.67 那一轮）

这三组各有 PHASE2 / PHASE3 版本，**必须按编号顺序读**，最后一份才是结论：

| 阶段 | 审计 | 报告 | 计划 |
| --- | --- | --- | --- |
| 第一轮 | `QUALITY_AUDIT.md` | `QUALITY_REPORT.md` | `REFACTOR_PLAN.md` |
| 第二轮 | `QUALITY_AUDIT_PHASE2.md` | `QUALITY_REPORT_PHASE2.md` | `REFACTOR_PLAN_PHASE2.md` |
| 第三轮 | `QUALITY_AUDIT_PHASE3.md` | — | `REFACTOR_PLAN_PHASE3.md` |

**状态：📚 全部历史。** 基线是 v1.19.67 / 145，已被后续 40 多个版本覆盖。
**但仍有参考价值**：`REFACTOR_PLAN_PHASE3.md` 里未执行的项（`LyricRepository`
拆分、`ui/screen` 拆分）在 `ROUND8_AUDIT.md` 的 P3 里仍然列着 —— 说明它们
一直没做，不是漏了。

## 三、专项（按主题）

| 报告 | 对应版本 | 状态 | 内容 |
| --- | --- | --- | --- |
| `NAV_TRANSITION_AUDIT.md` | v1.19.84 前 | ⚠️ 部分失效 | 导航转场审计。**文末有「最终实现与计划的差异」一节**（v1.19.98 补记），读它要先读那节 —— 前面的"计划"与实际实现不同 |
| `NAV_TRANSITION_REPORT.md` | v1.19.90 | ✅ 现行 | 转场整改报告。`Transition<T>.AnimatedContent` 共享、语义隔离 |
| `UI_THEME_OVERLAY_AUDIT.md` | v1.18.x | 🗄️ 已归档 | 悬浮窗与主题审计。**其中关于 `WindowInsets` 的结论已被 v1.19.105 改变**（原来把 insets 当禁区，现在只保证 48dp 可见） |
| `UI_THEME_OVERLAY_QUALITY_REPORT.md` | v1.18.x | 🗄️ 已归档 | 同上那轮的整改报告。`WindowInsets 边界 ⛔ 未做` 这项已在 v1.19.105 完成 |
| `HOMESCREEN_SPLIT_ASSESSMENT.md` | v1.19.x | ⏳ 评估未执行 | `HomeScreen` 拆分可行性评估。**结论是"暂不拆"**，与 P3 里"ui/screen 拆分"是同一件事 |
| `CORE_BUGFIX_REPORT.md` | v1.19.70 / 148 | 📚 历史 | 核心链路缺陷修复（三个 PHASE 版本见下） |
| `CORE_BUGFIX_REPORT_ROUND3.md` | v1.19.x | 📚 历史 | 同上第三轮 |
| `APK_SIGNING_VERIFICATION.md` | v1.19.x | ✅ 现行 | APK 签名核验流程说明 |
| `性能审查报告.md` | **v1.12.0 / 33** | 🗄️ 已归档 | 早期性能审查。基线太旧（v1.12，代码量约为现在的 1/3），结论基本不适用 |

## 四、读这些报告的注意事项

### 1. 先看"对应版本"，再看结论

这些报告的共同问题是**结论与版本绑定**。比如
`UI_THEME_OVERLAY_QUALITY_REPORT.md` 说"WindowInsets 边界未做"——
在 v1.18.x 是真的，在 v1.19.105 之后已经做了。

**判断方法**：看报告顶部或本文档的"对应版本"，与当前 HEAD 距离越远，
越要怀疑。

### 2. 报告里的"未完成项"往往一直没完成

`ROUND7_REPORT.md` 列的"MusicHaptics 未修"、`ROUND8_AUDIT.md` 的 P3
（`LyricRepository` 拆分等）、`HOMESCREEN_SPLIT_ASSESSMENT.md` 的评估结论 ——
这些**不是被遗漏了，是明确决定不做或待定**。

不要因为"报告里提到了"就以为已经处理。

### 3. 同一问题的结论可能在多份报告里互相矛盾

典型：`ROUND8_AUDIT.md` 里我**不采纳**了《锐评》的三条判断
（"通知兜底只能 2 分钟"、"NeteaseSource 标 QRC 是格式混乱"、
"NeteaseSourceTest 会假红"）。如果将来有人只读《锐评》不读这份审计，
会重新踩一遍。

**这就是为什么本索引要标"部分失效"而不是"删除"**。

### 4. 一份报告里的数字也可能错

`ROUND8_AUDIT.md` 自己引用《锐评》说"歌手空时得 0.80、第 5 轮命中"，
实测算下来是 **1.0、首轮命中** —— 我在报告里纠正了，但两份文档现在
同时存在。**以更正后的为准。**

---

## 五、维护约定

1. **新增报告**：在本文件对应章节加一行，填"对应版本"与"状态"。
2. **结论被推翻**：**不改历史报告正文**，在当前状态列标 `⚠️ 部分失效`，
   并在该报告的**文末**加一节说明"后续变化"（`BUILD.md:1433` 有例子）。
3. **不要删除历史报告。** 哪怕结论全错 —— "当时为什么判断错了"是
   最有价值的材料。这个项目已经有过多次"写了教训但没照做"的情况
   （见 `ROUND7_REPORT.md` 的"6 次 CI 失败"一节）。
4. **本文件本身也是文档**，改动要走 `check_version.py` 之外的手工检查
   （它不校验这份文件，因为它不含版本串以外的硬数据）。