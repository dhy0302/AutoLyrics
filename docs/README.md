# docs/ 索引 —— 这些报告的用途与有效性

> **最后更新：v1.20.10-build301**
>
> ## 为什么需要这个文件
>
> `docs/` 下积累 **52 份**审计与整改报告，跨越 20 多个版本、三个多月。
> 文件名相近（`QUALITY_AUDIT` / `QUALITY_REPORT` / `REFACTOR_PLAN` 各有
> PHASE2、PHASE3 版本；`ROUND6_AUDIT` 与 `ROUND6_REPORT` 并存），
> **读者无法判断哪份是最终结论、哪份已被后续版本推翻**。
>
> 本索引解决三件事：**这份在说什么、对应哪个版本、现在还有效吗。**
>
> ## 状态标记约定
>
> 七档，互斥：
>
> | 标记 | 含义 | 能当决策依据吗 |
> | --- | --- | --- |
> | `ACTIVE` | 当前有效，结论仍成立 | ✅ 可以 |
> | `PARTIALLY_FIXED` | 主体成立，但有具体条目未解决或被推翻 | ⚠️ 先看条目级备注 |
> | `FIXED` | 指出的问题**全部**已修复 | ❌ 只用于追溯当时的问题 |
> | `SUPERSEDED` | 已被后续报告取代，请读取代它的那份 | ❌ 读新的 |
> | `HISTORICAL` | 仅记录当时的过程与判断 | ❌ 结论可能已变 |
> | `NEEDS_DEVICE_TEST` | 需真机验收才能定论 | ⚠️ 未真机确认前不算修复 |
> | `NEEDS_REVIEW` | 尚未按当前代码重新审查 | ⚠️ 不知道还准不准 |
>
> **本文件不删除任何报告，也不改写旧报告正文。**
> 历史记录有价值 —— 尤其是"当时为什么判断错了"这部分，
> 是防止重复踩坑的唯一材料。过期就标注，不清理。

---

## 一、工程质量审计（v1.19.67 ~ v1.19.70）

三阶段审计 + 对应的整改计划与报告，共 8 份。**这一系列已全部收尾**，
后续第五~十二轮整改是独立开展的。

| 报告 | 版本 | 状态 | 内容 |
| --- | --- | --- | --- |
| `QUALITY_AUDIT.md` | v1.19.67 | `SUPERSEDED` | 第一阶段审计。被 PHASE2 / PHASE3 取代 |
| `QUALITY_AUDIT_PHASE2.md` | v1.19.68 | `SUPERSEDED` | 第二阶段审计。被 PHASE3 取代 |
| `QUALITY_AUDIT_PHASE3.md` | v1.19.70 | `HISTORICAL` | 第三阶段审计。该系列最终结论，条目已逐轮被后续修复 |
| `QUALITY_REPORT.md` | v1.19.67 | `SUPERSEDED` | 第一阶段整改报告 |
| `QUALITY_REPORT_PHASE2.md` | v1.19.68 | `SUPERSEDED` | 第二阶段整改报告 |
| `REFACTOR_PLAN.md` | v1.19.67 | `SUPERSEDED` | 第一阶段整改计划 |
| `REFACTOR_PLAN_PHASE2.md` | v1.19.68 | `SUPERSEDED` | 第二阶段整改计划 |
| `REFACTOR_PLAN_PHASE3.md` | v1.19.70 | `ACTIVE` | 第三阶段整改计划。**其中未执行的项（`LyricRepository` 拆分、`ui/screen` 拆分）至今仍未做** —— 不是漏了，是明确延后。对照 `HOMESCREEN_SPLIT_ASSESSMENT.md` |

> 这组必须按编号顺序读，最后一份才是结论。基线是 v1.19.67 / 145，
> 已被后续 40 多个版本覆盖，但「未执行的项至今仍未执行」这一点本身有参考价值。

## 二、核心链路缺陷修复（v1.19.70 ~ v1.19.71）

| 报告 | 版本 | 状态 | 内容 |
| --- | --- | --- | --- |
| `CORE_BUGFIX_REPORT.md` | v1.19.70 | `HISTORICAL` | 核心链路缺陷修复（第一轮）。缓存层与取词主链早期修复 |
| `CORE_BUGFIX_REPORT_ROUND3.md` | v1.19.71 | `HISTORICAL` | 第三轮。`CacheEpochGuard` 与并发写入的早期形态 |

## 三、逐轮整改（第五 ~ 第十二轮）

