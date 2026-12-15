# 夜间对比度 + 三语适配：问题清单

> 来源：`v1.19.145 → v1.19.147`（build223 → build225）两轮排查
> 当前基线：`880ee7c`（v1.19.147）
> 本文只整理**已确认**的结论，不重复论证过程。

---

## 第一部分：7 处缺口（真实缺陷，已全部修复）

### 缺口是怎么产生的

`tr()` 的签名是：

```kotlin
fun tr(zh: String, en: String? = null, zhTw: String? = null): String
```

后两个参数**可选**。只写 `tr("中文", "English")` 时：
- 英文模式 → 正常显示 English
- 繁体模式 → **回退到简体**（因为 `zhTw == null`）

而 `check_i18n.py` 只验证"字符串有没有被 `tr()` 包住"，**不检查参数个数** ——
所以这 7 处一直通过检查，繁体用户却看到简体。

### 逐条清单

| # | 文件 | 位置 | 原写法 | 影响 | 修复 |
| --- | --- | --- | --- | --- | --- |
| 1 | `data/Model.kt` | `PrecisionMode.label` | `tr(labelZh, labelEn)` | 三档精度的**名称**繁体下显示简体 | 加 `labelZhTw` 字段 |
| 2 | `data/Model.kt` | `PrecisionMode.desc` | `tr(descZh, descEn)` | 三档精度的**说明**同上 | 加 `descZhTw` 字段 |
| 3 | `data/PlayerTheme.kt` | `label` | `tr(labelZh, labelEn)` | 歌词页主题名称 | 加 `labelZhTw` 字段 |
| 4 | `data/PlayerTheme.kt` | `desc` | `tr(descZh, descEn)` | 歌词页主题说明 | 加 `descZhTw` 字段 |
| 5 | `data/UiStyle.kt` | `label` | `tr(labelZh, labelEn)` | 界面风格名称 | 加 `labelZhTw` 字段 |
| 6 | `data/UiStyle.kt` | `description` | `tr(descZh, descEn)` | 界面风格说明 | 加 `descZhTw` 字段 |
| 7 | `ui/screen/OssLicenses.kt` | `displayUsage` | `tr(usage, usageEn)` | **22 条**开源许可说明 | 加 `usageZhTw` 字段 |

### 为什么是 7 处而不是 22 + 6 处

- 前 6 处是**6 个 getter**（3 个枚举 × label/desc 各一）
- 第 7 处是**1 个 getter**（`displayUsage`），但它一次性覆盖 22 条数据

所以"7 处"指**代码里的 7 个调用点**，实际受影响的字符串是 6 × 枚举项数 + 22 条。

### 当前状态

```
全项目 tr() 缺第三语数量：0
```

已用脚本重新审计确认（数每个 `tr()` 的实参个数，不是文本匹配）。

### 需要防范的回归

这个漏洞 `check_i18n.py` **抓不到**，因为它只查"包没包 tr()"。

**建议**：把"数 `tr()` 实参个数"加入 `check_i18n.py`，让它成为发版前置检查的一部分。
否则将来有人再写 `tr("中文", "English")`，同样会静默漏掉繁体。

---

## 第二部分：误报清单

> 说明：上一轮排查中，我先后标记过多批"可疑项"，核实后**全部判定为误报**。
> 你说的"2 处误报"若指特定的两处，请对照下表；如果不是，告诉我是哪两处，我单独展开。

### A 类：背景 / 前景配色"配对可疑"（3 处，全部误报）

脚本按"背景 token 与前景 token 不同族"报出 3 处，逐条核实后都是**刻意的 Material3 用法**。

| # | 位置 | 脚本告警 | 实际 | 判定 |
| --- | --- | --- | --- | --- |
| A1 | `DebugScreen.kt:195` | `surfaceContainerHigh` 底 + `primary` 文字 | 已锁定来源的强调标签 —— **刻意的强调色** | 误报 |
| A2 | `DebugScreen.kt:401` | `primary` 底 + `onSurface` 文字 | 那是 **3dp 宽的装饰竖条**（Box），不是文字背景；相邻 Text 正确用 `onSurface` | 误报 |
| A3 | `SettingsPages.kt:705` | `surfaceContainer` 底 + `primary` 文字 | 按钮样式 —— Material3 标准搭配 | 误报 |

**判定依据**：Material3 允许并用强调色作为前景；"背景/前景不同族"本身不是错误，
只有当文字**完全看不清**时才是问题，而这 3 处都不是。

### B 类：半透明玻璃色 `glassColor`（1 处，误报）

| 位置 | 脚本告警 | 实际 | 判定 |
| --- | --- | --- | --- |
| `LyricPageWidgets.kt:263` | `Column.background(glassColor)` 后接无 color 的 Text | `glassColor` 是**刻意的半透明玻璃**（深色主题 50% 黑 / 浅色 34% 白），文字单独用 `lyricColor` 传入，与主题绑定 | 误报 |

**关键区别**：这里的 `background()` 是**视觉层**（玻璃质感），
文字颜色由调用方显式传入（`lyricColor`），不依赖 `LocalContentColor`。
而诊断卡片的问题是文字**没有**显式颜色 —— 两者本质不同。

### C 类：硬编码英文（35 处，全部误报）

脚本报出 35 处"纯英文字面量未包 tr()"，逐类核实：

