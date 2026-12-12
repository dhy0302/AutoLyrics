# 外观页信息架构重构 — 审计与方案

> **基线：`2a6cdfd`**（`master`，工作区干净）
> 版本 `1.19.99` / build `177`
> 本文件记录**审计结论**与**实际改动**，供后续维护者对照。

---

## 一、审计结果（逐项核实，不依赖任务书里的旧描述）

| 待确认项 | 实测结论 |
| --- | --- |
| `SettingsPage` 构造参数 | `titleZh, summaryZh, icon, titleEn=titleZh, summaryEn=summaryZh, titleZhTw=titleZh, summaryZhTw=summaryZh` —— **繁体默认回退简体** |
| `title` / `summary` | `val title get() = tr(titleZh, titleEn, titleZhTw)` —— getter，切语言会跟着变 ✅ |
| `topPages` | `remember(SettingsPage.entries) { entries.filter { it != LYRIC_PAGE && it != OVERLAY } }` |
| `summaryOf()` | `private fun ... = when (page) { ... }` —— **穷尽式**，新增枚举必须补分支 |
| `PageBody()` | `when (page)` 穷尽式分派 |
| `SettingsSubPageContent` | **已用 `LazyColumn`**，`item { PageBody(...) }` → 新页面内**不能再嵌 LazyColumn** |
| `MainActivity` 的 `onOpenPage` | `nav.openSettings(it, from = SettingsPage.APPEARANCE)` —— 所有 Appearance 子页的 from 恒为 APPEARANCE |
| `NavState.openSettings(page, from)` | `overlay=SETTINGS; subPage=page; subPageOrigin=from` |
| `NavState.back()` | 二级页 → `subPageOrigin`（非空且 ≠ 自身）→ 否则一级页 |
| `ShellTransitionHost` | 已共享 transition，`isRunning` 判据，语义+指针双隔离。**本次不碰** |
| 两套 UI 分派 | `GroupHeader` / `SettingCard` / `SwitchRow` / `NavigationRow` / `OptionGroup` / `HintText` / `ColorDot` 全在 `SettingComponents.kt`，**内部已做 M3E/MIUIX 分派** |
| `SecondaryButton` | 在 `SettingsPages.kt:642` |
| `AccentColorRow` | **`private`**，在 `AppearancePage.kt:336` |
| `StyleTokens.m3eSpring` / `styleSpring` | 两套都在用（v1.19.90 恢复分派后）✅ |
| 现有 `ic_cat_*` 图标 | 11 个：about / advanced / alias / apps / **display** / engine / haptics / lab / **lyric** / **overlay** / source |

### 审计中发现的、任务书未提到的点

1. **`AccentColorRow` 是 `private`** —— 拆文件时必须处理可见性，否则新文件调不到。
2. **`styleLabel()` 是 `private`** —— 同样问题（THEME 页要用）。
3. **`ColorDot` 在 `SettingComponents.kt:580`**（公共），`AccentColorRow` 只是它的组合壳。
4. **`ThemeResolution.oledActive(effectiveDark, oledBlack)` 的实参语义**：
   第 2 个参数传 `true` 是"只为询问是否深色"，源码注释明确写了
   （`oledBlack = true, // 只为询问是否深色，黑开关本身不影响判定`）。
   实现是 `effectiveDark && oledBlack` —— 传 `true` 得到 `effectiveDark`。
5. **`I18n.tick++` 在语言切换里**（第 234 行）—— 必须在迁移时保留。

---

## 二、最终信息架构

```
设置（一级目录，topPages 过滤后仍是原 8 项）
└── 外观 APPEARANCE         ← 纯目录，3 个 NavigationRow
    ├── 主题与配色 THEME
    │   ├─ [风格] 界面风格 OptionGroup（M3E / Miuix）
    │   ├─ [明暗] 跟随系统 / 夜间模式 / OLED 纯黑（条件显示）
    │   └─ [配色] 动态取色（API 31+）/ 强调色预设
    ├── 文字与语言 TYPE_LANGUAGE
    │   ├─ [字体] 自定义字体卡片（SAF + 安装）
    │   └─ [语言] 界面语言 OptionGroup（4 项）
    └── 显示与交互 DISPLAY
        ├─ [显示] 桌面悬浮窗歌词 + HintText
        ├─ [系统交互] 预测性返回手势（API 33+）
        └─ [详细设置] 歌词页 / 桌面悬浮窗（NavigationRow）
```

**导航层级不变**：全是 `APPEARANCE` 的子页，`from` 恒为 `APPEARANCE`。
所以 `DISPLAY → 歌词页 → 返回` 回到 **APPEARANCE**（不是 DISPLAY）——
这是任务书第三阶段明确要求保持的现有约定。

---

## 三、图标选择依据

| 新页面 | 图标 | 理由 |
| --- | --- | --- |
| THEME 主题与配色 | `ic_cat_display` | 现有图标里最接近"外观/主题"的抽象标识；原 APPEARANCE 用它，语义延续 |
| TYPE_LANGUAGE 文字与语言 | `ic_cat_advanced` | 现有图标中唯一没有强业务含义的通用"调节"类标识；字体/语言属于排版层面 |
| DISPLAY 显示与交互 | `ic_cat_overlay` | "显示与交互"的核心是悬浮窗与系统手势，overlay 是最贴切的现有资源 |

**没有新增矢量资源** —— 任务书要求"只有确实没有合适图标时才新增"，这三个都能用现有资源表达。
（`ic_cat_display` 与 `ic_cat_overlay` 仍在 `LYRIC_PAGE` / `OVERLAY` 两页上使用，
图标复用不影响功能，只是视觉上略有重复。这一点在报告里标注为已知取舍。）

---

## 四、改动计划

| 文件 | 动作 |
| --- | --- |
| `ui/screen/AppearanceSubPages.kt` | **新增**。三个子页 Composable + `AccentColorRow` + `styleLabel` |
| `ui/screen/AppearancePage.kt` | **重写**为纯目录（3 个 NavigationRow + HintText） |
| `ui/screen/SettingsScreen.kt` | 枚举加 3 项；`topPages` 过滤；`summaryOf` 加分支；`PageBody` 加分派 |

**不碰**：`ShellTransitionHost.kt` / `MainActivity.kt` / `SettingsStore.kt` /
`EffectiveDark.kt` / `ThemeResolution.kt` / `SettingComponents.kt` / 任何 Manifest 与 xml。

---

## 五、防回归检查清单（迁移时逐条对照）

- [ ] 夜间模式 `checked = LocalEffectiveDark.current`，`onCheckedChange = { SettingsStore.setDarkTheme(it) }`
- [ ] 不用 `s.darkMode` 参与任何判定
- [ ] 不用 `toggleDarkMode()`
- [ ] OLED 用 `ThemeResolution.oledActive(effectiveDark, true)`
- [ ] 语言切换保留 `I18n.tick++` 且顺序不变
- [ ] 字体安装逻辑逐行搬（SAF + `Dispatchers.IO` + Toast + `installing` 状态）
- [ ] `AccentColorRow` 用 `SettingsStore.updateNow`
- [ ] 动态取色禁用条件 `!(s.dynamicColor && SDK >= S)`
- [ ] 新页面内不嵌 `LazyColumn`
- [ ] 新增 NavigationRow 不传 `staggerIndex`
- [ ] 所有文案三参数 `tr()`
- [ ] 新枚举显式填 `titleZhTw` / `summaryZhTw`