项目主要的整改脉络。审计与整改报告成对出现 ——
优先读 `_REPORT`（结论），`_AUDIT` 是动手前的现场记录。

| 报告 | 版本 | 状态 | 内容 |
| --- | --- | --- | --- |
| `UI_THEME_OVERLAY_AUDIT.md` | v1.19.71 | `SUPERSEDED` | UI / 主题 / 悬浮窗 / 播放监控审计。**关于 `WindowInsets` 的结论已被 v1.19.105 改变**（原来把 insets 当禁区，现在只保证 48dp 可见） |
| `UI_THEME_OVERLAY_QUALITY_REPORT.md` | v1.19.71 | `HISTORICAL` | 同上那轮的整改报告。`WindowInsets 边界` 项已在 v1.19.105 完成 |
| `ROUND5_AUDIT.md` | v1.19.72 | `HISTORICAL` | 第五轮审计（`RefreshCoordinator` 首次抽取） |
| `CACHE_SYSTEM_REFACTOR_REPORT.md` | v1.19.72 | `PARTIALLY_FIXED` | 缓存系统专项：三层缓存、`CacheEpochGuard`、64 锁分片。**forced 路径的 epoch 缺口直到 v1.19.189 才补上** |
| `ROUND6_AUDIT.md` | v1.19.78 | `HISTORICAL` | 第六轮审计（A–N 逐项实测） |
| `ROUND6_REPORT.md` | v1.19.86 | `HISTORICAL` | 第六轮整改报告。`RefreshCoordinator` lost-wakeup 等 |
| `ROUND7_AUDIT.md` | v1.19.89 | `HISTORICAL` | 第七轮审计（12 模块逐项实测） |
| `ROUND7_REPORT.md` | v1.19.99 | `PARTIALLY_FIXED` | 第七轮综合报告。14 项逐项状态，4 项当时明确未做（含 MusicHaptics、ScoreLadder 抽取）—— **MusicHaptics 已在 v1.19.195 处理，ScoreLadder 仍未抽取** |
| `ROUND8_AUDIT.md` | v1.19.102 | `PARTIALLY_FIXED` | 第二轮深度复审。P0-1 QQ 双通道 / P1 start-stop 竞态 / Controller 诊断在 v1.19.103 修，E-2 悬浮窗在 v1.19.105 修。**P3（`LyricRepository` 拆分）仍未做** |
| `HAPTICS_LIFECYCLE_AUDIT.md` | v1.19.106 | `PARTIALLY_FIXED` | 音乐触感资源生命周期。M-1/M-2/M-3 已在 v1.19.106 修；**M-4/M-5 至今未解决**（v1.19.195 只补了释放过程的可诊断性，没改生命周期设计） |
| `ROUND10_CANDIDATE_AUDIT.md` | v1.19.114 | `ACTIVE` | `CandidateMatcher` 匹配质量量化审计。八档阈值与评分权重的依据 |
| `ROUND10_VERSIONCODE_PLAN.md` | v1.19.115 | `HISTORICAL` | versionCode 由 CI 派生的迁移方案。**最终未采用** —— 现在仍手写在 `build.gradle.kts` |
| `ROUND10_ACCEPTANCE.md` | v1.19.118 | `HISTORICAL` | 第十轮验收报告 |
| `ROUND11_TIMELINE_AUDIT.md` | v1.19.119 | `HISTORICAL` | 逐字歌词时间轴专项审计 |
| `ROUND11_REALDATA_FINDINGS.md` | v1.19.125 | `ACTIVE` | 真机逐字时间轴数据结论。**调逐字渲染前必读** |
| `ROUND11_FOUR_TRACKS_DATA.md` | v1.19.130 | `ACTIVE` | 四首歌真机数据汇总。与上一份配套 |
| `ROUND11_12_REGRESSION_REPORT.md` | v1.19.144 | `HISTORICAL` | 第十一 / 十二轮回归验证 |

## 四、导航与转场（v1.19.83 ~ v1.22.4）

串页、预测性返回、分方向转场 —— 历史上返工最多的区域。