| 类别 | 数量 | 为什么不是漏译 |
| --- | --- | --- |
| `titleEn` / `summaryEn` 字段值 | 大部分 | 这些是**三语数据结构的英文字段**，getter 已用 `tr(titleZh, titleEn, titleZhTw)` |
| `usageEn` 字段值（OSS 清单） | 22 条 | 同上 |
| 产品名 | 3 | `Auto Lyrics` / `AutoLyrics` —— 不翻译 |
| 平台名 | 2 | `Spotify` —— 不翻译 |
| 语言名 | 2 | `English` —— 语言选择器里就要显示 `English` |
| 注解参数 | 3 | `@Deprecated("DEPRECATION")` —— 编译器用，不显示 |

**判定依据**：这些英文是**数据**或**专有名词**，不是需要翻译的界面文案。

### D 类：低 alpha 文字（7 处，6 处可接受，1 处真问题）

| 位置 | alpha | 判定 |
| --- | --- | --- |
| `AboutPage.kt:798` 版权行 | 0.45 | **真问题** —— 已修到 0.75 |
| `PlayerBar.kt:157` 不支持拖动提示 | 0.5 | 可接受（次要提示） |
| `OverlayContent.kt:644` 非逐字态 | 0.5 | 可接受（有意的视觉层级） |
| `DebugScreen.kt:287` 暂无结果 | 0.5 | 可接受（空态次要文案） |
| `HomeScreen.kt:532` | 0.4 | 可接受 |
| `SettingComponents.kt:335` `›` 箭头 | 0.5 | 可接受（装饰图标） |
| `SettingComponents.kt:595` 禁用态边框 | 0.4 | 可接受（不是文字） |

---

## 第三部分：误报的根源（值得记住的两条）

### 根因 1：脚本只看语法，不看语义

- `check_i18n.py` 查"有没有包 tr()" → 漏掉"参数给没给全"（7 处缺口）
- 配色脚本查"背景/前景 token 不同族" → 漏掉"是否有意强调"（A 类误报）
- 硬编码英文脚本查"英文字面量" → 漏掉"这是数据字段的值"（C 类误报）

**结论**：自动化脚本能**缩小范围**，不能**替代判断**。每一条告警都要看上下文。

### 根因 2：`background()` 与 `Surface` 的区别（真问题的根因）

```kotlin
// ❌ 只改背景，不改 LocalContentColor
Column(Modifier.background(surfaceVariant.copy(alpha = 0.5f))) {
    Text("时钟")   // 未指定 color → 用主题默认前景（深色下接近白）
}

// ✅ 背景与前景成对设定
Surface(color = surfaceVariant, contentColor = onSurfaceVariant) {
    ...
}
```

**三条规则**：
1. 自定义底色上的文字 → 用 `Surface`，不要用 `background()`
2. 半透明叠色（`alpha < 1`）→ 最终颜色取决于下层；两套主题（普通夜间 / OLED 纯黑）下会不一致
3. `background()` 是视觉层时（如玻璃质感）→ 文字颜色必须**显式传入**（如 `lyricColor`）

---

## 当前状态汇总

| 项 | 数量 | 状态 |
| --- | --- | --- |
| 三语缺口（tr 缺第三语） | 7 | ✅ 全部修复，当前 0 |
| 配色配对告警 | 3 | 误报，无需改 |
| 玻璃色告警 | 1 | 误报，无需改 |
| 硬编码英文告警 | 35 | 误报，无需改 |
| 低 alpha 文字 | 7 | 1 处真问题已修，6 处可接受 |
| 夜间对比度（诊断卡片） | 1 组标题 | ✅ 已修（改用 Surface + 去半透明） |

**仍待做的事**：
- [x] 把"tr() 实参个数"加入 `check_i18n.py` —— **已完成**（字符级扫描，含反向验证 7/7）
- [ ] 用户真机确认夜间普通 / OLED 纯黑两套主题下诊断卡片文字可读
- [ ] 用户真机确认繁体模式下三个枚举 + OSS 22 条显示繁体

---

## 附：检查脚本加固记录（v1.21.0 脚本改动，未升产品版本）

旧脚本有两层盲区，7 处缺口正好同时踩中：

1. **正则只匹配字面量**：`tr("简", "En")` 能匹配，`tr(labelZh, labelEn)` 匹配不到。
2. **`ALLOW_FILES` 整文件豁免**：Model / PlayerTheme / UiStyle / OssLicenses
   因"含数据字段"被跳过，连里面的 getter 也一起跳过 —— 7 处全在这四个文件里。

修法：新增字符级扫描器数 `tr()` 的**顶层实参个数**，不区分字面量还是变量；
第二道检查**不看** `ALLOW_FILES`，只豁免 `I18n.kt`（`tr()` 实现本身）。
两道结果按 `(文件, 行号)` 去重合并。

**验证**：
- 自测 20 例（注释 / 字符串 / raw string / 可嵌套块注释 / 嵌套调用 / 跨行 / vararg）全过
- 真实项目 0 误报
- **反向验证**：故意还原 2 处 → 抓到 2 处，退出码 1
- **全量反向**：故意还原全部 7 处 → **7/7 全抓到**，行号与清单精确对应
- 恢复后 → 0 处，退出码 0