| 报告 | 版本 | 状态 | 内容 |
| --- | --- | --- | --- |
| `NAV_TRANSITION_AUDIT.md` | v1.19.83 | `SUPERSEDED` | 导航串页审计（`AnimatedContent` 转场交互隔离）。**文末有「最终实现与计划的差异」一节**（v1.19.98 补记），读它要先读那节 —— 前面的"计划"与实际实现不同 |
| `NAV_TRANSITION_REPORT.md` | v1.19.89 | `PARTIALLY_FIXED` | 转场整改报告。`Transition<T>.AnimatedContent` 共享、语义隔离。**多指穿透直到 v1.19.190 才修**（`ShellPointerOwnership`） |
| `PREDICTIVE_BACK_PLAN.md` | v1.19.148 | `SUPERSEDED` | 预测性返回架构规划。被 `_V2` 取代 |
| `PREDICTIVE_BACK_PLAN_V2.md` | v1.19.148 | `ACTIVE` | 最终方案（Android 规范 + 栈式重构 + 不改背景）。**当前 `ShellTransitionHost` 的结构依据** |
| `V1211_PREDICTIVE_BACK_BATCH1.md` | v1.21.1 | `HISTORICAL` | 第一批实施记录 |
| `V1211_4BATCH_SUMMARY.md` | v1.21.1 | `HISTORICAL` | 四批实施总结（v1.21.1 → v1.21.4） |
| `V1223_TRANSITION_REPLAY.md` | v1.22.3 | `FIXED` | 转场重播与设置页文字重新入场。已修；**v1.19.190 清理了它遗留的 handoff 死机制** |
| `V1224_FORWARD_DIRECTION_PLAN.md` | v1.19.157 | `ACTIVE` | 前进 / 返回分方向转场方案。**「前进时旧页不动」这一决定的出处** |

## 五、外观、主题与 i18n

| 报告 | 版本 | 状态 | 内容 |
| --- | --- | --- | --- |
| `APPEARANCE_IA_AUDIT.md` | v1.19.99 | `ACTIVE` | 外观页信息架构重构。三个分类子页 + 三个自绘图标的结构依据 |
| `I18N_CONTRAST_ISSUE_LIST.md` | v1.19.145 | `PARTIALLY_FIXED` | 夜间对比度 + 三语适配问题清单。逐条状态需按当前代码复核 |
| `HIG_INTERACTION_CHANGE_LIST.md` | v1.19.147 | `NEEDS_REVIEW` | 参考 Apple HIG 的交互改造清单。**只列不改** —— 清单不代表要做 |
| `UI_INTERACTION_CHANGE_LIST.md` | v1.19.147 | `NEEDS_REVIEW` | UI / 交互可改动清单。同上 |
| `HIG_FIX_PLAN.md` | v1.19.147 | `NEEDS_REVIEW` | HIG 改造代码级方案。**只规划不改码** |
| `V1210_IMPLEMENTATION.md` | v1.21.0 | `HISTORICAL` | HIG 交互改造实施记录 |

> ⚠️ 上面三份 `NEEDS_REVIEW` 的清单**不是待办列表**。
> 里面的每一条都要先分类（用户明确提出 / 已验证存在 / 高概率问题 /
> 可选建议 / 已被覆盖 / 与架构冲突 / 需确认）才能决定做不做。

## 六、其他专项

| 报告 | 版本 | 状态 | 内容 |
| --- | --- | --- | --- |
| `APK_SIGNING_VERIFICATION.md` | — | `ACTIVE` | APK 签名核验配置指南。CI 的「核验 APK 内容与版本」步骤依据 |
| `HOMESCREEN_SPLIT_ASSESSMENT.md` | — | `ACTIVE` | `HomeScreen` 拆分可行性评估（含证据）。**结论是暂不拆**，改动前先读 |
| `FINAL_DELIVERY_REPORT.md` | v1.19.199 | `ACTIVE` | 本轮整改的最终交付报告（A–H 八章）：基线、逐项复审、实际修复、架构变化、测试结果、未完成事项、回归风险、交付结论。**这是本轮的总结论，先读这份** |
| `DEVICE_ACCEPTANCE_CHECKLIST.md` | v1.19.199 | `NEEDS_DEVICE_TEST` | 真机验收清单。P0 三条（转场双指 / 字体冷启动 / 触感开关）+ P1/P2 分组，每项给了操作与可观察判据。**尚未执行 —— 清单不是通过报告** |
| `性能审查报告.md` | v1.12.0 | `HISTORICAL` | 早期性能审查。基线太旧（代码量约为现在的 1/3），结论基本不适用 |
| `amll-motion-audit-2026-12-21.md` | — | `ACTIVE` | AMLL 全量通读：六层动效机制、辉光触发判据、跳转判定、许可证结论 |
| `p0-p1-p2-implementation-plan.md` | — | `ACTIVE` | P0/P1/P2 动效移植规划（尚未实施） |
| `qrc-krc-tag-field-plan.md` | — | `ACTIVE` | QRC/KRC 时间标签第三字段调研与五层方案（尚未实施） |
| `project-refactor-master-plan.md` | — | `ACTIVE` | 全项目改造总方案（六阶段 / 31~36 天，尚未实施） |
| `feature-and-fix-master-plan.md` | — | `ACTIVE` | 功能与修复整合方案（24 项 / 五批次，尚未实施） |
| `audit-alias-and-coldstart-backdrop-2026-12-22.md` | — | `ACTIVE` | 歌手别名机制审计 + 冷启动背景根因与修法（对应 v1.20.4） |

---

## 七、读这些报告的注意事项

### 1. 先看「对应版本」，再看结论

这些报告的共同问题是**结论与版本绑定**。比如
`UI_THEME_OVERLAY_QUALITY_REPORT.md` 说「WindowInsets 边界未做」——
在 v1.18.x 是真的，v1.19.105 之后已经做了。

**判断方法**：看报告顶部或本文档的「版本」列，与当前 HEAD 距离越远，
越要怀疑。

### 2. 报告里的「未完成项」往往一直没完成

`ROUND7_REPORT.md` 的「ScoreLadder 未抽取」、`ROUND8_AUDIT.md` 的 P3
（`LyricRepository` 拆分）、`HAPTICS_LIFECYCLE_AUDIT.md` 的 M-4/M-5、
`HOMESCREEN_SPLIT_ASSESSMENT.md` 的评估结论 ——
这些**不是被遗漏了，是明确决定不做或待定**。

不要因为「报告里提到了」就以为已经处理。

### 3. 同一问题的结论可能在多份报告里互相矛盾

典型：`ROUND8_AUDIT.md` 里明确**不采纳**《锐评》的三条判断
（「通知兜底只能 2 分钟」、「`NeteaseSource` 标 QRC 是格式混乱」、
「`NeteaseSourceTest` 会假红」）。如果将来有人只读《锐评》不读这份审计，
会重新踩一遍。

**这就是为什么本索引要标「部分失效」而不是「删除」。**

### 4. 一份报告里的数字也可能错

`ROUND8_AUDIT.md` 自己引用《锐评》说「歌手空时得 0.80、第 5 轮命中」，
实测算下来是 **1.0、首轮命中** —— 审计里已纠正，但两份文档现在同时存在。
**以更正后的为准。**

---

## 八、状态分布

| 状态 | 数量 |
| --- | --- |
| `ACTIVE` | 16 |
| `PARTIALLY_FIXED` | 6 |
| `FIXED` | 1 |
| `SUPERSEDED` | 9 |
| `HISTORICAL` | 16 |
| `NEEDS_DEVICE_TEST` | 1 |
| `NEEDS_REVIEW` | 3 |
| **合计** | **52** |

> 上面的数字由 `docs/README.md` 里的表格行直接数出来（不是估的）。
> 改表格后若忘了同步这一节，`check_docs_index.py` 会报出来 ——
> 见仓库根目录 `scripts/`。

---

## 九、维护约定

1. **新增报告**：在对应章节加一行，填清「版本 / 状态 / 一句话主题」。
2. **修复了某份报告里的问题**：状态改成 `FIXED` 并注明版本号**和 CHANGELOG 条目**。
   只修了一部分写 `PARTIALLY_FIXED`，并**在备注里点名哪几条没修** ——
   这一栏是后来者判断「能不能继续信任这份报告」的唯一依据。
3. **不要删除历史报告。** 哪怕结论全错 —— 「当时为什么判断错了」是
   最有价值的材料。这个项目已经有过多次「写了教训但没照做」的情况
   （见 `ROUND7_REPORT.md` 的「6 次 CI 失败」一节）。
4. **结论被推翻**：不改历史报告正文，在当前状态列标注，必要时在
   该报告**文末**加一节说明「后续变化」（`BUILD.md:1433` 有例子）。
5. **本文件本身也是文档**，改动走 `check_version.py` 之外的手工检查
   （它不校验这份文件的具体行数）。

### 为什么不写脚本自动生成索引

46 份手写维护必然会有偏差，但**不要为此引入构建系统**。

脚本能列出文件、能提取一级标题，但**判断不了「这条还准不准」** ——
而那恰好是这份索引唯一的价值。状态列是人读过代码后下的判断，
不是从文件名推出来的。