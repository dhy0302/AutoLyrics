# Changelog

All notable changes to AutoLyrics, newest first.

**Each release must add a new entry at the very top of this file.** The release
workflow extracts the matching section into the GitHub Release page, so a
missing entry shows up as "no changes recorded" on the Release.

Section heading format is mandatory: `## v{versionName} · build{versionCode}`
(e.g. `## v1.12.0 · build37`). The workflow slices from that heading to the
next `## `.

English is written first, Chinese second — this file cannot host a language
switcher, so both languages live in the same section.

---

# 更新日志

本文件记录 AutoLyrics 每个版本的改动，新的在上。

**新版本发布时必须在文件最顶部追加一条。** 发布工作流会把对应段落抽取到
GitHub Release 页面，缺条目就会显示成「本次未记录更新」。

段落标题格式固定为 `## v{版本名} · build{构建号}`（如 `## v1.12.0 · build37`），
工作流从该标题截取到下一个 `## `。

英文在上、中文在下——本文件放不了语言切换器，所以两种语言写在同一段里。

---

## v1.20.15 · build306

### Open-source licenses become a real sub-page of About / 开源许可改为关于页的正式二级子页

**English**

- The Open-source licenses screen used to be an in-place boolean swap inside
  `AboutPage`: the shell title bar kept showing "About" while the page drew its
  own "‹ Open-source licenses" header (two titles at once), and its back button
  bypassed the navigation stack so transitions disagreed with every other
  sub-page.
- It is now `SettingsPage.LICENSES`, opened from the About row via
  `openSettings(LICENSES, from = ABOUT)` like any other sub-page: the shell
  shows only "Open-source licenses", back returns to About first and then to
  the Settings directory, and forward/back animations reuse the standard
  sub-page transition. It is filtered out of the Settings top-level list (the
  About row stays its only entry). The old in-page `BackHeader` was removed.
- Added a navigation test asserting About → Licenses → About → Settings
  directory (both `peekBack` and `back`).

**中文**

- 开源许可原先是在 `AboutPage` 内部用布尔状态直接替换内容：外层标题栏仍画
  着「关于」，页面里又自绘一个「‹ 开源许可」，两个标题并存；返回只改局部
  状态、不经过导航栈，转场也与其它二级页不一致。
- 现改为 `SettingsPage.LICENSES`，由关于页那一行经
  `openSettings(LICENSES, from = ABOUT)` 进入，与其它二级页同一套机制：
  标题栏只显示「开源许可」，返回到「关于」再退到设置目录，前进/返回复用
  标准二级页转场；该页不进设置一级目录（入口仍只有关于页那一行）。
  旧的页内 `BackHeader` 已删除。
- 新增导航单测：关于 → 开源许可 → 返回关于 → 返回设置一级页
  （同时验证 `peekBack` 与 `back`）。

---

## v1.20.14 · build305

### Remove redundant "Open"/"Copy" labels from About rows / 关于页去掉行尾「打开」「复制」文字

**English**

- Removed the trailing "Open" label from the Official website and Author blog
  rows and the trailing "Copy" label from the Email row on the About page —
  the whole row is already tappable (tap to open, long-press to copy for links;
  tap to copy for email, with a Toast), so the text labels were redundant.
  Gestures and Toast feedback are unchanged.

**中文**

- 关于页「软件官网」「作者博客」两行去掉行尾「打开」，「联系邮箱」行去掉行尾
  「复制」——整行本来就可点（链接行单击打开、长按复制；邮箱行点击复制并
  Toast 反馈），文字标签属于冗余提示。点击/长按手势与 Toast 反馈均不变。

---

## v1.20.13 · build304

### Official website row on the About page / 关于页新增「软件官网」入口

**English**

- Added an "Official website" row under the GitHub row in the About page's
  App card, pointing to `https://autolyrics.dinghongyu.eu.org/`. It reuses the
  same open-on-tap / copy-on-long-press row as the author blog row, with a new
  line-style website icon (`ic_about_website`), so it follows both appearance
  themes automatically (colors come from `MaterialTheme.colorScheme`).

**中文**

- 关于页「应用」分组 GitHub 行下方新增「软件官网」入口，指向
  `https://autolyrics.dinghongyu.eu.org/`。复用与作者博客相同的
  `LinkCopyRow`（单击打开、长按复制），并新增线稿风格网站图标
  `ic_about_website`；颜色全部取自 `MaterialTheme.colorScheme`，两套外观主题
  自动一致。

---

## v1.20.12 · build303

### Update dialog "Download" opens the latest release page / 更新弹窗「前往下载」直达最新 Release

**English**

- The "Download" button in the About page's "new version available" dialog
  previously opened the repository home page (`repo_url`). It now opens
  `https://github.com/dhy0302/AutoLyrics/releases/latest`, which redirects to
  the newest Release page so the APK assets are one tap away. Other links on
  the About page (GitHub row, license entries) are unchanged.

**中文**

- 关于页「检测到新版本」弹窗里的「前往下载」按钮原先打开的是仓库首页
  （`repo_url`），现改为 `https://github.com/dhy0302/AutoLyrics/releases/latest`，
  GitHub 会自动重定向到最新一版 Release 页面，一眼就能看到 APK 资产。
  关于页其它链接（GitHub 行、开源许可条目）不变。

---

## v1.20.11 · build302

### Line-lyric penalty 0.01 → 0.001 / 逐行歌词扣分由 0.01 调整为 0.001

**English**

- `CandidateMatcher.LINE_LYRIC_PENALTY` changed from `0.01` to `0.001`:
  word-by-word lyrics are still unchanged, line-by-line lyrics now score
  `raw − 0.001` (1.00 → 0.999). A 1.00 line candidate still drops out of the
  1.00 band and yields to a 1.00 word candidate (ties go to word), but it is no
  longer pulled below a 0.99 word candidate — 0.999 stays the highest final
  score. The 0.70 pool-floor exemption is unchanged.
- The hit note in fetch attempts now prints three decimals (`%.3f`) so the
  final score 0.999 is visible instead of rounding to 1.00; the debug-page card
  already shows three decimals.
- Tests updated accordingly (0.999 final score, 0.701 → 0.700, and the
  1.00 line vs 0.99 word case now asserting the line candidate wins with no
  extra fetch).

**中文**

- `CandidateMatcher.LINE_LYRIC_PENALTY` 由 `0.01` 改为 `0.001`：逐字歌词打分
  不变，逐行歌词最终分为 `原分 − 0.001`（1.00 → 0.999）。1.00 的逐行仍会在
  1.00 档掉档并让位给同分 1.00 的逐字（同分归逐字），但不再被拉到 0.99 逐字
  以下 —— 0.999 仍是最高最终分。0.70 入池底线豁免不变。
- 取词命中记录（上次自动取词过程）的得分改为三位小数显示（`%.3f`），
  这样 0.999 不会四舍五入成 1.00；调试页卡片原本就是三位小数。
- 同步更新测试（0.999 最终分、0.701 → 0.700，以及 1.00 逐行 vs 0.99 逐字
  一轮延后后由逐行胜出且不额外取词）。

---

## v1.20.10 · build301

### Line-lyric score −0.01, debug-page lyric kind labels, 1.5 s drag hold / 逐行歌词扣 0.01 分、调试页标注逐字/逐行、拖动松手后 1.5 秒再跳回

**English**

- **Scoring**: word-by-word lyrics keep the existing score; line-by-line lyrics
  now lose 0.01 from their raw candidate score (`CandidateMatcher.finalScore`).
  The final score drives both the score ladder and same-round competition:
  a 1.00 line candidate falls to 0.99 and yields to a 1.00 word candidate (or a
  0.99 word candidate in the next band); ties go to the word candidate. Fetched
  line results are cached in the pool so deferring never re-fetches, and a
  0.70 floor line candidate is not penalized (0.69 would drop out of the last
  band and could never match). Hit notes and the debug page show only the final
  score — no penalty explanation is shown.
- **Debug page**: each search-result card now shows whether that candidate's
  fetched lyrics are word-by-word / line-by-line (or plain text / no lyrics /
  fetch failed), and its score is the final score (line candidates −0.01).
- **Lyric page scroll**: after dragging and releasing (without tapping), the
  list stays where the user left it for 1.5 s and then jumps straight back to
  the currently playing line — even if playback entered the next line during
  those 1.5 s. Tapping a line jumps to it immediately and is not bound by the
  1.5 s hold. The old 350 ms snap-back and 3 s suppression were removed.
- Tests: new selector cases cover 1.00 line vs 1.00 word in one round, 1.00 line
  vs 0.99 word across rounds, sole line candidate hitting in the next band with
  a 0.99 final-score note and no re-fetch, and the 0.70 floor exemption. Existing
  tests that asserted a line LRC hit at 1.00 were updated to the new rule.

**中文**

- **打分**：逐字歌词打分规则不变；逐行歌词在原候选分上减 0.01
  （`CandidateMatcher.finalScore`）。最终分同时用于阈值轮次与同轮竞争：
  1.00 的逐行扣成 0.99 后让位给 1.00 的逐字（以及下一档 0.99 的逐字），同分归
  逐字。逐行取词结果缓存在候选池里，延后一轮不重复请求；入池底线 0.70 的
  逐行不扣（0.69 会掉出最后一档导致永远取不到）。命中记录与调试页只显示最终
  分，不显示扣分原因。
- **调试页**：搜索结果卡片标出该候选实际取到的歌词是逐字 / 整行（或纯文本 /
  无歌词 / 取词失败），显示的分数即最终分（逐行已减 0.01）。
- **歌词页滚动**：拖动歌词并松手（未点击）后 1.5 秒内停在用户拖到的位置；
  即使这 1.5 秒内播放进入下一句也不动，1.5 秒到立即跳回正在播放行。点击某行
  立即跳过去，不受 1.5 秒约束。原 350ms 松手回位与 3 秒抑制已移除。
- **测试**：新增用例覆盖同轮 1.00 逐行 vs 1.00 逐字、跨轮 1.00 逐行 vs 0.99
  逐字、仅逐行在下一档命中（记录显示 0.99 且不重复取词）、0.70 底线豁免；原有
  「逐行 LRC 在 1.00 档命中」的断言按新规则更新。

---

## v1.20.9 · build300

### Match line-mode active lyric brightness to sung karaoke words in both themes / 逐行当前行亮度与颜色对齐逐字已擦过的字（白天/夜间均适用）

**English**

- In word-by-word mode, `LyricText` draws two translucent layers of the same RGB
  (a full-line `dimColor` base plus a clipped `highlightColor` layer over sung
  words). Line-by-line lyrics drew only a single `highlightColor` layer, so the
  active line looked dimmer / less saturated than already-sung karaoke words.
- Added `activeLineAlphaMatchingSungWords` (`a + a × 0.45 × (1 − a)`), the exact
  source-over equivalent of those two layers, and applied it to the active
  line-only path in both the in-app lyric page (`HomeScreen`) and the floating
  overlay (`OverlayContent`). The word-by-word path and inactive rows are
  untouched, so no extra draw layers or per-frame cost are added.
- Because the formula depends only on alpha, it aligns both themes
  automatically: translucent white on dark backgrounds and translucent black on
  light backgrounds, as well as user-picked custom text colors. Two new unit
  tests verify pixel equivalence against the two-layer composite on both dark
  and light backgrounds.

**中文**

- 逐字模式下 `LyricText` 是两层同 RGB 半透明文字叠加（底层铺满 `dimColor`，
  已擦过区域再叠一层 `highlightColor`）；逐行歌词原来只画单层 `highlightColor`，
  因此当前行比逐字已擦过的字偏淡、色彩偏弱。
- 新增 `activeLineAlphaMatchingSungWords`（`a + a × 0.45 × (1 − a)`），即两层
  源-over 合成的等效 alpha，应用于 App 内歌词页（`HomeScreen`）与桌面悬浮歌词
  （`OverlayContent`）的「整行当前行」分支。逐字路径与非当前行不变，不增加绘制
  层数或额外开销。
- 公式只依赖 alpha，故白天（亮底半透明黑）与夜间（暗底半透明白）以及用户自选
  字色都能自动与逐字已擦过的字对齐；新增两条单测在亮/暗两类背景上逐通道验证
  与双层叠加的像素等价性。

---

## v1.20.8 · build299

### Fix Kuwo candidate duration unit (seconds → milliseconds) / 修酷我候选时长单位（秒 → 毫秒）

**English**

- `search.kuwo.cn/r.s` returns `DURATION` in seconds (e.g. `226` = 3:46), but
  `KuwoSource.search` stored it directly in `Candidate.durationMs`, which is
  milliseconds. Kuwo candidates therefore showed `0s` on the debug page, lost
  the entire 20% duration weight in `TextMatch.durationScore`, and were always
  rejected by the v1.20.5 alias duration guard (225 s difference ≫ 2 s).
- Extracted `KuwoSource.parseSearchCandidates(body)` and multiplied `DURATION`
  by `1000L`, matching QQ (`interval`), Kugou (`Duration`) and Lrclib.
  Added `kuwoSearchDurationIsMilliseconds` to lock the real response shape
  and the resulting score / duration against regression. Lyric timestamps from
  both Kuwo channels were verified against live responses and needed no change.

**中文**

- `search.kuwo.cn/r.s` 的 `DURATION` 是秒（如 `226` = 3 分 46 秒），而
  `KuwoSource.search` 直接写进了毫秒口径的 `Candidate.durationMs`：调试页候选
  时长显示 `0s`、时长打分 20% 权重全丢、v1.20.5 的别名时长护栏因差值 225 秒
  远超 2 秒而一律拒掉酷我候选。
- 抽出 `KuwoSource.parseSearchCandidates(body)`，`DURATION` 乘 `1000L`，
  与 QQ（`interval`）、酷狗（`Duration`）、Lrclib 的口径一致；新增
  `kuwoSearchDurationIsMilliseconds` 用真实响应形态锁住单位与打分回归。
  实测酷我加密与明文两条通道的歌词时间戳均正常，无需改动。

---

## v1.20.7 · build298

### Debug page cleanup: hide score breakdown and alias source, shorten button / 调试页精简：移除分数拆解与别名来源展示，「用此候选」改为「选用」

**English**

- Removed the two extra lines added in v1.20.6 from each candidate card — the score
  breakdown (`Breakdown: title ... × 0.55 ...`) and the alias provenance line
  (`Via alias: ... · guard passed`). Cards show title/artist, duration & id, score
  and the action button again. Selection logic is untouched (alias guard and the
  scoring formula are unchanged); `DebugSearchHit` is reduced back to candidate +
  score, and `debugSearch` no longer computes per-part values for display.
- Renamed the candidate action button from `Use this candidate` / 用此候选 to
  `Use` / 选用.

**中文**

- 移除 v1.20.6 在每个候选卡片上新增的两行：分数拆解（`拆解：歌名 ...×0.55...`）
  与别名来源（`别名召回：... · 护栏通过`）。卡片恢复显示歌名/歌手、时长与 id、得分
  和操作按钮。选词逻辑不变（别名护栏与评分公式均未改动）；`DebugSearchHit`
  精简回「候选 + 得分」，`debugSearch` 不再为展示计算各项分值。
- 候选操作按钮文案由「用此候选」改为「选用」/ `Use`。

---

## v1.20.6 · build297

### One-sided duration in alias guard, Unicode punctuation, debug score breakdown / 别名护栏单边时长、Unicode 标点、调试页分数拆解

**English**

**1. Alias guard: one-sided unknown duration allowed only for an exact alias match.**

If only one side carries a duration (broadcast has 287 s, candidate has none — common
in Lrclib/QQ entries), the guard previously rejected every alias candidate, knocking
a perfect title+alias match back to 0.75 / 0.688 (below the 0.70 pool line). It now
passes when the candidate artist — or one of its `/`、`,`、`&`、`feat.` separated
segments — normalizes **exactly** to the alias. Containment-only aliases are still
rejected when duration is one-sided. Scoring is unchanged: unknown duration still
renormalizes weights to 0.6875 / 0.3125.

**2. Unicode punctuation is folded during normalization.**

`PUNCT` was `[\p{Punct}\p{Space}]`, which the JVM/Android regex engine treats as
**ASCII-only** POSIX classes: `·`, `—`, `《》`, `。`, `＋`, `★` were kept, so
`F·I·R` and `F.I.R` normalized differently and alias keys / similarities drifted.
It now folds Unicode general categories P (punctuation), S (symbol), Z (separator)
and whitespace to spaces. Existing user alias keys saved with the old normalization
still match: user-table lookup falls back to re-normalizing stored keys once, so no
migration step is required.

**3. Debug page shows the score breakdown and alias provenance.**

Each candidate card now prints the formula that produced its score — title×0.55 +
artist×0.25 + duration×0.20 with `|Δduration|`, or the renormalized 0.6875 / 0.3125
weights when duration is unknown — plus, for candidates recalled through an alias
variant, the alias and whether the scoring guard passed or fell back to the original
artist. Values come from `CandidateMatcher.scoreParts`, the same implementation
`score()` uses, so the display cannot drift from selection.

**4. Alias table cleanup.**

The built-in table now has one source (`BUILT_IN_RAW` derived into both the lookup
map and the settings-page display). Alias lookups now take the per-request
`SettingsStore` snapshot threaded through lookup/fetch/debug paths instead of reading
the global store mid-request, matching the v1.19.57 snapshot rule.

Tests: Unicode punctuation cases in `TextMatchTest`; one-sided duration (exact vs
containment, multi-artist segment) and `scoreParts` checks in `ArtistAliasGuardTest`;
legacy-key fallback in `ArtistAliasVariantsTest`.

**中文**

**1. 别名护栏：单边时长缺失仅在别名精确匹配时放行。**

只有一边有时长（播报 287 秒、候选没有——Lrclib/QQ 条目常见）时，旧护栏会
拒绝所有别名候选，把歌名+别名都对的候选打回 0.75 / 0.688（低于 0.70 入池线）。
现在只要候选歌手——或按 `/`、`、`、`&`、`feat.` 拆出的某一段——归一化后与别名
**完全相等**即放行；仅包含关系在单边缺失时仍拒绝。评分不变：时长未知仍按
0.6875 / 0.3125 重新归一权重。

**2. Unicode 标点纳入归一化。**

`PUNCT` 原为 `[\p{Punct}\p{Space}]`，JVM/Android 正则默认是 **ASCII** POSIX 类：
`·`、`—`、`《》`、`。`、`＋`、`★` 都不会被折掉，导致 `F·I·R` 与 `F.I.R`
归一化结果不同、别名键与相似度偏移。现在按 Unicode 通用类别 P（标点）/S（符号）/
Z（分隔）与空白统一折叠为空格。旧版归一化保存的用户别名键仍能命中：用户表查不到时
会按现行规则重算已存键再比一次，无需迁移。

**3. 调试页展示评分拆解与别名来源。**

候选卡片新增得分公式：歌名×0.55 + 歌手×0.25 + 时长×0.20（带 |Δ时长|），
时长未知时显示归一权重 0.6875 / 0.3125；由别名变体召回的候选还会显示别名及
护栏「通过 / 未过按原名」。数值来自 `CandidateMatcher.scoreParts`（与
`score()` 同一份实现），展示不会与真实选词逻辑漂移。

**4. 别名表清理。**

内置表只保留一份源数据（`BUILT_IN_RAW` 派生查表 map 与设置页展示）；别名查询
改为使用随请求传递的 `SettingsStore` 快照（取词/强制来源/调试页同一份），
不再请求中途直读全局设置，对齐 v1.19.57 的快照约定。

测试：`TextMatchTest` 补 Unicode 标点；`ArtistAliasGuardTest` 补单边时长
（精确/包含、多艺人段）与 `scoreParts`；`ArtistAliasVariantsTest` 补旧键兼容。

---

## v1.20.5 · build296

### Alias candidates reach full marks, duration tie-break, multi-artist aliases / 别名候选可拿满分、时长同分排序、多艺人别名

**English**

**1. An alias-matched candidate can now score 1.000 when its artist *is* the alias.**

Scoring is `title 0.55 + artist 0.25 + duration 0.20`. For the same 287 s recording:
`我们的爱 — 飞儿乐团` got **1.000** (artist exact match to the broadcast name), while
`我们的爱 — F.I.R.飞儿乐团` got **0.988** — the alias guard accepted it but capped
the artist term at 0.95 (`0.55 + 0.25×0.95 + 0.20 = 0.9875`, displayed as 0.988).
Because the ladder checks threshold 1.00 across sources in order, a later source
holding the plain spelling pre-empted the earlier source's alias candidate
(e.g. Lrclib beating QQ's word-by-word result).

Now a guard-passed candidate's artist term is
`max(direct similarity, 0.95 floor, similarity(alias, candidate artist))`:
when the candidate artist normalizes to the alias itself it gets **1.0**, so the
QQ candidate also scores 1.000 and equal scores fall back to source order as
designed. Containment-only aliases (similarity below 0.95) keep the 0.95 floor.

**2. Equal scores are tie-broken by closer duration.**

`durationScore` gives the full 0.20 within ±2 s, so 287 s and 289 s candidates tie
(0.9875 each) and the old code let the source's return order pick between them.
Ranking now sorts by score descending, then by `|Δduration|` ascending (unknown
duration last), preserving input order on full ties. Applies to per-source pooling,
forced single-source selection and the debug candidate list. Cross-source ties
still follow source order.

**3. Multi-artist / feat. spellings now hit the alias table.**

The alias key used to be the normalized full artist string, so broadcasts like
`A/B`, `A、B`, `A & B` or `A feat. B` never matched an entry for `A`. The lookup
now also splits on `/ 、 , ， &` and `feat.` / `feat` / `featuring` (case-insensitive)
and replaces only the matched segment (`周兴哲/张三` → `Eric周兴哲/张三`), preserving
the other artists and separators. Duplicate segments are processed once; alias
search variants per source are capped at 6. The scoring guard accepts a candidate
when any of its artist segments matches the alias.

Tests: `ArtistAliasGuardTest` updated for full-mark aliases and extended with
containment-floor, multi-artist guard and ranking tie-break cases; new
`ArtistAliasVariantsTest` covers segment replacement, separators, feat., ordering
and duplicate handling.

**中文**

**1. 别名匹配的候选现在可以拿到 1.000。**

评分公式是 `歌名 0.55 + 歌手 0.25 + 时长 0.20`。同一首 287 秒的录音：
`我们的爱 — 飞儿乐团` 拿 **1.000**（歌手与播报名精确一致），而
`我们的爱 — F.I.R.飞儿乐团` 只有 **0.988** —— 别名护栏放行了，但歌手项被
封顶在 0.95（`0.55 + 0.25×0.95 + 0.20 = 0.9875`，显示为 0.988）。
八轮阈值的第一轮（1.00）按源顺序扫描：QQ 的 0.9875 不够格被跳过，
排在后面的源只要有一条普通拼写的 1.000 就直接命中（例如 Lrclib 抢在
QQ 逐字结果之前）。

现在护栏通过的候选，歌手项按
`max(直接相似度, 0.95 兜底, 别名与候选歌手相似度)` 计算：候选歌手归一化后
**就是别名**时拿到 1.0，QQ 那条同样 1.000，同分后按源顺序决定优先级。
仅包含关系的别名（相似度低于 0.95）仍由 0.95 兜底。

**2. 同分时按时长更接近精确值排序。**

`durationScore` 在 ±2 秒内给满 0.20，所以 287 秒与 289 秒候选同分
（都是 0.9875），旧实现同分先后纯看源返回顺序。现在排序改为：分数降序 →
`|Δ时长|` 升序（未知时长排最后）→ 保持输入顺序。用于源内候选池、强制来源
单选与调试页候选列表；跨源同分仍按源顺序。

**3. 多艺人 / feat. 写法现在能命中别名表。**

原来别名 key 用整串归一化歌手名，播报「A/B」「A、B」「A & B」「A feat. B」
时查不到针对 A 的别名。现在按 `/ 、 , ， &` 与 `feat.` / `feat` / `featuring`
（大小写不敏感）拆段逐段查表，命中时只替换该段
（「周兴哲/张三」→「Eric周兴哲/张三」），保留其它歌手与分隔符；重复段只处理
一次；每个源的检索变体上限为 6。打分护栏也允许候选歌手的任一段与别名吻合。

测试：`ArtistAliasGuardTest` 更新满分别名的期望并补充包含式兜底、多艺人护栏、
同分排序用例；新增 `ArtistAliasVariantsTest` 覆盖逐段替换、分隔符、feat.、
顺序与重复段。

---

## v1.20.4 · build295

### Fixes: lyric dim colour, cold-start backdrop, artist aliases / 修复：未唱行颜色、冷启动背景、歌手别名

**English**

**1. Sung and unsung lines look the same colour again.**

v1.20.2 had removed `dimColor` from non-active lines so only the 0.70 row alpha
separated them; the effective opacity ratio dropped from 4.94× to 1.43× and you
reported that sung and unsung lines looked like one colour. Non-active lines now
use `highlightColor` with `alpha × LYRIC_DIM_ALPHA (0.45)` again, still multiplied
by the 0.70 row alpha → **3.17×** (between v1.20.1's 4.94× and v1.20.3's 1.43×).
Word-by-word rows are unchanged.

**2. Cold-start backdrop showed a blocky mosaic for a fraction of a second.**

`FlowingLightFrames.current` was initialised with `buffer.asImageBitmap()`. That
wraps the same mutable Bitmap (no copy), so while the first `render(0)` was filling
`buffer` on a background thread (unblurred 92×133), Compose kept drawing it scaled
to the full screen — visible stair-stepped blocks until the first blurred frame
arrived (about 0.3 s on a cold start; hot starts and song switches were unaffected).
The initial frame is now the already-blurred `initialTexture` placeholder and the
first real frame fades in from it using the existing 700 ms cross-fade; `buffer` is
never exposed to the UI again (also removes the UI-read / background-write data race).

**3. Artist aliases actually take effect now.**

- **Cache bypass on alias edits.** Changing aliases triggered a reload, but the
  automatic path hit the positive (30-day) or negative (3-day) cache first, so a
  newly added alias did nothing until a manual reload or cache clear. When the
  alias map changes, the current track is now flagged for one forced refresh.
- **Aliases with no literal overlap (e.g. `周杰伦 → Jay Chou`).** The candidate is
  still scored against the broadcast artist, so the score was 0.75 and 0.688 with
  an unknown duration (below the 0.70 pool line). A restricted alias channel now
  accepts a candidate with an artist score floor of 0.95 **only if all three hold**:
  (a) it was returned by that alias variant's search, (b) its normalized artist
  matches the alias (equal or one contains the other), (c) title similarity ≥ 0.99
  and duration both known within 2 s — or both unknown.
- The alias input dialog now explains that multiple aliases are separated by
  commas (`，` / `,`) or `、`, and **not** by spaces or line breaks.

Also adds `ArtistAliasGuardTest` (12 JVM tests) covering the guard boundaries,
the score lift (0.75 → 0.9875; unknown durations 0.6875 → 0.984375) and the
alias-change detection; `docs/README.md` now indexes the six previously unlisted
reports (52 total).

**中文**

**1. 已唱行与未唱行又分不开颜色了（修复）。**

v1.20.2 把非当前行的 `dimColor` 去掉了，只剩整行 alpha 0.70 区分；
有效不透明度落差从 4.94× 掉到 1.43×，你反馈「唱的和没唱的一个颜色」。
现在非当前行恢复 `highlightColor` 的 `alpha × LYRIC_DIM_ALPHA(0.45)`，
仍与整行 0.70 相乘 → **3.17×**（介于 v1.20.1 的 4.94× 与 v1.20.3 的 1.43× 之间）。
逐字行逻辑不变。

**2. 冷启动打开时背景短暂出现马赛克色块（修复）。**

`FlowingLightFrames.current` 初值是 `buffer.asImageBitmap()` —— 它不复制像素，
直接包住可变的 `buffer`。首帧 `render(0)` 在后台线程原地写 92×133 的未模糊 buffer 时，
Compose 仍在把它放大铺屏 → 出现约 0.3 秒的台阶状粗块，直到首帧模糊完成才恢复
（热启动和切歌不触发）。现在初值改为已模糊的 `initialTexture` 占位图，
首帧到达时复用现有 700ms 淡化从占位淡入；`buffer` 不再交给 UI，
顺带消除 UI 读 / 后台写同一 Bitmap 的数据竞争。

**3. 歌手别名机制真正生效（修复）。**

- **改别名绕过缓存**：改别名虽会触发重新加载，但自动链路先命中正缓存（30 天）/
  负缓存（3 天），新加的别名当场不生效，必须手动重取或清缓存。现在别名表变化时
  为当前曲目登记一次强制刷新，自动绕过缓存重搜。
- **与原名无字面重合的艺名（如 周杰伦 → Jay Chou）**：候选仍按播报原名打分，
  总分只有 0.75，时长未知时 0.688（低于 0.70 入池线）。现在新增受限别名通道：
  仅当**三条同时满足**才把歌手项抬到 0.95 —— (a) 候选由该别名变体召回、
  (b) 候选歌手归一化后与别名相等或互为包含、(c) 歌名相似度 ≥0.99 且
  时长两边已知差 ≤2 秒（或两边都未知）。
- 别名输入框下新增说明：多个别名用逗号（`，` / `,`）或顿号分隔，
  **不要用空格或换行**。

另新增 `ArtistAliasGuardTest`（12 条 JVM 单测）：护栏各边界、抬分
（0.75 → 0.9875；时长未知 0.6875 → 0.984375）与别名变化判据；
`docs/README.md` 补登记了 6 份此前未索引的报告（共 52 份）。

---

## v1.20.3 · build294

### Build fix: local `const val` / 构建修复：局部 const

**English**

`v1.20.2` failed to compile:

```
e: HomeScreen.kt:1365 Modifier 'private' is not applicable to 'local variable'.
e: HomeScreen.kt:1365 Modifier 'const' is not applicable to 'local variable'.
```

I declared `private const val INACTIVE_ROW_ALPHA` inside composable scope. Kotlin
only allows `const` at file/object level — those modifiers cannot appear on a
local. Moved to the file-level constant block (next to `ACTIVE_FONT_SCALE` and
`LINE_HEIGHT_RATIO`, which is where the related values already live).

No behavioural change: the value is still 0.70, the reasoning still lives in that
constant's KDoc.

**中文**

`v1.20.2` 编译失败：

```
e: HomeScreen.kt:1365 Modifier 'private' is not applicable to 'local variable'.
e: HomeScreen.kt:1365 Modifier 'const' is not applicable to 'local variable'.
```

我把 `private const val INACTIVE_ROW_ALPHA` 写在了 composable 作用域里。
Kotlin 的 `const` 只允许在文件级或 object 内 —— 局部变量不能带这些修饰符。
已移到文件级常量区（`ACTIVE_FONT_SCALE`、`LINE_HEIGHT_RATIO` 旁边，
相关数值本来就在那里）。

行为不变：值仍是 0.70，推导仍写在该常量的 KDoc 里。

---

## v1.20.2 · build293

### Unsung lines were dimmed twice / 未唱行被压暗了两次

**English**

My own regression from v1.20.1, caught by your screenshot.

There are **two** alpha layers in the lyric list, and they do different jobs:

| Layer | Where | Controls |
| --- | --- | --- |
| ① whole row | `graphicsLayer { alpha }` | active row vs the rest |
| ② text colour | `highlightColor` / `dimColor` | sung vs unsung **within one line** (word-by-word) |

In v1.20.1 I changed ② from "overwrite with 0.45" to "original alpha × 0.45" to
fix the sung/unsung gap — but I never noticed ① had **already applied 0.45**. So
inactive rows got hit twice:

```
bright yellow: 0.627 × 0.45 (colour) × 0.45 (row) = 0.127
```

Before v1.20.1 it was `0.45 × 0.45 = 0.203`. That is why the unsung lines in your
screenshot are nearly invisible.

Fixed by raising ① from 0.45 to 0.70 while keeping ② at × 0.45:

```
0.627 × 0.45 × 0.70 = 0.197   (v1.20.0 was 0.203)
```

Why not drop ② entirely: the word-by-word path needs to distinguish sung from
unsung **inside a single line**, and ① is uniform across the row so it cannot do
that. Why not push ① to 1.0: inactive rows would then sit at 0.28 against the
active row's 0.62 — "which line is playing" would get blurry.

Also removed two now-dead parameters: `AppleLyricList.dim` and
`AppleLyricLine.dimColor` were declared but never read (the word-by-word path
builds its own colour from `highlightColor`). Leaving them would invite someone to
"fix" a value that has no effect.

**中文**

这是我自己在 v1.20.1 造成的回归，你的截图把它暴露出来了。

歌词列表里有**两层** alpha，管的是两件不同的事：

| 层 | 位置 | 管什么 |
| --- | --- | --- |
| ① 整行 | `graphicsLayer { alpha }` | 当前行 vs 其余行 |
| ② 字色 | `highlightColor` / `dimColor` | **行内**已唱 vs 未唱（逐字） |

v1.20.1 里我把 ② 从“覆盖成 0.45”改成“原 alpha × 0.45”，本意是修落差，
却没注意到 ① 已经应用过一次 0.45。于是非当前行被压了两次：

```
亮黄主题：0.627 × 0.45（字色） × 0.45（整行） = 0.127
```

而 v1.20.1 之前是 `0.45 × 0.45 = 0.203`。这就是你截图里未唱行几乎看不见的原因。

修法：① 从 0.45 提到 0.70，② 保持 × 0.45：

```
0.627 × 0.45 × 0.70 = 0.197   （v1.20.0 是 0.203）
```

为什么不干脆去掉 ②：逐字路径必须在**同一行内**区分已唱/未唱，而 ① 是整行统一的，
做不到行内区分。为什么不把 ① 拉到 1.0：那样非当前行只剩 0.28，与当前行的 0.62
差距变小，“正在唱哪一行”会变模糊。

顺带删掉两个已失效的参数：`AppleLyricList.dim` 与 `AppleLyricLine.dimColor`
只声明、从未读取（逐字路径是用 `highlightColor` 自己构造颜色的）。
留着会让人以为改它能生效。

---

## v1.20.1 · build292

### Lyrics colour was stuck on one value, and the dimmed lines were nearly as bright as the sung one / 歌词颜色被钉死，未唱行几乎和已唱一样亮

**English**

Two defects, both in the colour path. Your screenshots pinned them down exactly.

**1. "Confirming the initial colour" was treated as a choice.**

The colour wheel opens showing `autoColor` — the colour the contrast algorithm
derives for the current theme. If you open it, look, change nothing, and press
confirm, `onConfirm` returned that same value, and it was saved as a *user-chosen*
colour. From then on the lyrics never followed the artwork again.

The setting page then showed "fixed to `#605F5D`", and `#605F5D` is precisely the
auto colour for a light theme — which is why your screenshot showed RGB 96, 95, 93
and why you were sure you had never picked a colour. You hadn't. You confirmed one.

Fixed: a confirmed colour identical to `autoColor` (compared on RGB only — the
wheel has an opacity slider, so alpha must not take part) now means "restore
auto", and writes 0. Genuinely picking a different colour still works, and the
quick-swatch row keeps its old meaning since tapping a swatch is unambiguous.

**2. The sung and unsung lines were barely distinguishable.**

```kotlin
val lyricDim = lyricColor.copy(alpha = LYRIC_DIM_ALPHA)   // overwrite, not multiply
```

`lyricColor` already carries alpha — the minimum that just satisfies the 5.5
contrast ratio, about 0.51 on a dark theme. Overwriting it with 0.45 leaves a gap
of only **6 %**:

| Theme | sung α | unsung α (old) | gap |
| --- | --- | --- | --- |
| dark | 0.51 | 0.45 | **0.06** |
| light | 0.60 | 0.45 | 0.15 |

Now multiplied: `0.51 × 0.45 = 0.23`, a constant 55 % gap regardless of theme.
For a user-chosen colour (alpha 1.0) the result is still 0.45 — no change there.
The shorthand `copy(alpha = 0.45f)` in the word-by-word path had the same bug and
was fixed the same way.

**3. Also fixed: the non-word-by-word path forced alpha to 1.**

```kotlin
color = baseColor.copy(alpha = if (isActive) 1f else 0.45f)
```

For the active line this overwrote the algorithm's alpha (≈0.61 on light, ≈0.51 on
dark) with 1.0 — a fully opaque hard colour, which throws away the entire point of
v1.19.41 (translucent text that picks up the artwork beneath it). Now `baseColor`
is passed through unchanged; each branch already carries the right alpha.

**中文**

两个缺陷，都在取色链路上。你给的两张截图把它们钉得很准。

**1.「确认初值」被当成了「选择颜色」。**

色轮打开时显示的是 `autoColor` —— 也就是对比度算法按当前主题算出的那个色。
点开看一眼、什么都不改、点「确定」，`onConfirm` 回传的就是同一个值，
却被当成**用户自选色**存了下来。从此歌词颜色再也不跟封面走了。

设置页于是显示「已固定为 `#605F5D`」，而 `#605F5D` 正是浅色主题的自动色 ——
这就是你截图里 RGB 96,95,93 的来历，也解释了你为什么坚信自己没改过颜色。
你确实没改，你只是确认了一次。

修法：确认的颜色若与 `autoColor` 相同（**只比 RGB** —— 色轮带透明度滑条，
alpha 不该参与），就解释为「恢复自动取色」，写 0。真选了别的颜色照常生效；
快速色块那一行保持原语义，因为点某个色块是明确的表达。

**2. 已唱行与未唱行几乎分不出来。**

```kotlin
val lyricDim = lyricColor.copy(alpha = LYRIC_DIM_ALPHA)   // 覆盖，不是相乘
```

`lyricColor` 本身就带 alpha —— 那是"刚好满足 5.5 对比度"的最小值，
深色主题约 0.51。用 0.45 覆盖它，落差只剩 **6%**：

| 主题 | 已唱 α | 未唱 α（旧） | 落差 |
| --- | --- | --- | --- |
| 深色 | 0.51 | 0.45 | **0.06** |
| 浅色 | 0.60 | 0.45 | 0.15 |

改成相乘：`0.51 × 0.45 = 0.23`，与主题无关地恒为 55% 落差。
自定义色（alpha 1.0）相乘后仍是 0.45，这批用户完全不受影响。
逐字路径里的 `copy(alpha = 0.45f)` 有同一个问题，一并修了。

**3. 顺带修：非逐字路径把 alpha 强制成 1。**

```kotlin
color = baseColor.copy(alpha = if (isActive) 1f else 0.45f)
```

当前行这一分支把算法算出的 alpha（浅色约 0.61、深色约 0.51）覆盖成 1.0 ——
变成完全不透明的硬色，把 v1.19.41 的全部设计意图（半透明字色透出下方封面）
丢掉了。现在直接传 `baseColor`，两边各自的 alpha 都保留。

---

## v1.20.0 · build291

### Version bump to 1.20.0 / 版本号升到 1.20.0

**English**

Version number only — `1.19.212` → `1.20.0`. No code changes in this release.

Since the previous minor version the background went through four rounds of work,
so this marks the point where it settled:

- **v1.19.210** — the 500 ms cross-fade had **never run**, since it was written in
  v1.19.34. The frame object was recreated on every cover change
  (`remember(current, ...)`), so its fade state reset each time and the guard at
  the top of `onCoverChanged()` always returned early. Fixed by creating the
  object once and swapping material in place.
- **v1.19.211** — `createScaledBitmap` moved off the main thread (700 ms → split
  into `prepareSource` / `commitSource`), and the duration went 500 → 700 ms.
- **v1.19.212** — the remaining stutter was **not** frame drops: the alpha only
  advanced 17 times over 700 ms (the 24 fps compositing loop drove it), so each
  step jumped 6 % across the whole screen. Moved to Compose's `Animatable`
  (display refresh rate). Also fixed both layers being multiplied by alpha, which
  leaked 25 % of the underlying colour at the midpoint.
- **Not changed on purpose** — the player can briefly hand us its own dark
  placeholder cover before the real one arrives, which produces an extra
  short fade. Recognising placeholders by image features was **tried and
  rejected** earlier: this project's own logo scores 0.048 mean saturation and
  would be misclassified, and vinyl-style real covers get killed by the same
  test. Left as is.

**中文**

只改版本号 —— `1.19.212` → `1.20.0`。本次发版**没有任何代码改动**。

从上一个次版本号到现在，背景这块走了四轮，这个版本算是一个收束点：

- **v1.19.210** —— 500ms 交叉淡化**从未运行过**，从 v1.19.34 写下那天起就是死代码。
  帧对象每次换封面都被 `remember(current, ...)` 重建，淡化状态全部归零，
  `onCoverChanged()` 开头的守卫因此永远 early return。改为对象只建一次、就地换素材。
- **v1.19.211** —— `createScaledBitmap` 移出主线程（700ms → 拆成
  `prepareSource` / `commitSource`），时长 500 → 700ms。
- **v1.19.212** —— 剩下的卡顿**不是掉帧**：700ms 里 alpha 只前进 17 次
  （由 24fps 合成循环推进），每步整屏跳 6%。改由 Compose 的 `Animatable`
  跟着显示刷新率推进。同时修掉"两层都乘 alpha"导致中段漏 25% 底色。
- **刻意不改** —— 播放器可能在真封面到达前先给一张自己的深色占位图，
  于是多出一次短淡化。用图像特征识别占位图这条路线**早已试过并否决**：
  本项目自己的 logo 平均饱和度只有 0.048，会被误判；黑胶类真封面同样会被杀掉。
  维持现状。

---

## v1.19.212 · build290

### The stutter was a 24 Hz fade, not a slow frame / 卡顿来自 24Hz 的淡化，不是掉帧

**English**

"Better, but still a bit stuttery" — that ruled out my previous answer. Last
version I moved `createScaledBitmap` off the main thread; it helped, so that was
real, but it was not the whole thing.

So I stopped guessing and measured two things in the fade itself.

**1. The alpha only advanced 17 times over 700 ms.**

The fade progress was being driven by the compositing loop, and that loop runs
once every 42 ms (24 fps — same as Salt's `postInvalidateDelayed(42)`). So a
700 ms fade got:

```
700 / 42 ≈ 17 steps   →   6 % alpha change per step
```

The eye can detect roughly 0.4–0.6 %/255 of luminance change across a large area.
6 % is an order of magnitude past that — so the whole screen visibly stepped,
which reads as stutter **even though the frame rate was perfectly steady**.
That is why nothing that measures frame rate would ever find it.

Fixed by moving the interpolation to Compose's `Animatable`, which advances on
the display frame clock: 42 steps at 60 Hz (2.4 % each), 84 at 120 Hz (1.2 %).
The compositing loop keeps running at 24 fps — that is the *content* update rate
and it should stay there (Salt does the same). Content rate and opacity
interpolation are two separate things.

**2. Both layers were multiplied by alpha, so the middle leaked.**

This one I got wrong when I wrote the fade in v1.19.210:

```
old frame: alpha = 1-t      new frame: alpha = t
t = 0.5  →  25 % old + 50 % new + 25 % of the colour underneath
```

The "colour underneath" is the new cover's average colour (there is a
`Box(background = averageColor)` below). So mid-fade the screen was a quarter
average-colour — the colour visibly drifted and came back.

Fixed by drawing the bottom layer fully opaque and only multiplying the top one.
Now every `t` gives `(1-t) + t + 0 = 1`.

**Also fixed while in there:** the alpha is now read inside `graphicsLayer { }`,
which is a draw-phase scope. Reading it in the composable would have recomposed
two full-screen `Image`s on every animation frame; reading it in the layer
lambda only invalidates the layer.

**Test that pins this down:** `fadeStepCount` / `alphaJumpPerStep` are now real
functions, not comments. The test asserts that 24 Hz is more than twice as coarse
as 60 Hz — so if anyone routes the interpolation back through the 24 fps loop (or
throttles it), CI fails instead of the next person noticing on a phone.

**中文**

「更好一些，但还有点卡卡的」—— 这句话排除了我上一版的答案。上一版我把
`createScaledBitmap` 挪出了主线程；它确实有用（所以那是真的），但不是全部。

所以这次我不再猜，而是量化了两件事。

**1. 700ms 里 alpha 只前进了 17 次。**

淡化进度原本由合成循环推进，而那个循环每 42ms 跑一次（24fps，
与 Salt 的 `postInvalidateDelayed(42)` 相同）。于是 700ms 的淡化只有：

```
700 / 42 ≈ 17 步   →   每步 alpha 跳 6%
```

人眼在大面积上能察觉约 0.4~0.6%/255 的亮度变化。6% 超出一个数量级 ——
所以整屏是**一格一格地跳**，观感就是卡，**而帧率始终是稳的**。
这也是为什么任何"看帧率"的排查都发现不了它。

修法是把插值交给 Compose 的 `Animatable`，它跟着显示帧时钟走：
60Hz 下 42 步（每步 2.4%）、120Hz 下 84 步（每步 1.2%）。
合成循环仍以 24fps 运行 —— 那是**内容**更新率，本来就该是这个值
（Salt 也是）。内容更新与透明度插值是两件不同的事。

**2. 两层都乘了 alpha，所以中段漏底。**

这是我在 v1.19.210 里写错的：

```
旧帧 alpha = 1-t      新帧 alpha = t
t=0.5  →  25% 旧帧 + 50% 新帧 + 25% 它下面的颜色
```

"下面的颜色"是新封面的平均色（下面有一层
`Box(background = averageColor)`）。所以淡化中段整屏有 1/4 是平均色 ——
颜色会明显偏一下再回来。

修法是底层画满不透明、只让上层乘 alpha。现在任意 t 都满足
`(1-t) + t + 0 = 1`。

**顺带修的**：alpha 现在在 `graphicsLayer { }` 里读取，那是绘制阶段的作用域。
若在组合层读，动画每一帧都会重组两张全屏 `Image`；在图层 lambda 里读，
只有图层会失效。

**锁住这一点的测试**：`fadeStepCount` / `alphaJumpPerStep` 现在是真函数而不是
注释。测试断言 24Hz 的步进比 60Hz 粗一倍以上 —— 以后谁把插值改回 24fps 循环
（或给它加节流），CI 会红，而不是等下一个用户在手机上发现。

---

## v1.19.211 · build289

### Longer fade, and the stutter on track change / 淡化变长，以及切歌时的卡顿

**English**

Two separate things, and only one of them was about the duration.

**1. 500 ms → 700 ms.** A full-screen background transition is not a small
element; 400–800 ms is the usual range. 500 sat at the fast end, which is why it
read as "almost a cut". I did not go to 1000 ms: during a fade both the old and
the new frame are drawn at once, so a longer fade keeps that doubled cost around
for longer. 700 is clearly a transition without dragging it out.

**2. The stutter is not caused by the duration.** `Bitmap.createScaledBitmap`
was being called on the **main thread**. It lives in the code path that runs when
the cover changes:

```kotlin
frame.onCoverChanged()
frame.updateSource(...)   // first line: createScaledBitmap(...)  ← main thread
```

That is image resampling (173×173 here, so ~30k pixels through bilinear
interpolation), and it was competing with recomposition, layout and draw inside
the very frame that also starts the fade. Lengthening the fade only makes a
stutter last longer.

Fixed by splitting the swap into two steps:

- `prepareSource()` — `suspend`, resamples on `Dispatchers.Default`, **touches no
  state**, so it can leave the main thread safely.
- `commitSource()` — plain synchronous assignment, **no suspension point**.

The caller does `prepare` → `onCoverChanged` → `commit` in that order. Because
there is no suspension point between the last two, the fade start and the
material swap land in the same frame. Written the naive way (`withContext { scale }`
then assign), the fade would already be running while the old texture was still
in place — you would see the old cover fading, then the material changing
mid-fade.

One thing this explicitly does **not** change: which mesh preset each track gets.
That is `FlowingMeshPresets.pick(seedOf(current.texture))`, passed in as an
argument. Resampling and vertex selection are unrelated.

**中文**

这是两件不同的事，只有一件和时长有关。

**1. 500ms → 700ms。** 整屏背景过渡不是小元素，常见区间是 400~800ms。
500 在偏快的一端，所以看起来接近硬切。没有直接上 1000ms：淡化期间旧帧和
新帧**同时在绘制**，时长翻倍意味着这份双倍开销也持续两倍时间。
700 已经明确是"过渡"而不是"拖长"。

**2. 卡顿不是时长造成的。** 真正的原因是
`Bitmap.createScaledBitmap` 在**主线程**执行。它在换封面的那条路径上：

```kotlin
frame.onCoverChanged()
frame.updateSource(...)   // 第一行就是 createScaledBitmap(...)  ← 主线程
```

那是图像重采样（这里 173×173，约 3 万像素走双线性插值），而它和重组、
布局、绘制挤在**同一帧**里，那一帧恰好还要启动淡化。把淡化调长只会让
卡的过程持续更久。

修法是把换素材拆成两步：

- `prepareSource()` —— `suspend`，在 `Dispatchers.Default` 上做缩放，
  **不碰任何状态**，因此可以安全离开主线程。
- `commitSource()` —— 纯同步赋值，**没有挂起点**。

调用方按 `prepare` → `onCoverChanged` → `commit` 的顺序执行。
后两步之间没有挂起点，所以淡化起点与素材切换必然落在同一帧。
如果图省事写成「`withContext { 缩放 }` 然后赋值」，淡化会在旧纹理还在时
就开跑 —— 用户看到的是旧封面在淡、淡到一半材质突然变。

有一点明确没有动：**每首歌用哪组 mesh 顶点**。
那是 `FlowingMeshPresets.pick(seedOf(current.texture))` 作为参数传进去的，
和缩放、和线程都无关。

---

## v1.19.210 · build288

### The 500 ms cross-fade never ran — now it does / 500ms 交叉淡化从未生效，现已修好

**English**

You said switching tracks changed the background abruptly instead of fading.
Correct — and the fade had **never worked**, since v1.19.34 when it was written.

**Root cause.** The fade state (`previous`, `crossFade`, `fadeRequested`,
`coverChangeSeen`) lives on the `FlowingLightFrames` instance, but
`AlbumBackdrop` created that instance with:

```kotlin
val frame = remember(current, bw, bh, side, theme, meshSeed) { FlowingLightFrames(...) }
```

`current` is the cover, so **every cover change built a brand-new object**, and
every fade field reset to its initial value. `onCoverChanged()` began with:

```kotlin
if (!coverChangeSeen) { coverChangeSeen = true; return }
```

On a fresh object that is always true, so it *always* returned early. The fade
branch below it was unreachable — dead code that looked correct.

A second consequence: `elapsed` (the animation clock inside `loop()`) also reset,
so the three flowing-light layers jumped back to 0° on every track change. That
is why the change felt abrupt in *two* ways at once.

**Fix (option A).**

- `FlowingLightFrames` is now created **once** per `(bw, bh, side, theme)` — not
  per cover. Cover changes go through a new `updateSource()` that swaps texture,
  base colour, mesh vertices and the scaled bitmap in place.
- The guard in `onCoverChanged()` changed from "have I seen a cover change
  before" to **"do I have a previous frame"** (`lastFrame != null`). That is the
  condition actually needed, and unlike the old one it does not depend on how
  many times the method has been called.
- Fade timing moved into a new pure class `CrossFadeState`
  (`request()` / `advance()` / `finish()`), so the state machine is testable on
  the JVM. `FlowingLightFrames` now only moves the result into Compose state.

**Two concurrency details** that came with making the fields mutable: cover
swaps must replace the `meshVerts` **reference** (never mutate elements in
place, or the render thread can see a half-written grid), and `render()` takes a
one-frame snapshot of the three source fields so a single frame cannot mix
"old texture, new base colour".

**Result:** 500 ms linear cross-fade between old and new cover, and the flowing
light keeps its phase across track changes.

**中文**

你说切歌时背景是突兀地变、没有淡化。确实如此 —— 而这个淡化**从未生效过**，
从 v1.19.34 写它的那天起就没有。

**根因。** 淡化状态（`previous` / `crossFade` / `fadeRequested` /
`coverChangeSeen`）挂在 `FlowingLightFrames` 实例上，而 `AlbumBackdrop` 用

```kotlin
val frame = remember(current, bw, bh, side, theme, meshSeed) { FlowingLightFrames(...) }
```

创建它。`current` 是封面，所以**每换一张封面就造一个全新对象**，淡化相关的
字段全部回到初始值。而 `onCoverChanged()` 开头是

```kotlin
if (!coverChangeSeen) { coverChangeSeen = true; return }
```

在新对象上恒为真，于是**每次都 early return**，下面的淡化分支永远到不了 ——
一段看起来完全正确的死代码。

还有第二个后果：`loop()` 里的 `elapsed`（动画时钟）也归零，
三层流光角度每切一次歌就跳回 0°。所以那种"突兀"其实是两个原因叠加。

**修法（方案 A）。**

- `FlowingLightFrames` 现在按 `(bw, bh, side, theme)` **只创建一次**，
  不再随封面重建。换封面走新的 `updateSource()`，就地替换纹理、基色、
  mesh 顶点与缩放图。
- `onCoverChanged()` 的守卫从「见过换封面吗」改成
  **「手上有上一帧吗」**（`lastFrame != null`）。这才是这里真正需要的条件，
  而且它不像旧判据那样依赖"方法被调用了几次"。
- 淡化计时抽到新的纯类 `CrossFadeState`（`request()` / `advance()` /
  `finish()`），状态机可在纯 JVM 上测试。`FlowingLightFrames` 只负责把结果
  搬到 Compose 状态里。

**随之而来的两个并发细节**：`meshVerts` 换封面时必须**整体替换引用**
（不能原地改元素，否则渲染线程可能读到写了一半的网格）；
`render()` 取一次三字段快照，保证同一帧不会「纹理旧、基色新」。

**结果**：新旧封面之间 500ms 线性交叉淡化，且流光相位跨切歌保持连续。

---

## v1.19.209 · build287

### Build fix: `AnimatedVisibility` resolved to the `ColumnScope` extension / 构建修复：`AnimatedVisibility` 被解析成 `ColumnScope` 扩展

**English**

```
e: HomeScreen.kt:692:13 'fun ColumnScope.AnimatedVisibility(...)' cannot be
   called in this context with an implicit receiver.
```

The progress hint lives inside a `Box`, but the enclosing composable is a
`Column`, so `ColumnScope` is an implicit receiver in scope. `ColumnScope` has
its own `AnimatedVisibility` extension, and the short name resolved to **that**
one — which cannot be called from inside the `Box`.

Fixed by using the fully-qualified name
(`androidx.compose.animation.AnimatedVisibility`), which skips extension
resolution and binds to the top-level overload. The now-unused import was
removed.

**中文**

```
e: HomeScreen.kt:692:13 'fun ColumnScope.AnimatedVisibility(...)' cannot be
   called in this context with an implicit receiver.
```

那条进度提示放在 `Box` 里，但外层 composable 是 `Column`，所以 `ColumnScope`
是一个隐式接收者。而 `ColumnScope` 有自己的 `AnimatedVisibility` 扩展，
短名优先解析到了**它** —— 那个重载在 `Box` 内部不能调用。

改用全限定名（`androidx.compose.animation.AnimatedVisibility`）跳过扩展解析，
绑定到顶层的那个重载。同时删掉因此变为未使用的 import。

---

## v1.19.208 · build286

### Refetch now dims the lyrics instead of staying silent / 重取时把歌词淡化，不再毫无反馈

**English**

Two things, from your four observations.

**1. "Clear pinned source" did not refetch — fixed.**

Your report narrowed it to one line. Both debug-page actions change settings;
only `applyOverride` ("Use this candidate") ended with a direct
`refresh(force = true)`. Clear did not — I had reasoned that "`sourceOverride`
goes from set to unset, so `Config` must change and the automatic pipeline will
certainly fire". That was half right: the pipeline *does* fire, but it carries the
one-shot forced intent, and **that intent expires after 3 seconds**. Walking back
from the debug page easily takes longer, so the pipeline fell back to
`forceRefresh = false`, hit the old cache (including the `forced:` namespace), and
the lyrics looked unchanged. Pressing Refetch worked because it bypasses the
cache itself.

Clear is now written exactly like Use-this-candidate: change the setting, then
`refresh(force = true)`.

**2. Refetch had no visual feedback — dimming added.**

The reason Refetch looked dead: `EmptyHint` ("Fetching lyrics…") is only shown
when `lines.isEmpty()`, and v1.19.191 deliberately *keeps* the old lyrics while
reloading. So whenever a lyric was on screen, the loading hint could never
appear.

| Approach | During refetch | Problem |
| --- | --- | --- |
| Clear + loading hint | blank | the flash-blank v1.19.191 fixed |
| Spinner bar | old lyrics + bar | extra layout, cramped on narrow screens |
| **Dim the lyrics** | old lyrics, faded | none |

The lyric block now fades to `alpha = 0.4` over 200 ms and a small
"Refetching…" line fades in at the top of the lyric area. Layout does not change;
only alpha is animated, so there is no hard cut between old and new lyrics.

The predicate is a pure function, `LyricEngine.shouldDimLyricDuringLoad(status,
hasLyric)`, requiring **both** `status == LOADING` **and** a lyric present. No
lyric ⇒ no dimming (that case already shows the loading hint). Four new tests
cover it, including an exhaustive check that none of the other five statuses
dim — which is what stops a future edit from writing "only check hasLyric" and
leaving the whole lyrics page permanently 40% dark.

**中文**

两件事，来自你的四条观察。

**1.「清除来源」不会重新取词 —— 已修。**

你的报告把它缩到了一行。调试页两个动作都改设置，但只有 `applyOverride`
（用此候选）末尾有直接调用的 `refresh(force = true)`，清除没有 ——
我当时推断"`sourceOverride` 从有变无，`Config` 必然变化，自动链路一定会触发"。
那只对了一半：自动链路**确实**会触发，但它带着一次性强制意图，
而那个意图 **3 秒后就过期**。从调试页走回歌词页轻易超过 3 秒，
于是自动链路退回 `forceRefresh = false`、命中旧缓存（含 `forced:` 命名空间），
歌词看起来没变。点重取能生效，是因为它自己绕过缓存。

现在「清除」与「用此候选」写法完全一致：改设置 + 直接 `refresh(force = true)`。

**2. 重取没有任何视觉反馈 —— 已加淡化。**

重取看起来像"没反应"的原因：`EmptyHint`（「正在获取歌词…」）
只在 `lines.isEmpty()` 时显示，而 v1.19.191 刻意在重新加载时**保留**旧歌词。
于是只要屏幕上有歌词，那条加载提示永远不可能出现。

| 做法 | 重取期间 | 问题 |
| --- | --- | --- |
| 清空 + 加载提示 | 空白 | 正是 v1.19.191 修掉的闪空 |
| 加进度条 | 旧歌词 + 条 | 额外占布局，窄屏挤 |
| **淡化歌词** | 旧歌词变淡 | 无 |

歌词块现在在 200ms 内淡到 `alpha = 0.4`，同时歌词区顶部淡入一行小字
「正在重新获取…」。布局完全不变，只动 alpha，所以没有新旧歌词硬切。

判据是纯函数 `LyricEngine.shouldDimLyricDuringLoad(status, hasLyric)`，
要求**同时**满足 `status == LOADING` 与"有歌词"。没有歌词就不淡化
（那种情况本来就在显示加载提示）。新增 4 条测试，
其中一条穷举其余五种状态都不得淡化 —— 防的正是"只判断 hasLyric"
这种写法把整个歌词页永久压暗 40%。

---

## v1.19.207 · build285

### "Use this source" removed from candidate cards / 候选卡片移除「用此源」

**English**

You pointed out that in the candidate list, **every card already belongs to the
source you searched with** — the list is the output of "Search with QQ Music",
so each candidate's `sourceId` is that same source. The two buttons therefore
pinned the same source:

```
Use this source    → applyOverride(key, sourceId, null)       // source only
Use this candidate → applyOverride(key, sourceId, candidate.id) // source + this one
```

The only difference was whether a specific candidate is pinned. Picking "Use this
source" discards the row you just chose and lets the source re-rank its own
candidates — the opposite of what clicking that row means. Two buttons whose
labels differ by one character also invite mis-taps.

Removed "Use this source". The remaining button keeps the **same visual as the
old primary action**: `surfaceContainerHighest` rounded chip with `primary` text
(previously "Use this candidate" was `subtle = true` — transparent background,
`onSurfaceVariant` grey — because it was the secondary action). With only one
action left, it should look like the primary one.

`CandidateCard` loses its `onUseSource` parameter; `applyOverride` now takes a
non-null `candidateId`, since "pin the source without a candidate" is no longer
reachable from this screen.

**Rollback status.** The earlier rollback (to v1.19.188 behaviour) was staged
locally but **never pushed**, and has now been discarded at your request — the
working tree is back to v1.19.206. Nothing on the remote was affected.

**中文**

你指出：候选列表本身就是「用某个源搜索」的产物 —— 每张卡片的 `sourceId`
都等于你搜索时用的那个源，所以两个按钮锁定的**是同一个源**：

```
用此源   → applyOverride(key, sourceId, null)        // 只锁源
用此候选 → applyOverride(key, sourceId, candidate.id)  // 锁源 + 这一条
```

区别只在"要不要指定具体候选"。而点「用此源」会把你刚选的这一条丢掉、
让源再按得分自己挑一次 —— 那与点这一行的意思正好相反。
两个按钮文案只差一个字并排放着，也容易误点。

已删除「用此源」。保留的那个按钮**沿用原来主操作的视觉**：
`surfaceContainerHighest` 底色圆角小框 + `primary` 色字。
（原来「用此候选」是 `subtle = true`，透明底 + `onSurfaceVariant` 灰字，
因为它是次要动作；现在只剩一个动作，它才是主操作。）

`CandidateCard` 去掉 `onUseSource` 参数；`applyOverride` 的 `candidateId`
改为非空 —— 从本页已经无法表达"只锁源不锁候选"了。

**回滚状态**：先前那次回滚（退回 v1.19.188 行为）只在本地暂存，
**从未推送**，现已按你的要求丢弃 —— 工作区回到 v1.19.206。远端未受影响。

---

## v1.19.206 · build284

### Build fix: nullable `TrackInfo` used before the null check / 构建修复：判空之前用了可空 track

**English**

```
e: LyricEngine.kt:653:53 Only safe (?.) or non-null asserted (!!.) calls are
   allowed on a nullable receiver of type 'TrackInfo?'
```

In `load()`, `forcedIntentActive(track.key())` was evaluated before the
`track == null || track.isBlank()` guard. Moved the guard to the top of the
function (it also had to cancel the pending job and clear the state, which is
the same work it did at the bottom) and the intent check now sits after it.

This is the recurring cost of having no JDK locally: the whole project compiles
only in CI, so a nullability mistake costs a full release cycle. Recorded here
rather than silently fixed.

**中文**

```
e: LyricEngine.kt:653:53 Only safe (?.) or non-null asserted (!!.) calls are
   allowed on a nullable receiver of type 'TrackInfo?'
```

`load()` 里 `forcedIntentActive(track.key())` 被写在了
`track == null || track.isBlank()` 这个判空**之前**。
现在把判空提到函数开头（它要做的事 —— 取消在途 job、清 state —— 与原先在
末尾时完全相同），意图检查放在它之后。

这是本机无 JDK 的固定代价：整个项目只能在 CI 编译，一个空安全笔误就是一轮发布。
如实记下来，而不是悄悄改掉。

---

## v1.19.205 · build283

### Picking a source now actually refetches / 选定歌词源后真正重新取词

**English**

You reported three symptoms over two rounds. They turned out to be the same
mechanism, and my first two attempts each fixed one and broke another:

1. "Refetch does nothing."
2. "After picking a source, the source name changes but the lyrics don't."
3. "After picking a source I have to press Refetch again."

**Why.** `fetch()` and `load()` both begin with `loadJob?.cancel()`, and three
parties share that one slot: the Refetch button, the automatic pipeline
(triggered by config changes), and the backoff retry. Last writer wins.

Picking a source hits two of them at once:

```kotlin
SettingsStore.update { ...sourceOverride... }   // ① synchronous
LyricEngine.refresh(force = true)               // ② immediate refetch
```

① mutates a `StateFlow` whose subscriber is the automatic pipeline; it runs
`load(forceRefresh = false)` on a later dispatch. ② enters `fetch` right away.
Depending on the ordering, either request cancels the other.

**v1.19.203 made it worse.** It made the automatic pipeline "stand down" —
meaning that trigger did nothing at all, leaving `refresh` as the only source.
When that one failed, nothing happened, which is your symptom 3.

**Now: one path, and the intent is shared.** The debug page's actions
(Pin source / Pin candidate / Clear) no longer call `refresh`. They register a
one-shot "bypass cache for this track" intent, then change the setting. The
automatic pipeline reads that intent and upgrades its own load to
`forceRefresh = true`.

The key property: **both paths now produce the same result**, so it no longer
matters which one wins or which one cancels the other. That is more robust than
asking one side to yield, because yielding creates a window where nobody works.

Two details that only showed up on closer inspection:

- **Order matters.** The intent is registered *before* the setting change.
  `SettingsStore.update` writes the `StateFlow` synchronously, so a subscriber
  dispatched in between would otherwise miss the intent and fall back to cache.
- **"Same source, different candidate" does not change `Config`.** The automatic
  pipeline deduplicates on `Config`, which contains `sourceOverride`. Re-picking
  a different candidate of the *same* already-pinned source leaves that map
  unchanged, so the pipeline never fires. That case therefore still calls
  `refresh` directly — it is the only path that produces a signal.

The intent also expires after 3 seconds. `finally` clears it in the normal case,
but two paths can leave it behind (the pipeline never fires, or the request is
aborted), and a leftover intent would make that track re-fetch from the network
on *every* later load. `ForcedReloadIntentTest` covers both dimensions —
track match and expiry — including the clock-going-backwards case, which is
deliberately treated as "still active": an extra request costs traffic, a
silently dead "Pin source" costs the feature.

**中文**

你分两轮报了三个症状，其实是同一套机制，而我前两次修法各修好一个、弄坏另一个：

1. 「重取点了没反应」
2. 「换了源，源名变了歌词没变」
3. 「换完源必须再点一次重取」

**根因**：`fetch()` 与 `load()` 开头都是 `loadJob?.cancel()`，而有三方在抢
这一个槽位 —— 重取按钮、自动链路（配置变化触发）、退避重试。谁写最后谁赢。

换源同时踩中前两条：

```kotlin
SettingsStore.update { ...sourceOverride... }   // ① 同步
LyricEngine.refresh(force = true)               // ② 立刻重取
```

①改的是 `StateFlow`，它的订阅者是自动链路，会在稍后派发里跑
`load(forceRefresh = false)`；②马上进入 `fetch`。谁取消谁取决于时序。

**v1.19.203 让它更糟**：它让自动链路「让路」= 那一趟什么都不做，
于是只剩 `refresh` 一个来源。它一失败就毫无反应 —— 就是你的症状 3。

**现在：只留一条路径，且共享意图。** 调试页三个动作（用此源 / 用此候选 /
清除）不再调 `refresh`，而是先登记一个一次性「这首歌绕过缓存」意图，
再改设置；自动链路读到意图就把自己那次升级为 `forceRefresh = true`。

关键性质：**两条路径的结果现在一致**，所以谁赢、谁取消谁都不再有影响。
这比让某一方退让更稳 —— 退让会制造「两边都不干活」的空档。

两个只有细看才会发现的细节：

- **顺序不能反**。意图必须在改设置**之前**登记：`SettingsStore.update`
  是同步写 `StateFlow`，中间到达的订阅者会读不到意图而走缓存。
- **「同一个源换候选」不会改变 `Config`**。自动链路按 `Config` 去重，
  而 `Config` 含 `sourceOverride`；已 pin 源 A 时再选 A 的另一个候选，
  那个映射不变 ⇒ 链路根本不触发。所以这种情形仍然直接调 `refresh` ——
  它是唯一有信号的路径。

意图还有 3 秒过期。正常由 `finally` 清，但有两条路径会漏（链路没触发、
请求被中断），而残留的意图会让这首歌**每次**加载都重新联网。
`ForcedReloadIntentTest` 覆盖两个维度（曲目匹配、是否过期），
包括时钟回拨 —— 那种情况刻意判为「仍有效」：
多一次请求只是费点流量，而「用此源」静默失效是功能没了。

---

## v1.19.204 · build282

### Build fix: a Markdown table inside an XML comment / 构建修复：XML 注释里写了 Markdown 表格

**English**

`AndroidManifest.xml` failed to parse: `The string "--" is not permitted within comments`.
Documenting the three removed permissions, I wrote a Markdown table in the
comment — and a table's separator row (`| --- | --- | --- |`) is literally a run
of hyphens, which XML forbids inside `<!-- -->`.

Rewritten as an indented list. The comment now also records the constraint
itself, so the next person documenting a permissions change does not repeat it.

Nothing else changed; the manifest edit is byte-identical in meaning.

**中文**

`AndroidManifest.xml` 解析失败：`The string "--" is not permitted within comments`。
我在注释里用 Markdown 表格记录那三条被删的权限，而表格的分隔行
（`| --- | --- | --- |`）就是一串减号，XML 的 `<!-- -->` 里明令禁止。

改成缩进列表。注释里同时把这个约束本身也写了下来，
免得下一个人记录权限改动时再踩一次。

其余内容未变，manifest 的语义与改前完全一致。

---

## v1.19.203 · build281

### Manual refetch was being cancelled by the pipeline it triggered / 手动重取被它自己触发的管线取消

**English**

Two reports, one cause.

1. The **Refetch** button on the lyrics page did nothing — no loading state, no
   network call.
2. In the debug page, picking a different lyric source and applying it changed
   the **source caption** under the album name, but the lyrics stayed exactly the
   same — and they were clearly not from the newly chosen source.

`refresh(force = true)` and the automatic pipeline (`combine(track, configFlow)`
in `startFetchPipeline`) share **one** `loadJob` slot, and `fetch()` starts with
`loadJob?.cancel()`. Whoever writes the slot last cancels the other.

That is harmless when only the button is involved. But `applyOverride` does:

```kotlin
SettingsStore.update { ...sourceOverride... }   // ① synchronous in-memory write
LyricEngine.refresh(force = true)               // ② immediate forced refetch
```

① mutates a `StateFlow`, whose subscriber — the **automatic** pipeline — will
run `load(forceRefresh = false)` on a later dispatch. ② enters `fetch` right
away. Two orderings are possible:

```
A: ② creates the job → ①'s pipeline arrives → cancels ② → forceRefresh=false
   result: the cache hit wins ⇒ lyrics unchanged, while fromSourceId comes from
   the newer run ⇒ "source name changed, lyrics did not"
B: ①'s pipeline creates the job → ② arrives → cancels it → forced path runs (correct)
```

So the behaviour is intermittent, which matches "sometimes it works".

The Refetch button loses the same race against `retryIfUnresolved` and the
backoff retry — both use `force = false`.

**Fix.** A one-shot `forcedRefreshKey` records "the user just demanded a forced
refetch of this track". Before starting a `forceRefresh = false` request, the
automatic path checks it and **stands down** if it matches. The key is cleared in
a `finally` inside the forced request, so it swallows exactly one automatic
request and cannot permanently block later loads of the same track (which would
be a worse bug: "this song can never fetch lyrics again").

### Music haptics removed entirely / 音乐触感功能整体删除

Removed at your request, together with everything that only existed for it:

- The whole `music/haptics` package (25 files: audio capture, FFT analysis,
  onset detection, haptic engines, the foreground service).
- `MusicHapticsPage`, the `SettingsPage.LAB` entry (**the Labs page is gone** —
  it had no other occupant, and an empty top-level entry just shows a blank
  screen), its route, and its summary branch.
- Three permissions that **only** this feature used: `VIBRATE`,
  `RECORD_AUDIO`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`. Nothing else in the app
  references `Vibrator`, `AudioRecord` or `MediaProjection`.
- Five `haptics*` settings (enabled / intensity / sensitivity / lyric fallback /
  power saving) and their JSON read/write. Leftover keys in an old
  `settings.json` are simply ignored — we only read known names, so no migration
  is needed.
- Two orphaned drawables (`ic_cat_lab`, `ic_cat_haptics`) and two audio-analysis
  benchmarks in `PerformanceBaselineTest` (they instantiated the deleted classes
  and would not compile).
- The README sections describing the feature and its microphone permission, in
  both languages.

**Kept on purpose:** `uiHapticsEnabled` ("tap haptics") is a **separate**
feature. It goes through Compose's `LocalHapticFeedback` → the view system's
`performHapticFeedback`, which needs **no `VIBRATE` permission** and no service.
Removing it because it shares the word "haptics" would have been a mistake.

### Test-hygiene cleanups / 测试卫生清理

- **Deleted `CustomFontCoverageTest` entirely.** It called **no production code**
  at all: one assertion compared two hand-written list literals to each other
  (`usedWeights` vs `declaredWeights`, both hard-coded to the same four strings),
  another compared two string constants. It also documented a function
  (`CustomFont.familyOf`) that **no longer exists** — the real one is
  `weightedFamily`, which derives its weights dynamically. It was worse than no
  test: it advertised protection that did not exist. Real coverage lives in
  `CustomFontWeightTest` and `CustomFontFvarTest`, which call production.
- **`Theme.tierOf` is now `internal`.** `CustomFontWeightTest` used to keep a
  hand-written copy of it (it was `private`), which is the exact failure mode
  this project already hit in v1.19.187 — test and production drifted and the
  test stayed green while the product was wrong. The test now calls the
  production function; only a thin wrapper unwraps `FontWeight` to `Int`.
  `internal` has no effect on the shipped APK (R8 still inlines it).

**中文**

两个报障，一个根因。

1. 歌词页的**重取**按钮点了没反应 —— 没有加载态，也没发网络请求。
2. 调试页里换一个歌词源并「选用」，返回后专辑名下的**源名字变了**，
   但歌词一模一样，而且明显不是新选那个源的。

`refresh(force = true)` 与自动链路（`startFetchPipeline` 里的
`combine(track, configFlow)`）共用**同一个** `loadJob` 槽位，而 `fetch()`
开头就是 `loadJob?.cancel()`。谁最后写这个槽位，谁就把对方取消掉。

只有一个按钮参与时这没问题。但 `applyOverride` 的顺序是：

```kotlin
SettingsStore.update { ...sourceOverride... }   // ① 同步改内存
LyricEngine.refresh(force = true)               // ② 立刻强制重取
```

①改的是 `StateFlow`，它的订阅者（**自动**链路）会在稍后的派发里跑
`load(forceRefresh = false)`；②马上进入 `fetch`。两种时序都可能：

```
A：② 建 job → ①的自动链路后到 → 取消 ② → forceRefresh=false
   结果：命中缓存 ⇒ 歌词没变，而 fromSourceId 来自新一次运行
   ⇒「源名变了、歌词没变」
B：①的自动链路先建 job → ② 后到 → 取消它 → 强制路径生效（正确）
```

所以现象是**间歇的**，与「有时管用有时不管用」吻合。

重取按钮则是被 `retryIfUnresolved` 和退避重试顶掉 —— 两者都是 `force = false`。

**修法**：加一个一次性代号 `forcedRefreshKey`，记录「用户刚要求强制刷新这首歌」。
自动链路在发起 `forceRefresh = false` 请求前先查它，命中就让路。
代号在强制请求的 `finally` 里清掉 —— 只吞一次自动请求，
不会永久拦住同一首歌的后续加载（那会导致「这首歌再也取不到词」，比原 bug 更糟）。

### 音乐触感功能整体删除

按你的要求下线，连带清掉**只**为它存在的东西：

- 整个 `music/haptics` 包（25 个文件：音频捕获、FFT 分析、瞬态检测、
  触感引擎、前台服务）。
- `MusicHapticsPage`、`SettingsPage.LAB` 入口（**实验室页面一并删除** ——
  它只有这一个住户，留着空的一级入口只会让用户点进去看见空白）、
  路由与摘要分支。
- 三条**只有**这个功能用到的权限：`VIBRATE`、`RECORD_AUDIO`、
  `FOREGROUND_SERVICE_MEDIA_PROJECTION`。全项目再无 `Vibrator` /
  `AudioRecord` / `MediaProjection` 引用。
- 五个 `haptics*` 设置项（总开关 / 强度 / 灵敏度 / 歌词回退 / 省电）及其
  JSON 读写。旧 `settings.json` 里残留的键会被**静默忽略**（我们只按已知
  键名取值），不需要迁移逻辑。
- 两个孤立图标（`ic_cat_lab`、`ic_cat_haptics`），以及
  `PerformanceBaselineTest` 里两条音频分析基准（它们实例化已删除的类，
  留着不能编译）。
- README 里描述该功能与麦克风权限的两段（中英各一段）。

**刻意保留**：`uiHapticsEnabled`（「点击触觉反馈」）是**另一个**功能，
走 Compose 的 `LocalHapticFeedback` → 视图系统的 `performHapticFeedback`，
**不需要 `VIBRATE` 权限**、不需要服务。因为名字里都有 "haptics" 就一起删掉，
那是个错误。

### 测试卫生清理

- **整个删除 `CustomFontCoverageTest`**。它**一处都没调用生产代码**：
  一条断言是把手写的两个列表常量互相比（`usedWeights` 与 `declaredWeights`
  都被硬编码成同样四个字符串），另一条比两个字符串常量。
  它还描述了一个**已经不存在的函数**（`CustomFont.familyOf`），
  真正的实现叫 `weightedFamily` 且字重是动态生成的。
  它比没有测试更糟：它宣称了并不存在的保护。
  真正的覆盖在 `CustomFontWeightTest` 与 `CustomFontFvarTest`，它们调生产。
- **`Theme.tierOf` 改为 `internal`**。`CustomFontWeightTest` 原先留了一份
  手写副本（因为它是 `private`）—— 而这正是本项目 v1.19.187 栽过的坑：
  测试与生产各写一份，测试全绿而产品是错的。现在测试直接调生产函数，
  只剩一个薄包装把 `FontWeight` 拆成 `Int`。
  `internal` 对最终 APK 无影响（R8 照样内联）。

---

## v1.19.202 · build280

### Solid lyric color was compositing onto its own RGB / 不透明歌词色被合成到了自己的 RGB 上

**English**

`AlbumTextColor.textColorFor` is the opaque variant used by UI that cannot
accept translucency — player-bar button tints and the settings color-wheel
preview. It ended with:

```kotlin
return ContrastColor.compositeOver(t, alpha, rgb)   // rgb = t's own RGB!
```

The third parameter is the **background**. Passing `t`'s own RGB makes the
blend a no-op:

```
r = t.r × a + t.r × (1 − a) = t.r      (identity, independent of a)
```

So the only thing it did was force alpha to 255. And since `t` — the result of
`translucentTextColorFor` — always has a pure white or pure black base, the
function **always returned `#000000` or `#FFFFFF`**. The carefully bisected
minimum alpha was discarded entirely.

Measured overshoot (background → expected vs actual):

| Background | Should return | Actually returned | Required contrast | Actual contrast |
| --- | --- | --- | --- | --- |
| white | `#686868` | `#000000` | 5.57 | **21.00** |
| dark gray | `#BDBDBD` | `#FFFFFF` | 5.52 | **10.37** |
| dark blue | `#9DA2B7` | `#FFFFFF` | 5.53 | **13.94** |

Contrast far above the 5.5 target is not "better" — it means the color stopped
being a tuned neutral and became a hard black-or-white. The colour information
was lost too: a dark blue cover should yield a faintly blue `#9DA2B7`, but got
pure white, so the player bar and the lyrics adopted different tones.

**Why the existing test missed it.** `LyricThemeTest` had
`solid and translucent share rgb for same background`, asserting the two RGBs
match within 1. Its comment even "proved" the behaviour:
`r = t.r × a + t.r × (1 − a) = t.r`, calling the identity a correctness argument.
The equation was right; the identity *was* the bug. The test has been rewritten
to assert that the opaque version differs from the translucent one, still meets
the contrast target, and lands channel-wise between foreground and background.

**Lesson.** When an expression repeats the same `x` twice, as in
`x = a × x + b × (1 − a)`, that identity is itself a signal that one argument
was passed wrong — not a proof of correctness.

**中文**

`AlbumTextColor.textColorFor` 是给"吃不了半透明"的 UI 用的不透明版本 —— 播放条
按钮 tint、设置页色轮预览。它最后一行是：

```kotlin
return ContrastColor.compositeOver(t, alpha, rgb)   // rgb 是 t 自己的 RGB！
```

第三个参数是**背景**。传成 `t` 自己的 RGB 后，混合变成空操作：

```
r = t.r × a + t.r × (1 − a) = t.r      （恒等，与 a 无关）
```

也就是说它唯一做的事是把 alpha 强制成 255。而 `t`（`translucentTextColorFor`
的结果）的基准色恒为纯白或纯黑，于是本函数**永远返回 `#000000` / `#FFFFFF`**，
那套精心二分出来的最小 alpha 被整条丢掉。

实测过冲（背景 → 应返回 vs 实际返回）：

| 背景 | 应返回 | 实际返回 | 应有对比度 | 实际对比度 |
| --- | --- | --- | --- | --- |
| 纯白 | `#686868` | `#000000` | 5.57 | **21.00** |
| 深灰 | `#BDBDBD` | `#FFFFFF` | 5.52 | **10.37** |
| 深蓝 | `#9DA2B7` | `#FFFFFF` | 5.53 | **13.94** |

对比度远高于 5.5 不是"更清楚"，而是"从调好的中性色退化成了黑白硬碰"。
颜色信息也一起丢了：深蓝封面本该压出微微偏蓝的 `#9DA2B7`，实际给纯白，
播放条与歌词页的色调因此裂开。

**为什么现有测试没抓到**：`LyricThemeTest` 里有条
`solid and translucent share rgb for same background`，断言两者 RGB 相同（容差 1），
注释甚至把 `r = t.r × a + t.r × (1 − a) = t.r` 当成正确性证明。
式子是对的，但那个**恒等本身就是 bug**。已重写为：
不透明版必须与半透明版不同、仍满足对比度、且逐通道落在前景与背景之间。

**教训**：式子里同一个 `x` 出现两次（`x = a × x + b × (1 − a)`）时，
它的"恒等"是**参数传错**的信号，不是正确性证明。

---

## v1.19.201 · build279

### Overlay drag: stop discarding sub-pixel movement, cache screen metrics / 悬浮窗拖动：不再丢弃亚像素位移，缓存屏幕度量

**English**

Two independent causes behind the same complaint: the desktop-lyrics window "can
be dragged, but it does not follow your finger". Neither was visible in a code
read — both are arithmetic and call-frequency problems, so they show up only as
a feel defect, never as an exception.

**1. Sub-pixel movement was thrown away every frame**

`LayoutParams.x/y` are `Int` (pixels), while Compose's `detectDragGestures`
hands over a `Float` delta every frame. The code was:

```kotlin
params.x += dx.toInt()   // Float.toInt() truncates toward zero
params.y += dy.toInt()
```

The leftover fraction was discarded, not carried forward:

| Finger delta per frame | Window moved | Result |
| --- | --- | --- |
| 0.8 px | **0 px** | slow drag does nothing at all |
| 2.6 px | 2 px | loses 0.6 px × 60 frames = 36 px |
| −0.6 px | **0 px** | same freeze in the reverse direction |

That is why the window feels worst when you try to fine-tune its position and
fine when you fling it. `OverlayDragAccumulator` now keeps the remainder across
frames so total finger travel and total window travel stay equal (within the
final < 1 px still pending). `roundToInt()` was rejected on purpose: it moves an
extra pixel for every 0.5 px and drifts monotonically over a long drag.

Frames where the accumulator has not yet reached 1 px return `Step.isZero`, and
`moveBy` returns early — no clamping, no `updateViewLayout`. During a slow drag
that is most frames.

**2. Three `currentWindowMetrics` calls per drag frame**

`clampWithinScreen()` runs on every `moveBy` (it ends with an unconditional
`updateLayout()`), and it fetched the screen size and navigation-bar insets from
three separate `WindowManager.currentWindowMetrics` accesses. That call is not a
local field — it is a round trip to `WindowManagerService`. At 60–120 fps this
was 180–360 main-thread binder round trips per second, queued in front of the
gesture events that caused them.

`ScreenMetricsCache` now serves all three values from one snapshot with a 500 ms
TTL. The TTL is not laziness: a rotation or split-screen resize would be caught
by an invalidate, but **auto-hiding the navigation bar does not raise any
callback we observe**, so a hard staleness bound is the only safe fallback. The
previous three helpers (`screenWidthPx`/`screenHeightPx`/`navBarInsets`) are
deleted rather than kept, so nothing can quietly bypass the cache later. They
also carried a subtler risk now gone: three reads could straddle a navigation-bar
visibility change and yield a width and height from two different layouts.

**Tests.** Both behaviour changes are guarded by JVM unit tests
(`OverlayDragAccumulatorTest`, `ScreenMetricsCacheTest`). The important ones are
falsifying: `0.4 px × 10 frames` must total 4 px (truncation gives 0), and 60
cached reads must cause exactly one real load. Without those, a future
"simplification" back to `toInt()` or to an uncached read would compile, pass
everything, and silently restore the defect.

**中文**

同一条反馈（桌面歌词「能拖动，但不太跟手」）背后是两个独立成因。两者都不是读代码
能一眼看出来的类型 —— 一个是算术截断，一个是调用频率，都只表现为手感缺陷，
不会抛异常。

**1. 每帧丢弃亚像素位移**

`LayoutParams.x/y` 是 `Int`（像素），而 Compose 的 `detectDragGestures` 每帧给的是
`Float` 位移。原来的写法是 `params.x += dx.toInt()` —— `Float.toInt()` 向零截断，
零头**直接消失、不带入下一帧**。于是手指每帧走 0.8px 时窗口一米都不动；
走 2.6px 时只走 2px，60 帧少走 36px；反向 −0.6px 同样卡死。

这就是「慢慢拖没反应、一把甩很顺」的原因。现在 `OverlayDragAccumulator` 把零头
跨帧保留，手指总位移与窗口总位移严格守恒（只差最后那不足 1px 的余量）。
刻意**不用** `roundToInt()`：它每 0.5px 就多走 1px，方向恒定，长距离拖动会持续漂移。

累积还不足 1px 的帧返回 `Step.isZero`，`moveBy` 直接 early return —— 不夹边界、
不提交布局。慢速拖动时绝大多数帧都是这种帧。

**2. 每个拖动帧三次 `currentWindowMetrics`**

`clampWithinScreen()` 在每次 `moveBy` 里都跑（末尾无条件 `updateLayout()`），
而它分三次访问 `WindowManager.currentWindowMetrics` 取屏宽、屏高、导航栏 insets。
这个调用不是本地字段，是要往 `WindowManagerService` 走一趟的。60~120fps 下
**每秒 180~360 次主线程 Binder 往返**，全排在自己触发的手势事件前面。

现在 `ScreenMetricsCache` 用一次快照供这三个值，TTL 500ms。TTL 不是偷懒：
旋转、分屏改尺寸都能靠事件失效，但**导航栏自动隐藏不会产生我们能观察到的回调**，
一个硬性的陈旧上限是唯一可靠的兜底。原来那三个私有函数
（`screenWidthPx`/`screenHeightPx`/`navBarInsets`）直接删掉而不是留着，
免得以后又有人绕过缓存。顺带消除一个隐患：三次读取可能跨在导航栏显隐之间，
拿到「宽度和高度分别来自两种布局」的自相矛盾度量。

**测试**：两处改动都由 JVM 单测守住（`OverlayDragAccumulatorTest`、
`ScreenMetricsCacheTest`）。关键是那几条**证伪型**用例：`0.4px × 10 帧` 必须等于
4px（截断实现会是 0），60 次缓存读取必须只触发 1 次真实查询。没有它们，
将来一次「简化」改回 `toInt()` 或不走缓存，照样编译通过、测试全绿，缺陷悄悄复活。

---

## v1.19.200 · build278

### Dead `SettingsPage.summary` removed / 删除 `SettingsPage.summary` 死代码

**English**

`SettingsPage` carried three constructor parameters (`summaryZh`, `summaryEn`,
`summaryZhTw`) and a `summary` getter. Nothing read them.

The distinction matters, because an earlier report (including mine) called this
"zero references" — which was wrong at the time. `summaryOf()` *does* render a
subtitle on every settings row. But `summaryOf()` is an exhaustive `when` over
all 13 enum entries, and every branch returns a **computed** value (current
style + whether the overlay is on + version number). It never falls through to
`summary`. So the static text was not "missing a wire" — it was a design that
`summaryOf()` had already replaced.

Removed: 3 constructor parameters, 1 getter, 34 assignment lines across 13 enum
entries. All enum entries already used named arguments, so removing the middle
parameters could not shift anything. Chinese literals dropped from 1082 to 1065 —
exactly the 17 that were `summaryZh`/`summaryZhTw` values.

### 中文

`SettingsPage` 有三个构造参数（`summaryZh`/`summaryEn`/`summaryZhTw`）和一个
`summary` getter，但没有任何地方读它们。

这个区分很重要：早前的一份报告（包括我自己）说它「零引用」——**当时那个说法是错的**。
`summaryOf()` 确实在每一行渲染副标题。但 `summaryOf()` 是对全部 13 个枚举项的
穷尽式 `when`，每个分支都返回**计算值**（当前风格 + 悬浮窗是否开启 + 版本号），
从不回退到 `summary`。所以那批静态文案不是「漏接线」，而是**被 `summaryOf()` 取代的旧设计**。

删除：3 个构造参数、1 个 getter、13 个枚举项里的 34 行赋值。所有枚举项本就用命名参数，
删掉中间参数不可能错位。中文字面量从 1082 降到 1065 —— 正好是 17 个
`summaryZh`/`summaryZhTw` 的值。

---

## v1.19.199 · build277

### Lrclib: a malformed response no longer counts as "no lyrics" / Lrclib：畸形响应不再被当成「没有歌词」

**English**

Task item 3.2, which I missed in the earlier pass. The code was:

```kotlin
if (exactBody == null && body == null) return failed()
if (body == null) return empty()      // ← the bug
```

Walk the scenario the task described: the exact endpoint **returns a body** but
`parseOne` cannot parse it (schema changed, or an HTML error page came back),
and the fuzzy search request fails.

```
line 1: exactBody != null  → condition false → not failed
line 2: body == null       → returns empty()
```

`empty` means "this library definitely has no such song". The caller treats it as
"no lyrics" and may write it into the 3-day negative cache. The truth is that
*neither* attempt produced anything usable. On screen: switch tracks while the
screen is off and the network is down, and the lyrics stay missing for three days
after you wake the device.

The rule now lives in `dualChannelFallback()`, a pure function shared by
production and tests. `exactAnswered` deliberately means "the exact path produced
a **parseable** result", not "the exact path has a response" — a 200 HTML error
page is still a body, and its existence is no evidence the song is absent.

A note on how I got there: my first fix introduced an `exactUsable` flag that
turned out to be **always false** — because when the exact path succeeds it
returns early, so execution never reaches the fallback. I only caught it by
enumerating all eight combinations of (exactBody, exactHit, body). The shipped
version is simpler and actually correct.

Tests: 5 new cases driving `dualChannelFallback`, plus one that walks all six
valid combinations and asserts two invariants — a failed fuzzy path is never
`PARSED`, and `EMPTY` is never returned unless the exact path answered.
Mutation-tested against three regressions: restoring the old always-`empty`
behaviour, treating malformed as an empty array, and going always-`failed`.

### 中文

任务书 3.2，我在前面那轮漏掉了。原代码是：

```kotlin
if (exactBody == null && body == null) return failed()
if (body == null) return empty()      // ← 问题在这里
```

走一遍任务书描述的场景：精确接口**返回了 body** 但 `parseOne` 解析不了
（结构变了，或者回来的是 HTML 错误页），模糊搜索请求也失败。

```
第一行：exactBody != null → 条件不成立 → 不返回 failed
第二行：body == null      → 返回 empty()
```

`empty` 的语义是「这个库里确实没有这首歌」。上层据此当成「没有歌词」，
可能写进 3 天负缓存。而真相是**两次尝试都没产出可用结果**。
用户可见后果：熄屏断网时切歌，亮屏后歌词一直缺失，持续三天。

判据现在在 `dualChannelFallback()`，纯函数，生产与测试共用。
`exactAnswered` 刻意表示「精确通道给出了**可解析**的结果」，而不是
「精确通道有响应」——一个 200 的 HTML 错误页也是 body，它的存在
证明不了这首歌不存在。

说一下这中间的过程：我第一版修复引入了一个 `exactUsable` 标志，
后来发现它**恒为 false** —— 因为精确通道成功时会提前返回，
根本走不到回退分支。这个错误是靠穷举 (exactBody, exactHit, body)
八种组合才发现的。最终交付的版本更简单，也确实正确。

测试：5 条直接驱动 `dualChannelFallback`，外加一条走完 6 种有效组合
并断言两条不变量 —— 模糊通道没给出结果时绝不 `PARSED`，
精确通道没答过时绝不返回 `EMPTY`。对三种回归做了变异测试：
还原「一律 empty」、把畸形当空数组、改成一律 `failed`。

---

## v1.19.198 · build276

### Four mirror tests now drive production code / 四处镜像测试改为驱动生产代码

**English**

`CustomFontWeightTest` copied `stepsFor`, `titleTier`, `bodyRange` and
`familyWeights` into the test file, with a comment saying the copy must stay
identical to production. That is true, and it is also **unverifiable** — which is
exactly how the font-weight bug shipped: the test mirrored a *newer* version of
the function than production had, so it stayed green while the product was wrong.

`CustomFont` is a public object and all four functions are public. Production was
always reachable; the copy bought nothing but the appearance of coverage. The
four are now thin delegates, and all 14 assertions are unchanged — verified
beforehand by re-running them against a Python port of the production algorithm.

The one remaining mirror, `Theme.tierOf`, is private and out of pure-JVM reach.
It is labelled as a mirror rather than presented as covered.

Three reflection tests in `PlaybackDetectionStateTest` became compile-time
assertions. The point was never "reflection is bad" — it is that
`getDeclaredField` was doing something the compiler could do better:

```
reflection:      fails when the test runs
direct access:   fails at compile time
```

The fields are `var ... private set`, so reading them was already public. The
`state` check also got stronger: assigning to `StateFlow<State>` is a type check,
not a `String.contains("StateFlow")` on a class name.

Six reflection calls in `InitGenerationTest` and `MediaSessionWatcherThreadingTest`
were **deliberately kept**. They use reflection to reach private objects
(`initGeneration`, `callbackThread`, `initExecutor`) and then assert real
runtime behaviour — that `stop()` advances the generation, that the executor is
single-threaded (verified with a `CountDownLatch` race probe). That is a
different thing from asserting a field merely exists, and both files already
document what they do not cover.

### 中文

`CustomFontWeightTest` 曾把 `stepsFor` / `titleTier` / `bodyRange` / `familyWeights`
四个函数抄进测试文件，注释写着「镜像必须与生产逐字一致」。这话对，但**无法被任何
断言检查**——而这正是字重缺陷上线的方式：测试镜像的是一个比生产**更新**的版本，
于是测试全绿、产品是错的。

`CustomFont` 是公开 object，四个函数都是公开的。生产一直可达，复刻除了制造
「看起来有覆盖」的假象之外没有任何收益。现在四个都是薄委托，14 条断言一字未改——
改动前已用生产算法的 Python 移植版把断言重跑一遍确认全部成立。

唯一残留的镜像 `Theme.tierOf` 是 private，纯 JVM 到不了。它被如实标注为镜像，
而不是被说成已覆盖。

`PlaybackDetectionStateTest` 里三条反射测试改为编译期断言。重点从来不是「反射不好」，
而是 `getDeclaredField` 在做编译期能做得更好的事：

```
反射：      测试运行时才失败
直接访问：  编译期就失败
```

那些字段是 `var ... private set`，读取本来就是公开的。`state` 那条也变强了：
赋值给 `StateFlow<State>` 是类型检查，而不是在类名上做 `String.contains("StateFlow")`。

`InitGenerationTest` 与 `MediaSessionWatcherThreadingTest` 里的 6 处反射**故意保留**。
它们用反射够到私有对象（`initGeneration` / `callbackThread` / `initExecutor`），
然后断言真实的运行时行为——`stop()` 确实推进代次、executor 确实是单线程
（用 `CountDownLatch` 做并发探针）。这和「断言字段存在」是两回事，
而且两个文件都已写明各自不覆盖什么。

### Note on version number / 关于版本号

This release changes only test code, and the project rule is to bump the version
when a change is worth publishing. The earlier attempt to push without bumping
was correctly rejected by CI:

```
tag v1.19.197-build275 已指向 e318219，但当前 HEAD 是 eb176c1
同一个版本号被用于两批不同的源码。请升 versionCode / versionName 后重试。
```

That check is right — one version number must map to exactly one set of sources.

本次只改测试代码。项目规则是「值得发布的改动就升版本号」。先前那次不升版本号的推送
被 CI 正确拦下：

```
tag v1.19.197-build275 已指向 e318219，但当前 HEAD 是 eb176c1
同一个版本号被用于两批不同的源码。请升 versionCode / versionName 后重试。
```

这个检查是对的 —— 一个版本号必须只对应一批源码。

---

## v1.19.197 · build275

### Stale temp files with future timestamps are now cleaned / 未来时间戳的临时文件不再永久残留

**English**

`cleanupStaleTempFiles()` used `mtime < now - 60s` — a one-sided comparison
that only looks into the past. An `mtime` in the **future** makes that
expression permanently false, so the file is never deleted.

Future timestamps are real: a device that was once synced to a wrong clock, a
backup restored from a machine running ahead, an offset left by a timezone
change. And the files are invisible — `stats()` and `prune()` both exclude
`.tmp`, so they neither count toward the size limit nor appear in the UI. They
would sit there until the app is uninstalled.

The rule now lives in `CacheTimeRules.isStaleTemp` and compares distance in
**both** directions: far in the past *or* far in the future both mean "this
timestamp cannot be trusted". Written with explicit sign checks rather than
`abs()`, because `abs(Long.MIN_VALUE)` is still negative and would flip the
verdict for the most anomalous file.

The same object also holds `isFresh` for cache TTL, replacing two hand-written
comparisons that had drifted apart — the TTL path already handled future
timestamps, the temp-file path did not. One rule, one place, one set of tests.

16 deterministic cases with literal timestamps (never the real clock — these
bugs only appear when the clock is *wrong*, so tests that use the real clock
can never catch them). Mutation-tested: reverting to the one-sided comparison
and swapping to `abs()` are both caught.

### docs index rebuilt, CI now checks it / docs 索引重建并纳入 CI

The index claimed 26 reports; 44 exist. Rebuilt with a fixed seven-state
vocabulary (`ACTIVE` / `PARTIALLY_FIXED` / `FIXED` / `SUPERSEDED` /
`HISTORICAL` / `NEEDS_DEVICE_TEST` / `NEEDS_REVIEW`) and every report listed.
No report was deleted or rewritten.

`scripts/check_docs_index.py` verifies mechanical consistency: every file is
listed, every listed file exists, statuses come from the fixed set, and the
counts at the bottom match the table. It deliberately does **not** judge whether
a status is correct — that needs someone to read the code, and it is the only
part of the index that actually matters. Verified against four injected faults.

### GitHub Actions: the file now states what actually runs / workflow 说明与真实行为对齐

The header of `build.yml` never said which steps run unconditionally and which
are gated on `SHOULD_RELEASE`. Added a section that sorts all 34 steps into
three groups, including the non-obvious ones: instrumentation runs on **every**
push (4–8 min), `核对 README 体积` runs **only** when releasing, and a
markdown-only commit skips the entire workflow via `paths-ignore`.

Test summaries now report `discovered / executed / passed / failed / skipped /
notRun`. A run that collects **zero** tests fails instead of passing quietly —
the previous `exit 0` on a missing `test-results` directory made "the tests
never ran" look identical to "all tests passed", which this project has already
been burned by once.

### 中文

`cleanupStaleTempFiles()` 原先用 `mtime < now - 60s` —— 单边比较，只看过去。
`mtime` 落在**未来**时该表达式恒为 false，文件永不删除。

未来时间戳是真实存在的：设备曾被校准到错误的时钟、备份从时钟更快的机器还原、
时区切换留下偏移。而这些文件在界面上看不见 —— `stats()` 与 `prune()` 都把 `.tmp`
排除在外，既不占容量上限、也不显示。它们会一直躺到应用被卸载。

判据现在放在 `CacheTimeRules.isStaleTemp`，比较**两个方向**的距离：过去太远或
未来太远都意味着「这个时间戳不可信」。用显式的正负判断而不是 `abs()`，
因为 `abs(Long.MIN_VALUE)` 仍是负数，会把最异常的文件判反。

同一个对象还提供 `isFresh` 给缓存 TTL 用，取代原先两处已经分叉的手写比较 ——
TTL 那条路处理了未来时间戳，临时文件那条没有。一份规则、一处实现、一套测试。

16 条确定性用例，时间戳全部写字面量（**绝不用真实时钟** —— 这些缺陷只在时钟
*出错*时出现，用真实时钟写的测试永远等不到那一刻）。已做变异测试：改回单边比较、
换成 `abs()`，两种变异都被抓住。

**docs 索引**：索引里写着 26 份，实际有 44 份。按固定的七档状态重建，
每份都有条目。没有删除或改写任何报告。`scripts/check_docs_index.py` 校验机械
一致性（文件全列出、列出的都存在、状态来自固定集合、末尾计数与表格相符），
但**故意不判断状态标得对不对** —— 那需要有人读代码，而正是那部分才有价值。
用四种注入的偏差验证过脚本本身。

**workflow**：`build.yml` 头部原先从没说明哪些步骤无条件执行、哪些受
`SHOULD_RELEASE` 控制。补了一节，把 34 个步骤分成三类，含几个不明显的事实：
instrumentation 在**每次** push 都跑（4~8 分钟）、`核对 README 体积` **只在发布时**
执行、只改 markdown 的提交会被 `paths-ignore` 整个跳过。

测试汇总改为报告 `发现 / 执行 / 通过 / 失败 / 跳过 / 未跑`。**跑 0 条现在会失败**
而不是静默通过 —— 原先 `test-results` 目录不存在时 `exit 0`，让「测试没跑」
与「测试全过」在页面上长得一模一样，这个项目已经为此吃过一次亏。

### Other / 其他

Six duplicated KDoc blocks merged (`MEMORY_CACHE_SIZE`, `Overlay`/`ShellTarget`,
`releaseCapture`, `refresh()`, position estimation, `ContrastColor`). Two
small buttons now declare `minimumInteractiveComponentSize()` so their touch
target reaches 48dp without changing their drawn size; the compact reorder
arrows deliberately keep 28dp, with the reasoning recorded inline.

Six non-functional `minimumInteractiveComponentSize` targets audited: only the
two standalone buttons were fixed. `OrderArrow` stays at 28dp — raising it would
grow the row height and put the ↑/↓ touch areas adjacent, making mis-taps more
likely, not less.

---

## v1.19.196 · build274

### Font ids stay monotonic when the clock rolls back / 时钟回拨时字体 id 仍单调递增

**English**

Font ids are wall-clock timestamps (`f-1734680000000.ttf`). The id does double
duty: it names the file, it is the string `SettingsStore.customFontId` remembers,
and it is the **sort key** — the list shows newest first, and there is no
separate "installed at" field.

That last role breaks when the clock goes backwards (the user edits the time,
an NTP correction lands, a freshly flashed device syncs late). A font installed
during that window gets an id *smaller* than fonts already present, so the
just-installed font sorts to the **bottom** of the list. The user assumes it did
not install and installs it again.

Files never collide — install uses a fresh filename plus a `-<seq>` fallback — so
this was never data loss, only a wrong order. That is also why it went unnoticed.

Ids now come from `FontIdAllocator`, which guarantees the new id is strictly
greater than every existing one: the real clock when it is ahead, `max + 1`
when it is behind.

**Why not switch to UUIDs.** The task list suggested UUIDs. Doing so would mean
renaming every `f-<ts>.ttf`, rewriting `customFontId`, adding a separate field
just to sort by, and accepting that a failed migration makes the user's fonts
disappear — all to stop depending on a clock that only ever affected ordering.
The clock is not the defect; the missing monotonic guarantee was.

Two details worth noting:

- `install()` now calls `migrateLegacy()` **before** allocating. For users coming
  from the pre-multi-font version, the legacy file only gets its id during
  migration; allocate first and it is invisible to `existingMax`, so the migrated
  font could end up sorted ahead of the font just installed.
- `next()` saturates at `Long.MAX_VALUE` instead of overflowing. An id of
  `-9223372036854775808` would sort last — the exact failure being fixed. Such an
  id can only come from a hand-placed file, and strict ordering is genuinely
  unrepresentable there, so it returns `now` and accepts wrong order over a
  negative id.

`installedIds()` and `scanInstalled()` now share one `isFontEntry()` predicate:
if they diverged, a font could be invisible when allocating an id yet present in
the list, and the new font could collide with it.

Tests: 13 cases driving `FontIdAllocator` directly, including the round trip that
proves a font installed after a rollback sorts first, and its inverse proving the
raw clock would have sorted it last.

**中文**

字体 id 是墙钟毫秒时间戳（`f-1734680000000.ttf`），一个字段干三件事：当文件名、
当 `SettingsStore.customFontId` 记的那个字符串、以及**当排序键**——列表按安装时间
倒序显示，并没有独立的"安装时间"字段。

第三件事在时钟回拨时会坏掉（用户改系统时间、NTP 校正、刷机后首次联网前漂移）。
那段时间里装的字体拿到**更小**的 id，于是刚装完的字体排到列表**最末**，
用户以为没装上，再装一遍。

文件不会互相覆盖（全新文件名 + `-<序号>` 兜底），所以这从来不是数据丢失，
只是顺序错乱。也正因如此它一直没被发现。

现在 id 由 `FontIdAllocator` 分配，保证严格大于现存所有 id：时钟领先时用真实时间，
落后时用 `max + 1`。

**为什么没换成 UUID。** 任务书建议改用 UUID。那样要重命名每一个 `f-<ts>.ttf`、
改写 `customFontId`、新增一个专门用于排序的字段，还要接受"迁移失败 = 用户字体消失"
——而这一切只是为了不再依赖一个本就只影响排序的时钟。缺陷不是时钟本身，
是缺失的单调保证。

两个容易漏掉的地方：

- `install()` 现在**先迁移再分配**。老版本用户（多字体之前）的字体是在迁移时才
  拿到 id 的；先分配的话它对 `existingMax` 不可见，迁完可能排在刚装的字体前面。
- `next()` 在上限处**饱和而非溢出**。`-9223372036854775808` 会排到最末，
  正是要修的病。这种 id 只可能来自手工放进目录的文件，那里严格递增本身已不可表达，
  所以退回 `now`——宁可顺序错，也不给负数。

`installedIds()` 与 `scanInstalled()` 现在共用同一个 `isFontEntry()` 判据：
两处一旦分叉，会出现"分配时看不见它、列表里却有它"，新字体可能领到冲突的 id。

测试：13 条直接驱动 `FontIdAllocator`，含"回拨后装的仍排第一"的完整往返，
以及它的反向对照——证明裸墙钟确实会排到最后。

---

## v1.19.195 · build273

### Audio release failures are no longer silent / 音频释放失败不再无声

**English**

`AudioCaptureSession.stop()` did this:

```kotlin
val rec = record ?: return
record = null                    // reference dropped first
runCatching { if (recording) rec.stop() }
runCatching { rec.release() }    // then this could fail silently
```

Two problems, and the first is a real leak:

1. **The reference was cleared before releasing.** `AudioRecord.release()` throws
   `IllegalStateException` on some ROMs. When it did, the object was already
   unreachable — no second chance to release it, nothing to inspect in
   diagnostics. The audio path stays occupied until the process dies, which shows
   up as "turning the feature off and on again no longer captures".

2. **The exception vanished.** No log, no status, nothing.

Now: release first, clear the reference after. Both `stop()` and `release()` are
attempted independently — `stop()` failing usually just means recording never
started, while `release()` is the one that actually returns the resource, so
skipping it is what causes the leak. Failure text goes to `lastReadError`, the
field the diagnostics screen already shows.

`MusicHapticsService.releaseCapture()` had the same shape. It now runs through
`ReleaseLedger`, which executes named steps, records each failure separately, and
**never lets one step abort the rest** — if `AudioRecord` release throws and we
skipped `projection.stop()` as a result, the screen-capture indicator would stay
in the notification shade forever.

A second-order bug turned up while wiring this: `stopEverything()` cleared
`captureDetail = null` right after `releaseCapture()` had written the failure
into it. The diagnostic was being erased one line after being produced — the same
"swallowed" outcome, just swallowed one line later.

### Reflection tests replaced with behaviour tests / 反射测试改为行为测试

**English**

Three instrumentation tests read private fields by name:

```kotlin
getDeclaredField("lyricFallbackJob")  // does the field exist?
getDeclaredField("stopped")           // does the field exist?
getDeclaredField("stoppingByUser")    // does the field exist?
```

Their own comments called them "structural guardrails, not behaviour tests" —
honest, but honesty is not coverage. Together they proved three fields still
exist. None could prove that a second stop is actually skipped, or that turning
the feature off does not tell the user their screen-capture permission broke.

Two decisions extracted, both testable on plain JVM:

- `ProjectionRevokeDecision` — own stop vs external revocation. The wrong branch
  shows "permission revoked; re-authorize" to a user who just pressed *off*.
- `CleanupGate` — cleanup idempotence, with the reset needed when the service
  instance is reused.

Also `ReleaseLedger` above. All three now have real tests in `src/test`, so they
run in CI on every push instead of only on a device.

**中文**

`AudioCaptureSession.stop()` 原本是：

```kotlin
val rec = record ?: return
record = null                    // 先丢引用
runCatching { if (recording) rec.stop() }
runCatching { rec.release() }    // 然后这一步可能静默失败
```

两个问题，第一个是真正的泄漏：

1. **释放之前就清空了引用。** `AudioRecord.release()` 在某些 ROM 上抛
   `IllegalStateException`。一旦抛出，对象已经不可达 —— 没有第二次释放机会，
   诊断里也查不到任何东西。音频通路会一直占着直到进程结束，表现是
   「关掉功能再打开就采集不到了」。

2. **异常消失了。** 没有日志、没有状态、什么都没有。

现在：先释放，再清引用。`stop()` 与 `release()` 各自独立尝试 —— `stop()` 失败
通常只意味着从未开始录音，而 `release()` 才是真正归还资源的那一步，跳过它
才会泄漏。失败文本写进 `lastReadError`（诊断页本来就在展示的字段）。

`MusicHapticsService.releaseCapture()` 是同一个形态。现在走 `ReleaseLedger`：
按名字执行步骤、逐步记录失败，且**一步失败绝不让其余步骤中止** —— 若
`AudioRecord` 释放抛异常就跳过 `projection.stop()`，投屏指示器会永远挂在
通知栏里。

接线时还发现一个二阶 bug：`stopEverything()` 在 `releaseCapture()` 刚把失败
写进 `captureDetail` 之后，紧接着无条件 `captureDetail = null` 把它抹掉了。
诊断产生后隔一行就被擦掉 —— 同样是"吞掉"，只是晚了一行。

三条 instrumentation 反射测试改为行为测试。它们自己的注释写着「结构护栏，
不是行为测试」—— 诚实，但诚实不等于覆盖。合计证明了三个字段还存在，
而没有一条能证明第二次 stop 真的被跳过，或关闭功能时不会告诉用户
"投屏授权已失效"。

抽出两个判据，纯 JVM 可测：

- `ProjectionRevokeDecision` —— 主动停止 vs 外部撤销。判错会让刚按下
  「关闭」的用户看到「授权已失效，需重新授权」。
- `CleanupGate` —— 清理幂等，含服务实例复用时的 reset。

加上 `ReleaseLedger`，三者现在都有 `src/test` 下的真实测试，每次推送都会在
CI 跑，而不是只在设备上跑。

---

## v1.19.194 · build272

### Mirror tests now exercise production code / 镜像测试改为驱动生产代码

**English**

Several test files duplicated a production formula and asserted against the copy.
That pattern has one failure mode, and it is the worst kind: production changes,
the test still passes, and the bug ships.

The audit found five such files. Two had drifted far enough that they were
**protecting behaviour that no longer exists**:

```
test asserted:  pushOldLeft(p) = -(W * 3 / 10) * p    // "old page slides back 30%"
production:     forward direction leaves the old page completely still (0f)
```

So the test was not merely ineffective — it pointed the wrong way. Anyone
"fixing" production to match it would have reintroduced a discarded animation
while the suite stayed green.

Everything now routes through two production objects:

| Extracted | Replaces |
| --- | --- |
| `ForegroundServiceTypeRule` | a copied `when(sdk)` in the test |
| `SlotBook` | a copied `SideEffects` slot allocator |
| `TransitionGeometry` | four hand-written displacement formulas, spread over three files |

`TransitionGeometry` keeps two entry points on purpose. `offsetOf` is the bare
formula; `offsetOfRendered` adds the `running` guard. Both are needed because one
test exists specifically to show what happens *without* that guard — with the
`running` short-circuit removed, the forward direction pushes the incoming page to
`+W`, off-screen, which is the blank-screen failure from v1.22.1. Collapsing them
into one function would force that test to fall back to a copied formula.

Two assertions were corrected rather than just moved:

- `push_oldPageDoesNotFullyExit` asserted `-300f` for the forward direction; the
  real value is `0f`, every frame. Renamed to `push_oldPageStaysPut`.
- A collision check used `assertNotEquals(s0, s1)`, which fails when both slots
  are legitimately empty (`null == null`). It now uses the production
  `hasCollision`.

Mutation-tested to confirm the fix: reintroducing the old 30% behaviour, flipping
the pop formula, deleting the `running` guard, and inverting the z-order each make
the suite fail. Before, all four would have passed.

**中文**

多个测试文件复制了一份生产公式，然后针对拷贝做断言。这种模式只有一种失效方式，
而且是最坏的那种：生产改了、测试照绿、缺陷发出去。

审查发现五个这样的文件。其中两个偏离得足够远，**已经在保护一个不存在的行为了**：

```
测试断言：  pushOldLeft(p) = -(W * 3 / 10) * p    // "旧页左退 30%"
生产实际：  前进方向旧页完全不动（0f）
```

所以它不只是无效 —— 它指错了方向。谁要是照着它去"修"生产，会把一个已废弃的动画
改回来，而测试套件仍然是绿的。

现在全部走两个生产对象：

| 抽出 | 取代了什么 |
| --- | --- |
| `ForegroundServiceTypeRule` | 测试里抄的一份 `when(sdk)` |
| `SlotBook` | 抄的一份 `SideEffects` 槽位分配 |
| `TransitionGeometry` | 手写的四个位移公式，散在三个文件里 |

`TransitionGeometry` 故意留了两个入口：`offsetOf` 是裸公式，`offsetOfRendered`
带上 `running` 判据。两个都需要，因为有一条测试专门用来展示"没有那个判据会怎样"
—— 去掉 `running` 短路后，前进方向会把进入页推到 `+W` 屏幕外，正是 v1.22.1
那次整屏空白。把两个函数合成一个，那条测试就只能退回抄公式。

有两条断言是**修正**而不是搬移：

- `push_oldPageDoesNotFullyExit` 断言前进方向是 `-300f`；真实值是每一帧都 `0f`。
  已改名为 `push_oldPageStaysPut`。
- 一处碰撞检查用 `assertNotEquals(s0, s1)`，而两槽合法地同时为空时它会失败
 （`null == null`）。现在用生产的 `hasCollision`。

用变异测试确认修复有效：把旧的 30% 行为改回去、翻转 pop 公式、删掉 `running`
判据、反转 z 层级 —— 四种改动都会让测试失败。修改之前，四种全都会通过。

---

## v1.19.193 · build271

### Variable font collections (TTC) are now read correctly / 可变 TTC 字体现在能正确读取

**English**

Fonts come in two container shapes:

```
plain sfnt:  offset 0 = table directory
TTC:         offset 0 = "ttcf" + version + numFonts + offsets[]
             each offset points at a full sfnt table directory
```

The weight-axis reader assumed the first shape. On a TTC it read `ttcf` as the
table count, then tried to read a directory at a nonsense offset and gave up —
so **every TTC was silently reported as "no variable weight axis"**.

This was not a new defect: the pre-1.19.192 `readBytes()` version had it too. It
went unnoticed because all 15 TTCs on this machine (Microsoft YaHei, SimSun,
JhengHei, Yu Gothic, Cambria, Nirmala…) are static collections, where returning
nothing happens to be correct. But variable TTCs exist — Noto Sans CJK variable,
Apple's SF family — and those would show a disabled slider despite supporting it.

The reader now detects `ttcf` and uses the first font's directory. Taking the
first is the sensible default: someone installing a collection wants *that font*.

Verified by synthesising a variable TTC and reading it back, plus four edge cases
(zero fonts, truncated header, absurd table count, plain sfnt regression). On this
machine's 214 fonts, old and new still agree on every one — as they must, since
none of the TTCs here is variable.

I also confirmed on a real TTC that table offsets are **absolute** and not
relative to each font's directory start (`msyh.ttc`: directory at 32, but
`GDEF` at 856). Writing them as relative would have read garbage.

**中文**

字体有两种容器形态：

```
普通 sfnt:  偏移 0 = 表目录
TTC:        偏移 0 = "ttcf" + version + numFonts + offsets[]
            各 offset 指向一个完整的 sfnt 表目录
```

字重轴读取器只认第一种。遇到 TTC 时它把 `ttcf` 当成表数量，然后去一个荒谬的
偏移读目录，失败返回 —— 于是**每个 TTC 都被静默判成「没有可变字重轴」**。

这不是新缺陷：1.19.192 之前的 `readBytes()` 版也有。之所以一直没人发现，
是因为本机 15 个 TTC（微软雅黑、宋体、微软正黑、游 Gothic、Cambria、Nirmala…）
全是静态集合 —— 对它们返回空恰好是对的。但可变 TTC 确实存在
（Noto Sans CJK 可变版、Apple SF 系列），装上就会看到滑条被禁用，而字体其实支持。

现在会识别 `ttcf` 并取第一个字体的表目录。取首个是合理默认：用户装集合字体
就是要*那个字体*。

验证方式：合成一个可变 TTC 再读回来，另加四种边界（零字体、头截断、
荒谬表数量、普通 sfnt 回归）。本机 214 个字体新旧实现仍然逐个一致 ——
这是必然的，因为这里的 TTC 没有一个是可变的。

我还在真实 TTC 上确认了表偏移是**绝对偏移**、不是相对各字体目录起点
（`msyh.ttc`：目录在 32，而 `GDEF` 在 856）。写成相对会读到垃圾。

---

## v1.19.192 · build270

### Font weight detection reads 400 bytes instead of 24 MB / 字重检测从读 24MB 变为读 400 字节

**English**

`readWeightRange` starts with `val data = file.readBytes()` — it loaded the entire
font file to look at two small regions. Measured on real fonts:

```
NotoSerifSC-VF    24.0 MB → 396 bytes actually needed
NotoSansSC-VF     16.9 MB → 396 bytes
SegUIVar           1.8 MB → 480 bytes
```

And this runs on the main thread during `App.onCreate`, because the custom font
must be restored before the first frame or the UI flashes system fonts.

It now uses `RandomAccessFile` and seeks to the two regions: the table directory
(12 + numTables×16 bytes) and the `fvar` axes array. Cost is now independent of
file size.

Verified against all 214 fonts on this machine: old and new implementations agree
on every one, with 6 variable fonts detected.

Note this stays a synchronous call. Async would cost two visible things — a
first-frame font flash, then a whole-tree recomposition when the restore lands.
After dropping the IO from 24 MB to 396 bytes, synchronous is the cheaper choice.
Lowering the cost and moving off the main thread are separate decisions; doing
both at once would make it impossible to tell which one fixed the stutter.

### Dead code audit / 死代码审计

**English**

Seven items had zero callers across the whole repository, tests included. Each was
checked for reflection, serialization, manifest and documentation references
before removal — not just an IDE grey-out.

Removed: `CustomFont.WEIGHT_STEPS` (the fixed step table behind the "variable font
collapsed to 7 steps" bug), `CustomFont.installedName`, `ArtistAliases.hasAlias`,
`ThemeResolution.toggleTarget`, `SettingsStore.toggleDarkMode`,
`MusicHapticsManager.hasRecentPermission`.

Two were kept deliberately, with the reasoning written down:

- `EDGE_LEFT` / `EDGE_RIGHT` — unused, but they define why `EDGE_NONE` is `2`
  rather than `0`. Without them that literal becomes a magic number someone may
  "fix" to 0, colliding with the left-edge value.
- `ContrastColor.foregroundFor` — a general form of `AlbumTextColor`'s
  white-then-black heuristic, taking an explicit base colour. Kept as a
  capability, not as dead weight.

One finding needs a product decision and was *not* acted on:
`SettingsPage.summary` and the `summaryZh/En/ZhTw` fields behind it are unused.
Every page subtitle is written but never shown. Wiring them in is a UI change, so
it waits for the user.

**中文**

`readWeightRange` 第一行是 `val data = file.readBytes()` —— 为了看两小段数据，
把整个字体文件读进内存。实测：

```
NotoSerifSC-VF    24.0MB → 实际只需 396 字节
NotoSansSC-VF     16.9MB → 396 字节
SegUIVar           1.8MB → 480 字节
```

而它在 `App.onCreate` 的主线程上执行 —— 自定义字体必须在首帧之前恢复，
否则界面会先闪一次系统字体。

现在改用 `RandomAccessFile` 直接 seek 到那两段：表目录（12 + numTables×16 字节）
与 `fvar` 的轴数组。代价与文件大小无关。

本机 214 个字体全部验证：新旧实现逐个一致，其中 6 个可变字体全部命中。

注意这仍是同步调用。改成异步要付两次可见代价 —— 首帧字体跳变，以及恢复完成时
整棵树重组。把 IO 从 24MB 降到 396 字节之后，同步反而是更划算的选择。
降低代价与挪出主线程是两件事，同时做就分不清卡顿是被哪一半解决的。

死代码方面，全仓库（含测试）零调用的有 7 项。每项都查过反射、序列化、
Manifest 与文档引用才删 —— 不只是看 IDE 变灰。

删除：`CustomFont.WEIGHT_STEPS`（那个「无级字体被压回 7 档」缺陷的载体）、
`CustomFont.installedName`、`ArtistAliases.hasAlias`、`ThemeResolution.toggleTarget`、
`SettingsStore.toggleDarkMode`、`MusicHapticsManager.hasRecentPermission`。

有两项**故意保留**，理由写进了代码：

- `EDGE_LEFT` / `EDGE_RIGHT` —— 没被调用，但它们决定了 `EDGE_NONE = 2`
  为什么不是 0。删掉之后那个 `2` 就成了魔数，可能被人"修正"成 0，
  与左边缘撞值。
- `ContrastColor.foregroundFor` —— `AlbumTextColor` 那套"先白后黑"的通用形式，
  可以指定基准色。它是能力，不是冗余。

有一项需要产品决策，**没有动**：`SettingsPage.summary` 及其背后的
`summaryZh/En/ZhTw` 字段全部未被使用。每个页面的副标题文案都写好了，
但界面上从不显示。接进 UI 属于界面变更，等你定。

---

## v1.19.191 · build269

### Tapping the notification no longer refetches lyrics / 点通知不再重新获取歌词

**English**

Tapping the notification always refetched from the network, even when the lyrics
for the current song were already on screen. Reported directly: "it refetches
every time I tap the notification, even though it already got the lyrics".

The cause was a single unconditional line in `handleGotoLyrics()`:

```kotlin
LyricEngine.refresh(force = true)   // force = true skips both cache layers
```

The reason it was written that way was valid at the time: arriving from
`onResume`, `retryIfUnresolved()` uses `force = false`, which hits the *negative*
cache — so a user whose fetch had failed while the screen was off would tap the
notification and keep staring at an empty page.

But that reasoning only applies when there are **no** lyrics. "Already showing
lyrics" and "failed to fetch last time" are different states, and the old code
collapsed both into one action:

| State | Correct action | Old action |
| --- | --- | --- |
| Lyrics already shown | use cache, usually zero network | forced refetch (wasteful) |
| Fetch failed last time | force, bypass negative cache | forced refetch (correct) |

The decision now depends on whether lyrics exist, not on how the user arrived.

A second, compounding issue: `fetch()` unconditionally reset the state to
`LOADING` with `lyric = null`, so even a cache hit flashed empty before the
lyrics came back. The lyric is now retained while reloading — but only when it
belongs to the **same track**. A different track always clears, because showing
the previous song's lyrics under a new title is far worse than a flash.

**中文**

点通知时总是重新联网取词，哪怕当前这首歌的歌词已经显示在屏幕上。用户的原话：
「每次点击通知跳转至 App 歌词页，都重新获取一遍歌词，明明有的时候这首歌的歌词
已经获取成功了」。

根因是 `handleGotoLyrics()` 里一句无条件的：

```kotlin
LyricEngine.refresh(force = true)   // force = true 会跳过两层缓存
```

当初这么写是有道理的：`onResume` 那条路用的是 `force = false`，会命中**负缓存**
—— 于是「熄屏时取词失败」的用户点进来，只能一直盯着空页面。

但那个理由只在**手上没有歌词**时成立。「已经有歌词」和「上次没查成」是两种状态，
改前的代码把它们压成了同一个动作：

| 现状 | 正确动作 | 改前的动作 |
| --- | --- | --- |
| 已有歌词 | 走缓存，通常零联网 | 强制重取（浪费） |
| 上次没查成 | 强制，绕过负缓存 | 强制重取（正确） |

现在判据是「有没有歌词」，而不是「用户是怎么进来的」。

还有一处叠加的问题：`fetch()` 会无条件把 state 重置成 `lyric = null` 的
`LOADING`，所以即使命中缓存，也会先闪一下空白。现在重新加载时保留已有歌词
—— 但**只在同一首歌时**。切歌一律清空，因为新歌名配上一首的歌词，
比闪一下严重得多。

---

## v1.19.190 · build268

### A second finger no longer inherits the back-gesture pass / 第二根手指不再继承返回手势的放行

**English**

During a transition, a full-screen blocker consumes pointer events so taps cannot
reach the page underneath. It deliberately lets edge-originated swipes through,
because that swipe *is* the back gesture.

The test was read from a single pointer: `event.changes.firstOrNull()`, collapsed
into one `passThrough` boolean covering the whole event. So:

```
first finger presses at the edge      → passThrough = true
second finger presses a button mid-screen → same event, same true → allowed through
```

The second finger inherited the first one's permission, and the tap landed on the
old page — exactly the cross-page input the blocker exists to prevent.

Permission is now tracked per `PointerId`. Whichever finger started at an edge has
it; the rest are consumed. The judgement lives in `ShellPointerOwnership`, a plain
class with no Compose dependency, so it can be driven directly from JVM tests
instead of copied into them.

One subtlety was found while writing those tests: the set to consume must cover
**every finger currently down**, not just the ones that changed this frame. A
finger held motionless generates no change, so a per-frame check silently skipped
it for that frame — and `consume()` acts per event, so the page underneath saw the
unconsumed event each time.

### Back to the lyrics page now clears the whole stack / 回到歌词页清空整个导航栈

**English**

Tapping the notification to return to the lyrics page cleared `overlay` and
`subPage` but not `subPageOrigin`, the recorded "which page did this sub-page come
from".

Consequence: sitting at Settings → Appearance → Lyrics page and tapping the
notification left `subPageOrigin = APPEARANCE`. The next sub-page opened from the
Settings root was then treated as having come from Appearance, so backing out of
it jumped to Appearance instead of the Settings root — one level off.

The cleanup is now a single `NavState.resetToLyricsRoot()`. Keeping it in the
state class is the point: `subPageOrigin` was added later and every caller had to
remember it. Anything new that belongs to the overlay stack now has one place to
be cleared.

**中文**

转场期间有一层全屏屏蔽，消费指针事件以免点到旧页。它故意放行"从边缘起手的滑动"
—— 那正是返回手势本身。

判据原先只读一根手指（`event.changes.firstOrNull()`），压成一个覆盖整个事件的
`passThrough` 布尔。于是：

```
第一指从边缘按下        → passThrough = true
第二指按在中央的按钮上  → 同一事件、同一个 true → 被放行
```

第二根手指继承了第一根的资格，点击落到了旧页 —— 正是这层屏蔽要防的串页。

现在按 `PointerId` 逐根记账：谁从边缘起手谁有资格，其余一律消费。判定放在
`ShellPointerOwnership` 里（无 Compose 依赖的普通类），JVM 测试可以直接驱动它，
不必再抄一份。

写测试时发现一个更隐蔽的点：要消费的集合必须覆盖**当前按着的全部手指**，
而不只是本帧发生变化的那些。手指按住不动时不会产生 change，逐帧判的话那一帧
就漏拦了 —— 而 `consume()` 是逐事件生效的，旧页每帧都会收到。

点通知回歌词页时，原先只清 `overlay` 与 `subPage`，没清 `subPageOrigin`
（记录的"这个二级页是从哪进来的"）。

后果：停在 设置 → 外观 → 歌词页 时点通知，`subPageOrigin` 仍留着 `APPEARANCE`。
之后从设置一级页点进任意二级页，会被当成"从外观进来的"，返回时跳到外观页
而不是一级页 —— 层级差了一格。

清理动作现在统一到 `NavState.resetToLyricsRoot()`。放在状态类里才是重点：
`subPageOrigin` 是后来才加的，每个调用方都得记得清它。以后再有属于覆盖栈的
新状态，也有了唯一该清的地方。

---

## v1.19.189 · build267

### Forced cache writes now respect the cache epoch / 强制来源缓存写入接入代号保护

**English**

Clearing the cache while a pinned-source fetch is in flight left that result in
the memory cache. The disk side was already guarded — `writeCache()` goes
through `CacheEpochGuard.writeIfCurrent` — but the memory write on the forced
path was unconditional:

```kotlin
memoryPut(forcedKey, result)   // before: no epoch check
```

So the same clear action was honoured by the disk and ignored by memory. Switch
back to that track and the lyrics were still there, which reads as "clearing the
cache did nothing".

Two more instances of the same shape were fixed: the disk-hit back-fill on both
the forced and the automatic path also wrote to memory unconditionally. A read
that started before a clear could hand its result to memory *after* the clear had
emptied both layers.

All four memory writes now go through `writeIfCurrent`. This only decides
*whether the result is cached* — the result itself is still returned and shown,
so a clear never breaks the current screen.

The admission rules for the two paths were also merged into one testable
function, `memoryAdmission(result, forced)`. They differ on purpose — pinning a
source and getting plain text should cache it, while automatic search must not
cache plain text or it will never look for a timed source — but the difference is
now declared in one place instead of two separate `if` conditions that could
drift apart unnoticed.

### Parse timing actually records something / 解析耗时真正有数据

**English**

`LyricPerfTrace.recordParse()` had zero call sites: the debug screen's `parse`
field always showed `-`. A diagnostic that never has data is worse than no
diagnostic — it suggests parsing is fast when it was never measured.

It is now recorded at the one place that genuinely parses a network payload into
a `Lyric` (`RawFormat` dispatch, including the word-level→line-level fallback).
Cached reads are deliberately excluded: their deserialisation is already counted
in the disk stage, and writing it here too would produce a number with mixed
meaning.

`beginLoad()` was added to clear the previous parse time at the start of each
load. Without it a cache hit would keep showing the previous run's `parse 40ms`,
claiming a cost that this load never paid.

**中文**

pin 状态下取词在途时清理缓存，结果仍会留在内存缓存里。磁盘那边本来就有保护
——`writeCache()` 走 `CacheEpochGuard.writeIfCurrent`——但 forced 路径的内存写入
是无条件的：

```kotlin
memoryPut(forcedKey, result)   // 修复前：没有代号校验
```

于是同一个清理动作，磁盘遵守、内存忽略。切回那首歌歌词还在，看起来就是
「清理没生效」。

同形态的另外两处也一并修了：forced 与自动路径的**磁盘命中回填**同样是无条件
写内存。清理前发起的读，可能在清理把两层都清空**之后**才把结果填回去。

四处内存写入现在都走 `writeIfCurrent`。它只决定**结果要不要进缓存**——
结果本身照常返回并显示，所以清理永远不会打断当前画面。

两条路径的准入规则也合并成了一个可测试函数 `memoryAdmission(result, forced)`。
它们本来就该不同——pin 一个源拿到纯文本就该缓存，而自动搜索不能缓存纯文本，
否则永远找不到带时间轴的源——但差异现在声明在一处，而不是两个可能悄悄分叉的
`if` 里。

`LyricPerfTrace.recordParse()` 此前零调用点，调试页的 `parse` 永远显示 `-`。
一个永远没有数据的诊断比没有更糟：它暗示解析很快，而实际上从没测过。

现在记录在唯一真正把网络载荷解析成 `Lyric` 的地方（`RawFormat` 分派，
含逐字→整行的回退）。缓存读**故意不计**：反序列化已经算在磁盘阶段里，
再记一次会得到一个语义混合的数字。

新增 `beginLoad()`，在每次 load 开始时清掉上一轮的解析耗时。没有它的话，
缓存命中会继续显示上一次的 `parse 40ms`，声称一个这次根本没付出的成本。

---

## v1.19.188 · build266

### Registered weights now match the slider / 登记字重与滑条档位对齐

**English**

The weight slider worked on wide fonts but quietly broke on **narrow-range**
variable fonts (300–400, 250–350 and similar). Three mismatches, all invisible
on a 100–900 font:

| Old behaviour | Symptom on a 300–400 font |
| --- | --- |
| Base set taken from `stepsFor(range)` (full range) | Slider offers `[300, 350, 367]` but only `[300, 350, 400]` is registered — picking 367 snaps up to 400, so the chosen step is not the rendered one |
| Title offset hard-coded to `+200` | The real offset is adaptive (33 for a 300–400 font). Registering 500/550/600 exceeds the font's ceiling, the system clamps back to 400, and the title ends up as thick as the body |
| Only the `+200` tier registered | `titleSmall` / `label*` are designed at `+tier/2`; with no intermediate step they snap up to the SemiBold tier, making that whole role one notch too heavy |

The base set now uses the same `bodyRange` steps the slider does, and both
`tier/2` and `tier` are registered separately. Because `bodyRange` already
reserves `tier`, every registered value stays within the font's ceiling and is
never clamped.

Two assertions were added, because the previous test mirrored a *newer* version
of the function than production — it passed while the product was wrong:
every slider step must hit a registered weight exactly, and no registered value
may exceed the font's ceiling.

### Thumbnail corner radius / 缩略图圆角

**English**

The lyrics-page thumbnail asked for an 8dp corner via `.clip()` on the call site
and rendered at 20dp. `Surface` clips to its own shape first, so the outer clip
applied to an already-rounded box and cut nothing. Fitting the corner arc from a
screenshot gave a radius of 19.4–19.7dp, confirming 20dp. The call site now
passes `cornerRadius = 8.dp` and the outer clip is gone, leaving one source of
truth.

On the "halo" around that thumbnail: it is **not** the card's shadow. Sampling
the 4px just outside the edge shows alternating lighter and darker values with
the blue channel repeatedly pinned at 255 — the signature of JPEG ringing on a
hard edge, not a shadow gradient. `shadowElevation` is unchanged at 18dp.

**中文**

字重滑条在宽范围字体上没问题，但在**窄带**可变字体（300–400、250–350 这类）上会
静默失效。三处不匹配，在 100–900 的字体上全部看不出来：

| 旧写法 | 300–400 字体上的症状 |
| --- | --- |
| 基准集取 `stepsFor(range)`（全范围） | 滑条给 `[300, 350, 367]`，但只登记了 `[300, 350, 400]`——选 367 会向上吸附到 400，选的档不是渲染的档 |
| 标题偏移硬编码 `+200` | 真实偏移是自适应的（300–400 字体只有 33）。登记 500/550/600 超出字体上限，被系统夹回 400，标题与正文同粗 |
| 只登记 `+200` 一档 | `titleSmall` / `label*` 设计上是 `+tier/2`；没有中间档时会被吸附到 SemiBold，这个角色整体偏粗一档 |

基准集现在改用与滑条同一份 `bodyRange` 档位，`tier/2` 与 `tier` 两级分别登记。
因为 `bodyRange` 已预留 `tier`，每个登记值都不超过字体上限，不会被夹紧。

补了两条断言，因为此前的测试镜像的是比生产**更新**的版本——测试绿着而产品是错的：
每个滑条档必须精确命中已登记档；任何登记值都不得超出字体上限。

### Thumbnail corner radius / 缩略图圆角

**中文**

歌词页缩略图在调用点用 `.clip()` 要求 8dp 圆角，实际渲染是 20dp。`Surface` 先按
自己的 shape 裁剪，外层 clip 作用在已经圆好的方块上，什么都没切。从截图拟合圆角
圆弧得到半径 19.4–19.7dp，确认是 20dp。现在调用点直接传 `cornerRadius = 8.dp`，
外层 clip 已删，只留一个真值来源。

关于缩略图外那一圈「光晕」：它**不是**卡片投影。采样边缘外 4px 会看到亮暗交替、
蓝色通道反复顶到 255——这是硬边上的 JPEG 振铃特征，不是投影的渐变。
`shadowElevation` 保持 18dp 不动。

---

## v1.19.186 · build264

### Weight steps now follow the font's real range / 档位改为按字体真实范围生成

**English**

Answering the question directly: **the previous build could not handle a
continuously-variable font.** Steps were a hard-coded set of round hundreds
filtered by the font's range, which had three consequences:

| Case | Old behaviour |
| --- | --- |
| Continuous font, 100–900 | Only 7 round values; 450 was unreachable |
| Narrow font, 250–350 | Filtered down to `[300]` → slider disabled, although the font has 100 units of travel |
| Off-grid range, 250–850 | Only 300–700 offered; both ends thrown away |

Steps are now generated from the actual range: round hundreds first (natural
values), progressively finer (50 / 25 / 10) when the range is too narrow to give
three steps. A 250–350 font gets `[250, 300, 350]`; 400–450 gets
`[400, 425, 450]`. Genuinely single-value fonts still yield nothing, which is
correct.

**Hierarchy is now budgeted.** Titles sit a fixed offset above body text, so the
body range must leave room — otherwise a body value at the font's maximum leaves
nowhere for the title to go and both collapse onto the same weight. The offset is
therefore adaptive: 200 for wide fonts, as low as a third of the range for narrow
ones. A 300–400 font trades a little hierarchy for keeping the slider usable,
which is the right trade: the feature is *adjust weight*, not *make titles
bolder*.

**Applied weights snap to registered ones.** The family only contains a finite
set of `Font` entries; a computed weight outside that set silently falls back to
the nearest entry, which would quietly defeat the whole mechanism. Computed
weights now snap **up** to the next registered step so a title can never end up
thinner than intended.

On "true" continuous adjustment: it is not reachable through the public API here.
`AndroidFont` would allow an arbitrary Typeface per request but its constructor
takes only `(loadingStrategy, typefaceLoader)` — no weight — so a family cannot
register several weight-distinct entries with it. The finest practical granularity
is 10 units, which is well below what the eye distinguishes on any font, so
10-step subdivision is the ceiling and is enough.

`CustomFontWeightTest` was rewritten around these rules: continuous fonts get fine
steps, narrow fonts stay usable, single-value fonts get none, off-grid ranges keep
both ends, every step preserves hierarchy across five range shapes, and computed
weights snap upward into the registered set.

**中文**

直接回答：**上一版处理不了无级可变的字体。** 档位是一组固定的整百值再按字体范围过滤，
带来三个后果：

| 情况 | 旧行为 |
| --- | --- |
| 无级字体 100–900 | 只有 7 个整百值，450 取不到 |
| 窄带字体 250–350 | 滤成 `[300]` 一档 → 滑条被禁用，但它其实有 100 个单位的可调宽度 |
| 非整百 250–850 | 只给 300–700，两端可用空间全丢 |

现在档位按真实范围生成：优先整百（取值自然），档数不足 3 时逐步细化到 50 / 25 / 10。
250–350 得到 `[250, 300, 350]`，400–450 得到 `[400, 425, 450]`。
真正单值的字体仍然没有档位，这是对的。

**层级现在有了预算。** 标题在正文之上有固定偏移，所以正文范围必须留出空间 ——
否则正文取到字体上限时标题无处可去，两者撞成同粗。偏移因此改为自适应：
宽字体 200，窄字体最低取范围的三分之一。300–400 的字体牺牲一点层级换取滑条可用，
这个取舍是对的：功能是**调粗细**，不是**让标题更粗**。

**算出的字重会吸附到已登记的档。** 家族里只有有限个 `Font` 项；
算出的值若不在其中，会静默回退到最近项，等于悄悄抵消整个机制。
现在算出的字重**向上吸附**到下一个已登记档，标题不会比设计意图更细。

关于"真正的无级"：在这个环境里用公开 API 做不到。`AndroidFont` 能按请求返回任意
Typeface，但它的构造只有 `(loadingStrategy, typefaceLoader)`，**没有 weight 参数**，
无法用它注册多个可区分的档。实际最细粒度是 10 个单位，远低于肉眼在任 何字体上的
分辨力，所以 10 步细分是上限，也够用。

`CustomFontWeightTest` 围绕这些规则重写：无级字体拿到细档、窄带字体保持可用、
单值字体无档、非整百范围保留两端、五种范围形态下每档都保留层级、
以及算出的字重向上吸附进登记集合。

---

## v1.19.185 · build263

### Build fix: two missing imports in the overlay / 构建修复：悬浮窗缺两个 import

**English**

No functional change. build262 failed to compile `OverlayContent.kt` because the
newly added `CompositionLocalProvider` and `LocalTextStyle` were used without
imports — which then produced a cascade of misleading errors (type inference
failures, and a "@Composable invocations can only happen..." that pointed at the
wrong line). Both are now imported; the block was re-indented for readability.

All changes from build262 are unchanged.

**中文**

无功能变化。build262 编译 `OverlayContent.kt` 失败，原因是新加的
`CompositionLocalProvider` 与 `LocalTextStyle` 没有 import ——
随后还带出一串误导性的连锁报错（类型推断失败、以及指向错误位置的
"@Composable invocations can only happen..."）。现已补上两个 import，
并把该代码块重新缩进以便阅读。

build262 的全部功能改动保持不变。

---

## v1.19.184 · build262

### Weight slider: three links were broken, all three fixed / 字重滑条：三处断链，全部修好

**English**

build261 was still not functional. `variationSettings` is not a global setting — it
is attached to **each individual `Font`**, and Compose only reaches it by selecting
that `Font`, which it does using `TextStyle.fontWeight`. Three things broke that chain:

1. **`weight` never reached the styles.** `autoLyricsTypography(weight)` had the
   parameter marked `@Suppress("UNUSED_PARAMETER")` and every `fontWeight` was a
   hard-coded constant. The slider's value had no path to the renderer at all.
2. **Text that writes `fontSize` directly was excluded.** Lyrics and the overlay
   don't read `Typography`; they inherit `LocalTextStyle`, which carried no weight.
3. **The overlay reset it again.** Its inner `MaterialTheme` calls
   `ProvideTextStyle(...)`, wiping `LocalTextStyle` — the same mechanism that broke
   fonts in v1.19.172, now breaking weight.

All three now carry the value: typography's `fontWeight` is `tierOf(weight, offset)`,
`LocalTextStyle` gets `tierOf(weight, 0)`, and the overlay provides it inside its own
`MaterialTheme`. Hierarchy is preserved by offsetting from each style's original
relative weight (SemiBold +200, Medium +100, Normal +0).

**Reading the font's real axis range.** Testing against the fonts on this machine
showed that variable fonts differ enormously: `SegUIVar` and `bahnschrift` only
cover 300–400, and `NotoSansSC-VF` reports 100–100. OpenType clamps out-of-range
axis values, so a slider offering 100–700 against a 300–400 font changes nothing
between 400 and 700 — the same "number moves, text doesn't" complaint a third time.
The `fvar` table is now parsed to read the actual `wght` min/max, only supported
steps are shown, and a stored step is clamped into range when the font changes.
When there is no axis, or the range is narrower than two steps, the slider is
disabled and the reason is stated.

**中文**

build261 仍未真正生效。`variationSettings` 不是全局设置 —— 它挂在**每一个
`Font` 上**，Compose 只有选中那个 `Font` 才用得到它，而选中依据正是
`TextStyle.fontWeight`。这条链上有三处断开：

1. **`weight` 根本没到达样式。** `autoLyricsTypography(weight)` 的参数被标了
   `@Suppress("UNUSED_PARAMETER")`，所有 `fontWeight` 都是写死的常量 ——
   滑条的值与渲染层之间没有任何通路。
2. **直接写 `fontSize` 的文本被漏掉。** 歌词与悬浮窗不读 `Typography`，
   它们继承 `LocalTextStyle`，而那里没有带字重。
3. **悬浮窗又重置了一次。** 它内部的 `MaterialTheme` 会调
   `ProvideTextStyle(...)`，把 `LocalTextStyle` 抹掉 ——
   这正是 v1.19.172 弄坏字体的同一个机制，现在弄坏字重。

现在三处都带上了值：typography 的 `fontWeight` 是 `tierOf(weight, 偏移)`，
`LocalTextStyle` 拿到 `tierOf(weight, 0)`，悬浮窗在自己的 `MaterialTheme`
内部再提供一次。层级通过"按各样式原始相对字重加偏移"保留
（SemiBold +200、Medium +100、Normal +0）。

**读取字体真实的轴范围。** 用本机字体实测发现可变字体差异极大：
`SegUIVar` 与 `bahnschrift` 只有 300–400，`NotoSansSC-VF` 报告的竟是 100–100。
OpenType 会夹紧超范围的轴值，于是滑条给出 100–700 而字体只支持 300–400 时，
400 到 700 之间拖动完全没反应 —— 又是"数字变了字没变"，第三次。
现在解析 `fvar` 表读出 `wght` 的真实 min/max，只列出受支持的档位，
并在切换字体时把已存的档位收敛到范围内。无轴或范围不足两档时，
滑条置为不可用并说明原因。

---

## v1.19.183 · build261

### Weight slider: use the font's variation axis, and say when it cannot apply / 字重滑条改用可变字体轴，并如实说明何时无效

**English**

build260 tried to derive a Typeface per step through `AndroidFont`. That class
takes only `(loadingStrategy, typefaceLoader)` — it has no weight parameter, so
the family still could not tell its entries apart. CI listed the real signature.

The family is now built with `Font(file, weight, style, variationSettings)`,
which exists and does both jobs: `weight` lets the family select the right entry,
and `variationSettings` sets the font's `wght` axis, which genuinely thickens or
thins the glyphs of a **variable font**.

**This only works for variable fonts.** A conventional ttf/otf carries a single
static outline with no `wght` axis; the system ignores the setting, so the slider
selects different entries that render identically. That is a property of the font
file, not something code can work around. Rather than let people drag a slider
that appears broken, the app now detects whether the active font has an `fvar`
(variation) table and, when it does not, disables the slider and explains why —
including that a variable font is required.

**中文**

build260 试图通过 `AndroidFont` 为每档派生 Typeface。那个类的构造只有
`(loadingStrategy, typefaceLoader)`，**没有 weight 参数**，所以家族仍然无法区分各档。
CI 列出了真实签名。

现在改用 `Font(file, weight, style, variationSettings)`，它确实存在且两件事都做：
`weight` 让家族选中对应项，`variationSettings` 设置字体的 `wght` 轴 ——
这会让**可变字体**的字形真的变粗变细。

**只对可变字体有效。** 普通 ttf/otf 只有单一静态轮廓、没有 `wght` 轴，
系统会忽略该设置，于是滑条选到的是渲染完全相同的各项。这是字体文件的性质，
代码无法绕过。与其让人拖一个看起来坏掉的滑条，现在会检测当前字体是否含
`fvar`（可变）表；不含时把滑条置为不可用并说明原因 —— 包括需要换用可变字体。

---

## v1.19.182 · build260

### Font weight slider now actually changes the text, and source notes are reworded / 字重滑条真正生效，并改写来源说明

**English**

**The weight slider did not work.** It was reported, and the report was right.
`familyOf` registered the same font file at seven different weights:

```kotlin
FontFamily(Font(file, W100), Font(file, W200), ..., Font(file, W700))
```

All seven entries point at **one set of glyph outlines**. Compose's font family
only picks *which entry* to use for a given weight — it does not thicken glyphs
because the entry claims a heavier weight. Weight is a label, not an instruction.
So every step rendered pixel-identically: the number changed, the text did not.

The family is now built with `Typeface.create(family, weight, false)` per step
(via `AndroidFont`, so each entry supplies both a weight *and* a Typeface that
has really been derived at that weight). On API 28+ the system picks the closest
weight inside the font, and falls back to synthetic bolding for single-weight
files — which is exactly the visible thickness the slider should produce. API
26–27 have no weight overload, so they map to integer style (NORMAL/BOLD).

The typography offset added in v1.19.180 has been removed. It was a second,
independent attempt at the same thing, and stacking it on top of real weight
derivation would double-apply. Titles keep their fixed SemiBold/Medium weights,
so hierarchy is unaffected.

**Wording.** Phrases like "reverse-engineered reproduction" and "Salt-style" have
been removed from user-facing text — they described the implementation lineage
rather than what the feature does. The replacements describe the behaviour
("translucent text", "flowing light background"). Library names in the licences
page are unchanged: those are real dependencies and must be attributed accurately.

A misplaced Traditional-Chinese string in the licence entry (it contained
Simplified text and a half-finished sentence) was fixed at the same time.

**中文**

**字重滑条没有生效。** 反馈是对的。
`familyOf` 把同一个字体文件登记到了七个不同的 weight 上：

```kotlin
FontFamily(Font(file, W100), Font(file, W200), ..., Font(file, W700))
```

这七项指向的是**同一份字形轮廓**。Compose 的字体家族只负责"按 weight 挑哪一项"，
它**不会**因为挑中的项声称了更重的 weight 就把字形变粗 —— weight 是标签，不是指令。
于是每一档渲染结果逐像素相同：数字变了，字没变。

现在每个档位都用 `Typeface.create(family, weight, false)` 构造（经 `AndroidFont`，
使每一项同时提供 weight **和**一个真正按该 weight 派生过的 Typeface）。
API 28+ 会让系统在字体内部选最接近的字重，单字重字体则走合成加粗 ——
这正是滑条应当产生的可见粗细变化。API 26~27 没有带 weight 的重载，
映射到整数 style（NORMAL/BOLD）。

v1.19.180 加入的 typography 偏移已移除。它是针对同一件事的第二次独立尝试，
叠在真实字重派生之上会重复施加。标题仍保持固定的 SemiBold/Medium 字重，层级不受影响。

**文案。** 用户可见文本里"逆向复刻""Salt 式"这类表述已删除 ——
它们描述的是实现来源，而不是功能本身做什么。替换后的文案描述行为
（"半透明字色""流光背景"）。许可证页的库名保持不变：那是真实依赖，必须如实标注。

顺带修掉许可证条目里一处繁体中文错位（内容其实是简体，且句子没写完）。

---

## v1.19.181 · build259

### Build fix: a quote inside a test string / 构建修复：测试字符串里的引号

**English**

No functional change. build258 failed to compile the test source set because one
assertion message used ASCII double quotes around 「死档」 inside a Kotlin string
literal, which terminated the string early:

```
e: CustomFontWeightTest.kt:205 Unresolved reference '死档' on receiver of type 'String'
```

Replaced with 「」 and verified every changed file has balanced quotes on every
line. All changes from build258 are unchanged.

**中文**

无功能变化。build258 的测试源码集编译失败：有一条断言文案在 Kotlin 字符串
字面量里用 ASCII 双引号包了「死档」，把字符串提前截断：

```
e: CustomFontWeightTest.kt:205 Unresolved reference '死档' on receiver of type 'String'
```

已改为「」，并逐行核对了所有改动文件的引号配对。
build258 的全部功能改动保持不变。

---

## v1.19.180 · build258

### Font management: multiple fonts, weight slider, delete per font / 字体管理：多字体、字重滑条、逐个删除

**English**

The custom font page only ever held **one** font in a fixed file, so adding a
second replaced the first with no way to see or manage what had been installed.
That is now a proper list.

**Multiple fonts.** Each install gets its own file (`f-<timestamp>.ttf`) instead
of overwriting `custom_font`. The active one is stored as an id in settings, so
switching is a string change — no file moving. Existing installs are migrated on
first launch (the old file is renamed into the new scheme), so nobody's font
disappears after upgrading.

**The list shows what exists.** Every installed font is listed with its original
filename; the active one is marked and pinned to the top. Tapping a row switches
to it, and each row has its own Delete button — deleting the active font moves to
the next one rather than dropping straight to the system font, since "clean up
this font" is not the same intent as "stop using custom fonts". Deleting is safe:
only the app's private copy goes, the original file is untouched, and there is no
confirmation dialog because the action is trivially reversible.

**Weight slider with numbers under each tick.** Seven steps, 100 through 700,
each labelled with its numeric weight. This is an offset applied to the whole
typography, not a flat assignment: titles stay bolder than body at every step.
If it were a flat assignment, everything would end up the same thickness and the
visual hierarchy would collapse.

The ceiling is 700 rather than 900 for a measured reason: the boldest base weight
in this app is SemiBold (600), so a +400 offset would clamp 600→900 for titles and
400→900 for body — identical, hierarchy gone. Capping the offset at +300 (step
700) keeps every step both visible and hierarchical. Two dead steps that appear
to move but change nothing would be worse than a shorter range.

`CustomFontWeightTest` pins: default 400 changes nothing (upgrades must look
identical), hierarchy holds at every step, no dead steps, clamping, active-entry
ordering, `null` meaning "system font" (so "reset to default" can't silently
re-apply the first font on next launch), and delete-to-next behaviour.

**Also removed:** the font delete entry in Settings → Advanced. Font management
now lives in one place, under the page that also picks the font.

**中文**

自定义字体页原来只存**一个**字体、固定在同一个文件名上，装第二个就把第一个覆盖掉，
而且完全看不到装过什么。现在是一个真正的列表。

**多字体。** 每次安装各自一个文件（`f-<时间戳>.ttf`），不再覆盖 `custom_font`。
当前生效的是哪个存在设置的 id 里，切换只是改一个字符串，不搬文件。
老用户的字体在首次启动时自动迁移（旧文件改名进新规则），升级后不会"字体不见了"。

**列表能看到装了哪些。** 每个字体显示原文件名，当前生效的带标记并排在最前。
点一行即切换，每行右侧有自己的「删除」。删掉正在用的那个会切到下一个，
而不是直接退回系统字体 —— 「清理这个字体」和「不用自定义字体了」是两种意图。
删除是安全的：只删 App 私有目录里的副本，原文件不受影响；也没有二次确认，
因为这个动作可以轻易恢复。

**字重滑条，档位下方标数字。** 七档，100 到 700，每档标出自己的数值。
它是对整条 typography 的**偏移**，不是统一赋值：任何档位下标题都比正文粗。
若是统一赋值，所有文字会变成同一粗细，视觉层级直接塌掉。

上限取 700 而不是 900 是有实测依据的：本项目最粗的基准字重是 SemiBold(600)，
若偏移 +400，标题 600→900 被夹紧、正文 400→900 也被夹紧，两者一样粗，层级消失。
把偏移限制在 +300（第 700 档）之后，每一档都既可见又有层级。
与其给两格"看起来能动、实际没变化"的死档，不如把范围收短。

`CustomFontWeightTest` 钉住：默认 400 不改变任何字重（升级后观感必须一致）、
每档都保留层级、无死档、越界夹紧、生效项排序、`null` 表示"系统字体"
（否则"恢复默认"后重启会被悄悄套用第一个字体）、以及删除后切到下一个的行为。

**同时移除：** 设置 → 高级里的字体删除入口。字体管理现在只在一处 —— 选字体的那一页。

---

## v1.19.179 · build257

### QQ lyrics no longer drop `(` from titles / QQ 歌词标题里的 `(` 不再丢失

**English**

Any QQ Music lyric line containing a half-width `(` or `<` lost that character
and its timing. Movie/soundtrack title lines showed it most clearly:

```
before: 《太空旅客（Passengers）》电影中国区主题曲     ← left ( missing
after : (《太空旅客（Passengers）》电影中国区主题曲)
```

The parser used one combined regex — capture the text, then the timestamp tag:

```
([^<(]*)[<(]\s*(\d+)\s*,\s*(\d+)...
 ↑ the text part must not contain `(` or `<`
```

QQ splits per character and gives that character its own tag, so a literal `(`
appears as a standalone entry:

```
[0,5791]光(0,624)年(624,305)...外 (1224,275)(《(1499,270)太...
                                          ↑ this `(` is one entry
```

Because the text class forbids `(`, the match restarted *after* it and the
character plus its timing vanished. In the real payload the gap between the end
of one match (offset 40) and the start of the next (offset 41) is exactly that
missing character.

Text is no longer captured by a regex at all. `WORD_TAG` only locates the
timestamps, and the text is whatever sits between them — so any character,
including `(` and `<`, passes through untouched. Full-width `（` was never
affected, and it still isn't: it is plain text, not a delimiter, and a test
pins that (a full-width `（0,300）` must not be mistaken for a timestamp).

Cache round-trips preserve the brackets, so re-fetching a lyric is enough to fix
an already-cached line.

**中文**

QQ 音乐里任何含半角 `(` 或 `<` 的歌词行，都会丢掉那个字符**连同它的时间**。
影视主题曲标题最能看出问题：

```
修复前：《太空旅客（Passengers）》电影中国区主题曲     ← 少了左括号
修复后： (《太空旅客（Passengers）》电影中国区主题曲)
```

解析器用的是「文本 + 时间标签」的复合正则：

```
([^<(]*)[<(]\s*(\d+)\s*,\s*(\d+)...
 ↑ 文本部分不允许出现 `(` 或 `<`
```

QQ 是逐字断句、每个字一个标签，所以一个真正的 `(` 会作为独立词条出现：

```
[0,5791]光(0,624)年(624,305)...外 (1224,275)(《(1499,270)太...
                                          ↑ 这个 `(` 是一个词条
```

文本类不允许 `(`，正则便从它**之后**重新开始匹配 —— 那个字符连同它的时间
一起消失。真实载荷里，一次匹配结束于偏移 40、下一次从 41 开始，
中间缺的正是这个字符。

现在文本根本不由正则捕获：`WORD_TAG` 只负责定位时间戳，
标签之间的内容就是文本 —— 所以包括 `(` 和 `<` 在内的任何字符都原样通过。
全角 `（` 从来不受影响，现在依然不受影响：它是普通文本而非分隔符，
并有测试钉住这一点（`（0,300）` 不能被误认成时间标签）。

缓存往返不丢括号，所以已经缓存过的行重新取一次词即可修正。

---

## v1.19.178 · build256

### Serious fix: the foreground service crashed on Android 10–13 / 严重修复：前台服务在 Android 10–13 上崩溃

**English**

This is a real product bug, introduced in build249 and now caught by the emulator
tests that finally run.

```
java.lang.IllegalArgumentException:
foregroundServiceType 0x00000001 is not a subset of
foregroundServiceType attribute 0x40000000 in service element of manifest file
```

`0x1` is `dataSync`, `0x40000000` is `specialUse`. When build249 switched the
service to `specialUse` to stop the process from being frozen, the manifest
declared **only** `specialUse` — but `startForegroundCompat` still passes
`dataSync` on API 30–33, because the `specialUse` constant did not exist before
API 34.

Android requires the type passed to `startForeground` to be a **subset** of what
the manifest declares. `dataSync` is not a subset of `specialUse`, so
`startForeground` throws — on every device running Android 10 through 13, the
service dies as soon as it starts.

So build249 fixed the freezing on Android 14+ and broke the service on
Android 10–13. That regression went unnoticed because the emulator tests were
not actually running.

The manifest now declares `specialUse|dataSync`. The dispatch logic is unchanged
and both permissions were already present.

Worth noting how this was found: build255's direct `am instrument` path produced
a single `INSTRUMENTATION_STATUS_CODE: -2` with the real stack trace. For five
earlier builds the same crash was invisible — it surfaced only as `tests="0"`.

**中文**

这是真实的产品缺陷，由 build249 引入，被终于能跑起来的模拟器测试抓到。

```
java.lang.IllegalArgumentException:
foregroundServiceType 0x00000001 is not a subset of
foregroundServiceType attribute 0x40000000 in service element of manifest file
```

`0x1` 是 `dataSync`，`0x40000000` 是 `specialUse`。build249 为了阻止进程被冻结，
把服务改成 `specialUse`，但 Manifest **只**声明了 `specialUse` —— 而
`startForegroundCompat` 在 API 30~33 仍然传 `dataSync`，因为 `specialUse`
常量是 API 34 才加入的。

Android 要求传给 `startForeground` 的类型必须是 Manifest 声明类型的**子集**。
`dataSync` 不是 `specialUse` 的子集，于是 `startForeground` 抛异常 ——
在每一台 Android 10~13 的设备上，服务一启动就挂掉。

也就是说 build249 修好了 Android 14+ 的冻结问题，却弄坏了 Android 10~13 的服务。
这个回归一直没被发现，因为模拟器测试根本没在跑。

现在 Manifest 声明为 `specialUse|dataSync`。分流逻辑不变，两个权限本来都已声明。

值得记一笔的是它怎么被找到的：build255 的直接 `am instrument` 通道产出了
一条 `INSTRUMENTATION_STATUS_CODE: -2` 和完整堆栈。前五版构建里同一个崩溃
完全不可见 —— 它只表现为 `tests="0"`。

---

## v1.19.177 · build255

### CI: the emulator step now installs and runs the tests itself / CI：模拟器步骤改为自己安装、自己执行

**English**

No app behaviour changed. This finishes the "zero instrumentation tests" story
with a conclusion that is worth stating plainly: **`connectedDebugAndroidTest`
cannot be trusted to install and run the tests on this runner.**

build254 proved the test APK was not on the device. So build255 installed it
explicitly, verified it with `pm list instrumentation`, and re-ran the task. The
result was a contradiction:

```
17:16:37  pm list instrumentation
          → instrumentation:org.eu.dinghongyu.autolyrics.test/...AndroidJUnitRunner
17:16:51  adb shell am instrument
          → INSTRUMENTATION_FAILED: Unable to find instrumentation info
```

Eleven seconds apart, with only `connectedDebugAndroidTest` in between. It tears
down what was just installed and does not put it back, then reports success.

So the script now stops depending on it. The main path installs both APKs with
`adb install -r -t`, confirms the runner is visible, and drives it with
`adb shell am instrument -w -r`. It then parses the raw status stream and writes
a `testsuites` XML with the **real** executed count, which the summary step reads
exactly as it read UTP's output — the reporting contract is unchanged, and
nothing is inflated.

UTP still runs first as the fast path: when it does produce a report with tests,
that result is used and the fallback never triggers. It is only abandoned when it
returns zero.

Four failure modes are distinguished, each with its own message and `exit 1`:
test APK missing, run never completed, individual `-1/-2` failures, and "started
nothing at all". A real failure can never be absorbed by the fallback.

Verified under dash with a fake `adb`/`gradlew`: UTP 49 tests (fallback not used),
UTP zero → direct path 1 test, per-test failure, missing instrumentation, zero
started, main APK install failure.

**中文**

App 行为无变化。这一版收尾「Instrumentation 零条」疑案，结论值得直说：
**在这台 runner 上，`connectedDebugAndroidTest` 不能指望它把测试装好并跑起来。**

build254 已经证明测试 APK 不在设备上。于是 build255 显式装好、用
`pm list instrumentation` 复核、再重跑那个任务。结果是一个自相矛盾的组合：

```
17:16:37  pm list instrumentation
          → instrumentation:org.eu.dinghongyu.autolyrics.test/...AndroidJUnitRunner
17:16:51  adb shell am instrument
          → INSTRUMENTATION_FAILED: Unable to find instrumentation info
```

相隔 11 秒，中间只有那次 `connectedDebugAndroidTest`。它把刚装好的东西拆掉、
不装回去，然后报告成功。

所以脚本不再依赖它。主路径用 `adb install -r -t` 装两个 APK、确认 runner 可见、
再用 `adb shell am instrument -w -r` 驱动，然后解析原始状态流，
按**真实执行条数**写出 `testsuites` XML。汇总步骤读它的方式与读 UTP 输出完全一样 ——
报告契约不变，数字也不虚报。

UTP 仍作为快速路径先跑：它若真产出了带用例的报告，就直接采用，兜底不触发；
只有返回 0 条时才放弃它。

四种失败模式各自有独立信息和 `exit 1`：测试 APK 缺失、运行未完成、
逐条 `-1/-2` 失败、以及"一条都没启动"。真实失败不会被兜底吞掉。

已在 dash 下用假 `adb`/`gradlew` 验证：UTP 49 条（不走兜底）、
UTP 0 条 → 直接通道 1 条、用例失败、找不到 instrumentation、
未启动任何测试、主 APK 安装失败。

---

## v1.19.176 · build254

### CI: found it — the test APK was never installed / CI：找到根因了——测试 APK 从未被安装

**English**

No app behaviour changed. This closes the "Instrumentation executed 0 tests"
mystery that has been blocking releases.

As soon as the fallback from build253 actually ran, it printed the answer:

```
INSTRUMENTATION_FAILED: Unable to find instrumentation info for:
  ComponentInfo{org.eu.dinghongyu.autolyrics.test/...AndroidJUnitRunner}
```

and the `adb shell pm list instrumentation` printed by the same script was
**empty** — the test APK was not on the device at all.

Here is the log from that run:

```
> Task :app:packageDebugAndroidTest     ← test APK built
> Task :app:connectedDebugAndroidTest   ← 0.5 s later
BUILD SUCCESSFUL in 40s                 ← straight to success, no install task
```

The healthy run on 15:13 took 17.6 s on that same task and installed both APKs.
So `connectedDebugAndroidTest` under AGP 9.x has a path where it **performs no
installation and still reports success**. UTP then finds no instrumentation on
the device, emits `tests="0"`, and everything downstream looks like "zero tests
discovered" — which is exactly the symptom I had been chasing for five builds.

The script no longer trusts the automatic install. If
`pm list instrumentation` does not show the test package, it installs
`installDebug` and `installDebugAndroidTest` explicitly, verifies the package is
visible on the device afterwards, and only then re-runs the task. A failed
install aborts with a message naming the step — it can no longer masquerade as
"0 tests discovered".

Verified under dash with a fake `adb`/`gradlew`: not-installed → explicit install
→ re-run → 49 tests; already-installed → install skipped; install failure →
`exit 1` with an explicit error.

**中文**

App 行为无变化。这一版收掉了那个一直阻塞发布的「Instrumentation 执行 0 条」疑案。

build253 的兜底一旦真的跑起来，答案就自己打出来了：

```
INSTRUMENTATION_FAILED: Unable to find instrumentation info for:
  ComponentInfo{org.eu.dinghongyu.autolyrics.test/...AndroidJUnitRunner}
```

而同一个脚本打印的 `adb shell pm list instrumentation` 是**空的** ——
测试 APK 根本不在设备上。

那次的日志：

```
> Task :app:packageDebugAndroidTest     ← 测试 APK 打出来了
> Task :app:connectedDebugAndroidTest   ← 0.5 秒后
BUILD SUCCESSFUL in 40s                 ← 直接成功，没有任何 install 任务
```

15:13 那次正常的运行，同一个任务是 17.6 秒，期间装了两个 APK。
所以 AGP 9.x 的 `connectedDebugAndroidTest` 存在这样一条路径：
**它完全不执行安装，却仍然报告成功**。于是 UTP 在设备上找不到 instrumentation，
产出 `tests="0"`，下游看到的一切都像"发现 0 条测试" —— 正是我追了五版的症状。

脚本不再信任自动安装。若 `pm list instrumentation` 里看不到测试包，
就显式执行 `installDebug` 与 `installDebugAndroidTest`，
装完复核设备上确实可见，然后才重跑那个任务。
安装失败会以点名步骤的信息中止 —— 它再也不能伪装成"发现 0 条测试"。

已在 dash 下用假 `adb`/`gradlew` 验证：未安装 → 显式安装 → 重跑 → 49 条；
已安装 → 跳过安装；安装失败 → `exit 1` 并给出明确错误。

---

## v1.19.175 · build253

### CI fix: the instrumentation fallback itself was broken / CI 修复：兜底脚本自己没能跑起来

**English**

No app behaviour changed. build252 added the fallback for "UTP discovered zero
tests", but the script never ran:

```
[command]/usr/bin/sh -c XML=$(find app/build/outputs/androidTest-results/connected \
/usr/bin/sh: 1: Syntax error: end of file unexpected (expecting ")")
```

`reactivecircus/android-emulator-runner` hands **each line** of `script:` to
`/usr/bin/sh -c` separately. So a multi-line command does not exist there: no
line continuations, no variables across lines, no `if` blocks spanning lines.
`set -e` on its own line does nothing for the next one.

The logic now lives in `scripts/run_instrumentation.sh` and the workflow only
calls `sh scripts/run_instrumentation.sh`. That removes the constraint entirely
and makes the script testable locally with dash.

Two real defects found by testing it that way:

- **`INSTRUMENTATION_CODE: -1` was treated as failure.** It is not: `-1` is
  `RESULT_OK` in Android, so it appears on a fully passing run. The first version
  would have failed every green run. The verdict now comes from the exit code of
  `am instrument -w`, plus per-test `-1/-2` statuses, plus a check that at least
  one test actually started.
- **A gradle failure with zero UTP results was silently forgiven.** If gradle
  failed because the APK could not be installed or compiled, running the fallback
  and reporting success would claim the tests passed on code that never ran.
  Gradle's log is now scanned for install/compile signatures first, and those
  failures abort before the fallback.

Verified with fake `adb`/`gradlew` under dash across nine scenarios: healthy UTP,
zero-count fallback, gradle-failed-with-zero-count, gradle-failed-with-results,
install failure, compile failure, empty instrumentation output, test failure, and
missing test APK. Each yields the intended exit code.

Also fixed: the artifact `path:` block contained `#` comment lines. `path` is a
YAML literal block, so those were parsed as glob patterns.

**中文**

App 行为无变化。build252 加了"UTP 发现 0 条"的兜底，但脚本根本没跑起来：

```
[command]/usr/bin/sh -c XML=$(find app/build/outputs/androidTest-results/connected \
/usr/bin/sh: 1: Syntax error: end of file unexpected (expecting ")")
```

`reactivecircus/android-emulator-runner` 把 `script:` 的**每一行**分别交给
`/usr/bin/sh -c`。也就是说多行命令在那里不存在：不能续行、变量不跨行、
跨行的 `if` 块全部失效，`set -e` 单独一行对下一行也不起作用。

现在逻辑放进 `scripts/run_instrumentation.sh`，工作流只调
`sh scripts/run_instrumentation.sh`。限制彻底消失，也让脚本能在本地用 dash 实测。

用这种方式测出了两个真缺陷：

- **把 `INSTRUMENTATION_CODE: -1` 当成失败。** 它不是 —— `-1` 在 Android 里是
  `RESULT_OK`，全部通过时也会出现。首版会让每一次绿色的运行都报错。
  现在结论来自 `am instrument -w` 的退出码、逐条 `-1/-2` 状态，
  以及"至少有一条测试真的启动了"这一项。
- **gradle 失败但 UTP 0 条时被静默放过。** 若 gradle 是因为 APK 装不上或编译
  不过而失败，跑兜底再报成功，等于宣称测试在从未运行过的代码上通过了。
  现在先扫描 gradle 日志里的安装/编译特征，命中就在兜底之前中止。

已在本地用假 `adb`/`gradlew` 配 dash 验证九个场景：UTP 正常、0 条兜底、
gradle 失败且 0 条、gradle 失败但有结果、安装失败、编译失败、
instrumentation 输出为空、用例失败、测试 APK 未安装。每种都给出预期退出码。

顺带修掉：artifact 的 `path:` 块里有 `#` 注释行。`path` 是 YAML 字面块，
那几行会被当成 glob 模式。

---

## v1.19.174 · build252

### CI: the instrumentation step now tells you why it ran zero tests / CI：平台测试跑 0 条时会说明原因

**English**

No app behaviour changed. This release fixes the CI harness, because it was
reporting two completely different failures with one identical message.

`汇总 Instrumentation 结果` printed "executed 0 tests, cannot report as passed"
in both of these cases:

| Cause | What actually happened |
| --- | --- |
| A. An earlier step failed | Unit-test compilation broke, so the emulator step never ran |
| B. The tests were never started | Emulator booted, device was online, but UTP discovered zero tests |

Both were reported identically, which is why several rounds of investigation went
looking at the emulator when the real problem was a compile error somewhere else.

The second case is now properly identified. Evidence from 2026-12-19, 15:24–16:44
(five consecutive runs, all with JVM unit tests passing 567/567):

- `connectedDebugAndroidTest` finished in **2–3 s** (the healthy run took 17.6 s)
- `TEST-*.xml` contained `tests="0"`
- `test-result.pb` was **156 bytes** and had no `testsuite` field at all
  (healthy: 16.7 KB, 49 suites)
- **not one** per-test logcat file was produced

So UTP connected, recorded the device, discovered nothing, and declared success.
Nothing in the project's config caused it — runner, dependencies, all 49 test
cases and the default `sourceSets` were verified, and no androidTest source
changed between the passing and failing builds.

Three changes, all in the workflow:

1. **Explicit zero-count fallback.** When the report says 0 tests, the step now
   bypasses UTP and drives the runner directly with
   `adb shell am instrument -w -r`. That path only needs adb and skips the
   discovery phase, so it produces a real result. Real failures are still
   failures: missing instrumentation, missing `INSTRUMENTATION_CODE`, any `-1/-2`
   status, and `INSTRUMENTATION_CODE: -1` each abort with a distinct message.
2. **Diagnostics before the run.** `adb shell pm list instrumentation` is printed
   before and after, so "was the test APK even installed" is answerable from the
   log instead of inferred.
3. **The summary distinguishes A from B.** Cause A names the upstream step as the
   culprit; cause B says UTP discovery came back empty.

The fallback deliberately avoids pipelines: this script is executed by
`/usr/bin/sh -c`, which is **dash** on GitHub's Ubuntu images, and dash has no
`PIPESTATUS` array — `${PIPESTATUS[0]}` expands to an empty string and the
following numeric test aborts the script. Verified against dash locally for the
success path and all four failure paths.

**中文**

App 行为无变化。这一版修的是 CI 本身 —— 它把两种完全不同的失败报成了同一句话。

`汇总 Instrumentation 结果` 在下面两种情况下都打印
"实际执行 0 条，不能报告为通过"：

| 成因 | 实际发生的事 |
| --- | --- |
| A. 更早的步骤失败了 | 单元测试编译不过，模拟器步骤根本没跑 |
| B. 测试从未被启动 | 模拟器起来了、设备在线，但 UTP 发现 0 个测试 |

两者报得一模一样，这正是前几轮排查一直盯着模拟器、而真正的问题在别处的编译错误上的原因。

第二种情况现在能被正确识别。2026-12-19 15:24–16:44 的证据（连续 5 次，JVM 单测均 567 条全通过）：

- `connectedDebugAndroidTest` 只用 **2~3 秒**（正常那次是 17.6 秒）
- `TEST-*.xml` 里是 `tests="0"`
- `test-result.pb` 只有 **156 字节**，连 `testsuite` 字段都不存在（正常是 16.7 KB、49 个 suite）
- 逐条 logcat 文件**一个都没生成**

也就是说 UTP 连上了设备、记下了设备信息、什么都没发现，然后宣告成功。
这不是本项目的配置问题 —— 运行器、依赖、49 个用例、默认 `sourceSets` 全部核对过，
且成功与失败的两次构建之间 androidTest 源码没有任何改动。

工作流里改了三处：

1. **显式的零条兜底。** 报告为 0 条时，绕开 UTP，用
   `adb shell am instrument -w -r` 直接驱动 runner。这条路只依赖 adb、
   跳过发现阶段，能拿到真实结果。真实失败仍然是失败：找不到 instrumentation、
   缺 `INSTRUMENTATION_CODE`、任何 `-1/-2` 状态、以及 `INSTRUMENTATION_CODE: -1`
   各自以不同的信息中止。
2. **跑之前留现场。** 前后各打印一次 `adb shell pm list instrumentation`，
   于是"测试 APK 到底装上没"可以直接从日志看出来，不用推断。
3. **汇总能区分 A 与 B。** 成因 A 直接点名是上游步骤导致；
   成因 B 说明是 UTP 发现为空。

兜底刻意避开管道：这段脚本由 `/usr/bin/sh -c` 执行，而 GitHub 的 Ubuntu 镜像上
那是 **dash**，没有 `PIPESTATUS` 数组 —— `${PIPESTATUS[0]}` 会展开成空串，
随后的数值判断会直接让脚本崩溃。已在本地用 dash 验证过成功路径与四种失败路径。

---

## v1.19.173 · build251

### Build fix: `Font` has no `Typeface` overload / 构建修复：`Font` 没有 `Typeface` 重载

**English**

No functional change. Build250 failed to compile because the font family was
built with `Font(typeface, weight)` — the current Compose version only offers
`File`, `String + AssetManager` and `ParcelFileDescriptor` overloads. The family
is now built from the font `File` itself, which is also the better shape: it
loads lazily and lets `restore()` and `install()` share one code path instead of
one going through an already-parsed `Typeface`.

**中文**

无功能变化。build250 编译失败，原因是字体家族用了
`Font(typeface, weight)` —— 当前 Compose 版本只提供 `File`、
`String + AssetManager`、`ParcelFileDescriptor` 这几种重载。
现在改为直接用字体 `File` 构造，这也是更合适的形式：懒加载，
并且让 `restore()` 与 `install()` 走同一条代码路径，
而不是其中一个经过已解析的 `Typeface`。

---

## v1.19.172 · build250

### Custom font now reaches the overlay; bold no longer looks thin / 自定义字体现在能进悬浮窗，粗体不再发细

**English**

Two separate defects, both reported by users.

**The overlay ignored the chosen font.** `OverlayWindow` does inject it, but
`OverlayContent` wraps its content in its own `MaterialTheme` — and
`MaterialTheme` internally calls `ProvideTextStyle(typography.bodyLarge)`, which
*resets* `LocalTextStyle`. The injection was on the outside, the reset on the
inside, so every `Text` in the overlay fell back to the system font. That
`MaterialTheme` now passes the same `typography` the app already uses, so both
layers agree. (Both layers are needed: `typography` covers Text that uses
`MaterialTheme.typography.*`, `LocalTextStyle` covers Text that writes
`fontSize = 21.sp` directly — this project has plenty of both.)

**Bold text looked thin.** `FontFamily(typeface)` registers a single weight
(W400). The app uses `FontWeight.Bold` heavily — the current lyric line, the
overlay title, toolbars. With no W700 in the family, Compose falls back to
synthetic bolding, which smears the outlines and reads as *lighter*, not heavier.
The family now registers Normal / Medium / SemiBold / Bold explicitly so each
weight has a real match and the synthetic path is never used.

Note: this does not conjure a real bold face out of a single-weight font file —
if the file has no W700 outlines, all four entries point at the same glyphs and
nothing gets thicker. What it removes is the distortion of synthetic bolding.

**中文**

两个独立缺陷，都来自用户反馈。

**悬浮窗不理会所选字体。** `OverlayWindow` 确实注入了字体，但
`OverlayContent` 内部又套了自己的 `MaterialTheme` —— 而 `MaterialTheme`
的实现会调 `ProvideTextStyle(typography.bodyLarge)`，那一步**重置
`LocalTextStyle`**。注入在外层、重置在内层，于是悬浮窗里每个 `Text`
都退回系统字体。现在那个 `MaterialTheme` 传入与 App 相同的 `typography`，
两层达成一致。（两层都需要：`typography` 管用
`MaterialTheme.typography.*` 的 Text，`LocalTextStyle` 管直接写
`fontSize = 21.sp` 的 Text —— 本项目两类都很多。）

**粗体看起来偏细。** `FontFamily(typeface)` 只登记一个字重（W400）。
项目大量使用 `FontWeight.Bold` —— 当前歌词行、悬浮窗标题、工具栏。
家族里没有 W700 时，Compose 退化为合成加粗：描边会把轮廓糊开，
观感反而**更轻**。现在显式登记 Normal / Medium / SemiBold / Bold 四档，
每档都有真实的字型可匹配，不再走合成路径。

说明：这不会让单字重字体文件凭空长出真 Bold —— 文件里没有 W700 轮廓时，
四档指向同一份字形，屏幕上不会变粗。它消除的是合成加粗带来的畸变。

---

## v1.19.171 · build249

### The real root cause: the process was being frozen / 真正的根因：进程被系统冻结

**English**

Five builds went into this and all five were wrong, because all five assumed the
bug was in Kotlin. It was not.

The decisive fact came from you: turning off battery optimization made it work
immediately. That means the process was being **frozen** by the system while the
app was in the background — so no coroutine ran, no state was written, no
notification was posted. "The notification does not update" was never a
notification bug; it was one symptom of a process that was not executing at all.
(It also explains why the app re-fetches lyrics the moment you switch back — the
work never happened.)

The foreground service that was supposed to prevent exactly this was declared
with the wrong type:

| Type | Google's definition | Android 14+ limit |
| --- | --- | --- |
| `dataSync` | upload/download, backup — **short-lived, interruptible** | 6 hours per 24 h, and treated as an optimizable short task |
| `specialUse` | anything else that genuinely runs continuously | **no duration cap** |

This service follows the player for as long as music plays. That is neither
short-lived nor interruptible, so `dataSync` was semantically wrong from the
start — and on Android 14+ it invites the system (and especially OEM ROMs) to
treat the process as expendable.

It is now `specialUse`, dispatched by API level (34+, 30–33, below 29) so no
device gets a type it does not know.

Second, an entry point was added under Settings → Advanced → **Background
running**: it shows the real whitelist state and opens the system page to change
it. Code cannot win against OEM power management; the only reliable fix is the
user adding the app to the whitelist, so that has to be reachable in one tap.

`ForegroundServiceTypeTest` pins the API dispatch, including the exact 33/34
boundary — passing `specialUse` to API 33 throws at `startForeground`.

**中文**

为这个问题发了五版，五版全错，因为五版都假设 bug 在 Kotlin 里。它不在。

决定性的事实来自你：关掉电池优化立刻就好了。这说明 App 在后台时**进程被系统冻结了** ——
没有协程在跑、没有状态被写入、没有通知被发出。
"通知不更新"从来不是通知的 bug，而是"进程根本没有在执行"的一个表现。
（这也解释了为什么你切回来的瞬间它会重新取词：那些工作压根没做过。）

本该防止这件事的前台服务，类型声明错了：

| 类型 | Google 的定义 | Android 14+ 限制 |
| --- | --- | --- |
| `dataSync` | 上传/下载、备份 —— **短时可中断** | 24 小时内 6 小时，且被视为可优化的短时任务 |
| `specialUse` | 其他确实持续运行的用途 | **无时长上限** |

本服务要的是"只要音乐在放就一直跟随播放器"。这既不是短时任务也不是可中断的同步，
`dataSync` 从语义上就是错的 —— 而在 Android 14+ 上，它等于邀请系统
（尤其是各家 ROM）把这个进程当作可牺牲对象。

现在改为 `specialUse`，并按 API 分级传递（34+ / 30–33 / 29 以下），
确保没有设备收到它不认识的类型。

第二件事：在「设置 → 高级 → 后台运行」加了入口，显示真实的白名单状态，
并可一键跳到系统页面去修改。代码赢不了厂商的省电策略，
唯一可靠的修法是让用户把本应用加入白名单，所以这个入口必须一点即达。

`ForegroundServiceTypeTest` 钉住 API 分流，含精确的 33/34 边界 ——
把 `specialUse` 传给 API 33 会在 `startForeground` 时抛异常。

---

## v1.19.170 · build248

### The actual cause: read-only paths were still bumping the counter / 真正的原因：只读路径仍在推高计数器

**English**

Build247 disabled the staleness *check* for the ticker and callbacks but left
them **claiming a generation**. The counter kept climbing, so a batch refresh was
still declared stale and its result thrown away. The check was off; the damage
was done elsewhere.

```kotlin
val g = gen ?: refreshCoordinator.newGeneration()   // ← the bug
```

```
t0  refresh claims 5 (its batch), reads the Binder
t1  ticker  update() claims 6      ← it only wanted to read once
t2  refresh returns, isStale(5) is true → discarded
```

Simulating both paths over 50 rounds each: **52% discarded before, 0% after**.

Read-only callers now pass a sentinel and never touch the counter, so the batch
generation survives. Cross-batch ordering is untouched, and the sentinel is 0,
which can never equal a real generation — a mistake would fail safe.

Why this survived three build rounds: each fix looked complete in isolation.
Build 247 genuinely fixed a real defect (70% loss from generation collisions);
this one was hiding behind it, in the same three lines.

**中文**

build247 把 ticker 与回调的**过期校验**关掉了，却留着它们**领代号**。
计数器继续被推高，批刷新仍然被判过期、结果照样被丢掉。校验关了，
损伤发生在别处。

```kotlin
val g = gen ?: refreshCoordinator.newGeneration()   // ← 就是这一行
```

```
t0  refresh 领号 5（自己的批），读 Binder
t1  ticker  update() 领号 6      ← 它只是想读一次
t2  refresh 回来，isStale(5) 为真 → 丢弃
```

模拟两条路径各 50 轮：**修复前丢弃 52%，修复后 0%**。

只读调用方现在传哨兵、不再碰计数器，批代号得以存活。跨批顺序不受影响；
哨兵取 0，永远不可能等于真实代号 —— 万一误传也是安全方向的失败。

为什么这能躲过三轮构建：每次修复单独看都是完整的。build247 确实修掉了一个
真实缺陷（代号撞车导致 70% 丢失），而这一处在它背后、就在同样那三行里。

---

## v1.19.169 · build247

### Updates no longer die after the first track change in the background / 后台切歌不再"只第一次生效"

**English**

The clue that cracked this: switching one track to the next *did* update the
notification, but every switch after that did not — the text stayed on that
second song. Coming back to the app fixed it.

Every concurrent caller shared one generation counter. `update()` applied for a
new generation on entry, and three paths call it at once: the ticker (every
second), the notification callback (players often re-post their notification on
every progress tick), and the session-change callback.

```
t0  refresh claims gen 5 → best() reads a Binder (tens of ms)
t1  ticker  claims gen 6 → best()
t2  refresh returns, isStale(5) is true → result discarded
t3  ticker  returns, isStale(6) is false → written
    next tick the two swap roles
```

So the paths kept cancelling each other out. Simulating two 20 ms paths over 60
rounds: **70% of refresh results were discarded**. Worse, the request had
already been consumed from the pending slot, so nothing re-ran it — that refresh
was gone for good. In the background the notification callback fires densely and
lines up exactly against the ticker, which is why the first switch worked and the
rest did not. Returning to the app throttles the ticker, so it recovered there.

A generation now identifies a *batch*, not an individual read. One batch's reads
all share it; the ticker and callbacks opt out of the staleness check entirely
because they read the same moment's state and invalidating each other only
starves both. Cross-batch ordering is preserved, so a slow Binder from an older
batch still cannot overwrite a newer result.

Also fixed: when a batch's result is discarded, the pending slot is re-armed so
that refresh actually runs again, instead of silently disappearing.

`GenerationScopeTest` covers the batch semantics, the divergence from the old
one-generation-per-read behaviour, and the re-queue path — including a
counter-proof that skipping the re-queue loses the refresh.

**中文**

破案的线索：往后切一首时通知栏**确实会变**，但之后每次切都不变，
一直停在那第二首上。切回 App 就恢复。

所有并发路径共用一个代号计数器。`update()` 在入口就领一个新代号，而它有三类
并发调用方：ticker（每秒）、通知回调（很多播放器每次进度更新都重发通知）、
会话变更回调。

```
t0  refresh 领号 5 → best() 读 Binder（几十 ms）
t1  ticker  领号 6 → best()
t2  refresh 回来，isStale(5) 为真 → 结果丢弃
t3  ticker  回来，isStale(6) 为假 → 写入
    下一拍两者互换角色
```

于是它们不断互相作废。模拟两条 20 ms 路径并发 60 轮：
**refresh 侧丢弃率 70%**。更糟的是那次请求已从 pending 位置被消费掉，
没有任何东西会让它重跑 —— 那次刷新永久消失。后台时通知回调密集触发，
正好与 ticker 对齐，所以第一次切歌成功、后面全部失败。切回 App 时
ticker 被系统限流，于是又能写了。

现在代号标识的是**一批**刷新，而不是单次读取。同一批的读取共享它；
ticker 与回调完全不参与过期校验 —— 它们读的是同一时刻的状态，
互相作废只会让两边都饿死。跨批顺序仍然保留，所以旧批的慢 Binder
依旧无法覆盖新结果。

另外修掉：一批的结果被丢弃时，重新置上待办标记，让刷新真的再跑一次，
而不是静默消失。

`GenerationScopeTest` 覆盖批语义、与"每次读取都领号"旧行为的分歧、
以及补跑路径 —— 含一条"不补跑就会丢掉这次刷新"的反证。

---

## v1.19.168 · build246

### Track info stops freezing after a track change / 切歌后曲目信息不再卡住

**English**

The previous two builds fixed the wrong layer. The decisive clue came from a
side-by-side check: with the overlay turned on, **the overlay did not update
either**. Both the notification and the overlay read `PlaybackMonitor.track`, so
the stale value had to be fixed at its source, not in either consumer.

`applySession` wrote the track like this:

```kotlin
if (snapshot.track.key() != _track.value?.key()) {   // key = title|artist
    ...
    _track.value = snapshot.track                    // the only write
}
```

Two unrelated decisions shared one `if`: *should the smoothing baseline be
reset* and *should the track be stored*. The judge was `key()`, which covers
title and artist only. So whenever two consecutive snapshots agreed on title and
artist, nothing was written at all:

- If the player emits metadata that matches the previous track right as it
  switches (same-name songs, covers, or a player reusing stale fields), the
  comparison stays equal on every subsequent poll and the state freezes
  permanently — there is no path back.
- Album and duration, which are not part of `key()`, never refreshed. Duration in
  particular is usually reported as 0 first and corrected a moment later, so the
  progress ratio stayed wrong for the whole track.

The two decisions are now separate: `key()` still decides whether to reset the
smoothing and lag measurement (same song should not reset), while storing the
track compares the **whole snapshot**, so any field change is reflected. The
fallback path had the same defect and got the same treatment.

Why not just widen `key()`: its meaning is "is this the same song", used to
decide whether to reset smoothing. Adding album would make each version of the
same song reset the baseline, which makes the progress jump.

`TrackWriteJudgeTest` pins the two judges and proves they diverge when only a
non-key field changes — if they never diverged, the split would be pointless.

**中文**

前两版修错了层。决定性的线索来自一次对照：把桌面歌词打开后，
**桌面歌词也不更新**。通知和悬浮窗都读 `PlaybackMonitor.track`，
所以旧值必须在**源头**修，而不是在两个消费者里修。

`applySession` 原本这样写曲目：

```kotlin
if (snapshot.track.key() != _track.value?.key()) {   // key = 标题|歌手
    ...
    _track.value = snapshot.track                    // 唯一的写入点
}
```

两个互不相干的决策挤在同一个 `if` 里：*要不要重置平滑基准* 和
*要不要存这个曲目*。判据是 `key()`，只看标题和歌手。于是只要相邻两次快照
在标题与歌手上一致，就什么都不写：

- 播放器切歌的瞬间若发出与上一首匹配的 metadata（同名曲、翻唱，
  或播放器复用了旧字段），之后每一拍比较都仍然相等，状态就永久冻住 ——
  没有任何路径能回来。
- 专辑与时长不在 `key()` 里，因此从不刷新。时长通常先报 0、稍后才修正，
  于是整首歌的进度比例一直是错的。

现在两个决策拆开：`key()` 仍决定要不要重置平滑与滞后测量（同一首歌不该重置），
而存曲目改为比较**整个快照**，任何字段变化都会如实反映。兜底路径有同样的缺陷，
一并修掉。

为什么不直接把 `key()` 改宽：它的语义是「这是不是同一首歌」，
用来决定要不要重置平滑。把专辑塞进去会让同一首歌的每个版本都重置基准，
进度就会跳。

`TrackWriteJudgeTest` 钉住这两个判据，并证明它们在"只有非 key 字段变化"时
会分歧 —— 若从无分歧，这次拆分就没有意义。

---

## v1.19.167 · build245

### Build fix: test referenced the key function unqualified / 构建修复：测试里未限定调用

**English**

No functional change. `NotifyTrackKeyTest` called `trackKeyOf(...)` unqualified,
but that function is a member of the `NotifyLyrics` object — the test source set
failed to compile. Now called as `NotifyLyrics.trackKeyOf(...)`.

**中文**

无功能变化。`NotifyTrackKeyTest` 直接写了 `trackKeyOf(...)`，但它是
`NotifyLyrics` object 的成员函数 —— 测试源码集编译失败。
现改为 `NotifyLyrics.trackKeyOf(...)`。

---

## v1.19.166 · build244

### Build fix / 构建修复

**English**

No functional change. The track-sync collector added in build243 applied
`distinctUntilChanged()` to a `StateFlow`. That overload is deprecated with no
effect — `StateFlow` already deduplicates by `equals` — and this project treats
deprecation as an error, so the build failed before packaging. The call is
removed; deduplication is unchanged because `StateFlow` was already doing it.

**中文**

无功能变化。build243 新增的曲目同步收集器对一个 `StateFlow` 套了
`distinctUntilChanged()`。那个重载是废弃的、且不产生任何效果 ——
`StateFlow` 本身已按 `equals` 去重 —— 而本项目把废弃当错误，
于是打包前就构建失败了。现已移除该调用；去重行为不变，
因为本来就在由 `StateFlow` 完成。

---

## v1.19.165 · build243

### Status-bar track info updates again on track change / 切歌后状态栏歌曲信息恢复更新

**English**

With the desktop overlay turned off, switching to a completely different track
left the status-bar notification showing the previous song's title, artist and
album — the notification simply never refreshed.

There were two independent causes, and both had to be fixed.

**1. The track information never reached the notification pipeline.**
`LyricEngine` wrote the current track into its own state only as a side effect
of *fetching lyrics*, and that fetch was gated by a
"same song?" check keyed on title + artist. The display state therefore had no
update path of its own: it inherited whatever the fetch decided. Track
information is now synced by its own collector, independent of the lyric fetch,
so display updates can never again be blocked by a lyric-fetch decision.

**2. A single failure in the notification pipeline killed it permanently.**
The notification builder calls (`PendingIntent.getActivity`,
`PendingIntent.getBroadcast`, `Notification.Builder.build()`) were not guarded.
Any one of them throwing — `SecurityException`, `IllegalArgumentException`, or a
vendor-ROM `RemoteException` — propagated out of the collector and terminated the
whole update coroutine. Nothing ever restarted it, so the notification froze on
the last successful content forever. Each emission is now isolated, and the
watchdog that already supervises the playback ticker and the lyric index now also
supervises this pipeline via an explicit liveness flag, restarting it if it dies.

Also fixed while in there: the notification's dedup key only compared the title
string, while the album is rendered as the subtitle — so an album-only change was
invisible to it. The key now covers every displayed field. Duration is
deliberately excluded, since players correct it mid-track.

`TrackDisplaySyncTest` pins the two different "did the track change?" criteria and
proves they diverge on the album-only case; `NotifyTrackKeyTest` pins the dedup
key, including a guard against field-concatenation ambiguity.

**中文**

桌面歌词关着的时候，切到一首完全不同的歌，状态栏通知仍显示上一首的歌名、
歌手和专辑 —— 通知根本没刷新。

有两个互相独立的成因，都得修。

**1. 曲目信息压根没进到通知链路。** `LyricEngine` 只在**取词**的副作用里
才把当前曲目写进自己的状态，而那次取词被一个「是不是同一首歌」的判断挡着
（判据是歌名 + 歌手）。显示状态自己没有更新路径，完全继承取词的决定。
现在曲目信息由**独立的收集器**同步，与取词解耦 ——
显示更新不会再被取词决策挡住。

**2. 通知管线里一次异常就会把它永久打死。** 构建通知的几处调用
（`PendingIntent.getActivity`、`PendingIntent.getBroadcast`、
`Notification.Builder.build()`）都没有防护。其中任何一个抛异常
（`SecurityException`、`IllegalArgumentException`，或某些 ROM 的
`RemoteException`）都会冒出 collector，**终止整条更新协程**。而没有任何东西
会重启它，于是通知永远冻结在最后一次成功的内容上。现在每条发射都单独隔离，
并且原本监督播放轮询与歌词下标的看门狗，现在也通过显式存活标记监督这条管线，
发现它死了就重启。

顺带修掉：通知的去重键只比较标题字符串，而专辑是作为副标题渲染的 ——
只有专辑变化时它看不见。现在判据覆盖所有显示字段。时长刻意排除在外，
因为播放器会在一首歌播放期间修正它。

`TrackDisplaySyncTest` 钉住两个不同的「曲目变没变」判据，并证明它们在
"只有专辑不同"时会给出不同结论；`NotifyTrackKeyTest` 钉住去重键，
含一条防字段拼接歧义的守卫。

---

## v1.19.164 · build242

### English lyrics keep their spaces (QQ Music) / QQ 音乐英文歌词不再粘连

**English**

English lyrics from the QQ Music source came out as one run-on token —
`Ican'tdowntosoul`, `BreakingIfindtogo`, `Andyouknowyousayingtogo`. Because the
line had no spaces, it also had no break points, so long lines were split
mid-word and the tail landed on its own line (you would see `...belon` followed
by a bare `e`).

The spaces were never missing from the payload. QQ attaches the word separator
to the **end of each word**:

```
[21711,4134]I (21711,478)came (22676,600)your (23532,137)soul(24405,801)
            ↑ the trailing space of "I " is the separator
```

The parser called `trim()` on each word's text, which deleted exactly those
separators. Joining then produced `Icameyourdangersoul`. Chinese lyrics were
unaffected (no spaces to begin with), which is why this only ever showed up on
English tracks.

Word text is no longer trimmed. Line-leading and line-trailing whitespace is
still removed, but only when something remains after trimming — a whitespace
word can be real content, since the payload also uses spaces as *standalone*
timed entries (`[0,7230]If(0,1205) (1205,1205)-(2410,1205)` — that space has its
own timestamp). Trimming unconditionally would delete such an entry together
with its timing.

Verified against a real payload fetched from the live API
(`scripts/qq_qrc_probe.py`): all 27 lines of "If" now render correctly, with no
run-on words. Round-tripping through the disk cache (QRC → serialized KRC →
re-read) preserves the spaces.

**中文**

QQ 音乐源的英文歌词会挤成一整串 —— `Ican'tdowntosoul`、`BreakingIfindtogo`、
`Andyouknowyousayingtogo`。因为没有空格就没有断行点，长句还会被从词中间硬折行，
尾巴单独占一行（表现为 `…belon` 后面跟一个 `e`）。

空格从来不在载荷里缺席，是 QQ 把词间分隔符挂在**每个词的末尾**：

```
[21711,4134]I (21711,478)came (22676,600)your (23532,137)soul(24405,801)
            ↑ "I " 的尾空格就是分隔符
```

解析器对每个词的文本调了 `trim()`，正好把这些分隔符删掉了，拼接后就成了
`Icameyourdangersoul`。中文歌词不受影响（本来就不加空格），所以这个问题只在
英文歌曲上暴露。

现在不再对词文本做空白裁剪。行首/行尾的空白仍然会剥掉，但**只在剥完还非空时**才剥 ——
空格词条本身可能是真实内容：载荷里空格也能是**带独立时间标签的条目**
（`[0,7230]If(0,1205) (1205,1205)-(2410,1205)` 里那个空格有自己的时间戳）。
无条件 trim 会把它连同时间一起删掉。

已用真实接口抓取的载荷验证（`scripts/qq_qrc_probe.py`）："If" 的 27 行全部正确，
没有粘连。磁盘缓存往返（QRC → 序列化成 KRC → 读回）也保留空格。

---

## v1.19.163 · build241

### No more one-frame flash of the previous page / 上一页不再闪一帧

**English**

The symptom: the lyrics page had already appeared, then the page you just left
flashed over it for an instant, then the lyrics page came back. It was most
reliable with the predictive-back gesture.

The cause was **not** the displacement maths. The transition state lived in
three separate variables, and "is this page leaving or entering" was derived
during rendering from a live flag (`isGestureDriven`). On commit, that flag is
cleared in `finally` while the page swap waits for the next recomposition —
leaving exactly one frame where the page being slid away was classified as
*entering*. Its offset jumped from `+W` (off-screen) back to `0`, and its
z-index flipped to the top layer, so it covered the whole screen for one frame.
A frame later the swap landed and it vanished. With `ShellTarget.None` as the
destination there is no opaque page underneath to hide it, which is why
"back to the lyrics page" was the only case that showed.

The whole transition is now **one** immutable value (leaving page, target page,
direction, whether it came from a gesture) written in a single assignment.
Role, z-order and offset are pure functions of it, so no intermediate
combination can ever be observed.

The invariant that makes this robust: **every** transition-state change leaves
the pixels identical to the frame before it. Because of that, it no longer
matters whether the state change lands one frame earlier or later — timing
races are confined to something invisible.

Also fixed while verifying that invariant: resting offsets no longer read the
progress value at all. Previously the resting offset depended on whether the
progress was 0 or 1, which differed by direction and had to be guaranteed by
call ordering — a contract that v1.22.3 through v1.22.8 kept breaking.

Two further defects found on the way:

- `beginGesture` reset the progress **after** marking itself busy, so the
  condition was never true for a real gesture. After a committed gesture left
  the progress at 0, the next gesture would start with the current page pushed
  off-screen for a moment.
- A slot collision previously stopped drawing both slots (blank screen). It now
  draws the primary slot only.

Covered by `TransitionStageTest`, which asserts pixel-identical state changes
for gesture commit, gesture cancel, gesture start, click settle in both
directions, and transition start in both directions — plus a proof that
collapsing at a mid-way progress would be visible, so the test cannot pass by
accident.

**中文**

现象：歌词页已经出来了，紧接着刚离开的那一页在它上面闪一下，然后才回到歌词页。
用预测性返回手势时最容易复现。

根因**不是**位移公式。转场状态原本拆在三个变量里，而「这一页是离开还是进入」
是在渲染期靠一个实时标志（`isGestureDriven`）推出来的。提交时那个标志在
`finally` 里先被清掉，而换页要等下一次重组 —— 中间恰好留下一帧：正在滑走的
那一页被判成*进入*，位移从 `+W`（屏外）跳回 `0`，z 序同时翻到最上层，于是它
满屏盖住了歌词页。一帧后换页生效，它才消失。目标页是 `ShellTarget.None` 时
底下没有任何不透明页替你挡着，所以只有「返回歌词页」这一条路径看得出来。

现在整场转场是**一个**不可变值（离开页、目标页、方向、是否来自手势），
一次赋值写完。角色、z 序、位移都是它的纯函数，任何中间组合都不可能被观测到。

让它稳的关键不变式：**每一次**转场状态切换，画面都必须与切换前一帧像素相同。
正因为如此，切换早一帧还是晚一帧都看不出来 —— 所有时序竞态都被隔离在
「看不见」的范围里。

顺带修掉验证该不变式时暴露的两个缺陷：

- 静止态位移不再读进度值。以前静止坐标取决于进度是 0 还是 1，而这两个值按方向
  要求相反、只能靠调用顺序保证 —— 这个契约 v1.22.3 到 v1.22.8 一直在破。
- `beginGesture` 把进度复位写在「标记自身忙碌」**之后**，判据对真实手势永远
  不成立。上一次手势提交把进度留在 0 后，下一次手势起手会把当前页瞬间推出屏外。
- 两槽装同一页时以前是「两槽都不画」（整屏空白），现在只画主槽。

`TransitionStageTest` 覆盖：手势提交、手势取消、手势起点、点击收尾（两个方向）、
转场起点（两个方向）的像素一致性，另加一条「在中途进度收拢必然可见」的反证，
确保测试不会假通过。

---

## v1.19.162 · build240

### No flicker when returning to the lyrics page / 返回歌词页时不再闪动

**English**

The remaining flicker happened only when returning from Settings or the lyric
source page to the lyrics page — not when returning to the settings list.

The reason: each page was still being moved between two rendering slots, but
only one of the two was ever kept in place. Returning from a sub-page moved the
*page being left* into another slot, and that page happened to be the one the
user was staring at. Moving a rendering slot rebuilds its content, so it
flickered.

Both slots now remember which page they hold, and a page keeps its slot for as
long as it is on screen. The cleanup after a transition no longer rearranges
anything — it simply stops drawing the page that has gone. So neither the page
being left nor the page being shown ever moves slots.

Covered by tests asserting **zero slot moves** for the leaving page on all
three paths (forward, back to a sub-page, back to the lyrics page), plus a
guard against two slots holding the same page — that would throw, not just
flicker.

One visual note: because the lyrics page sits underneath this container rather
than inside it, it does not slide in with the transition; it is revealed as the
overlay slides away. Everything else slides.

**中文**

剩下的闪动只在「设置页 / 歌词源 → 歌词页」时出现，返回设置列表则没有。

原因是页面仍在两个渲染槽之间移动，而此前只保证了其中一个不搬。从子页返回时，
**被离开的那一页**会被挪到别一个槽里 —— 而它恰好就是用户正盯着看的那一页。
渲染槽一换，内容就重建，于是闪一下。

现在两个槽各自记住自己装的是哪一页，页面在屏幕上期间一直用它原来的槽。
转场结束时的清理不再重排任何东西，只是停止绘制已经消失的那一页。
于是离开的页、留下的页，都不再换槽。

测试覆盖三条路径下离开页的**零次换槽**，另加一道「两槽不许装同一页」的保险 ——
那会直接抛异常，而不只是闪。

一点观感说明：歌词页位于这个容器**之下**而不是之内，所以它不随转场滑入，
而是随覆盖页滑走被显露出来。其余页面都是滑动的。

---

## v1.19.161 · build239

### The last flicker when going back is gone / 返回时最后那一下闪动已消除

**English**

The remaining flicker had a precise cause: when a transition finished, the
progress value was reset to its resting number at the same moment the extra
rendering layer was cleared — but the clearing only takes effect on the next
frame, while the progress change is applied immediately.

For one frame the outgoing page, still present, was therefore positioned back
at the centre of the screen and covered everything. Then the layer
disappeared and the correct page returned. That is the "already fully shown,
then it flashes" you saw.

Progress is now left untouched when a transition finishes, and the resting
position is derived from the layer state rather than from the progress value,
so cleaning up is invisible.

One asymmetry worth recording: the two paths need *opposite* resting values,
because the main layer holds a different page in each case.

| Path | Main layer holds | Formula | Resting value |
| --- | --- | --- | --- |
| Tap navigation | incoming page | `-W·sep` | `sep = 0` |
| Swipe back | outgoing page | `+W·(1-sep)` | `sep = 1` |

So the tap path must not reset, while the swipe path must. Getting either one
backwards produces a one-frame flash. Both directions are now covered by
tests.

Also fixed: starting a swipe immediately after a transition left the progress
at `0`, which shoved the current page off-screen for the first few frames
before the system delivered its first drag update. It is now reset when the
gesture begins — but only when nothing is animating, otherwise the
"interrupt a running animation" behaviour would lose its progress.

**中文**

剩下的那次闪动有个很具体的原因：转场结束时，进度值被复位成静止值，
而那条多余的渲染层也在同一刻被清掉 —— 但清理要到下一帧才生效，
进度却是立即生效的。

于是那一帧里，还没被清掉的旧页被摆回了屏幕正中、盖住了一切；
下一帧图层消失，正确的页面才回来。这就是你看到的
「原本已经完全显示，又闪一下」。

现在转场结束时不再动进度，静止位置改由图层状态推导而不是由进度值决定，
所以清理过程不可见。

有一处不对称值得记下来：两条路径需要的静止值**相反**，因为主层装的是不同的页面。

| 路径 | 主层装 | 公式 | 静止值 |
| --- | --- | --- | --- |
| 点击导航 | 进入的页 | `-W·sep` | `sep = 0` |
| 滑动返回 | 离开的页 | `+W·(1-sep)` | `sep = 1` |

所以点击路径不能复位，滑动路径必须复位。任一处写反都会产生一帧闪动。
两个方向现在都有测试覆盖。

同时修掉：转场刚结束就立刻滑动返回时，进度停在 `0`，
会把当前页推出屏幕几帧，直到系统送来第一次拖动回调才恢复。
现在手势开始时会复位 —— 但只在没有动画在跑时，否则
「打断正在播放的动画」会丢失进度。

---

## v1.19.160 · build238

### Settings no longer re-animate or flash white when returning / 返回设置页时不再重放入场、不再闪白

**English**

Two symptoms, one structural cause: pages were being moved between two
different composition positions on every transition.

When the slot a page renders in changes, Compose treats it as two separate
subtrees. Within one frame it composes the new position *before* disposing the
old one, so the new position reads the saved state before the old position has
written it back. The page therefore started from scratch — which replays the
staggered entrance of every row (the "text refreshing" you saw) — and for one
frame the new subtree had no content yet (the white flash).

The layout now keeps the page in place: the main slot always renders the
current page and only its *content* changes, while the secondary slot holds the
leaving or preview page. Which slot is drawn on top is expressed with
`zIndex` alone, so drawing order changes without touching composition
structure.

The staggered entrance also stopped relying on any state-restoration
mechanism. It now asks a process-wide record whether that row has already
animated. A row animates once per page per process — which is what a welcome
animation should always have been.

**中文**

两个症状，一个结构性原因：每次转场都在把页面从一个渲染位置搬到另一个。

页面所在的槽位一变，Compose 就当它是两棵独立子树。而一帧内的顺序是
**先 compose 新位置、后 dispose 旧位置**，于是新位置在旧位置写回之前就去读存档，
读到的是空的 —— 页面从头开始，那排目录行的错峰入场便重播一遍（你看到的
「字刷新」）；而新子树在那一帧还没有内容，就是那下白屏。

现在页面不再搬家：主槽永远渲染当前页，只换**内容**；副槽装离开的页或预览页。
谁盖在上面只用 `zIndex` 表达，只改绘制顺序、不动组合结构。

错峰入场也不再依赖任何状态恢复机制，改为询问一个进程级的播放记录：
这一行播过没有。每一行每页每进程只播一次 —— 欢迎动效本就该如此。

---

## v1.19.159 · build237

### Back transitions animate again / 返回动画恢复

**English**

The previous version separated forward and back into two motion paths, but the
back direction lost its animation entirely: swiping back showed nothing moving,
then snapped to the previous page.

The cause was a stale direction. A back swipe **does not change the target** —
the current page is dragged in place — so the effect that latches direction on
target change never ran. The direction therefore kept whatever the last forward
navigation had set, and the back swipe was rendered with the *forward* formula:

| Layer | Forward formula | Result |
| --- | --- | --- |
| Covered page | always 0 | **does not move at all** |
| Incoming page | `+W·sep` | sits underneath and off-screen |

Nothing on screen changed for the entire gesture.

Direction is now resolved while rendering, not by an effect. The rule also
distinguishes "gesture dragging" from "a navigation transition is running":

| Situation | outgoing | gesture | Direction |
| --- | --- | --- | --- |
| At rest | none | no | latched value |
| Click-navigating forward | present | no | latched (forward) |
| Click-navigating backward | present | no | latched (back) |
| Swiping back | none | yes | **back** |
| Edge swipe during a forward animation | present | yes | latched (forward) |

The last row matters: switching to the back formula mid-forward would put the
previous page on top and invert the layering, so a forward animation interrupted
by an edge swipe keeps running forward and finishes.

**中文**

上一版把前进与返回拆成两条轨迹，但返回方向彻底失去了动画：滑动返回时屏幕
上什么都不动，松手才瞬间切到上一页。

原因是方向残留。**返回手势不改变目标页**——当前页是被原地拖开的——所以
"目标变化时锁定方向"的那个 effect 根本不会执行。方向便一直保留着上次前进
留下的值，返回手势被按**前进**公式渲染：

| 层 | 前进公式 | 结果 |
| --- | --- | --- |
| 被覆盖的页 | 恒为 0 | **完全不动** |
| 进来的页 | `+W·sep` | 压在下面且在屏幕外 |

整个手势过程屏幕上没有任何变化。

现在方向在渲染时判定，不再依赖 effect。判定还会区分"手势拖动"与
"导航转场正在跑"：

| 情形 | outgoing | 手势 | 方向 |
| --- | --- | --- | --- |
| 静止 | 无 | 否 | 锁定值 |
| 点击前进中 | 有 | 否 | 锁定（前进） |
| 点击返回中 | 有 | 否 | 锁定（返回） |
| 滑动返回 | 无 | 是 | **返回** |
| 前进动画中被边缘手势打断 | 有 | 是 | 锁定（前进） |

最后一行很关键：前进跑到一半若切成返回公式，上一级会被画到上层、层级完全
颠倒，所以被边缘手势打断的前进动画会继续跑完。

---

## v1.19.158 · build236

### Forward and back now slide in opposite directions / 前进与返回现在走相反方向

**English**

Until now both directions shared one motion path: the old page slid out to the
right and the incoming page slid in from the left. That is the *back* gesture,
so tapping into any page looked like going backwards.

The two directions are now separate:

| | Covered page | Incoming page |
| --- | --- | --- |
| **Forward** | stays completely still | slides in from the **right**, covering it |
| **Back** | slides out to the right | appears from the **left** (unchanged) |

Back behaviour is byte-for-byte what it was — not a single line of the back
path changed.

**Direction cannot be inferred from depth.** The hierarchy only has three
levels, and several forward jumps stay on the same level: Appearance → Display
& interaction, and Display & interaction → Lyrics page are both 2→2. Inferring
from depth would play those backwards. The navigation layer now records the
direction explicitly, and it is latched when a transition starts so that a
second navigation mid-animation cannot flip it.

**The covered page must not move at all.** Adding the usual iOS-style parallax
(shift it left by ~8%) exposes a strip of the lyrics page underneath at
sep=0.5, because the incoming page has not covered the left edge yet. Not
moving it is a hard constraint, not a style choice.

**Two rendering details that would otherwise break**

- The incoming page has to be drawn *on top* while going forward. With the old
  z-order it would be hidden behind the still page in the overlap region, and
  at sep=0.5 the visible part would be entirely off-screen — a blank screen.
- The two paths disagree at rest: back gives `0` at sep=1, forward gives `+W`
  (off-screen). Resetting progress after a forward transition would therefore
  push the freshly arrived page out of the screen. The resting state is now
  forced to zero regardless of direction.

**中文**

此前两个方向共用一条轨迹：旧页往右滑出、新页从左滑入。那是**返回**的动作，
所以点进任何页面看起来都像在后退。

现在两条方向分开：

| | 被覆盖的页 | 进来的页 |
| --- | --- | --- |
| **前进** | 完全不动 | 从**右**滑入并盖住它 |
| **返回** | 往右退出 | 从**左**浮现（行为不变） |

返回路径没有任何一行改动。

**方向不能由层级推导。** 层级只有三档，而多条前进是同一层级：
「外观 → 显示与交互」「显示与交互 → 歌词页」都是 2→2，用层级判断会播成反方向。
现在由导航层显式记录方向，并在转场启动那一刻锁定，中途再导航也不会翻转。

**被覆盖的页必须完全不动。** 加上常见的 iOS 视差（左移约 8%）会在 sep=0.5
时露出左侧一条歌词页——那时新页还没盖到左边。这是硬约束，不是风格选择。

**两处不处理就会坏的渲染细节**

- 前进时进来的页必须画在**上层**。沿用旧 z 序它会被静止页盖住，
  sep=0.5 时可见部分全在屏幕外，屏幕上什么都没有。
- 两条轨迹的静止态不一致：返回在 sep=1 给 `0`，前进给 `+W`（屏外）。
  前进结束后若照常复位进度，刚就位的新页会被推出屏幕。
  现在静止态强制归零，与方向无关。

---

## v1.19.157 · build235

### No more double-played transitions, no more re-rendered settings text / 转场不再重播，设置页文字不再刷新

**English**

Two bugs, both reported by the user and both rooted in the transition host.

**1. The transition played twice when returning to the lyrics page**

`commit()` finished by resetting the progress to its resting value *before*
the next frame ran. That single line caused two visible problems: the page
being dismissed jumped back to the centre of the screen for one frame, and
the following frame — reading the flag that had already been cleared —
mistook the switch for a fresh navigation and animated all over again.

Progress is now left alone at the end of a gesture commit. The host performs
"switch page" and "reset progress" together, inside one effect body, so they
land in the same frame and neither intermediate state is ever drawn. A
one-shot hand-off flag tells the host that this particular switch already
finished animating; it replaces the old `isSettling` check, which could never
work because it had to be cleared *before* the host read it.

**2. Settings text re-animated when returning from a sub-page**

The saved-state key carried a slot prefix (`cur:` / `out:`). A page that moved
from the lower slot to the upper one therefore changed its own key, which
discarded everything stored with `rememberSaveable` and rebuilt the page.
Because the staggered entrance used plain `remember`, the whole directory
replayed its entrance: text fading in and rising line by line.

Keys are now derived from page identity only. State is released strictly by
stack semantics — a page that has left the stack is dropped, a parent page
being covered is kept.

**Also fixed**

- Haptics and busy-state cleanup now run in `finally`. A cancelled animation
  used to skip the cleanup entirely, leaving the full-screen input blocker
  permanently in place: the app became unresponsive to every tap.
- Cancelled animations can no longer clear the busy flag belonging to the
  newest one (generation guard), which would have let taps reach the old page
  mid-transition.
- A missing English string on the excluded-apps page.

**中文**

两个用户报告的 bug，根因都在转场外壳里。

**1. 返回歌词页时转场播了两遍**

`commit()` 收尾时在下一帧到来之前就把进度复位成静止值。这一行造成两个可见
问题：正在离场的页面有一帧跳回屏幕正中；紧接着的一帧读到已经被清掉的标志位，
把这次切换当成新的导航，于是又完整播了一遍。

现在手势提交结束时不动进度。换页与复位由宿主在同一个 effect 体内完成，
两者落在同一帧，任何中间态都不会被画出来。一个一次性交接标记负责告诉宿主
"这次切换的动画已经播完"；它取代了原来的 `isSettling` 判断 —— 那个值必须在
宿主读到它之前就被清掉，因此从原理上就不可能生效。

**2. 从子页返回时设置页文字重新入场**

存档 key 带了槽位前缀（`cur:` / `out:`）。页面从下层挪到上层时 key 就变了，
`rememberSaveable` 存的东西全部作废，页面重建。而错峰入场用的是普通
`remember`，于是整个目录的入场动画重放一遍：文字一行一行从淡到实、往上浮。

现在 key 只由页面身份决定。状态清理严格按栈语义执行 —— 离开栈的页面丢弃，
被覆盖的父页保留。

**同时修掉**

- 触觉与忙碌标志的清理移进 `finally`。动画被取消时原来会整段跳过清理，
  导致全屏交互屏蔽层永久留在界面上：所有点击都没反应。
- 被取消的动画不再能清掉最新那个动画的忙碌标志（代次守卫），否则转场中途
  点击会落到旧页面上。
- 「不监听的应用」页缺少英文文案。

---

## v1.19.156 · build234

### Fixing what the rewrite got wrong / 修正重写中的方向错误

**English**

The previous rewrite had the resting state inverted: with no transition
running, the page was positioned a full screen off to the side, so the app
appeared blank and nothing was tappable. All nine transition tests caught it
immediately. The resting position is now correct, and every path — dragging,
releasing to go back, releasing to cancel, tapping to navigate — moves the
same two layers in the same direction.

The swipe also now shows the page you are actually going back to while you
drag, instead of the lyrics page underneath.

**中文**

上一次重写把静止状态设反了：没有转场时页面被摆在屏幕外一整屏的位置，
界面看起来是空白、什么都点不到。九项转场测试当场全部报了错。现在静止位置
是正确的，拖动、松手返回、松手取消、点击导航这四条路径也都朝同一个方向
移动同样两层。

滑动时底下露出的，现在是你真正要返回的那一层，而不是歌词页。

---


## v1.19.155 · build233

### One progress value now drives swipes and transitions / 手势与转场合并为单一进度

**English**

The transition and the back swipe were two separate systems, each moving the
same page. During a swipe the content was pushed inward once by the gesture and
again by the transition, so the movement doubled up and the two halves drifted
out of step. This is what made every previous attempt at tuning feel wrong no
matter what the numbers were.

There is now a single value that both of them write. Dragging writes it directly
so the page tracks your finger exactly; releasing either settles it forward or
springs it back; tapping to navigate plays it once. Only one place reads that
value to position the two pages.

The two secondary transforms that were layered on top of the content are gone.

**中文**

转场和返回手势原本是两套独立系统，各自移动同一张页面。滑动时页面被手势往里推
一次、又被转场推一次，位移因此叠加成双份，两半还走不到一块去。这就是之前无论
参数怎么调都觉得不对的原因。

现在只有一个值，两边都写它。拖动时直接写这个值，页面精确跟随手指；松手后要么
继续走到位、要么弹回原处；点击导航则播一次。只有一处读这个值来摆放两层页面。

原先叠加在内容上的另外两层位移已经全部删除。

---


## v1.19.154 · build232

### Page transitions rewritten from scratch / 转场动画完全重写

**English**

The transitions are no longer built on `AnimatedContent`. It had three
behaviours we could not control from outside — a size animation that also
clipped the container, a stacking order that could only be set for the incoming
page, and default top-start alignment — and together they kept dragging the
animation out of shape no matter how the parameters were tuned.

The two pages are now positioned directly: the outgoing page moves a full
screen to the right, the incoming page arrives from a full screen to the left,
on a single shared 300 ms timeline. Their edges meet exactly at every point, so
there is no possible gap, and neither page changes opacity — the lyrics page
underneath cannot show through.

The outgoing page is now drawn on top. That is the order you actually want when
going back: the page you are leaving should be the one you see sliding away.

Page state is preserved across transitions, so scroll positions and expanded
sections survive.

**中文**

转场不再建立在 `AnimatedContent` 上。它有三个无法从外部控制的行为——会额外裁剪
容器的尺寸动画、只能为进入页设置层叠顺序、以及默认的左上对齐——参数怎么调都会被
它们带偏。

现在两页是直接定位的：离开的页整屏右移，进入的页从整屏之外由左侧进来，共用一条
300ms 时间轴。两页边缘在每一刻都恰好相接，因此不可能出现缝隙；两层也都不改变
不透明度，底下的歌词页透不出来。

离开的那一页现在画在上面。返回时本来就该是这个顺序：你正离开的那一页才是你应该
看着它滑走的那一张。

页面状态在转场之间会保留，滚动位置和展开状态不会丢失。

---


## v1.19.153 · build231

### Page transitions rebuilt to match standard implementations / 页面转场按标准做法重写

**English**

Two structural mistakes made the transitions look wrong even after the previous
round. First, the incoming page only travelled a quarter of the screen, so it
was already three-quarters visible on the first frame and the two pages smeared
together instead of pushing cleanly. It now starts a full screen away, which is
what Navigation Compose and Decompose both do.

Second, the stacking order was wrong for going back: the incoming page was
drawn on top of the outgoing one, so the previous page appeared to drop out
from underneath. The outgoing page is now on top, which is the page you should
see sliding away.

Fading is gone from both directions. Fading was also silently leaking the
lyrics page through — at the midpoint each layer was about half transparent,
so only 75% of the screen was actually covered and the page underneath showed
in the remaining 25%. Going back had this fixed last round; going forward had
the same flaw and is now fixed too.

**中文**

上一轮之后转场仍然不对劲，是因为两个结构性错误。第一，进入的页只走四分之一
屏宽，所以第一帧它已经有四分之三露在屏幕上，两页糊在一起而不是干净地推拉。
现在它从整屏之外开始——Navigation Compose 和 Decompose 都是这么做的。

第二，返回时的层叠顺序反了：进入的页画在离开的页上面，所以上一页看起来是从
底下掉出来的。现在离开的页在上——那才是你应该看着它滑走的那一张。

两个方向都去掉了淡入淡出。淡入淡出其实一直在悄悄漏出歌词页——到中点时两层
各剩一半不透明，屏幕实际只被遮住 75%，剩下 25% 就把下面那一页透了出来。
上一轮修了返回方向，前进方向有同样的毛病，这次一并修掉。

---


## v1.19.152 · build230

### Back navigation no longer shows the lyrics page / 返回时不再先闪出歌词页

**English**

Going back from a settings subpage used to look like it dropped to the lyrics
page first and then jumped up a level. The cause was transparency, not
position: both pages faded at the same time, so at the midpoint each was about
half transparent and the lyrics page sitting underneath showed through.

Both layers now stay fully opaque and only move — the leaving page slides a
full screen to the right, the arriving page slides in from the left. Since
nothing fades, the lyrics page cannot appear at any point during the transition.

Springs are also gone from page transitions. They are now a fixed 300 ms with a
deceleration curve, so the two layers travel on one shared timeline and arrive
together regardless of how far each has to go.

**中文**

从设置子页返回时，过去看起来像先掉回歌词页、再跳上一层。原因在透明度而不是
位置：两页同时淡入淡出，到中点时各自只剩一半不透明，压在下面的歌词页就透了出来。

现在两层都保持完全不透明、只做位移——离开的页整屏右移，进入的页从左侧滑入。
因为完全不淡，歌词页在转场的任何时刻都不可能露出来。

页面转场也不再使用弹簧，改成固定 300ms 的减速曲线。两层共用一条时间轴，
无论各自要走多远，都在同一刻到位。

---


## v1.19.151 · build229

### Predictive back: interruptible, edge swipes pass the lock / 预测性返回：可打断、边缘滑动穿透交互锁

**English**

You can now grab the back gesture again while the page is still sliding away.
Before, the whole closing animation locked the screen, so a second swipe did
nothing until it finished.

The lock still blocks taps during that window, because that is exactly how the
wrong page used to get opened — tapping the corner buttons mid-transition used
to hit the page underneath. Edge swipes are let through; taps are not. A finger
that starts at the screen edge is by definition starting a back gesture, not
pressing a button, so allowing it cannot bring that bug back.

**中文**

页面还在滑走的过程中，现在可以再次抓住返回手势继续拖。之前整段收起动画会把
屏幕锁住，第二次滑动要等它结束才有反应。

这段时间里点击仍然被拦住，因为那正是过去「点错页」的成因——转场中途点右下角
按钮会点到下面那一页。边缘滑动放行，点击不放行。手指从屏幕边缘起手，按定义
是在开始返回手势而不是在按按钮，所以放行它不会让那个 bug 回来。


### Threshold haptic / 跨过阈值时轻震

**English**

There is now a single short vibration the moment a back swipe passes the point
where releasing will go back. It fires once per crossing — not continuously —
so resting a finger near that point does not make the phone buzz.

This follows the same "tap haptics" switch in Settings, which is off by default.
If you never turned that on, nothing changes for you here.

**中文**

返回手势划过「松手即返回」的那个临界点时，现在会有一次很轻的震动。
每次跨越只震一下、不是持续震动——所以手指停在临界点附近不会让手机一直嗡嗡。

它跟随设置里那个「点击触觉反馈」开关，默认关闭。你若从没打开过，这里不会有任何变化。
---


## v1.19.150 · build228

### Predictive back: flick detection / 预测性返回：快速甩动判定

**English**

A quick flick now counts as a back gesture even if the page has not travelled
far. Previously only the distance mattered, so a fast flick released early was
treated as "not far enough" and the page sprang back — the gesture felt sticky
no matter how you performed it. A flick in the opposite direction now cancels
even when the distance alone would have committed.

Releasing with the three-button navigation bar or a hardware back key still
goes straight back without the swipe animation.

**中文**

快速甩动现在即使页面还没走多远，也算一次返回。之前只看距离，所以提前松手的
快甩会被判成「不够远」并把页面弹回去——无论怎么操作都觉得手势发涩。
反方向甩动则即使距离已够也会取消。

用三键导航返回键或硬件返回键松手时，仍然直接返回、不播滑动动画。

---


## v1.19.149 · build227

### Predictive back: real finger tracking, parallax and rounded corners / 预测性返回：真正跟手、底层视差与圆角

**English**

The back gesture now follows your finger instead of jumping. Three separate
faults made it feel dead: the position was reset to zero the moment you let go
(so the page snapped back before sliding away), the finger-tracking used a
different travel ratio than the closing animation, and the raw gesture progress
was fed straight into the animation without the deceleration curve Android
asks for — which is why the first stretch of a swipe barely moved anything.

All three are fixed. Releasing mid-swipe now continues from wherever the page
already is. The page edge also grows rounded corners and a shadow as it leaves,
and the lyrics page underneath slides in from the side instead of sitting
still, so there are two layers moving rather than one.

Returning with the three-button navigation bar or a hardware back key
deliberately does not play the swipe animation — there is no finger to follow,
and faking one looks wrong.

**中文**

返回手势现在真正跟随手指，不再先弹回再滑走。之前有三处独立的缺陷：松手瞬间
把进度清零（于是页面先回到起点再往外滑）、跟手与收起动画用了不同的位移比例、
以及把系统给的原始进度直接喂给动画而没过 Android 要求的减速曲线——最后这条
正是「刚滑的时候几乎不动」的原因。

三处都已修好。滑到一半松手会从页面当前的位置继续。页面离开时边缘会长出圆角
和投影，底下的歌词页同时从侧面滑入而不是静止不动，因此是两层在动而不是一层。

用三键导航的返回键或硬件返回键时，故意不播放滑动动画——没有手指可跟，
硬造一个反而怪。

---


## v1.19.148 · build226

### Interaction polish: transition without bounce, tap haptics, back-stack fix / 交互打磨：转场去回弹、点击触觉、返回层级修复

**English**

Transition. Page transitions no longer bounce. The springs used for navigation
were under-damped (0.8 / 0.75 ratio), which made the whole page overshoot its
landing position by 2–4% and spring back. Navigation now uses a critically
damped spring (ratio 1.0), so the motion settles without ever crossing the
target. Opacity also got its own spring — fading is an "effects" motion and
must never overshoot. The displacement was reworked to match iOS: the incoming
page slides in a full screen width while the outgoing page steps back only 30%
and fades, instead of both pages travelling at different speeds for the same
duration. Total duration drops from roughly 436 ms (700 ms on the Miuix style)
to about 344 ms, so the UI also becomes tappable sooner after going back.

Tap haptics (new, off by default). A light vibration on four discrete actions:
toggling a switch, picking an option, crossing a slider notch, and tapping the
overlay toolbar. Sliders only buzz when the value crosses a notch — buzzing on
every callback would make a single drag rattle continuously and tell you
nothing. Turn it on in Settings → Appearance → Display & interaction → System
interaction. This is unrelated to Labs → Music haptics, which follows the music.

Back navigation fix. Returning from a detail page that was opened via Display &
interaction landed on Appearance one level too high. It now returns to the page
you actually came from. All other paths behave exactly as before.

**中文**

转场。页面切换不再回弹。原先导航用的弹簧阻尼偏低（0.8 / 0.75），整页落点
会过冲 2~4% 再弹回。现在改用临界阻尼（1.0），位移单调收敛、不越过目标。
透明度也换成了它自己的弹簧——淡入淡出属于「效果」类动效，本就不该过冲。
位移比例同时改成 iOS 的做法：新页整屏滑入，旧页只后退 30% 并淡出，不再是
两页速度差 4 倍却用同样时长。总时长从约 436ms（Miuix 风格 700ms）降到约
344ms，返回后也能更早点击。

点击触觉（新增，默认关闭）。四类离散操作给一次轻震：切开关、选选项、
滑条跨档、点悬浮窗工具栏。滑条只在跨过档位时震——每次回调都震会让一次拖动
从头麻到尾，且完全无法判断移动了几档。开关在 设置 → 外观 → 显示与交互 →
系统交互。与「实验室 → 音乐触感」无关，那套是跟随音乐节奏的。

返回层级修复。从「显示与交互」进入的详细页，返回时会错误地跳到「外观」
（跳过一层）。现在回到实际来源页。其余路径行为完全不变。

---


## v1.19.147 · build225

### Fixes: missing import for Surface / Surface 少了 import

**English**

Build fix. `DebugScreen` gained two `Surface` calls without the import.

**中文**

构建修复。`DebugScreen` 新增了两处 `Surface` 调用但没有引入对应 import。

---

## v1.19.146 · build224

### 🌓 Text you could not read at night, and four lists that forgot traditional Chinese / 夜间看不清的字，和四张忘了繁体中文的表

**English**

Two separate problems.

**The unreadable headings.** The diagnostics card drew a `surfaceVariant` background with
`background()` and left the text colour alone. `background()` paints a colour and changes nothing
else — the text kept the theme's default foreground, so in dark mode light text sat on a lightish
translucent panel. The card uses `Surface` now, which sets a background and its matching content
colour together. The translucency is gone as well: at 50% alpha the final colour depends on whatever
is underneath, which is exactly how it ends up looking different in ordinary dark mode and in OLED
black. Two fixed themes need a fixed colour.

The copyright line in About was at 45% opacity on an already-secondary colour — technically present,
practically invisible. It is 75% now.

**The missing traditional Chinese.** `tr(zh, en, zhTw)` accepts the last two as optional and falls
back to the simplified string when they are absent. That made a class of gap invisible to
`check_i18n.py`: it verifies that a string is wrapped in `tr()`, not that all three arguments were
supplied. Three enums and the open-source list were passing two arguments, so traditional Chinese
users saw simplified text in the precision mode picker, the player theme picker, the UI style picker,
and all 22 licence descriptions.

A script now counts the arguments on every `tr()` call in the tree; the count is zero missing.

**中文**

两个独立的问题。

**读不清的标题。** 诊断卡片用 `background()` 画了一块 `surfaceVariant` 底色，却没有动文字颜色。
`background()` 只画颜色，别的什么都不改 —— 文字仍是主题默认前景，于是深色模式下浅色字落在了
一块偏亮的半透明面板上。现在改用 `Surface`，它会把背景和配套的内容色一起设定。
半透明也去掉了：50% 透明度时最终颜色取决于下面垫的是什么，这正是在普通夜间和 OLED 纯黑下
看起来不一样的原因。两套固定主题就该配固定颜色。

关于页的版权行原本是 45% 透明度叠在已经是次要色的前景上 —— 技术上存在，实际上看不见。
现在是 75%。

**缺失的繁体中文。** `tr(zh, en, zhTw)` 的后两个参数是可选的，缺省时回退到简体字符串。
这让 `check_i18n.py` 看不见一类缺口：它验证字符串有没有被 `tr()` 包住，而不是三个参数有没有给全。
三个枚举和开源许可表都只给了两个参数，于是繁体用户在精度档位、歌词页主题、界面风格三个选择器
以及全部 22 条许可说明里看到的都是简体。

现在有一个脚本统计每次 `tr()` 调用的实参个数；缺失数为零。

---

## v1.19.145 · build223

### 📋 The regression pass, written down / 把这次回归写下来

**English**

Documentation only, plus one version bump so the report and the build agree.

Covers what was verified and how: static checks across 115 files, version consistency, i18n coverage,
byte inspection of all 22 touched files, and 454 JVM plus 49 instrumentation tests.

It also records the three real defects this round turned up — an `Instrumental` check that never
matched because of case, a diagnostic switch that did not prevent the work it was meant to skip, and
a frame-gap value that contradicted its own trigger — with the reasoning for each.

And it records what is *not* settled. The last-syllable overrun is real, measured at 10.7% of lines
and traced to upstream data holding a 0.3s tail; it was deliberately left alone. The abnormal-frame
severity is still unknown, because the field that would tell us was only just added and never read
back from a device.

**中文**

仅文档，外加一次版本号推进，好让报告与构建对得上。

内容涵盖验证了什么、怎么验证的：115 个文件的静态检查、版本一致性、i18n 覆盖、
全部 22 个改动文件的字节体检，以及 454 项 JVM 测试与 49 项 instrumentation 测试。

也记录了这轮查出的三个真实缺陷 —— 一个因为大小写而从未匹配上的 `Instrumental` 判断、
一个没有真的省下它本该省下的工作的诊断开关、一个与自身触发条件相矛盾的帧间隔值 ——
以及每一个的判断依据。

同样记录了**还没有结论**的部分。末字压过下一行是真的，量到占 10.7% 的行，追到上游数据里
0.3 秒的尾巴；这一项被有意搁置。异常帧的严重程度仍然未知，因为那个能说明问题的字段刚加上，
还没有从设备上读回来过。

---

## v1.19.144 · build222

### 🧪 A test that could silently stop testing the right thing / 一个可能悄悄失去意义的测试

**English**

The lag-compensation test simulates the production algorithm rather than calling it — `smooth()` is
private and reads the system clock, so it cannot run outside Android. Simulation has a cost: change
`SMOOTH_FACTOR` in the implementation and the test keeps computing with the old value and stays
green, while no longer verifying the code that ships.

Those four constants are `internal` now instead of `private`, and the test references them directly.
Reflection would not have worked — `const` values are inlined at the call site, so the field can be
absent when read reflectively. A compile-time reference fails the build if the constant is renamed,
and fails the test if its value changes.

It cannot catch someone changing both sides and getting the pairing wrong. It does catch the common
case: production changed, test forgotten.

**中文**

滞后补偿测试是**模拟**生产算法，而不是调用它 —— `smooth()` 是 private 且读系统时钟，
在 Android 之外跑不起来。模拟有代价：把实现里的 `SMOOTH_FACTOR` 改掉，
测试仍按旧值计算、仍然是绿的，但它验证的已经不再是将要发布的代码。

那四个常量现在是 `internal` 而不是 `private`，测试直接引用它们。
用反射不行 —— `const` 会在调用点内联，反射读字段时可能根本不存在。
编译期的引用在常量被改名时构建失败，在值变化时测试失败。

它挡不住"两边都改了、但配对改错了"。它能挡住常见的那种：生产改了，测试忘了。

---

## v1.19.143 · build221

### Fixes: the diagnostic switch did not prevent the work / 那个开关没有真的省下开销

**English**

Regression pass. Two places built their log strings before checking whether logging was on.

`KaraokeTimelineRecorder.add` returns immediately when recording is off, but its callers assemble the
`detail` parameter first — so the string was concatenated and a `take(12)` allocation made on every
line change, then thrown away. Line changes happen every few seconds, so this was not large, but it
was pure waste for users who never turn the recorder on.

The bigger one: the recorder and the diagnostics panel are two separate switches. With the panel on
and the recorder off, the per-line settlement still ran — computing the fill percentage, formatting
the detail, then dropping it inside `add`.

One thing had to be kept running while the recorder is off: the line baseline. Tying the whole
update to the switch would leave the stored index stale, and the next time recording was enabled the
first sample would settle a line from ten minutes ago as if it had just been replaced.

**中文**

回归复查。有两处在检查开关之前就把日志字符串拼好了。

`KaraokeTimelineRecorder.add` 在记录关闭时会立即返回，但调用方是**先**把 `detail` 参数算出来的
—— 于是每次换行都做了一次字符串拼接和 `take(12)` 分配，然后丢掉。换行几秒一次，量不大，
但对从不打开记录的用户是纯浪费。

更大的那处：记录器和诊断面板是**两个独立开关**。面板开着而记录关着时，逐行结算仍然完整执行 ——
算填充比例、格式化 detail，然后在 `add` 里丢掉。

有一件事在记录关闭时必须继续跑：行基线。把整个更新都挂在开关上会让存着的下标停在旧值，
下次打开记录时，第一个采样就会把十分钟前那一行当成刚被替换掉来结算。

---

## v1.19.142 · build220

### Fixes: the test picked two patterns that were identical at the sample points / 测试挑的两个图案在采样点上其实一模一样

**English**

Test fix, no product change.

The "different images produce different fingerprints" case compared a checkerboard against a
coarser checkerboard. Both turned out to have identical values at all 36 sample points — the sample
positions are fixed at 45, 91, 137, 182, 228, 274, and those two periodic patterns happen to agree
at exactly those coordinates. So the assertion failed with the implementation being entirely correct.

The pair is now a left/right split against a top/bottom split, whose values at the sample points do
differ, plus a separate case for an inverted image. That is a case worth having: two covers from the
same album often differ only slightly.

**中文**

测试修复，产品行为不变。

"不同图应算出不同指纹"那条拿棋盘格和更粗的棋盘格对比。两者在全部 36 个采样点上取值竟然完全相同
—— 采样位置固定在 45、91、137、182、228、274，而这两个周期图案恰好在这些坐标上一致。
于是断言失败，而实现其实完全正确。

现在换成一个左右分界图案对一个上下分界图案（它们在采样点上确实不同），另外单列一条"整体反色"的用例。
后者值得有：同一张专辑的两首曲子，封面常常只差一点。

---

## v1.19.141 · build219

### 🧱 Cover fingerprint and transport bits, now testable / 封面指纹与传输能力位，现在能测了

**English**

Refactor only.

The cover fingerprint decides whether the artwork changed. It samples 36 pixels on a 6×6 grid and
hashes them — it does not try to guess what the image *is*, which is the lesson from an earlier
build where "low saturation means placeholder art" killed real vinyl covers.

The sampling coordinate is `(x+1) × width / 7`. Divide by 6 instead and the last point lands exactly
at `width`, one past the end, which throws inside the render path. That is now covered for sizes
from 1 to 4096, along with a single-pixel change being enough to change the fingerprint and a failed
read returning zero rather than throwing.

Transport capability checks are a bitmask test. The implementation used `it and action != 0L` and
relied on the reader knowing that `and` binds tighter than `!=`; it has explicit parentheses now.
The distinction between "no capabilities reported" (null) and "reported, and it can do nothing" (0)
is covered too — one should grey the buttons out, the other can hide the row.

**中文**

仅重构。

封面指纹决定封面有没有换。它在 6×6 网格上采 36 个像素做哈希 —— 不去猜这张图**是什么**，
这是早前一个版本的教训：当时用"低饱和度=占位图"来识别，结果把真实黑胶封面误杀了。

采样坐标是 `(x+1) × 宽 / 7`。如果除以 6，最后一个点正好落在 `宽`，越界一格，
会在渲染路径里抛异常。现在对 1 到 4096 的尺寸都覆盖了这一点，
另外还覆盖了"单个像素变化就足以改变指纹"，以及读取失败时返回零而不是抛异常。

传输能力检查是位掩码判断。原实现写的是 `it and action != 0L`，依赖读者记得 `and` 的优先级高于
`!=`；现在加了显式括号。也覆盖了"没有上报能力"（null）与"上报了但什么都不会"（0）的区别 ——
前者该把按钮置灰，后者可以直接隐藏整行。

---

## v1.19.140 · build218

### Fixes: "Instrumental" was never recognised / 「Instrumental」从来没被认出来

**English**

A real defect, found by the tests written in the previous build.

The placeholder check looked for the lowercase string `instrumental`. The sources write
`Instrumental`, `INSTRUMENTAL`, `Instrumental Music` — none of which match. So an instrumental track
presented as one line of text was treated as real lyrics and cached for thirty days.

The Chinese markers were fine, because Chinese has no case. Only the English one had been silently
failing, which is why it went unnoticed: the common case worked.

Matching is case-insensitive now, and the test covers the variants that actually occur.

**中文**

一个真实缺陷，由上一版写的测试发现。

占位判定查找的是小写字符串 `instrumental`。而各源写的是 `Instrumental`、`INSTRUMENTAL`、
`Instrumental Music` —— 一个都不匹配。于是「纯音乐」类歌词以一行文本的形式出现时，
被当成真歌词缓存了三十天。

中文标记一直正常，因为中文没有大小写。只有英文这条在无声地失效，
这也正是它一直没被发现的原因：常见情况是对的。

现在改为忽略大小写，测试覆盖了实际出现的各种写法。

---

## v1.19.139 · build217

### Fixes: a missing import for an extension function / 扩展函数漏了 import

**English**

Build fix. `isPlainTextFallback` is an extension on `Lyric` declared in the data package, so moving
the caller into `LyricQuality` left it unresolved. It is imported now.

**中文**

构建修复。`isPlainTextFallback` 是声明在 data 包里的 `Lyric` 扩展函数，把调用方搬到
`LyricQuality` 之后就找不到了。已补 import。

---

## v1.19.138 · build216

### 🧱 Two pieces of logic moved somewhere they can be tested / 两段逻辑搬到了能被测试的地方

**English**

Refactor only. Behaviour is unchanged, and one test proves it.

The position extrapolation decides where playback actually is, and every downstream layer — the wipe,
the line switch, the progress bar — is built on that number. A 300ms error there would look exactly
like a broken parser and would affect every lyric source at once. It had never been tested, because it
read the system clock directly and could not run outside Android.

The clock is a parameter now, so the boundaries are covered: paused must not extrapolate, a missing
update time must not either, a negative reported position becomes zero, and a clock that appears to
run backwards does not move the position backwards. One test replays 240 input combinations against
the old implementation to show the values are identical.

The lyric-quality checks decide what gets written to the 30-day cache. Getting one wrong is not a
one-off: a placeholder stored as real lyrics shows "no lyrics" for a month, and a network failure
stored as "this song has none" blocks retries for three days. Users cannot recover from either by
themselves, because nothing suggests the cache is at fault. Those are pure functions now, with the
three categories kept apart — placeholder, text-only fallback, and usable lyrics.

**中文**

仅重构。行为未变，而且有一个测试证明这一点。

位置外推决定播放实际到了哪里，而下游每一层 —— 羽化、行切换、进度条 —— 都建立在这个数字上。
那里差 300 毫秒，看起来会和解析器坏掉一模一样，而且会同时影响所有歌词源。
它此前从未被测试过，因为它直接读系统时钟，在 Android 之外跑不起来。

现在时钟是参数，边界都覆盖了：暂停不得外推、缺少上报时刻不得外推、上报位置为负归零、
时钟看起来倒退时位置不倒退。有一个测试把 240 组输入对着旧实现回放，证明取值完全相同。

歌词质量判定决定什么会被写进 30 天缓存。判错一次不是一次性的：占位歌词被当成真歌词存下，
这首歌就会显示一个月"暂无歌词"；网络失败被当成"确实没有"，就会阻断重试三天。
两种情况用户都无法自行恢复，因为没有任何迹象指向缓存。这些现在是纯函数，
三类被分得很清楚 —— 占位、纯文本降级、可用歌词。

---

## v1.19.137 · build215

### Fixes: two clocks were being subtracted from each other / 两个时钟被互相减了

**English**

The frame accounting mixed two time sources. The baseline was seeded from `System.nanoTime()` while
each frame's timestamp came from the compositor's own clock. Those two count from different origins,
so the very first frame could produce a negative delta.

A negative delta fails the "0 to 400ms" test and falls into the abnormal branch — but it also fails
`delta > worst`, so the recorded gap stayed at zero. That is where the self-contradictory
`worst frame gap=0ms` entries came from. They were never dropped frames; they were a mismatch
between two clocks.

The baseline now starts unset, and the first frame simply establishes it without producing an
increment. Resuming from pause does the same. A simulated run of the old form produces one phantom
abnormal frame and the new one produces none, with both advancing the value by the same 144ms.

This does not change what the clock computes; it removes a false alarm from the report.

**中文**

帧记账混用了两个时间源。基准值取自 `System.nanoTime()`，而每帧的时间戳来自合成器自己的时钟。
两者从不同的原点开始计数，于是第一帧可能算出负的差值。

负差值不满足"0 到 400ms"的判断，落进异常分支 —— 但它同时也不满足 `delta > worst`，
所以记录的间隔停在零。那些自相矛盾的 `worst frame gap=0ms` 就是这么来的。
它们从来不是掉帧，是两个时钟对不上。

基准现在从"未设置"开始，第一帧只负责建立它、不产生增量。暂停恢复也一样。
用旧写法模拟会得到一个幽灵异常帧，新写法一个都没有，而两者推进的数值同样是 144ms。

这不改变时钟算什么，只是从报告里去掉了一个假警报。

---

## v1.19.136 · build214

### Fixes: a value computed in the wrong scope / 一个在错误作用域里算的值

**English**

Build fix. The fill percentage was declared inside the string builder that formatted it, then read
again outside for the incomplete-word test. It is computed before the string now, since both
readers need it.

**中文**

构建修复。填充比例被声明在格式化它的字符串构造器内部，之后又被外层的"未完成"判断读取。
现在它在字符串之前算好，因为两个读者都要用。

---

## v1.19.135 · build213

### Fixes: the fill percentage was always zero / 那个填充百分比永远是 0

**English**

Diagnostics only, and the bug was in the measurement.

The last word's fill was computed from the clock's *current* value each frame and then kept as a
minimum. At the start of a line the clock is nowhere near the last word, so the first sample is
zero — and once zero is the minimum, no later frame can raise it. Every line reported 0%.

It is computed once now, at settlement, from the furthest the clock reached during that line. With
the corrected maths the same three lines read 98%, 89% and 92% instead of 0%, 0%, 0%.

That correction also changes the conclusion. Of the three lines flagged as incomplete, one was at
98% — it had essentially finished, and only the broken formula made it look otherwise.

**中文**

仅诊断，而且错的是测量本身。

末字的填充比例原先每帧用时钟的**当前**值算，然后取最小值。一行刚开始时时钟离末字还很远，
第一次采样就是零 —— 而零一旦成为最小值，之后任何一帧都抬不上去。于是每一行都报 0%。

现在只在结算时算一次，用这一行存续期间时钟推进到的最远处。公式改对之后，
同样那三行读出来是 98%、89%、92%，而不是 0%、0%、0%。

这个修正也改变了结论。三行被标记为"不完整"的记录里，有一行其实是 98% ——
它基本画完了，只是被坏掉的公式显得像没画完。

---

## v1.19.134 · build212

### 📋 Four tracks of real data: what they show and what they do not / 四首歌的真实数据：说明了什么，没说明什么

**English**

Documentation only.

Across four tracks and 28 settled lines, three were overrun — and all three came from the same
song, at 291, 295 and 300 milliseconds. The other three tracks produced none. So the problem is
real but not systemic: it belongs to particular lines in particular songs.

What causes those three: the last syllable genuinely runs about 0.3s past the start of the next
line. The overlap is in the upstream data, not introduced by parsing — the line's declared end and
the last word's end agree to within 0–9ms in every track sampled, so nothing was lost on the way in.

The clock is behaving. Every resync beyond the 80ms threshold measured 81–100ms, meaning it was
corrected the moment it drifted past the threshold and never got further. One −541ms appears at
0.28s into a track and never again — a start-up transient.

Two gaps of ten and seventeen seconds, which look alarming as negative numbers, are instrumental
breaks; nothing is missing there.

What this data cannot say: whether the wipe actually failed to finish on those three lines. Data
overlap and an unfinished animation look identical on screen and only the second is what you see.
That measurement exists in the current build and needs one more capture.

**中文**

仅文档。

四首歌、28 个结算行，其中三行发生超出 —— 且三行全部来自同一首歌，值分别是 291、295、300 毫秒。
其余三首一次都没有。所以这个问题是真实的，但不是系统性的：它属于特定歌曲里的特定行。

那三行的成因：末字确实拖过下一行起点约 0.3 秒。重叠在**上游数据**里，不是解析引入的 ——
所有采样过的歌里，行声明结束与末字结束都吻合到 0~9 毫秒，说明数据进来时什么都没丢。

时钟的表现是正常的。所有超过 80ms 阈值的重同步实测都在 81~100ms —— 说明它一漂过阈值就被纠正，
从未漂得更远。有一次 −541ms 出现在歌曲第 0.28 秒，之后再没出现，那是启动瞬态。

两处十秒和十七秒的空档，作为负数看着吓人，其实是间奏，那里没有缺失。

这份数据**回答不了**的：那三行上羽化到底有没有走完。数据重叠与动画没走完在屏幕上看起来一样，
而你看到的是后者。那个测量在当前版本里已经有了，还需要再采一次。

---

## v1.19.133 · build211

### Fixes: a test passed an Int where a Long was needed / 一个测试把 Int 传给了 Long 参数

**English**

Build-only. No behaviour change beyond v1.19.132.

**中文**

仅构建修复。行为与 v1.19.132 相同。

---

## v1.19.132 · build210

### 🔬 Most of the log was missing, and it was the plain lines / 日志缺了一大半，缺的正是整行歌词

**English**

Diagnostics only.

A 196-second song produced five line records. That is not a bug in the logging — it is the blind
spot. The clock only runs on a line that has word-level lyrics; on a plain line it returns a
constant without entering its loop at all. So every plain line passed through unrecorded, and if
"the last syllable doesn't finish" happens on one of *those* lines, nothing would ever have shown it.

Plain-line transitions are now recorded from the index loop instead, which every line change
passes through whether the clock is running or not.

They get their own cap. A song can have a hundred plain lines, and sharing the total budget would
push the word-level entries — the ones with the actual answers — out of the window. Plain lines
are capped at sixty and, when that fills, they drop their own oldest entry rather than the oldest
entry overall.

**中文**

仅诊断。

一首 196 秒的歌只产生了五条行记录。这不是记录器的 bug，而是它的盲区。时钟只在有逐字的行上运行；
整行歌词上它直接返回常量，根本不进循环。于是每一行整行歌词都无声地过去了 ——
而如果"末字没显示完"恰好发生在**那些**行上，就什么也不会出现。

现在整行歌词的切换改从索引循环里记录，每一次行切换都会经过那里，无论时钟是否在跑。

它们有自己的配额。一首歌可能有一百行整行歌词，若与总量共用预算，会把真正有答案的逐字记录挤出窗口。
整行歌词限六十条，满了之后丢**自己的**最旧一条，而不是丢全局最旧那条。

---

## v1.19.131 · build209

### 🔬 It now measures whether the wipe actually finished / 现在能测出羽化到底走完没有

**English**

Diagnostics only. The timeline is untouched.

The recorded log has so far described the lyrics data — where the last word ends versus where the
next line starts. But the thing you actually see is the wipe, and that is drawn from the clock. Two
different failures look identical on screen: the data may say the last syllable overlaps the next
line, or the clock may simply never reach the end of it. Until now only the first was measurable.

Each line's settlement now also carries the furthest the clock got, the last word's fill percentage
at its worst, and the range of the clock-to-position difference across the line. A separate entry is
written whenever a line is replaced with its last word under 90% filled — that is the "it cut away
half-lit" case, and it can happen with perfectly clean timestamp data.

Abnormal frames now report how long the gap actually was. "A frame was skipped" covers both a 410ms
hiccup and a five-second freeze, and those are not remotely the same problem.

Logs can also be saved to a file, since copy-paste is lossy at this length.

**中文**

仅诊断。时间轴未改动。

此前记录的日志描述的是歌词**数据** —— 末字在哪结束、下一行在哪开始。但你看到的其实是羽化，
而羽化是按时钟画的。两种不同的故障在屏幕上长得一模一样：可能是数据说末字压住了下一行，
也可能是时钟压根没走到末字结束。此前只能测出第一种。

现在每行的结算还会带上：时钟推进到的最远位置、末字最差时的填充百分比、
以及整行内"时钟与位置之差"的范围。当一行被替换时末字填充不足 90%，会额外记一条 ——
那正是"亮了一半就被切走"的情形，而它完全可能发生在时间戳数据毫无问题的歌上。

异常帧现在会报告实际间隔有多长。"跳过了一帧"既可能是 410ms 的抖动，也可能是五秒的冻结，
这两者完全不是同一个问题。

日志也可以存成文件了 —— 这个长度下复制粘贴会丢字符。

---

## v1.19.130 · build208

### 🔬 It records the whole song, so you don't have to catch the moment / 它替你记整首歌，不用守那一瞬间

**English**

Diagnostics only. Nothing in the timeline changed.

Asking you to hit "copy" at the instant a line cuts off was never going to work — the cut is
visible only as the line leaving, and by the time it registers, it is gone. The recording is
inverted now: it runs while you listen, and you copy afterwards.

It logs one entry per line as that line ends — index, start, declared duration, last word, its end,
where the next line starts, and the overrun. Plus abnormal events as they happen: clock jumps,
discarded frames, and a position value going stale (once when it starts, not every frame).

Per-frame logging would be about 14,000 rows for a four-minute song, almost all of them saying
"fine". Sixty to a hundred rows can be pasted straight into a report and actually read. The list is
capped, dropping the oldest — when you are ten minutes in, the interesting part is the last few
minutes, not the opening.

Every line gets settled with the **worst** overrun seen during its life, not the value at the
instant it was replaced, because by then the data belongs to the next line.

**中文**

仅诊断。时间轴未改动。

让你在行被切掉的那一瞬间点"复制"本来就不可行 —— 那个切换只在"行消失"时才可见，
等你反应过来，它已经过去了。现在反过来：你听的时候它自己记，事后你再复制。

每行结束时记一条 —— 下标、起点、声明时长、末字、末字结束、下一行起点、超出量。
另外异常事件随时记：时钟跳变、被丢弃的帧、位置值变陈旧（进入状态时记一次，不是每帧）。

逐帧记的话四分钟就是一万四千行，其中几乎全是"正常"。六十到一百行可以直接粘进报告并被人读完。
列表有上限，超出丢最旧的 —— 播到十分钟时，有价值的是最近几分钟，不是开头。

每一行用**存续期间见过的最差**超出量结算，而不是被替换那一刻的值 —— 因为那时数据已经属于下一行了。

---

## v1.19.129 · build207

### Fixes: a test that would not compile / 一个编译不过的测试

**English**

Build-only. No product behaviour changes beyond v1.19.128.

The compensation test mixed `Long` and `Double` arithmetic through a nullable local, and Kotlin
could not resolve the overloads. Rewritten with explicit types on every intermediate value. The
first frame is also explicitly started from `null` now, so it takes the passthrough path the
production code takes.

**中文**

仅构建修复。产品行为与 v1.19.128 相同。

补偿测试通过一个可空局部变量混用了 `Long` 与 `Double` 运算，Kotlin 无法解析重载。
改成每个中间值都显式标注类型。首帧也显式从 `null` 起步了，这样它走的是生产代码同样的直通路径。

---

## v1.19.128 · build206

### 🔧 The overlay forgot where you put it, and two switches for the lag / 悬浮窗忘了你放在哪；两个滞后开关

**English**

Two things. The overlay position was never saved while dragging, and the smoothing lag now has two
opt-in fixes.

**The overlay reset to the top.** `overlayY` was written to settings in exactly one place — when the
window was hidden. Dragging only changed the window's live position, in memory. So: drag it to the
middle, lock it, let Android reclaim the process in the background, reopen — `show()` is called with
the value from the last time the window was hidden, or with the default of 120px if that never
happened. 120px is near the top. That is the bug you saw.

Position is now persisted as you drag, throttled to one write per 8px so a drag does not fire the
settings flow on every frame.

**Two switches for the lag**, under Time precision.

Turning smoothing off removes the lag outright — it is the only one of the two without a transient
side effect. Compensating keeps the jitter filtering and shifts ahead by a measured amount, at the
cost of running slightly ahead for about a third of a second after a seek.

**The compensation is measured, not fixed.** Theory says `pollMs × (1-α)/α`, which is 93ms at 50ms
and 371ms at 200ms — a single constant would be wrong in two of the three modes. The clock measures
`raw − smoothed` as it runs and averages it, so the amount follows the actual behaviour of that
track. It is reset on every track change, on pause, and when either switch is touched, so no track
inherits another's measurement.

Both switches off keeps the previous behaviour exactly. Both on: switching smoothing off wins,
because with no filter there is nothing to compensate.

**中文**

两件事。拖动时悬浮窗位置从未被保存；平滑滞后现在有两个可选修正。

**悬浮窗跳回上方。** `overlayY` 只在一个地方写入设置 —— 窗口被隐藏时。拖动只改变窗口在内存里的
实时位置。于是：拖到屏幕中部、锁定、让 Android 在后台回收进程、重新打开 ——
`show()` 拿到的是上次隐藏时的值，若从未隐藏过则是默认的 120px。而 120px 靠近顶部。
这就是你看到的问题。

现在拖动过程中就会保存，并按每 8px 节流一次，避免拖动时每帧都触发一遍设置流。

**两个滞后开关**，放在「时间精度」下。

关掉平滑直接消除滞后 —— 两者之中只有它没有过渡期副作用。补偿则保留抖动过滤，按实测的滞后量
前移，代价是快进/快退之后约三分之一秒内会略微超前。

**补偿量是测出来的，不是固定的。** 理论值是 `pollMs × (1-α)/α`，50ms 档 93ms、
200ms 档 371ms —— 写死一个常量在三个档位里会错两个。时钟在运行中测量 `raw − smoothed`
并取平均，所以补偿量跟随那一首歌的实际表现。换歌、暂停、以及拨动任一开关时都会清零重测，
不会让一首歌继承另一首的测量值。

两个开关都关就是原来的行为。两个都开时「关闭平滑」优先 —— 没有滤波就没有需要补的东西。

---

## v1.19.127 · build205

### Fixes: the sanity check could never fire / 那个合理性检查永远不会触发

**English**

Diagnostics only.

The line-duration sanity check compared the line's declared end against the current playback
position plus ten minutes. The bad value it was written for is under four minutes, so the check
never fired — and worse, it made "is this data wrong" depend on where the song happens to be
playing, so the same broken line would become suspicious four minutes in and not before.

It now looks at the duration alone: a single line lasting over a minute is not a real line. Sixty
seconds is generous — the longest line in the captured data was nine.

Five real lines from the four captures are regression cases now, so tightening the threshold later
cannot quietly start flagging normal lyrics.

**中文**

仅诊断。

行时长合理性检查原本是把「行声明结束」与「当前播放位置 + 十分钟」比较。它要抓的那个坏值不到四分钟，
所以永远不触发；更糟的是，它让「这份数据是不是错的」取决于歌曲正好播到了哪里 ——
同一行坏数据会在播到四分钟时突然变得可疑，之前则不会。

现在只看时长本身：一行超过一分钟就不是一行。六十秒已经相当宽松 ——
采集到的数据里最长的一行是九秒。

四次采样里的五行真实歌词现在是回归用例，这样将来收紧阈值不会悄悄开始误标正常歌词。

---

## v1.19.126 · build204

### 📋 Four hypotheses eliminated, and one of my conclusions retracted / 排除了四个假设，并撤回我的一个结论

**English**

Diagnostics only. Nothing in the clock, the parsers or the line switching changed.

Four captures — QQ and Kugou, in both PRECISE and STANDARD — settled several questions and
overturned one of my own claims.

**Retracted: I said the playback position was not extrapolated.** It is. `estimatePosition` adds
the time elapsed since the player's last report, and the snapshot's own comment says so. I read the
consumer and stopped there instead of following the value to where it was computed. The "add
extrapolation" fix I proposed last round was therefore addressing something that already exists.

**Eliminated by measurement:**

- *A constant clock offset.* The clock tracked the position to within −60…+78ms across all four
  samples, in both directions. The 80ms resync threshold means it is *supposed* to drift inside that
  band, not hold a fixed offset.
- *Accumulated drift in the word timestamps.* In every sample, each word's start equals the previous
  word's start plus its duration exactly. Total drift across a line: zero milliseconds. Both
  sources.
- *Lost line-end information in the parsers.* The line's declared end lands within 0–5ms of the last
  word's end.
- *Smoothing outside PRECISE.* STANDARD reported a smoothing lag of exactly 0ms, matching how the
  mode is defined.

**What the data also showed:** one Kugou line declared a duration of 231 seconds, putting its end
seven minutes past the start of a four-minute song. That is a bad value in the upstream data, not a
parsing error — so the panel now flags it instead of printing "words exceed header by 221397ms" as
if that were a real finding.

**And what remains unexplained:** the wipe still reads late, and none of the four captures accounts
for it. The clock follows the position; the word times are exact. Reporting that honestly is more
useful than picking a cause.

Two measurements were added to narrow it: how old the current position value is (polling is
discrete, so it freezes between updates), and the line-duration sanity flag.

**中文**

仅诊断。时钟、解析器、行切换均未改动。

四次采样 —— QQ 与酷狗，PRECISE 与 STANDARD 都覆盖 —— 定下了几个问题，也推翻了我自己的一个说法。

**撤回：我说过播放位置没有做外推。** 它做了。`estimatePosition` 会把播放器上次上报之后经过的时间
加上去，快照自己的注释也写明了这一点。我只读了消费方就停在那里，没有顺着这个值追到它被算出来的
地方。所以上一轮我提的"加外推"方案，补的是一个本来就存在的东西。

**被实测排除的四条：**

- *时钟存在恒定偏移。* 四次采样里时钟对位置的跟踪误差在 −60…+78ms 之间，两个方向都有。
  80ms 的重同步阈值意味着它**本该**在这个带内漂移，而不是保持一个固定偏移。
- *字时间戳存在累加漂移。* 每一份样本里，每个字的起始都精确等于前一个字的起始加时长。
  整行累计漂移：零毫秒。两个源都是。
- *解析器丢失了行尾信息。* 行声明结束与末字结束相差 0~5ms。
- *PRECISE 之外也有平滑。* STANDARD 实测平滑滞后恰为 0ms，与该模式的定义一致。

**数据还显示了另一件事：** 酷狗有一行声明了 231 秒的时长，于是这一行的结束落在四分钟歌曲开头
之后七分钟。那是上游数据里的坏值，不是解析错误 —— 所以面板现在会把它标出来，而不是把
「字累计超出声明 221397 毫秒」当成一个真实发现打印出去。

**以及仍然无法解释的：** 羽化看起来依然是晚的，四次采样都没能解释这一点。时钟跟着位置走，
字时间是精确的。如实报告这件事，比随便挑一个原因有用。

为了收窄范围又加了两项测量：当前位置值有多旧（轮询是离散的，两次更新之间会冻结），
以及行声明时长的可信度标记。

---

## v1.19.125 · build203

### 🔬 The lag is upstream of the clock, and the copy button was off-screen / 滞后发生在时钟之前；复制键跑到了屏幕外

**English**

Diagnostics only, plus one layout fix.

Real-device data settled the main question, and not in the direction I expected. The clock tracked
the playback position to within 1ms. The last word did not overrun the next line. Every word's start
time matched the previous word's end exactly, with zero accumulated drift across the line. So the
clock is fine, the parsers are fine, and the line boundaries were fine in that sample.

Yet the wipe still reads late. That means the lag is upstream: `PlaybackState.position` is sampled by
the player, polled every 50ms, and — in PRECISE only — passed through a first-order filter. The
filter alone costs about 93ms of steady-state lag, and the poll adds roughly half an interval. The
clock then faithfully follows a position that is already behind the singing.

PRECISE is therefore the *slowest* mode, not the fastest, because it is the only one with the filter
on. The panel now reports the raw position next to the smoothed one, so the cost of that filter is a
number on screen instead of an inference.

Separately: the copy button existed but sat below the fold — the outer column had no scrolling, so
content was clipped rather than scrollable. Both the outer column and the candidate list now scroll
independently.

**中文**

仅诊断，外加一处布局修正。

真机数据把主要问题问清了，但结论和我预期的方向相反。时钟对播放位置的跟踪误差只有 1ms；
末字没有越过下一行；每个字的起始时间都精确等于前一个字结束时间，整行累计漂移为零。
也就是说：时钟没问题，解析器没问题，那一份样本里的行边界也没问题。

可是羽化看起来依然是晚的。这说明滞后在上游：`PlaybackState.position` 由播放器采样，每 50ms
轮询一次，而 PRECISE 档还会再过一个一阶滤波。单是那个滤波就带来约 93ms 的稳态滞后，
轮询再添上大约半个间隔。时钟只是忠实地跟随了一个**本来就落后于演唱**的位置。

所以 PRECISE 是最**慢**的档位，而不是最快的 —— 因为只有它开着滤波。面板现在把原始位置
与平滑后位置并排显示，那个滤波的代价于是成了屏幕上的数字，而不是一句推断。

另外：复制按钮一直存在，只是被挤到可视区之外 —— 外层容器没有滚动，内容被裁掉而不是可滚动。
现在外层与候选列表各自独立滚动。

---

## v1.19.124 · build202

### 🔬 Three defects in the diagnostic readout, found by using it / 用了一次诊断，就发现它自己有三处错

**English**

Diagnostics only, and only the reporting — the clock and the parsers are untouched.

The first real capture showed a negative sample age (−79ms, −18ms). The panel's clock for "now"
refreshes twice a second while the snapshot is published between refreshes, so "now" can be earlier
than the sample it is measuring. The age is clamped at zero now; a negative age reads as data from
the future.

The second: a jump size of 96ms displayed next to "no jump this sample", which reads as a
contradiction. It is not — the value is historical, the flag is current. The label now says which
one you are looking at.

The third: progress showed 100% while the same panel said the last word was not finished. Progress
was computed from the playback position, the completion flag also from the position, but the wipe
the eye sees follows the clock. Those are two different clocks and they disagreed. Both now use the
clock.

The snapshot also carries the whole line's word timings now. Whether accumulating durations
introduces drift cannot be seen from a single word — it needs the row of start times side by side,
and that data is static, so one capture is enough.

**中文**

仅诊断，且只改报告的呈现方式 —— 时钟与解析器未动。

第一次真实采样就露出了负的采样年龄（−79ms、−18ms）。面板里"现在"这个时刻每秒才刷新两次，
而快照是在两次刷新**之间**发布的，于是"现在"可能早于它所测量的样本。年龄现在夹在零以上；
负的年龄读起来像是"数据来自未来"。

第二处：跳变幅度 96ms 旁边写着"本次未跳变"，读起来自相矛盾。其实不矛盾 ——
那个值是历史值，标记是本次的。现在标签会说明你看到的是哪一个。

第三处：进度显示 100%，而同一个面板说末字还没唱完。进度由播放位置算出，完成标记当时也用了
播放位置，可眼睛看到的羽化跟随时钟。那是两套时钟，它们不一致。现在两者都用时钟。

快照现在还会带上整行的字时间。只靠一个末字看不出"累加时长是否引入漂移" ——
需要把一行里每个字的起始时间并排摆开，而这份数据是静态的，取一次就够。

---

## v1.19.123 · build201

### Fixes: a gap between lines was reported as zero / 行间停顿被报成了零

**English**

Diagnostics only. The last-word gap now reports three states instead of collapsing two of them.

`last word end − next line start` is positive when the last syllable will be cut off, and negative
when the line finishes before the next one begins — the size of the pause in between. The first
version treated both non-positive cases as "no problem, zero", which discards the useful half: a
one-second pause and a perfect join looked identical in the readout.

Now the number is signed and the panel says which of the three it is — will be cut, exact, or a gap
of that many milliseconds. Only the positive case is highlighted, since only that one is a defect.

**中文**

仅诊断。末字与下一行的差值现在报三态，而不是把其中两态并成一态。

`末字结束 − 下一行起始` 为正是末字会被截断，为负则是这一行在下一行开始之前就唱完了
—— 负值的绝对值就是中间那段停顿。第一版把所有非正的情况都当成"没问题，零"，
丢掉的恰好是有用的那一半：停顿一秒与完美衔接在读数上看起来一模一样。

现在这个数带符号，面板说明它属于三种情况中的哪一种 —— 会被截断、恰好衔接、
或者停顿了多少毫秒。只有"会被截断"那种标红，因为只有它才是缺陷。

---

## v1.19.122 · build200

### Fixes: diagnostic text leaked Chinese into English builds / 诊断文本在英文模式下漏出中文

**English**

Follow-up to the diagnostic channel. No behaviour change.

The copied snapshot used Chinese section headers and direction notes. Those are developer-facing
text, but they still showed up in an English-language build — the checker flagged nine strings.
The copied block is now plain English throughout, since it is machine-readable output that a reader
will paste into an issue, and mixing languages there helps nobody. The one genuinely user-visible
field — the raw-format label — goes through the translation helper like everything else.

**中文**

诊断通道的后续修正。行为不变。

复制出的快照里用了中文的段落标题与方向说明。那是给开发者看的文本，但在英文语言环境下仍然会显示
中文 —— 检查脚本标出了九处。现在复制块整体改为英文：它是要被粘进问题单的机器可读输出，
中英混排对谁都没好处。唯一真正面向用户的字段 —— 原始格式标签 —— 照常走翻译函数。

---

## v1.19.121 · build199

### 🔬 A diagnostic channel for the karaoke clock / 逐字时钟的诊断通道

**English**

Adds diagnostics. The clock, the parsers and the line-switch logic are unchanged.

The previous audit narrowed the second problem to three candidates that cannot be told apart by
reading code: YRC accumulates durations instead of using absolute starts, QRC guesses whether its
timestamps are relative or absolute, and only PRECISE enables a smoothing filter. Settling it needs
the clock's real value next to the playback position, the line boundary and the last word's end.

The clock's value lives inside a `produceState` coroutine, so the debug screen cannot read it.
Recomputing an equivalent number there would defeat the purpose — the difference between that
number and the real one *is* what we are trying to measure. So the clock itself now reports its own
value, and only when a switch is on.

While the switch is off, a frame costs two comparisons and nothing else: no snapshot is built, no
allocation, no state flow write. While on, it reports every sixth frame.

The panel leads with sample age and says plainly when data is stale. The clock only advances on a
line that has word-level lyrics, so switching to a line without them freezes the snapshot — and a
frozen value presented as live would look exactly like a clock that has stopped.

Every difference is labelled with which direction is which. `clock − position` positive means the
wipe is running ahead; `last word end − next line` positive means the last syllable will be cut off
by that many milliseconds. A bare millisecond figure with no direction invites the reading that is
the opposite of the truth.

One field says "unknown" on purpose: the raw format is not carried past parsing, and inventing a
plausible format name would let a reader conclude "this is QRC, so it should be accurate" — which is
precisely the assumption under test.

**中文**

本版只加诊断。时钟、解析器与行切换逻辑一行未改。

上一阶段的审计把第二个问题收窄到三个读代码无法区分的候选：YRC 用时长累加而不是绝对起点、
QRC 靠猜测判断时间戳是相对还是绝对、只有 PRECISE 启用平滑滤波。要定论，需要把时钟的**真实值**
和播放位置、行边界、末字结束时间摆在一起看。

时钟的值在 `produceState` 协程内部，调试页读不到。在那里重新算一个等价数字会适得其反 ——
那个数与真实值之间的差，**正是**我们要测量的东西。所以改成由时钟自己上报，且只在开关打开时。

开关关闭时，一帧只多两次比较，别的什么都没有：不构造快照、不分配、不写状态流。打开时每六帧上报一次。

面板最上面是采样年龄，数据过期时明确写出来。时钟只在有逐字的行上推进，切到没有逐字的行后
快照就会冻住 —— 而把一个冻结的值当实时展示，看起来和"时钟停了"一模一样。

每个差值都标了方向意味着什么。`时钟 − 播放位置` 为正表示羽化跑在前面；
`末字结束 − 下一行` 为正表示末字会被截掉那么多毫秒。一个不带方向的裸毫秒数，
最容易招来的就是与事实相反的读法。

有一个字段故意写"未知"：原始格式在解析之后就不保留了，编一个看起来合理的格式名，
会让读者得出"这是 QRC，所以应该准"的结论 —— 而那恰恰是待验证的假设。

---

## v1.19.120 · build198

### 🔬 An audit of the karaoke timeline, and no changes to it / 逐字时间轴的审计，以及零改动

**English**

Documentation only. Nothing in the parser, the clock, the animation or the line-switch logic was
touched.

The first of the two reported problems has a confirmed cause and it is one line. Choosing the
current line is a binary search over each line's start time — it never looks at when the last word
of the previous line ends. So whenever a line's final syllable runs past the start of the next one,
which is exactly what a held note does, the line is replaced mid-animation. The gap is not small: a
500ms overlap measured on a constructed sample.

It is worse than "the animation stops early": a line change also changes the clock's reset key, so
the old line's progress is not frozen at half — the whole composition is discarded.

The second problem has three candidate causes and no decision yet. YRC carries only per-word
durations and derives start times by accumulating, so any rounding is carried forward and grows —
which matches "accurate at the start of a line, drifting by the end". QRC decides whether its
timestamps are relative or absolute by comparing which one fits the line length better, a guess
that a zero-length line can break. And the PRECISE mode enables a first-order smoothing filter whose
steady-state lag works out to about 93ms, meaning PRECISE can lag *more* than STANDARD, which has no
filter. That last one is arithmetic, not measurement.

Two suspects are ruled out. The clock cannot drift: it advances incrementally and is pulled back to
the real position every 16 frames. And the character-length weighting cannot accumulate, since those
weights are computed once and never change.

None of the three candidates can be settled from source alone. The next step is a diagnostic channel
that reports what the clock actually holds — it currently lives inside a composable and cannot be
read from the debug screen at all.

**中文**

仅文档。解析器、时钟、动画与行切换逻辑一行未改。

两个问题中的第一个已有确定结论，而且只涉及一行代码。选当前行是对各行的起始时间做二分查找
—— 从不看上一行最后一个字何时结束。所以只要一行的末字唱过下一行的起点（长音正是如此），
这一行就会在动画中途被替换。缺口不小：用构造样本量到 500ms 的重叠。

而且它比"动画提前停住"更糟：换行同时会改变时钟的重置键，于是旧行的进度不是冻结在半路 ——
整个组合被丢弃重建。

第二个问题有三个候选成因，尚无定论。YRC 只带每字的时长，靠累加推导起始时间，任何取整误差
都会被带到后面并逐渐放大 —— 这与"行首准确、行尾偏移"相符。QRC 判断时间戳是相对还是绝对，
靠的是哪一种更贴合行长，而零长度行能让这个猜测失效。PRECISE 模式启用了低通平滑，其稳态滞后
算下来约 93ms，意味着 PRECISE 可能比不做滤波的 STANDARD **更滞后**。最后这条是算术推导，不是实测。

两个嫌疑被排除。时钟不会漂移：它增量推进，且每 16 帧被拉回真实位置。字符长度权重也不会累积，
因为它们只计算一次、之后不再变化。

这三个候选都无法仅凭源码定论。下一步是建立一条诊断通道，报告时钟实际持有的值 ——
它目前在 composable 内部，调试页根本读不到。

---

## v1.19.119 · build197

### 📋 Acceptance report for the first four tasks / 前四项的验收报告

**English**

Documentation only. No code, no build chain.

The report records what was actually executed rather than that CI was green: 350 unit cases with
346 passing and 4 skipped, and 49 instrumented cases all executed. The four skips are network
tests guarded by an assumption — correct for CI, but it means those four have never run there, and
that gap is written down rather than glossed over.

It also notes where the numbers and the claims disagree. The README promises every historical
build is preserved; there are 138 tags and 100 releases, so 38 older versions have no release page.
That is recorded for a later decision — backfill or reword — rather than quietly adjusted.

**中文**

仅文档。没有代码，没有构建链改动。

报告记录的是**实际执行了什么**，而不是"CI 绿了"：350 条单元测试、通过 346、跳过 4；
49 条 instrumented 用例全部执行。四条跳过是受 assumption 保护的网络测试 ——
对 CI 而言是正确做法，但也意味着那四条从未在 CI 里跑过，这个缺口被写下来而不是略过。

报告也记下了数字与说法不一致的地方。README 承诺"所有历史版本都保留着"；
实际是 138 个 tag、100 个 release，所以 38 个较老版本没有 Release 页面。
这一点被记录下来留待后续决定（回填或改措辞），而不是悄悄改掉。

---

## v1.19.118 · build196

### Fixes: the count read zero because the filename has a space in it / 因为文件名里有空格，计数读成了 0

**English**

CI only. The app is unchanged.

The previous build began reporting how many tests actually ran, and immediately failed itself: it
reported "0 executed" while the report XML said 49 passed. The counting loop used
`for f in $(find …)`, which splits on whitespace — and the result file is named
`TEST-test(AVD) - 11.xml`. Each path was cut into three pieces, none of which existed, so every
`grep` failed and the total stayed at zero.

The loop now reads paths line by line so spaces survive. Verified against the real filename: the
old form yields three fragments, the new one yields the path.

**中文**

仅 CI。应用未改动。

上一版开始报告"实际跑了多少条测试"，然后立刻把自己判失败：报告说"执行 0 条"，
而结果 XML 写的是 49 条通过。计数循环用的是 `for f in $(find …)`，它按空白分词 ——
而结果文件叫 `TEST-test(AVD) - 11.xml`。每个路径被切成三段，三段都不存在，
于是所有 `grep` 失败、总数停在 0。

循环改成按行读取，空格得以保留。用真实文件名验证过：旧写法得到三段碎片，新写法得到完整路径。

---

## v1.19.117 · build195

### 🛠 The test report said "passed" without saying how many ran / 测试报告说「通过」，却没说自己跑了几条

**English**

CI reporting only. No app or build-chain change.

A green instrumentation job counted as proof the platform tests passed. But skipping is not failing:
if every case is filtered out, or guarded by an assumption, the job still succeeds — and
"passed" then means "zero cases executed". That is the exact reporting the review forbade.

Both test stages now read their XML results and publish the real counts — total, executed,
passed, failed, errors, skipped. Instrumentation additionally **fails the build when the executed
count is zero**, because a report of nothing proves nothing. Unit-test counts never appeared at all
before: Gradle prints one line naming the task and nothing else, and `BUILD SUCCESSFUL` says nothing
about how many cases ran.

**中文**

只改 CI 报告。应用与构建链均未改动。

instrumentation 任务变绿，此前就被当成"平台测试通过"的证明。但**跳过不等于失败**：
如果所有用例都被过滤掉、或被 assumption 挡掉，任务照样成功 ——
于是"通过"可能意味着"零条被执行"。这正是复审明令禁止的报告方式。

两个测试阶段现在都读自己的 XML 结果，输出真实数字：总计、实际执行、通过、失败、错误、跳过。
instrumentation 另外在**实际执行数为 0 时直接让构建失败** —— 一份什么都没跑的报告证明不了任何事。
单元测试的条数此前根本不存在：Gradle 只打印一行任务名，
而 `BUILD SUCCESSFUL` 对"跑了几条"只字未提。

---

## v1.19.116 · build194

### 📋 Two plans, no code / 两份方案，没有代码

**English**

Documentation only. Nothing in the app or the build chain changed.

The candidate-matching audit is written up with the numbers from the production scorer: of 35
samples, seven that should have been rejected were accepted, and none that should have been
accepted were missed. Two causes account for all seven. An empty artist on both sides scores a
perfect 1.00 — it wins on the strictest rung — because `similarity("", "")=1.0` treats missing
information as agreement. And a full title score alone (0.55) plus a matched duration (0.20)
already clears the 0.70 threshold, so an artist score of zero cannot stop a cover version.

A third defect turned up that the earlier audit missed: the duration score is **not monotonic**.
A gap of 10 seconds scores 0.55, a gap of 11 seconds scores 0.82, because the small gaps use fixed
steps while everything beyond falls onto a gentle linear ramp. Being more different scores better.

Three candidate fixes are compared, with the note that the "reject if artist < 0.5" rule proposed
earlier cannot work — when both artists are empty the similarity is 1.0, not 0, so the floor never
triggers.

The version-code plan compares deriving the build number from `GITHUB_RUN_NUMBER`, from the highest
git tag, and simply treating a missing bump as an error. The recommendation is to start with the
third (three lines, fails before the build rather than after) and treat tag-derived numbering as a
later step, since it requires changing the monotonicity check's data source at the same time.

**中文**

仅文档。应用与构建链均未改动。

候选匹配审计已连同生产评分器的实测数字写成报告：35 条样本中，应拒绝却被接受的 7 条，
应接受而被漏掉的 0 条。七个误判全部由两个原因造成。双方歌手为空时得分恰好 1.00 ——
它在最严的那一档就命中 —— 因为 `similarity("", "")=1.0` 把"信息缺失"当成了"证据相符"。
而标题满分（0.55）加时长相符（0.20）本身就已越过 0.70 的准入门槛，所以歌手分为零
拦不住翻唱。

还发现一处此前的审计没有提到的缺陷：时长得分**不单调**。差 10 秒得 0.55，差 11 秒得 0.82，
因为小差距走固定台阶，而更大的一切都落到一条平缓的线性段上。差得越多，分越高。

比较了三个候选修法，并指出此前建议的"歌手 < 0.5 直接拒绝"无法生效 ——
双方歌手都为空时相似度是 1.0 而不是 0，那条下限永远不会触发。

版本号方案比较了三种来源：`GITHUB_RUN_NUMBER`、git tag 最大值、以及"忘记升号本身就是错误"。
建议先做第三种（三行，在构建**之前**就失败而不是之后），把 tag 派生留到后续 ——
因为它必须同时改动单调性检查的数据源。

---

## v1.19.115 · build193

### 🔧 The overlay could sink under the gesture bar again / 悬浮窗又能沉到手势条底下了

**English**

Two corrections, plus two tests that could not fail.

**The bottom inset went missing when the boundary maths was extracted.** v1.19.105 removed the
insets entirely to stop the card being blocked from the top of the screen — correctly, since the
status bar and cutout are not off-limits. But the gesture bar is a different matter: it swallows
touches, so a toolbar expanded to the bottom had its last row sitting under an area the system
claims. The bottom edge now stops short of the navigation bar, and in landscape the side bars
count too — that direction had been ignored even before, because only the bottom inset was read
and it is zero when the bar is on the side.

The top is untouched: the card still reaches y = 0, negative offsets are still allowed while 48dp
stays visible, and a cutout still restricts nothing. Only the ceiling moves, never the floor.

**Two tests asserted nothing.** The cutout test called the function twice with identical arguments
and compared the results — true under every possible implementation, including a broken one. The
QQ test built a list of strings and then asserted that the list it had just built said what it had
put in it. Both are replaced with tests that call production code and that go red when the
behaviour is wrong.

**On the rest of the suite.** A heuristic scan of all 35 test files flagged 28 candidates; every
one I checked by hand was a false positive — mostly the scan misreading `durationScore(a, b)` in an
assertion as a duplicate call. No further fake-green tests were found.

**中文**

两处修正，外加两条根本不可能失败的测试。

**抽边界数学时把底部 inset 一起丢了。** v1.19.105 为了让卡片能贴到屏幕顶，把 insets 整个移除了
—— 那是对的，状态栏和挖孔不该是禁区。但手势条是另一回事：它会吞掉触摸，工具栏展开到底部时
最后一排正好压在系统占用的区域上。现在底部上限会停在导航栏之上，横屏时左右侧栏也算 ——
这个方向此前一直没被处理，因为只读了 bottom，而导航栏在侧边时 bottom 是 0。

顶部没有改动：卡片仍然能到 y = 0，负偏移仍然允许（只要留 48dp 可见），挖孔仍然不限制任何东西。
只有上限在动，下限从不移动。

**两条测试什么都没断言。** 挖孔那条用**完全相同的参数**调了两次函数再比较结果 —— 在任何实现下都成立，
包括错误的实现。QQ 那条构造了一个字符串列表，然后断言它刚构造的列表里装的是它刚放进去的东西。
两条都换成了调生产代码、行为错了就会红的测试。

**关于其余测试。** 用启发式规则扫了全部 35 个测试文件，标出 28 处；我逐个手工核对，**全部是误报**
—— 多数是扫描把断言里的 `durationScore(a, b)` 误读成重复调用。没有再发现假绿测试。

---

## v1.19.114 · build192

### 🔬 The audit report now reaches CI / 审计报表现在能看到了

**English**

Test and CI plumbing only. No production change.

The previous build wrote the matching audit to standard output, which CI does not show by default —
so the numbers existed but nobody could read them. The report is now also written to
`build/audit-reports/` and surfaced two ways: printed into the log, and uploaded as an artifact.
It runs on every build, including failing ones, so a red run still leaves the audit behind.

**中文**

只改测试与 CI 管道。生产代码无改动。

上一版把匹配审计打到标准输出，而 CI 默认不显示 println —— 数字存在，但没人看得到。
现在报表同时写入 `build/audit-reports/`，并以两种方式呈现：打进日志、上传 artifact。
每次构建都跑，失败的构建也跑，所以红的那一轮同样会把审计结果留下来。

---

## v1.19.113 · build191

### 🔬 An audit harness for candidate matching, and no change to it / 候选匹配的量化审计工具，以及零改动

**English**

This release adds tests and nothing else. `CandidateMatcher.score()` is untouched.

Comparing a playing track against a lyrics candidate is the step that decides whether the right
lyrics appear. It had never been measured — the scoring formula was reviewed by reading it, which
is how a claim like "an empty artist still scores 0.80" survived in an earlier report when the
real value is 1.00.

The new audit test runs 35 fixed samples through the **production** scoring code and prints each
one's title, artist and duration contribution, the total, and whether it clears the threshold on
the first rung. It also prints the confusion matrix. The samples cover both-empty artists, only
one side empty, covers, same-title-different-artist, artist aliases, `feat.`, and duration gaps
of 2, 5, 10 and 11 seconds.

Two findings worth naming. **Both artists empty with unknown duration scores exactly 1.00** — it
wins on the first and strictest rung, not on a later one. And **the duration score is not
monotonic**: a 10-second difference scores 0.55, an 11-second difference scores 0.82, because the
short gaps use fixed steps while the rest fall onto a gentle linear ramp. Being *more* different
scores *better*.

Nothing here changes behaviour. Choosing a fix needs the numbers first, and the numbers are
reproducible now. The dataset's "expected" column is my own annotation, not ground truth, and the
test says so.

**中文**

本版只加测试，别的什么都没动。`CandidateMatcher.score()` 一行未改。

把正在播放的曲目与歌词候选比对，是决定"歌词对不对"的那一步。它此前从未被量化 ——
评分公式是靠读代码评审的，于是上一份报告里出现了"歌手为空仍得 0.80"这种说法，
而真实值是 1.00。

新的审计测试用 **35 条固定样本**跑**生产**评分代码，逐条打印标题、歌手、时长的分项贡献、
总分，以及是否在首轮就过线；同时打印混淆矩阵。样本覆盖双方歌手皆空、仅一方空、翻唱、
同名不同歌手、歌手别名、`feat.`，以及 2/5/10/11 秒的时长差。

有两点值得点名。**双方歌手皆空且时长未知时，得分恰好 1.00** —— 它在首轮、也就是最严的
那一档就命中了，不是靠后面的档位。以及**时长得分不是单调的**：差 10 秒得 0.55，差 11 秒
得 0.82，因为小差距走固定台阶，其余落到一条平缓的线性段上。**差得越多，分反而越高。**

本版不改任何行为。要先有数字才能选方案，而数字现在可复现了。样本集的"期望"列是我的标注，
不是标准答案 —— 测试文件里写明了这一点。

---

## v1.19.112 · build190

### 🛠 One artifact upload still ran on the deprecated Node 20 / 有一处产物上传仍在已弃用的 Node 20 上

**English**

No behaviour change.

Every run printed "Node.js 20 has been deprecated … forced to run on Node.js 24". The cause was a
single leftover: `actions/upload-artifact@v4` in the instrumentation-report step. The other three
uses of the same action were already on v6 — this one was missed when they were updated.

v6 differs from v4 in one respect: it declares `runs.using: node24` and requires runner 2.327.1 or
newer. The `name`, `path`, `if-no-files-found` and `retention-days` inputs are unchanged, and the
step's configuration already matched the other three, so the upgrade carries no behavioural risk.

The remaining actions were checked as well — `checkout`, `setup-java`, `cache`,
`android-emulator-runner` and `action-gh-release` all declare `node24` already. This was the only
one left.

**中文**

无行为变化。

每次运行都打印「Node.js 20 已被弃用……强制在 Node.js 24 运行」。原因只有一处残留：
instrumentation 报告那一步用的还是 `actions/upload-artifact@v4`。同一个 action 的另外三处
早已是 v6 —— 当初更新时漏了这一处。

v6 相对 v4 只有一处不同：声明 `runs.using: node24` 并要求 runner ≥ 2.327.1。
`name`、`path`、`if-no-files-found`、`retention-days` 四个输入都没有变，
而这一步的配置本来就和另外三处一致，所以升级没有行为风险。

其余 action 也一并核对过 —— `checkout`、`setup-java`、`cache`、
`android-emulator-runner`、`action-gh-release` 都已声明 `node24`。只剩这一处。

---

## v1.19.111 · build189

### Fixes: stop() left a listener registered / stop() 会留下一个已注册的监听

**English**

A real bug, found by the new instrumented tests — which is what they were written for.

`stop()` removed the listener through `manager`. But `manager` is only set when the real
`MediaSessionManager` is resolved; with an injected registrar it stays null, so the removal was
skipped and the listener leaked. Two tests caught it: a double stop left one listener behind, and
a stop-then-start left two.

Production was affected too, in a narrower way: if `stop()` ran while setup was between "cleared
the field" and "registered the new listener", the field held nothing and the old listener could
not be found. The registrar now tracks ownership, so removal does not depend on a field that
setup happens to have just emptied.

**中文**

一个真实的 bug，由本轮新写的 instrumented 测试发现 —— 这正是它们存在的意义。

`stop()` 通过 `manager` 移除监听。而 `manager` 只在解析到真实
`MediaSessionManager` 时才有值；注入 registrar 时它保持 null，于是移除被跳过、
监听泄漏。两条测试抓到了：连续两次 stop 留下一个监听；stop 后再 start 留下两个。

生产环境也受影响，只是窗口更窄：若 `stop()` 恰好发生在"清空字段"与"注册新监听"之间，
字段里什么都没有，旧监听就找不回来了。现在移除走适配层，不再依赖一个可能刚被清空的字段。

---

## v1.19.110 · build188

### Fixes: a leftover reference in the parser stats test / 解析器统计测试里有一处残留引用

**English**

Build-only fix. No behaviour change beyond v1.19.109.

When the stats test was switched from reading a shared field to destructuring the value returned
by `parseWithStats`, one call site kept the old `parse()` call while the assertions referenced the
destructured name. It compiled as far as Kotlin's parser was concerned and failed at the binding
stage. The call now uses `parseWithStats` like the rest.

**中文**

仅构建修复。行为与 v1.19.109 相同。

把统计测试从"读共享字段"改为"解构 `parseWithStats` 的返回值"时，有一处调用点仍写着
旧的 `parse()`，而断言却引用了解构出来的名字。语法上看着正常，绑定阶段报未定义引用。
那一处现在也改用 `parseWithStats`。

---

## v1.19.109 · build187

### Fixes: a public function exposed an internal type / 公开函数暴露了内部类型

**English**

Build-only fix. No behaviour change beyond v1.19.108.

`refresh()` gained an optional scanner parameter so tests could inject one. That made a public
function take an `internal` type, which Kotlin rejects outright. The injection point is a test
seam and should not sit in the public API, so the public `refresh()` keeps its old signature and
a separate `internal refreshWith(scanner)` carries the parameter.

**中文**

仅构建修复。行为与 v1.19.108 相同。

`refresh()` 为了测试注入加了个可选 scanner 参数，于是公开函数的签名里出现了 `internal`
类型 —— Kotlin 直接拒绝。注入点是测试接缝，不该进公开 API，所以公开的 `refresh()`
保持原签名，另设 `internal refreshWith(scanner)` 承接参数。

---

## v1.19.108 · build186

### 🔧 A cancelled initialisation could still register a listener, and a wrong-typed response was recorded as "no lyrics" / 被取消的初始化仍会注册监听；结构异常的响应被记成「没有歌词」

**English**

No new features. Six corrections from the third review.

**The generation check only guarded the visible result, not the work.** v1.19.103 added a
generation counter so that a stale initialisation could not publish `Ready`. But it still ran:
it removed the previous listener, cleared the shared metadata cache, registered a *new*
listener, wrote `sessionsListener` / `listenerRegistered` / `linked`, and drove a scan. Only the
final state publish was rejected. So after `stop()`, an in-flight setup could delete the next
generation's listener, wipe its cache, register one of its own and leave it there, and mark the
link as ready — with the displayed state correctly saying "stopped". Resources and state had
drifted apart.

Registration and teardown now share one lock, and every resource step re-checks its generation
while holding it. A stale task abandons its remaining steps, and if it had already registered
before noticing, it removes **its own** listener — identified by identity, never the current
one.

Making that verifiable required a seam: registration and scanning are now two small interfaces,
with production implementations that forward straight to `MediaSessionManager`. Tests inject
fakes that record calls and block at a chosen point, so "stale setup keeps no listener" is an
assertion about real behaviour rather than about an `AtomicInteger`.

**A malformed response from the plain-text channel was treated as "this song has no lyrics".**
The word-by-word channel already reported structural problems as failures; the plain channel
did not. A missing `req_0` or `data` meant "no lyrics" and a three-day negative cache entry,
even though the cause was our parser falling behind a shape change. Both channels now agree:
only an empty `lyric` field — the server's explicit answer — counts as absent, and everything
else is a failure that will be retried.

**A lyric line that parses as JSON but has no text is no longer counted as a lyric line.** Such
rows (`"c": []`, or words whose text is empty) used to inflate the "parsed" count, so a file of
purely decorative rows reported success while producing no displayable lines. They are now
counted separately, and the corruption ratio only considers genuine parse failures — a file of
empty rows is empty, not broken, and must not trigger a fallback that loses the word-by-word
timing.

Statistics are returned with each parse rather than read from a shared field, so a concurrent
parse can no longer be reported as belonging to the wrong request.

**Cancellation inside the audio analysis loop was being swallowed.** The loop is cancelled by
`captureLoop.cancel()`, and the analysis call was wrapped in `runCatching` — which catches
`CancellationException` too. The cancellation became an `ANALYSIS_FAILED` status and the loop
simply continued. Turning the feature off could leave analysis running while the UI said it had
failed.

**Two CI gaps.** The tag check began with `git fetch --tags ... || true`, so a fetch failure
looked like "tag does not exist" and the release proceeded — the two are now told apart, and an
unconfirmed tag blocks a real release instead of passing it. And the size check picked its
target with `find | head -1`, which silently chooses one file when several are present; it now
requires exactly one of each and lists the candidates otherwise.

**中文**

本版**不含新功能**。六处修正来自第三轮复审。

**代次校验只保护了可见结果，没保护实际动作。** v1.19.103 加了代次计数器，让过期的初始化
无法发布 `Ready`。但它**照常执行**：移除上一个监听、清空共享元数据缓存、注册一个**新**监听、
写入 `sessionsListener` / `listenerRegistered` / `linked`，并驱动一次扫描。只有最后那次
状态发布被拒绝。于是 `stop()` 之后，一个在途的初始化可能删掉下一代刚注册的监听、清掉它的
缓存、注册自己那份并把它留在那里、还把链路标成就绪 —— 而显示的状态正确地说着"已停止"。
资源与状态脱节了。

注册与拆除现在共用一把锁，每个资源步骤都在锁内重新校验自己的代次。过期任务放弃剩余步骤；
若它是在注册之后才发现过期，就移除**它自己**那个监听 —— 靠实例身份判断，绝不碰当前那个。

要让这件事可验证，需要一个接缝：注册与扫描现在各是一个小接口，生产实现直接转发给
`MediaSessionManager`。测试注入假实现，记录调用并能在指定点阻塞，于是"过期初始化不留下
监听"成为对真实行为的断言，而不是对 `AtomicInteger` 的断言。

**明文通道把结构异常的响应当成了「这首歌没有歌词」。** 逐字通道早已把结构问题报为失败，
明文通道没有。缺 `req_0` 或 `data` 意味着"没有歌词"并写入三天负缓存，即便真正的原因是我们
的解析跟不上格式变化。两条通道现在一致：只有 `lyric` 字段为空 —— 服务端的明确答复 ——
才算不存在，其余都是会被重试的失败。

**能按 JSON 解析但没有文本的歌词行，不再被算作歌词行。** 这类行（`"c": []`，或所有字的
文本都为空）以前会虚增"已解析"计数，于是一份全是装饰行的文件报着成功、却产生零条可显示
的行。现在它们单独计数，而损坏率只考虑真正的解析失败 —— 全是空行的文件是空的，不是坏的，
不能被判定成需要回退从而丢掉逐字时间轴。

统计随每次解析一起返回，而不是从共享字段读，于是并发解析不会再被归到错误的请求上。

**音频分析循环里的取消被吞掉了。** 该循环由 `captureLoop.cancel()` 取消，而分析调用被包在
`runCatching` 里 —— 它连 `CancellationException` 一起捕获。取消变成了 `ANALYSIS_FAILED`
状态，循环则继续跑。关掉这个功能可能让分析仍在运行，而界面显示的是"分析失败"。

**两处 CI 缺口。** tag 检查以 `git fetch --tags ... || true` 开头，于是 fetch 失败看起来
就像"tag 不存在"，发布照常继续 —— 现在两者被区分开，无法确认时阻断正式发布而不是放行。
体积核对用 `find | head -1` 取目标，多个文件时会静默挑一个；现在要求各恰好一个，
否则列出全部候选并失败。

---

## v1.19.107 · build185

### 🛠 The version checker could pass while the numbers it checked were wrong / 校验器给绿灯，而它校验的数字是错的

**English**

No user-visible changes. Four CI safeguards, each closing a gap that had already produced a
real mistake.

**The README sizes are now checked against the APK, not against each other.** The old check
compared the number in `README.md` with the number in `README_ZH.md`. Both are edited by hand
in the same sitting, so both being wrong is the *likely* case, not the unlikely one — and the
checker reported success. This is how 2.2 / 18.1 MB survived for many releases while the files
were 2.28 / 18.34. The script now takes the built APKs' byte counts (`--verify-sizes`) and
compares them with the documented figures, allowing 0.15 MB for rounding. Without that argument
it still runs and still checks consistency, but it now says so explicitly instead of printing a
bare tick.

**Version codes must increase.** The build number is one hand-edited line, and nothing verified
it moved. Reusing it meant a second, different source tree was published under the same tag —
v1.19.69 ended up with three APKs of different commits on one release page. The checker now
compares against `HEAD~1` and fails on a decrease.

**A tag may not point at a different commit.** Before creating a release, the workflow now
resolves the tag and refuses if it already exists and points somewhere other than `HEAD`. A tag
pointing at the current commit is still allowed — that is a rebuild, not a mixed-version release.

**A release without a changelog no longer ships.** Missing changelog used to be a warning, on
the grounds that it is "just documentation". But the release page is the only description most
users ever read. Manual diagnostic builds still do not fail — the gate keys off the same
`SHOULD_RELEASE` flag that decides whether a release happens at all.

Also added: `docs/README.md`, an index of the 26 audit reports with the version each one
belongs to and whether its conclusions still hold — several do not, and the index says which.

**中文**

无可感知的用户变化。四项 CI 加固，每一项都在补一个**已经造成过真实错误**的缺口。

**README 的体积现在与实际 APK 比对，而不是两份文档互相比对。** 旧检查比较的是
`README.md` 与 `README_ZH.md` 里的数字。两份是同一次手工编辑的产物，所以"都写错"
才是**大概率**事件而不是小概率 —— 而校验器照样报成功。2.2 / 18.1 MB 就是这样
存活了许多个版本，而实际文件是 2.28 / 18.34。脚本现在接收构建出的 APK 字节数
（`--verify-sizes`）与文档数字比对，允许 0.15 MB 的四舍五入误差。不带该参数时
仍然运行、仍然校验一致性，但会**明确说明**只做到了哪一步，而不是打一个光秃秃的勾。

**构建号必须递增。** 这个数字是手改的一行，此前没有任何东西验证它动过。
复用同一个号意味着第二份不同的源码被发到同一个 tag 下 —— v1.19.69 的 Release
页面就挂了三个来自不同提交的 APK。现在与 `HEAD~1` 比较，回退即失败。

**一个 tag 不允许指向另一个提交。** 创建 Release 前，workflow 会解析该 tag，
若它已存在且指向的不是 `HEAD` 就拒绝。指向当前提交的 tag 仍然允许 —— 那是重新构建，
不是把两个版本混进一个号。

**没有更新日志的正式发布不再放行。** 此前缺少 CHANGELOG 段落只是 warning，
理由是"那只是文档问题"。但 Release 页面是绝大多数用户唯一会读的说明。
手动诊断构建仍然不阻断 —— 这道闸门与"是否发布"共用同一个 `SHOULD_RELEASE` 判断。

另新增 `docs/README.md`：26 份审计报告的索引，标注各自对应的版本以及结论是否仍然成立
—— 其中有几份已经不成立了，索引里写明了是哪几份。

---

## v1.19.106 · build184

### 🔧 Turning haptics off reported "permission revoked", and a half-parsed lyric could hide the whole line / 关闭触感却提示「授权失效」，残缺的逐字会盖掉整行

**English**

No new features. Four corrections from the second review.

**Turning music haptics off said the screen-capture permission had been revoked.**
`MediaProjection.stop()` invokes its own `onStop` callback — the same callback that exists to
notice when the *user* revokes capture. It cannot tell who called `stop()`. So switching the
feature off wrote `PROJECTION_REVOKED` with "re-authorize screen capture", sending the user to
fix a permission that was never broken. Releases now mark their own stop, and that callback
ignores self-initiated stops while still reporting genuine revocations.

**The service's teardown was written twice, and the copies had already diverged.** `onDestroy`
did its own cleanup instead of calling the shared path, and it was missing the lyric-fallback
cancellation — leaving that job and its index state alive past destruction. There is now one
teardown path, and it is idempotent: the three routes that reach it (`ACTION_STOP`, the revoke
callback's `stopSelf`, and plain destruction) no longer run the cleanup two or three times.

**A lyric file that fails to parse is no longer returned half-finished.** The YRC parser used
to skip unparseable lines silently — no count, no report. If NetEase changed a field shape, the
symptom was "half the lyrics are missing" rather than "parsing failed", which is indistinguishable
from the song simply being short. It now counts candidate, parsed and failed lines, and when more
than a third of them fail it declares the parse failed instead of returning a fragment. In that
case the same payload is re-parsed as LRC, so the user gets complete line-level lyrics rather
than a broken subset.

**Three README claims were wrong.** The notification has had two buttons since v1.19.46, not
one; the Chinese cache table had a duplicated header row that broke its rendering; and the APK
sizes were stated about ten percent below the actual files. The sizes and button description
are corrected in both languages. The v1.18.8 record in BUILD.md is left as history but now
carries a note saying what changed since.

**中文**

本版**不含新功能**。四处修正来自第二轮复审。

**关闭音乐触感时提示「投影授权已失效」。** `MediaProjection.stop()` 会回调它自己的
`onStop` —— 而那个回调存在的目的是发现**用户**撤销了捕获。它分不清是谁调的 `stop()`。
于是关掉这个功能时写入了 `PROJECTION_REVOKED` 和「需重新授权」，把用户推去修一个
根本没坏的权限。现在主动停止会打标记，该回调忽略自己发起的停止，而真正的撤销照常上报。

**服务的清理逻辑写了两遍，而且已经不一致了。** `onDestroy` 自己实现了一份清理而没走
共用路径，漏掉了歌词辅助循环的取消 —— 那个协程和它的下标状态在服务销毁后仍然活着。
现在只有一条清理路径，并且是幂等的：三条会到达它的路线（`ACTION_STOP`、
撤销回调里的 `stopSelf`、以及普通的销毁）不再把清理跑两三次。

**解析失败的歌词不再以残缺形式返回。** YRC 解析器原本静默跳过无法解析的行 ——
不计数、不上报。网易云哪天改了字段结构，症状就是"歌词少了一半"，而这和"这首歌本来
就短"无法区分。现在统计候选行、成功行与失败行，失败超过三分之一就判定解析失败而不是
返回碎片。此时会用同一份载荷再按 LRC 解析一次，于是用户得到完整的整行歌词，
而不是残缺的子集。

**README 有三处说法是错的。** 通知栏从 v1.19.46 起就是两个按钮而不是一个；
中文缓存表有一行重复的表头，把渲染弄坏了；APK 体积比实际文件少了约一成。
体积与按钮描述已在两种语言里改正。BUILD.md 里 v1.18.8 的记录作为历史保留，
但加了一段说明后续发生了什么变化。

---

## v1.19.105 · build183

### 🔧 The overlay could not be dragged into the empty space above it / 悬浮窗拖不进它上方的空白

**English**

No new features.

The desktop lyrics card stopped at an invisible wall a little below the top of the screen,
even though there was clearly empty space above it.

The clamp that keeps the overlay on screen treated its two axes with two different rules. The
horizontal rule only asked for 48dp to remain touchable, so the card could move well past the
edges. The vertical rule required the *whole* window to sit below the status bar — so every
pixel above the system bar was off limits. One function, two models.

That was also inconsistent with the window's own flags: it is declared
`FLAG_LAYOUT_NO_LIMITS` and `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES`, both of which exist
precisely so a window may draw into those areas. Treating the system's "please inset by this
much" as "do not enter" made the flags pointless.

Both axes now follow one rule: the window may move past an edge, but 48dp of it must stay
visible. The card can sit against the top of the screen, or hang partly off it, and can still
always be grabbed back.

Two related fixes in the same area. The boundary maths is now a pure function with no
`WindowManager` dependency, covered by 22 parameterised tests (notch, landscape, split screen,
density 3 and 4, taller-than-screen windows, stale saved positions). And a layout change no
longer re-clamps the position: expanding the toolbar used to push the card down because the
window got taller and the ceiling dropped with it. The position is now only corrected when the
window ends up completely off screen, so a position you chose stays where you put it.

Note: existing saved vertical positions are kept as they are. The stored value is still a raw
pixel offset, so a position saved on one density will look slightly different on another —
changing that format would move every existing user's overlay, so it is left alone.

**中文**

本版**不含新功能**。

桌面歌词卡片停在离屏幕顶还有一段距离的地方，上方明明空着却拖不上去。

把悬浮窗限制在屏幕内的那段代码，对两个方向用了两套规则。横向只要求留 48dp 可点，
所以卡片可以大幅越界；纵向却要求**整个窗口**落在状态栏以下 —— 于是系统栏上方
每一个像素都成了禁区。同一个函数，两套模型。

这也和窗口自己的参数矛盾：它声明了 `FLAG_LAYOUT_NO_LIMITS` 与
`LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES`，这两个 flag 存在的意义**正是**
允许窗口画进那些区域。把系统的"建议内缩多少"当成"禁止进入"，等于声明了 flag 却不让它生效。

现在两个方向遵循同一条规则：窗口可以越过边界，但必须留 48dp 可见。
卡片可以贴着屏幕顶，也可以只露出一部分，但永远还能被拖回来。

同一处还有两个相关修正。边界计算抽成了不依赖 `WindowManager` 的纯函数，
配 22 个参数化测试（挖孔、横屏、分屏、density 3 与 4、比屏幕还高的窗口、
过期的保存位置）。另外布局变化不再重新夹位置 —— 展开工具栏时窗口变高、上限随之下降，
以前会把卡片往下推。现在只有当窗口完全跑出屏幕时才纠正，你摆的位置就留在你摆的地方。

说明：已有的纵向位置原样保留。存储的仍是裸像素偏移，所以在一种密度下保存的位置
换到另一种密度会略有差异 —— 改存储格式会让每个现有用户的悬浮窗位置发生跳动，
所以不动它。

---

## v1.19.104 · build182

### Fixes: instrumented test method names contained spaces / instrumented 测试方法名带空格

**English**

Build-only fix. No behaviour change beyond v1.19.103.

The generation test landed in `androidTest`, where methods are dexed — and D8 rejects names
containing spaces below DEX version 040. Kotlin compiles them, JVM unit tests accept them,
and the failure only appears in `dexBuilderDebugAndroidTest`. This project has hit the same
trap twice before; the check is now applied to the whole `androidTest` tree rather than the
file that happened to fail.

**中文**

仅构建修复。行为与 v1.19.103 相同。

代次测试放在了 `androidTest`，而那里的方法要被 dex —— D8 在 DEX 版本 040 以下拒绝含空格的
方法名。Kotlin 编译能过、JVM 单测也接受，只在 `dexBuilderDebugAndroidTest` 阶段炸。
这个坑本项目踩过两次；现在检查范围扩大到整个 `androidTest` 目录，
而不是只看出错的那个文件。

---

## v1.19.103 · build181

### 🔧 A failed lyrics channel was being recorded as "this song has no lyrics" / 一条歌词通道失败被记成了「这首歌没有歌词」

**English**

No new features. Three corrections from the second deep review.

**The QQ source flat-lined five different failures into one `null`.** `fetchQrc()` returned
`FetchOutcome?`, and every way the QRC channel could go wrong — HTTP failure, malformed
response, decryption failure, decrypted content that was not QRC — became the same `null` as
"this song genuinely has no word-by-word lyrics". `fetch()` then fell through to the plain
channel and let its result replace the signal entirely. So when the QRC channel was rate
limited and the plain channel happened to return nothing, the conclusion was "no lyrics" and
a three-day negative cache entry was written. For the next three days that song would never
retry the word-by-word channel.

Each of the five exits is now classified on its own. Only an empty `lyric` field — the
server's explicit answer — maps to "no lyrics"; everything else is "we did not manage to get
the data", which must not be cached as absence. A working plain fallback still succeeds: the
user gets line-level lyrics rather than an error.

**A failed song request could overwrite a newer stop.** Initialisation runs on a background
executor, and `stop()` can happen while it is still inside a Binder call. When that
initialisation then finished, it published `Ready` — overwriting the `NotStarted` that `stop`
had just set, while the listener had in fact been removed. The watcher now stamps every
initialisation and every stop with a monotonic generation and refuses to publish a result
whose stamp is no longer current.

**Controller registration failures were invisible.** When `registerCallback` failed the code
skipped that session silently. If every session failed, the scan still reported success, the
session count was still non-zero and the state was still `Ready` — while no playback update
would ever arrive. Failures are now counted per scan with the reason recorded, so this
"looks ready but is not" state is distinguishable from a healthy one.

**Tests**: the dual-channel merge has a truth table of its own (nine cases). The generation
guard is tested against the real field in an instrumented test, including that `stop()`
advances it exactly once per call.

**中文**

本版**不含新功能**。三处修正来自第二轮深度复审。

**QQ 源把五种不同的失败抹成了同一个 `null`。** `fetchQrc()` 返回 `FetchOutcome?`，
于是 QRC 通道的每一种失败 —— HTTP 失败、响应结构异常、解密失败、解密出来不是 QRC ——
都和"这首歌确实没有逐字歌词"变成同一个 `null`。随后 `fetch()` 落到明文通道，
让明文的结果**完全取代**了这个信号。结果就是：QRC 通道被限流、明文通道恰好返回空时，
结论是"没有歌词"，并写入了三天负缓存 —— 这三天里那首歌再也不会重试逐字通道。

现在五个出口各自归类。只有 `lyric` 字段为空 —— 服务端的明确答复 —— 才映射为
"没有歌词"；其余一律是"我们没能拿到数据"，不能被缓存成"不存在"。
明文通道成功时仍然算成功：用户拿到整行歌词，而不是一个错误。

**一次失败的取词可能覆盖掉更晚发生的停止。** 初始化在后台执行器上跑，`stop()`
可能在它还在 Binder 调用里的时候就发生了。那次初始化跑完后发布 `Ready` ——
覆盖了 `stop` 刚设的 `NotStarted`，而监听实际上已经被移除。现在每次初始化与每次停止
都会盖上一个单调递增的代次，结果提交前校验代次，过期就直接丢弃。

**Controller 注册失败完全不可见。** `registerCallback` 失败时代码静默跳过该会话。
若所有会话都失败，扫描仍报成功、会话数仍非零、状态仍是 `Ready` ——
但永远不会有播放更新到达。现在每轮扫描统计失败次数并记录原因，
这种"看起来就绪其实不工作"的状态可以被区分出来。

**测试**：双通道合并有独立真值表（9 个用例）。代次守卫在 instrumented 测试里
针对**真实字段**验证，包括"每次 stop 恰好推进一次"。

---

## v1.19.102 · build180

### Fixes: missing executor field and a missing flow import / 缺少执行器字段与 flow import

**English**

Build-only fix. No behaviour change beyond v1.19.101.

Rewriting `start()` replaced a range that also contained `ensureStarted` and `initExecutor`,
so the executor field disappeared while `ensureStarted` still referenced it. It is restored
with a note explaining that this thread deliberately has no `Looper` — the reason registration
must pass an explicit handler. `asStateFlow` was used without importing it.

**中文**

仅构建修复。行为与 v1.19.101 相同。

重写 `start()` 时替换的范围也吃掉了 `ensureStarted` 与 `initExecutor`，
于是执行器字段消失、而 `ensureStarted` 仍在引用它。已补回，并注明这条线程
**刻意没有 Looper** —— 这正是注册必须显式传 handler 的原因。
另外 `asStateFlow` 用了但没 import。

---

## v1.19.101 · build179

### 🔧 Playback detection stopped working after the background-init change / 后台初始化改动后播放检测失效

**English**

A regression introduced in v1.19.92, reported by the user installing v1.19.100: the current
track was never detected, the header said "playback detection not ready", and Retry did
nothing.

**Root cause.** v1.19.92 moved session-watcher setup off the calling thread onto a dedicated
background executor, so that `getActiveSessions` and controller registration would stop
occupying the main thread. That part was right. But `start()` still registered the active
sessions listener with the two-argument overload:

```kotlin
msm.addOnActiveSessionsChangedListener(listener, component)
```

With no handler supplied, that overload builds a default `Handler` on the **calling thread** —
and the executor thread has no `Looper`. So registration threw, and the surrounding
`catch (_: Throwable)` — commented as "some vendor ROM has a bug" — swallowed it. `linked`
was never set, so the UI showed "not ready" forever. v1.19.89 worked only because `start()`
happened to run on the main thread, where a default Handler can be constructed.

The listener is now registered with an explicit handler: the existing `callbackThread`, the
same thread that already dispatches `MediaController.Callback`. Setup still runs on the
background executor, callbacks still do not touch the main thread, and the three threads keep
their separate jobs.

**Second, independent fault.** `HomeScreen` did this:

```kotlin
MediaSessionWatcher.ensureStarted(context)   // submits a task
linked = MediaSessionWatcher.isLinked        // reads the result immediately
```

Once the call became asynchronous those two lines could only ever read `false`, and nothing
updated the value afterwards — not when setup succeeded, and not when the user tapped Retry.
That is why Retry appeared to do nothing. The watcher now publishes a state stream
(`NotStarted` / `Initializing` / `Ready` / `PermissionDenied` / `Failed`) and the UI subscribes
to it, so success clears the notice on its own and a single Retry is enough.

**Four things that are not the same thing.** Permission granted, listener registered, last
scan succeeded, and "a song is playing right now" used to collapse into one boolean. They are
now separate: a ready chain with no player is `Ready` and shows nothing, while a failed
registration is a real error. The notice no longer appears merely because nothing is playing.

**No silent failures.** Initialisation and registration failures are logged with type, message
and stack, and are visible as fields (`lastInitError`, `lastListenerRegistrationError`,
`lastSuccessfulScanAt`, `activeSessionCount`). The comment that blamed vendor ROMs is gone; it
was hiding our own threading bug.

The notice no longer uses a 1.5-second timer to fake progress — its text follows the real
state.

**中文**

这是 v1.19.92 引入的回归，用户装了 v1.19.100 后反馈：当前歌曲始终识别不到，顶部显示
"播放检测未就绪"，点重试也没反应。

**根因。** v1.19.92 把会话监听的搭建从调用者线程挪到专用后台执行器，目的是让
`getActiveSessions` 与 controller 注册不再占用主线程。这部分是对的。但 `start()` 里注册
活跃会话监听用的仍是两参数重载：

```kotlin
msm.addOnActiveSessionsChangedListener(listener, component)
```

不传 handler 时，这个重载会在**调用者线程**上构造默认 `Handler` —— 而执行器线程没有
`Looper`。于是注册抛异常，又被外层那句注释为"个别厂商 ROM 有 bug"的
`catch (_: Throwable)` 吞掉。`linked` 从未被置位，UI 就一直显示"未就绪"。
v1.19.89 之所以正常，只是因为那时 `start()` 恰好在主线程跑，默认 Handler 构造得出来。

现在注册时显式传入 handler：用已有的 `callbackThread`，也就是本来就在派发
`MediaController.Callback` 的那条线程。搭建仍在后台执行器上跑，回调仍不碰主线程，
三条线程各司其职。

**第二个独立故障。** `HomeScreen` 里是这么写的：

```kotlin
MediaSessionWatcher.ensureStarted(context)   // 只是提交任务
linked = MediaSessionWatcher.isLinked        // 立刻读结果
```

调用变成异步后，这两行只可能读到 `false`，而且之后再没有任何东西更新它 ——
搭建成功时没有，用户点重试时也没有。这就是"点重试没反应"的原因。
现在 watcher 发布状态流（`NotStarted` / `Initializing` / `Ready` / `PermissionDenied` /
`Failed`），UI 订阅它，于是成功会自己让提示消失，一次重试就够了。

**四件不是同一件事的事。** 权限已授予、监听已注册、上次扫描成功、当前真的有歌在放，
原先全挤在一个布尔量里。现在分开：链路就绪但没有播放器时是 `Ready`、什么都不显示；
注册失败才是真正的错误。提示不再仅仅因为"没在放歌"就出现。

**不再静默失败。** 初始化与注册失败都会记录类型、消息与堆栈，并可通过字段查看
（`lastInitError`、`lastListenerRegistrationError`、`lastSuccessfulScanAt`、
`activeSessionCount`）。那句把问题归咎于厂商 ROM 的注释已经删掉 ——
它掩盖的是我们自己的线程 bug。

提示也不再靠 1.5 秒定时器伪造进度，文案跟随真实状态。

---

## v1.19.100 · build178

### ✨ Appearance is now three categories instead of one long list / 外观页分成三个分类，不再是一张长列表

**English**

The appearance page had grown into everything that affects how the app looks — style, light
and dark, OLED black, accent colour, dynamic colour, font, language, predictive back, the
overlay switch, plus two entries into detailed pages. That is six or seven screens of
scrolling, and changing the font meant scrolling past three groups of switches first.

It is now a directory of three entries, each answering one question:

| Entry | Answers |
| --- | --- |
| Theme & color | What does the interface look like? |
| Text & language | How is text displayed? |
| Display & interaction | How does it behave with the system? |

**Why these three and not others.** The groupings follow what a person is trying to do, not
how the settings happen to be stored. Style, appearance mode and accent colour are all
"overall look" — changing one usually means touching another. Font and language are both
"text level" — people change the font when they change the language. The overlay and the back
gesture are both "talking to the system" and have nothing to do with visuals. Splitting by
field type (say, all switches together) would send someone hunting through unrelated toggles
just to change the accent colour.

**Three new icons**, drawn for this release in the same style as the existing category icons
(24dp grid, single-colour tint, outlined shape with a solid detail):

- theme — half a sun beside half a palette
- text & language — the letter A beside a character grid, on a baseline
- display & interaction — a floating card with a touch point

Arrows were deliberately avoided: an arrow would read as the fallback in "Lyric sources".

**Nothing about the settings themselves changed.** Light/dark still reads the app-wide
effective state rather than the stored manual value, toggling it still writes the target and
clears "follow system" in one update, the OLED option still appears only when the actual
theme is dark, and switching language still bumps the counter that refreshes the whole tree.
All four have been regressions before.

The back behaviour is unchanged: the three categories and the two detailed pages are siblings
under Appearance, so leaving any of them returns to Appearance.

**中文**

外观页此前收纳了所有影响"看起来怎样"的设置 —— 风格、明暗、OLED 纯黑、强调色、动态取色、
字体、语言、预测性返回、悬浮窗开关，再加两个详细设置入口。六七屏滚动，改个字体要先滚过
三组开关。

现在它是一个三入口的目录，每个入口回答一个问题：

| 入口 | 回答 |
| --- | --- |
| 主题与配色 | 界面长什么样？ |
| 文字与语言 | 文字怎么显示？ |
| 显示与交互 | 与系统怎么交互？ |

**为什么是这三组。** 分组依据是"人想做什么"，不是"设置存在哪个字段"。风格、明暗、
强调色都是"整体观感"——改一个往往要顺手改另一个；字体与语言都是"文字层面"——
人们常在换语言时一起换字体；悬浮窗与返回手势都是"跟系统打交道"，与视觉无关。
按字段类型分（比如所有开关放一组）会让想改强调色的人翻一堆无关开关。

**三个新图标**，为本次绘制，风格与现有分类图标一致（24dp 网格、单色 tint、
外轮廓描边 + 实心细节）：

- 主题与配色 —— 半个太阳 + 半个调色板
- 文字与语言 —— 字母 A + 汉字方格，压在一条基线上
- 显示与交互 —— 悬浮卡片 + 触点

刻意避开箭头：箭头会被读成"歌词源"里的回退语义。

**设置本身的逻辑一处未改。** 明暗仍读全局实际生效状态而不是持久化的手动值；
切换仍是一次写入目标值并清除跟随；OLED 仍只在实际为深色时出现；
切语言仍自增那个触发整树刷新的计数器。这四点此前都出过问题。

返回行为不变：三个分类与两个详细页都是外观下的同级页，从任一处返回都回到外观。

---
## v1.19.99 · build177

### Fixes: the body of the removed function was left behind / 被删函数的函数体留在原地

**English**

Build-only fix. No behaviour change beyond v1.19.98.

Removing `pruneDiskNow()` deleted its signature but not the single expression that made up
its body, leaving a stray statement inside the class.

This is the same mistake as the previous round's `isValidTimelineLyric` removal: deleting by
line rather than by balanced braces. The lesson was written down then and not applied here.

**中文**

仅构建修复。行为与 v1.19.98 相同。

删除 `pruneDiskNow()` 时把签名删了、却没删构成函数体的那一行表达式，
在类里留下一条游离语句。

这与上一轮删 `isValidTimelineLyric` 是**同一个错误**：按行删而不是按括号配平删。
当时已经把这条教训写下来了，这一轮却没有执行。

---

## v1.19.98 · build176

### Cleanup: dead code, an unused parameter, and documentation that no longer matched / 死代码、无用参数、与实现脱节的文档

**English**

No behaviour changes.

`pruneDiskNow()` was added in v1.19.88 and never called by anything — it is removed rather
than left as a second eviction entry point that does not do anything a caller would expect.
`writeCacheLocked` no longer takes the epoch: the check lives in the caller
(`CacheEpochGuard.writeIfCurrent`), and passing it down only made the function look as though
it validated something it did not.

`docs/NAV_TRANSITION_AUDIT.md` described the *plan* — reading `isRunning` off
`AnimatedContent`'s internal transition — while the shipped code counted frames for several
releases. A closing section now records where the implementation diverged and why, including
the `ShellTarget.None` background that was planned but deliberately not applied (it would have
covered the lyrics page, which is a permanent base layer underneath the overlays), and the
accessibility gap that the original audit did not consider.

The manifest keeps both `networkSecurityConfig` and `usesCleartextTraffic="false"`, with a
comment explaining why: the config takes precedence when present, but the flag remains the
platform-level default and is a second barrier rather than a leftover. Nothing is loosened.

**中文**

无行为变更。

`pruneDiskNow()` 在 v1.19.88 加入，从未被任何代码调用 —— 直接删除，而不是留作"第二个
淘汰入口"却做不到调用方期待的事。`writeCacheLocked` 不再接收 epoch：
校验在调用方（`CacheEpochGuard.writeIfCurrent`）已完成，往下传只会让这个函数
看起来在校验什么、其实没有。

`docs/NAV_TRANSITION_AUDIT.md` 描述的是**计划**（从 `AnimatedContent` 内部
transition 读 `isRunning`），而实际发布的代码连续几个版本都在数帧。文末新增一节，
记录实现偏离计划的地方与原因 —— 包括计划过但**刻意未做**的 `ShellTarget.None`
背景色（它会把歌词页盖住，而歌词页是所有覆盖层下面的常驻底板），
以及原审计完全没考虑的无障碍缺口。

Manifest 保留 `networkSecurityConfig` 与 `usesCleartextTraffic="false"` 两者，
并写明理由：配置存在时优先生效，但这个标志仍是平台层默认值，是第二道屏障而非遗留。
没有放宽任何东西。

---

## v1.19.97 · build175

### Fixes: missing TrackInfo import / 缺 TrackInfo import

**English**

Build-only fix. No behaviour change beyond v1.19.96.

**中文**

仅构建修复。行为与 v1.19.96 相同。

---

## v1.19.96 · build174

### Fixes: a declaration landed inside an argument list / 一条声明落在了实参列表里

**English**

Build-only fix. No behaviour change beyond v1.19.95.

The fourth flow added to `combine` was written as `val trackFlow = PlaybackMonitor.track,`
— a local declaration sitting where a value expression belongs, which the parser rejects.
It is now just `PlaybackMonitor.track`. The `OverlayInputs` fields are also read by name
rather than by destructuring order.

**中文**

仅构建修复。行为与 v1.19.95 相同。

给 `combine` 加第四个流时写成了 `val trackFlow = PlaybackMonitor.track,` ——
一条局部声明出现在本该是值表达式的位置，解析器直接拒绝。现在是
`PlaybackMonitor.track`。另外 `OverlayInputs` 改为按字段名读取，不再依赖解构顺序。

---

## v1.19.95 · build173

### Fixes: installing a font could destroy the working one, animation used wall-clock time, and an empty overlay window could appear / 装字体可能毁掉正在用的那个、动画用墙钟、空悬浮窗

**English**

No new features.

**A failed font install no longer takes the previous font with it.** The old code deleted the
existing font file *before* copying the new one, so every failure mode in between — a revoked
SAF permission, a full disk, the process being killed, a renamed zip that fails to parse —
left the user with no font at all. Installation now copies to a temporary file, verifies it
parses as a typeface, and only then swaps it in; the previous file is renamed aside rather
than deleted, and is renamed back if the swap fails. Every failure point returns to the
original state.

**The flowing-light animation measures time with a monotonic clock.** Frame pacing and the
elapsed-time accumulator used `System.currentTimeMillis()`. That is wall-clock time: an
automatic time sync or a manual change makes `now - last` jump by hours (the animation leaps)
or go negative (it runs backwards), and the frame throttle breaks the same way. All four
reads are interval measurements, never absolute times, so `elapsedRealtime()` is the correct
source.

**No overlay window without something to show.** The visibility check never looked at whether
a track existed, while the content composable returns early when it is null — so enabling the
overlay before playback, or after the player process died, produced an invisible window that
still consumed touches. The track is now part of the visibility decision, matching what the
content layer already did. Nothing about the setting changes: as soon as playback starts, the
window appears.

**中文**

本版**不含新功能**。

**字体安装失败不再连累正在用的那个。** 旧代码在拷贝新字体**之前**就删掉了原文件，
于是中间的每一种失败 —— SAF 权限被撤销、磁盘满、进程被杀、选到改名的 zip 解析不了 ——
都会让用户一个字体都不剩。现在先拷到临时文件、校验能解析成 typeface、才替换；
原文件是**改名备份**而不是删除，替换失败就改回去。任何一个失败点都能回到原状态。

**流光动画改用单调时钟计时。** 帧节流与 elapsed 累加用的是
`System.currentTimeMillis()`。那是墙钟：自动校时或手动改时间会让 `now - last`
突然跳几小时（动画瞬移）或变成负数（动画倒退），帧节流判据同样失效。
四处读取全部是**间隔测量**、从不用于绝对时间，所以 `elapsedRealtime()` 才是正确来源。

**没有内容就不该有窗口。** 可见性判断从不看是否存在曲目，而内容层在曲目为空时
直接返回 —— 于是在播放前打开悬浮窗、或播放器进程死掉之后，会出现一个看不见内容
却仍然吃触摸的窗口。曲目现在参与可见性判断，与内容层此前的行为一致。
设置本身不受影响：一旦开始播放，窗口就出现。

---

## v1.19.94 · build172

### Fixes: a partially failed search threw away the candidates it had already found / 部分搜索失败会丢掉已经拿到的候选

**English**

No new features.

A source searches several name variants concurrently — the original title, the traditional
form, an alias — and merges whatever comes back. If any one variant fails it also flags the
result as incomplete, so a source can legitimately return *three candidates and an
"incomplete" flag at the same time*. That is exactly what a timed-out traditional-name
variant next to a successful simplified-name query produces.

The caller checked the flag first: `if (outcome.failed) { record; continue }`. The candidates
were dropped before anything looked at them. With the other sources returning empty results,
the song was then judged to have no lyrics at all and a negative cache entry was written — for
a song whose lyrics were plainly available.

The order is now reversed: candidates are the fact, completeness is metadata about them. A
source that found candidates is used, and the incompleteness is recorded for diagnostics; only
a source with no candidates can be "incomplete" in a way that affects whether a negative cache
entry is justified. The decision lives in a small pure function that production code and tests
both call, so the rule cannot drift apart in two places.

The "did every source fail" check had the same flaw — a source that produced candidates was
still being counted as failed. It now only counts sources that failed *and* found nothing.

**中文**

本版**不含新功能**。

一个源会并发检索多个名称变体 —— 原名、繁体、别名 —— 再把返回的结果合并。
只要有任意一个变体失败，它同时也会把结果标记为"不完整"。所以一个源**完全可以
同时返回三个候选和一个"不完整"标记**。这正是"繁体名超时、简体名搜到了"的产物。

而调用方先看标记：`if (outcome.failed) { 记录; continue }`。候选在任何人看它之前
就被丢掉了。再加上其他源正常返回空，这首歌就被判定为完全没有歌词、写入了负缓存 ——
而它的歌词其实一直都能搜到。

现在顺序反过来了：候选是事实，完整性是关于这些事实的元信息。搜到候选的源照常使用，
不完整只记入诊断；只有"没候选"的源才能以影响负缓存判定的方式算作不完整。
这个判断放在一个小纯函数里，生产代码与测试都调它，规则不会在两处漂移。

"是不是所有源都失败了"那条判断有同样的毛病 —— 产出过候选的源仍被算作失败。
现在只统计**失败且什么都没找到**的源。

---

## v1.19.93 · build171

### Fixes: refresh requests could still be lost, despite an earlier fix claiming otherwise / 刷新请求仍会丢失，尽管上一版声称已修好

**English**

No new features.

`RefreshCoordinator` kept its execution slot and its "someone is waiting" flag under two
different synchronisation schemes: acquiring the slot was a CAS that took no lock, marking a
waiting request was an atomic write that took no lock, and only the hand-off used a lock.
That is not enough. A request can be marked during the hand-off, after the hand-off has
already decided nothing is waiting but before it releases the slot — the flag is set, nobody
is left to act on it, and the last refresh is dropped.

The three entry points are now one. `requestBegin()` takes the lock, and either claims the
slot or records that a request is waiting; `finishOrContinue()` takes the same lock and
either continues or releases. Because both use one lock, the interleaving above cannot
happen: the mark lands either before the check (and is consumed) or after the release (in
which case the marker *acquires* the slot instead of marking it).

Two supporting methods were added: `abandon()` for the error and cancellation paths, which
releases both flags so a waiting request can start over, and the `isInFlight()` / `hasPending()`
probes the state machine invariants are asserted against.

The previous round's comment claimed this had already been fixed by "combining the two steps
into one CAS loop". There was no CAS loop — only a lock in one of the three methods. The
comment described an intention that the code did not implement.

**中文**

本版**不含新功能**。

`RefreshCoordinator` 的执行权与"有人在等"标记跑在**两套同步方案**下：
抢执行权是不持锁的 CAS，标记等待是不持锁的原子写，只有交接用了锁。这不够。
一个请求可以在交接期间被标记 —— 交接已经判定"没人等"，但还没释放执行权 ——
于是标记被置上、却没有任何执行者去消费它，最后一次刷新就这样丢了。

三个入口现在合并成一个。`requestBegin()` 持锁，要么抢到执行权、要么记下有人在等；
`finishOrContinue()` 持同一把锁，要么继续、要么释放。两者共用一把锁，
上面那个交错就不可能发生：标记要么落在检查之前（被消费），要么落在释放之后
——那时它**取得执行权**，而不是标记。

另加两个配套方法：`abandon()` 供异常与取消路径使用，同时清掉两个旗标让等待的请求
重新发起；以及断言不变量用的 `isInFlight()` / `hasPending()`。

上一轮的注释声称这已经通过"把两步合并成一次 CAS 循环"修好了。代码里并没有 CAS 循环
——三个方法中只有一个用了锁。那条注释描述的是意图，不是实现。

---

## v1.19.92 · build170

### Fixes: foreground service start ordering, swallowed start failures, and the Android 15 timeout / 前台服务启动顺序、被吞掉的启动失败、Android 15 超时

**English**

No new features.

**Binder work no longer delays startForeground.** `onCreate()` used to call
`MediaSessionWatcher.ensureStarted()`, which synchronously runs
`MediaSessionManager.getActiveSessions()` plus a `MediaController` construction and callback
registration per session — on the main thread, and *before* `startForeground()` is reached in
`onStartCommand()`. Android gives a foreground service five seconds to call
`startForeground()`; that Binder work eats into it. Construction of the watcher now happens
after `startForeground()` and on a background thread.

**A rejected start is no longer silent.** `ensureStarted()` wrapped `startForegroundService()`
in a bare `runCatching`, so `ForegroundServiceStartNotAllowedException` — thrown when the
system refuses a background start, which Android 15 tightens further for apps holding
`SYSTEM_ALERT_WINDOW` unless a window is actually visible — disappeared without a trace. The
user saw lyrics not resuming; there was nothing to diagnose from. The failure is now recorded
with its exception type and reason. It is deliberately not retried: a refusal is a system
policy decision, an immediate retry is simply refused again. The correct recovery point is
the next time the app is in the foreground.

**The Android 15 timeout is handled.** `dataSync` foreground services are limited to six
hours of background running per 24 hours on API 35+. When the limit is reached the system
calls `Service.onTimeout`; a service that does not stop within seconds crashes with
`RemoteServiceException`. That method was not implemented. It now stops the service cleanly,
and the stop reason distinguishes a system timeout from a user-initiated stop so the UI can
tell them apart instead of reporting both as "off".

Note on the longer-term architecture: `specialUse` is the only type without a duration cap
that still describes what this service does, but it requires a written justification in Play
Console review. That is a product/policy decision, not a code one, so it is documented rather
than silently switched — see the audit doc.

**中文**

本版**不含新功能**。

**Binder 工作不再挤占 startForeground。** `onCreate()` 原来会调
`MediaSessionWatcher.ensureStarted()`，它同步执行 `MediaSessionManager.getActiveSessions()`
以及每个会话的 `MediaController` 构造与回调注册 —— 全在主线程，而且发生在
`onStartCommand()` 里那句 `startForeground()` **之前**。系统给前台服务的期限是五秒。
现在 watcher 的搭建移到 `startForeground()` 之后，并投到后台线程。

**被拒绝的启动不再静默。** `ensureStarted()` 原来用一个裸 `runCatching` 包住
`startForegroundService()`，于是 `ForegroundServiceStartNotAllowedException`
（系统拒绝后台启动时抛；Android 15 对持有 `SYSTEM_ALERT_WINDOW` 的应用进一步收紧，
要求确实有可见窗口）**消失得无声无息**。用户只看到歌词不恢复，没有任何可诊断的线索。
现在会记录异常类型与原因。刻意**不重试**：拒绝是系统策略，立刻重试只会被再拒一次；
正确的恢复时机是应用下次回到前台。

**处理了 Android 15 的超时。** API 35+ 上 `dataSync` 前台服务每 24 小时只能后台运行
六小时，达到上限时系统回调 `Service.onTimeout`，服务若不在几秒内停止会抛
`RemoteServiceException` 崩溃。这个方法此前没有实现。现在会干净地停止服务，
并且停止原因区分"系统超时"与"用户主动关闭"，UI 可以分辨，而不是两者都显示为"已关闭"。

关于长期架构：`specialUse` 是唯一既无时长上限、又仍然如实描述本服务用途的类型，
但它需要在 Play Console 审核时书面说明理由。那是产品/政策决策而非代码决策，
所以本轮只写进文档，不擅自切换 —— 详见审计文档。

---

## v1.19.91 · build169

### Fixes: wrong package for UiStyle, and an unsupported label parameter / UiStyle 包名写错、label 参数不存在

**English**

Build-only fix. No behaviour change beyond v1.19.90.

`UiStyle` lives in the `data` package, not `theme` — the import resolved nowhere, which also
made the `when` expressions look non-exhaustive. And `Transition.AnimatedContent` takes
`modifier`, `transitionSpec`, `contentAlignment`, `contentKey` and `content` — there is no
`label` parameter on that overload, unlike the top-level `AnimatedContent`.

**中文**

仅构建修复。行为与 v1.19.90 相同。

`UiStyle` 在 `data` 包而不是 `theme`，import 解析不到，连带 `when` 表达式被判定为不穷尽。
另外 `Transition.AnimatedContent` 的参数是 `modifier` / `transitionSpec` /
`contentAlignment` / `contentKey` / `content`——**没有 `label`**，与顶层
`AnimatedContent` 不同。

---

## v1.19.90 · build168

### Fixes: the transition lock was tying itself to a guessed duration, and the style split had been dropped / 交互锁建立在猜测的时长上，且风格分派被丢掉

**English**

No new features. Two regressions from the previous round, plus one gap in the lock itself.

**The MIUIX style had silently stopped being applied.** When the transition logic moved into
`ShellTransitionHost`, the `when (uiStyle)` branch did not come with it — both styles were
being animated with the M3 Expressive spring, and `styleSpringOffset()` became an unused
function. That is a real regression for anyone who picked MIUIX, and it matters beyond
looks: the MIUIX spring is softer and longer than the M3E one, which directly decides
whether the lock covers the whole animation.

**The lock was built on a guessed 500 ms.** Since `AnimatedContent` builds its own internal
transition, the previous implementation approximated "is the animation still running" by
counting 500 ms of frames. With only the M3E spring in use that happened to be long enough.
Restore the MIUIX split without changing the lock and the layer is removed while the old
page is still sliding — reintroducing exactly the bug this was meant to fix.

Both problems have one root cause and one fix: hold the transition ourselves and share it.
`Transition<T>.AnimatedContent(...)` is an overload that animates from a caller-supplied
transition instead of creating one internally, and the documentation states that enter, exit
and size animations created inside it are added to that transition. So the lock now asks
`transition.isRunning` — the animation system's own state — instead of counting frames.
There is no duration constant left to keep in sync, interruption and reversal are handled by
the animation system rather than by bookkeeping, and both springs are covered automatically.

**The lock only covered touch, not accessibility.** `performClick` dispatches
`SemanticsActions.OnClick` directly and never goes through pointer hit testing — the project's
own test comments say so. A `pointerInput` layer therefore cannot stop TalkBack from
activating the page that is sliding away. The blocker now also carries
`clearAndSetSemantics {}`, which empties its own semantics subtree and sits above the content,
so the outgoing page cannot be reached semantically. The layer is not composed at all once the
transition ends, so accessibility is unaffected outside transitions.

**Tests**: five added — MIUIX blocks during, MIUIX allows after, semantics click blocked
during, semantics click works after, and reverse transitions. Existing six are unchanged.

**中文**

本版**不含新功能**。上一轮留下两个回归，加上交互锁本身的一个缺口。

**MIUIX 风格已经悄悄失效。** 转场逻辑搬进 `ShellTransitionHost` 时，`when (uiStyle)`
那段没有一起搬 —— 两种风格都在用 M3 Expressive 的弹簧，`styleSpringOffset()` 变成
没人调用的函数。选 MIUIX 的用户拿到的是别家的动效语言，这是实打实的回归；而且它的
影响不止观感：MIUIX 弹簧比 M3E 更软、更久，**直接决定交互锁能不能覆盖完整动画**。

**交互锁建立在猜出来的 500ms 上。** `AnimatedContent` 内部自建 transition，
上一版只好用"累计 500ms 帧时间"来近似"动画是否还在跑"。只用 M3E 时这个数刚好够。
但如果只恢复 MIUIX 分派而不动锁，屏蔽层会在旧页还在滑动时就被撤掉 ——
**正好把要修的 bug 又请回来**。

两个问题同一个根因、同一个修法：**自己持有 transition，然后共享它**。
`Transition<T>.AnimatedContent(...)` 是一个重载，从调用方提供的 transition 驱动动画，
而不是自己新建；官方文档也写明它内部创建的 enter / exit / size 动画会注册到那条
transition 上。于是锁改为询问 `transition.isRunning` —— 动画系统自己的状态 ——
而不是数帧。不再有任何时长常量需要同步，中断与反向由动画系统处理而不是靠记账，
两种弹簧也自动都被覆盖。

**锁只盖住了触摸，没盖住无障碍。** `performClick` 直接派发
`SemanticsActions.OnClick`，**从不经过指针命中测试** —— 项目自己的测试注释就这么写的。
所以只有 `pointerInput` 的一层拦不住 TalkBack 去操作正在滑出的那一页。
屏蔽层现在额外带 `clearAndSetSemantics {}`：清空它自己的语义子树，同时位于内容之上，
于是退出的页面无法被语义命中。转场结束后这一层整个不渲染，因此转场之外无障碍不受影响。

**测试**：新增 5 项 —— MIUIX 转场期间拦截、MIUIX 转场结束后可点、
语义点击期间被拦、语义点击结束后可用、反向转场。原有 6 项不变。

---
## v1.19.89 · build167

### Fixes: backup rules had an illegal domain and tripped a release lint check / 备份规则用了非法 domain，触发了 release lint 拦截

**English**

The previous commit's backup rules failed `lintVitalRelease`, which blocks release builds.

Two mistakes, both from misunderstanding how the rules compose. `<include>` switches the
rule set to whitelist mode — anything not listed is excluded automatically. So the
`<exclude domain="cache">` lines were not only unnecessary, `cache` is not a legal backup
domain at all (the valid ones are `file`, `database`, `sharedpref`, `external`, `root` and
their `device_*` counterparts). Lint reported both the unexpected domain and, for the
`external` line, that the path was not inside any included path.

The rules now contain only the two includes — settings and custom fonts. The cache
directory cannot appear in a backup in the first place, so nothing needs excluding.

**中文**

上一个提交的备份规则让 `lintVitalRelease` 失败，而它会阻断 release 构建。

两个错误都来自对规则组合方式的误解。`<include>` 一出现，规则就是**白名单模式** ——
未列出的路径自动被排除。所以那几行 `<exclude domain="cache">` 不仅多余，
`cache` 本身**就不是合法的备份 domain**（合法的是
`file`、`database`、`sharedpref`、`external`、`root` 以及它们的 `device_*` 版本）。
Lint 同时报了两件事：domain 非法，以及 `external` 那条的路径不在任何 include 范围里。

现在规则里只剩两个 include —— 设置与自定义字体。缓存目录本来就不可能进备份，
不需要再排除。

---

## v1.19.88 · build166

### Fixes: cache statistics read before eviction finished, plus network and backup policy / 统计在淘汰完成前就被读取，以及网络与备份策略

**English**

No new features.

**The statistics could be read before eviction had run.** `requestDiskPrune()` started a
coroutine and returned immediately, so the caller's next line (re-reading the usage
figures) ran against the pre-eviction state — changing a capacity limit showed the old
numbers. It is now a `suspend` function that completes the eviction before returning, and
the caller's ordering (prune, then refresh) is what makes the displayed figure correct.
Starting an async task is not the same as having finished it.

**Cleartext HTTP is now off.** Every network endpoint the app actually calls was checked:
QQ Music, NetEase, Kugou, Kuwo, Lrclib and the GitHub release check — all HTTPS, including
the `Referer` headers. The only `http://` string in the source is in `AppVersion.kt`, where
it normalises a user-pasted repository URL and issues no request. A
`networkSecurityConfig` now states this explicitly per domain instead of relying on a
global flag.

**Backup keeps user data and drops cache.** `allowBackup` stays on — settings (all 46
fields) and imported custom fonts should survive a device change. The rules now exclude
`cache/`, which is a copy of network results rather than user data, and would otherwise add
hundreds of megabytes to a transfer only to be judged expired on arrival. Both the Android
12+ rules and the legacy `fullBackupContent` are provided so behaviour does not change
across a system upgrade.

**中文**

本版**不含新功能**。

**统计可能在淘汰跑完之前就被读取。** `requestDiskPrune()` 启动一个协程后立刻返回，
于是调用方的下一行（重读占用）读到的是淘汰**之前**的状态 —— 改容量上限后
界面显示的还是旧数字。现在它是 `suspend` 函数，返回时淘汰确实已完成；
调用方"先清理、再刷新"的顺序才让显示的数字正确。**启动异步任务不等于它已经完成。**

**明文 HTTP 已关闭。** 逐个核对了应用真正发起的全部网络端点：
QQ 音乐、网易云、酷狗、酷我、Lrclib 与 GitHub 版本检查 —— 全部 HTTPS，
连 `Referer` 头也是。源码里唯一的 `http://` 字符串在 `AppVersion.kt`，
那是归一化用户粘贴的仓库地址、不发起任何请求。现在用 `networkSecurityConfig`
按域名显式声明，而不是依赖一个全局开关。

**备份保留用户数据、丢弃缓存。** `allowBackup` 保持开启 —— 设置（46 个字段）
与用户导入的自定义字体应当跟随换机。规则现在排除 `cache/`：它是网络结果的副本
而不是用户数据，留着只会让传输多出几百 MB，而且到达时就已经被 TTL 判过期。
Android 12+ 规则与旧版 `fullBackupContent` 都提供了，避免系统升级前后行为变化。

---

## v1.19.87 · build165

### Fixes: the interaction lock never actually rendered / 交互锁其实从未渲染

**English**

The previous commit's transition guard was dead code, and only the instrumented test
revealed it.

The condition was derived from `updateTransition(...).isRunning` with a placeholder
`animateFloat` whose value was `if (it == null) 0f else 1f`. Every non-null target yields
the same value, so nothing ever animated, `isRunning` stayed false, and the blocking layer
was never composed — taps went straight through, exactly as before the fix.

It is now a `LaunchedEffect(target)` that sets a flag, waits 500 ms on the animation frame
clock, then clears it. The correctness under interruption comes from structured
concurrency rather than bookkeeping: changing the target cancels the previous effect, so
its "clear" never runs and only the last one can turn the guard off. The wait uses
`withFrameNanos` instead of `delay` because the test clock advances animation frames, not
the coroutine dispatcher — mixing the two makes the guard's state disagree with the
animation it is supposed to cover. 500 ms is deliberately longer than the spring
(≈350–450 ms): blocking a few extra frames is invisible, whereas dropping the guard early
lets the final tap through.

**中文**

上一个提交里的转场保护是**死代码**，只有 instrumented 测试才暴露出来。

判据取自 `updateTransition(...).isRunning`，配一个占位的
`animateFloat`，取值是 `if (it == null) 0f else 1f`。所有非 null 目标都得到同一个值，
于是没有任何动画启动，`isRunning` 恒为 false，屏蔽层**从未被组合** ——
点击照旧穿透，与修复前完全一样。

现在改为 `LaunchedEffect(target)`：置标志、在动画帧时钟上等 500ms、再清除。
中断时仍正确，这一点由**结构化并发**保证而不是靠记账：目标一变，上一个 effect 被取消，
它那句"清除"永远不会执行，只有最后一个能把保护关掉。等待用 `withFrameNanos`
而不是 `delay`，因为测试时钟推进的是动画帧、不是协程调度器 —— 两者混用会让
保护状态与它本该覆盖的动画不同步。500ms 刻意长于弹簧（约 350~450ms）：
多屏蔽几帧用户看不出来，而提早撤掉会让最后一次点击漏过去。

---

## v1.19.86 · build164

### Fixes: androidTest method names with spaces cannot be dexed / androidTest 里带空格的方法名无法 dex

**English**

Test-only change. No production behaviour differs from v1.19.85.

Kotlin allows `fun \`some description with spaces\`()` and JVM unit tests accept it, so
the six UI tests in the previous commit compiled fine. But androidTest classes get dexed,
and D8 rejects method names containing spaces below DEX version 040 — the build failed at
`dexBuilderDebugAndroidTest`, after Kotlin compilation had already succeeded. The methods
are now plain camelCase, with the readable phrasing kept in each test's KDoc.

**中文**

仅测试改动。生产行为与 v1.19.85 相同。

Kotlin 允许用反引号包裹带空格的方法名，JVM 单元测试也接受，所以上一个提交里的
六个 UI 测试编译是通过的。但 androidTest 的 class 要经过 dex，而 D8 在 DEX 版本 040
以下拒绝含空格的方法名 —— 构建于是失败在 `dexBuilderDebugAndroidTest`，
此时 Kotlin 编译早已成功。现在方法名改为普通 camelCase，可读的表述保留在各测试的 KDoc 里。

---

## v1.19.85 · build163

### Fixes: UI test compile error and one assertion that could never fail / UI 测试编译错误与一条永远不会失败的断言

**English**

Test-only change. No production behaviour differs from v1.19.84.

`assertDoesNotExist` is a member of `SemanticsNodeInteraction`, not a top-level extension,
so importing it failed to resolve. A helper that computed absolute coordinates was also
replaced with `performTouchInput` on the node itself — simpler, and it still exercises real
pointer dispatch rather than the semantics action. One loop wrapped its blocker assertion
in `runCatching`, which swallowed the failure and made the check meaningless; it now
asserts directly.

**中文**

仅测试改动。生产行为与 v1.19.84 相同。

`assertDoesNotExist` 是 `SemanticsNodeInteraction` 的成员函数而非顶层扩展，
import 它导致解析失败。另外把一段手算绝对坐标的辅助函数改为在节点上直接
`performTouchInput` —— 更简单，而且仍然走真实指针分派而不是语义动作。
还有一处循环把屏蔽层断言包在 `runCatching` 里，失败被吞掉、检查等于没有意义；
现在直接断言。

---
## v1.19.84 · build162

### Fixes: taps landing on the page that is sliding away / 点击落在正在滑出的那一页

**English**

No new features. The lyric page's bottom-right buttons could open the wrong settings page,
and the cause was not the buttons.

**What was actually happening.** `AnimatedContent` composes the outgoing and incoming
content *simultaneously* while transitioning — both are live composable trees whose
`clickable` and `pointerInput` work normally. The exit animation moved the old page only
one third of the screen width, so two thirds of it stayed right where the user was
tapping. The bottom-right corner of the screen overlays the lower rows of the settings
list, and `ABOUT` / `LAB` sit adjacent near the end of that list — which is why tapping
"sources" opened the lab and tapping "settings" opened about. The taps were not corrupt;
they were landing on a different page that was still there.

`contentKey` cannot help here. It governs content identity and state reuse so that
`Sub(ABOUT)` → `Sub(LAB)` does not reuse a slot and read the previous page's enum. That
was a real fix in its own right, but it has nothing to do with input isolation. Likewise
`alpha = 0` only affects drawing — a fading-in row is fully clickable.

**The fix.** A transition host now wraps the content and, while a transition is running,
overlays a full-screen layer that consumes the entire pointer sequence (down, move, up).
Three details matter: the condition is the animation system's own `isRunning` rather than
a hand-maintained flag (which goes wrong when a transition is interrupted, reversed, or
chained); the layer is declared *after* the content so it receives events first; and it
consumes rather than buffers, so a tap during a transition is discarded instead of
replayed afterwards. The exit animation now slides the old page fully off-screen as well,
so there is no frame where a freshly removed blocker reveals a half-visible clickable page.

**Tests.** The transition host is now a standalone composable, so it can be driven in
instrumented Compose tests without starting the whole activity (which needs MediaSession,
notification access and a foreground service). The tests use real touch coordinates
instead of `performClick` — the latter dispatches the semantics action directly and would
pass regardless of whether anything is blocking.

**中文**

本版**不含新功能**。歌词页右下角两个按钮会打开错误的设置页，而原因不在按钮。

**实际发生的事。** `AnimatedContent` 在转场期间会**同时组合**退出与进入的两个内容 ——
两者都是活的 composable 树，`clickable` 与 `pointerInput` 全都正常工作。退出动画
只把旧页移出**三分之一屏宽**，于是它还有三分之二停在用户正在点的地方。屏幕右下角
正好压在设置列表靠后的几行上，而 `ABOUT` / `LAB` 在枚举里相邻且靠后 ——
这就是"点歌词源进了实验室、点设置进了关于"的由来。点击事件没有错乱，
它只是**落在了另一页上**，而那一页还在原处。

`contentKey` 在这里帮不上忙。它管的是内容身份与状态复用，避免
`Sub(ABOUT)` → `Sub(LAB)` 复用同一槽位读到上一个页面的枚举 —— 那是它自己的一次
真实修复，但与输入隔离无关。同理 `alpha = 0` 只影响绘制，正在淡入的那一行完全可点。

**修复。** 现在由转场外壳包裹内容，转场进行时在其上叠加一层**消费整条指针序列**
（down / move / up）的全屏层。三个细节是关键：判据用动画系统自己的 `isRunning`
而不是手工维护的布尔量（后者在中断、反向、连续切换时会失准）；该层声明在内容
**之后**，因而先收到事件；它是消费而不是缓冲，所以转场期间的点击被作废、
不会在之后回放。退出动画也改为把旧页完全滑出屏幕，于是不存在
"刚撤掉屏蔽层就露出半截可点页面"的那一帧。

**测试。** 转场外壳现在是独立 composable，可以在 instrumented 测试里直接驱动，
不必启动整个 Activity（那需要 MediaSession、通知权限与前台服务）。测试使用
**真实触摸坐标**而不是 `performClick` —— 后者直接派发语义动作，
无论有没有东西在拦截都会"成功"。

---
## v1.19.83 · build161

### Fixes: fallback assertions were reading only the hit slot / 降级断言只读了 hit 槽

**English**

Test-only fix. Two tests in  assert that a timestamp-less lyric is
returned as a *fallback*, but after the entry point was split into  and 
they were reading only  — which is null by definition for a fallback, so the
assertions failed even though production behaved correctly. They now read
.

A third test asserts that placeholder text is *not* returned as a fallback; it previously
asserted only on , which was null regardless and therefore proved nothing. It now
checks both slots.

**中文**

仅测试修复。 里有两条测试断言无时间轴的歌词应作为**降级**返回，
但入口拆成  /  之后它们只读了  —— 对降级结果来说  必然是 null，
于是断言失败，而生产行为其实是对的。现在改读 。

第三条测试断言占位歌词**不**作为降级返回，原来只断言  为 null ——
那本来就恒为 null，什么都没证明。现在两个槽都检查。

---

## v1.19.82 · build160

### Fixes: second test file still calling the removed entry point / 第二个测试文件仍在调已删的入口

**English**

Build-only fix. v1.19.79 removed the old single-round  entry point after
confirming production had no callers, but  was also using it —
the earlier check only matched one call pattern. Its eleven call sites now use
; the assertions themselves were already correct and are
unchanged. A comment in  that referred to the removed function
was updated too.

**中文**

仅构建修复。v1.19.79 确认生产零调用后删掉了旧的单轮  入口，
但  也在用它 —— 之前的检查只匹配了一种写法。
它的 11 处调用现在改用 ；断言本身是对的，未作改动。
 里提到该已删函数的注释也一并更新。

---

## v1.19.81 · build159

### Fixes: missing Box import after the gesture split / 手势拆分后漏了 Box import

**English**

Build-only fix. v1.19.79 moved the window-drag gesture onto a parent Box node so it no
longer competed with the scroll gesture on the same node, but the  import had been
dropped earlier (it was unused back then) and was not re-added. No behaviour change.

**中文**

仅构建修复。v1.19.79 把拖窗口手势移到父级 Box 节点，以消除它与滚动在同一节点上的竞争；
但  的 import 在更早一轮被当作无用删掉了，没有加回来。行为无变化。

---

## v1.19.80 · build158

### Fixes: leftovers from the previous commit / 上一提交的残留

**English**

Build-only fix. No behaviour change beyond v1.19.79.

Removing  deleted the signature line but left its body behind, so
the following declaration was parsed as a stray expression. Two 
imports were also missing. The result helper in the memory cache was renamed to
 so it no longer looks identical to the extension function it delegates
to (both compiled fine, but the call site read as if it were recursive).

**中文**

仅构建修复。行为与 v1.19.79 相同。

删除  时只删了签名行、留下了函数体，
导致紧随其后的声明被解析成游离表达式。另外漏了两处
 的 import。内存缓存里的结果判定函数改名为
，不再与它委托的扩展函数同名
（两者能正常编译，但调用点读起来像是递归）。

---

## v1.19.79 · build157

### Fixes: settings that never ran, a refresh that could be lost, and a layout that could not scroll / 从未运行的设置、会丢失的刷新、无法滚动的布局

**English**

No new features. Several of the four cache sliders and the floating-window layout were
wired to code that never actually executed.

**The capacity sliders now trigger eviction.** The debounce listener had its
`LaunchedEffect` keyed on the very state it was watching, so changing a value tore the
effect down, the rebuilt flow emitted the new value once, and `drop(1)` discarded that
only emission — the collect block never ran, not once. Lowering the file limit from 500 to
20 did nothing until the process restarted. The listener is now created once per screen
and the "did it actually change" decision moved into a small production class that the
tests drive directly.

**Clearing caches updates the numbers on screen.** The settings page's comment claimed
maintenance reported back after clearing, but the composable took no callback at all. It
does now, and the usage figures are re-read from disk afterwards. The unused
`lyricCacheStats()` helper was deleted rather than left as a second way to build a cache
instance.

**A refresh request can no longer be lost.** Releasing the execution slot and checking
for pending work were two separate operations, so a request arriving in between marked
itself pending and then had nobody left to run it. Those two steps are now one atomic
handoff: either the current runner continues, or the slot is released with nothing
pending.

**Clearing the cache can no longer be undone by an in-flight request.** The epoch was
captured after the converter warm-up, so a request that started before a clear could read
the post-clear epoch and write its result anyway. It is captured at the very entry point
now, and the epoch check plus the write happen inside one critical section instead of
being separated by a window.

**An expiring read no longer deletes a newer entry.** Expiry was judged outside the lock
and then removed by key unconditionally, so a concurrent write could be deleted by a read
that had already decided the *old* entry was stale. Removal is now conditional on the
entry still being the same object.

**The floating window can always reach its own buttons.** The colour panel's fixed
overhead was estimated at 110dp; measuring the actual component structure gives about
166dp (the panel header and the colour preview were not counted at all). Because that
constant also drove the "do we need to scroll" threshold, heights between roughly 310 and
366dp were judged *not* to need scrolling and overflowed. Scrolling is now always present
— short content simply does not scroll — and dragging the window was moved to a parent
node so the scroll gesture and the window drag no longer compete for the same events on
the same node.

**Also**: pinned-source results are now read from the in-memory cache instead of only
being written to it; the per-track lock map became a fixed 64-shard array (it grew without
bound and could never be pruned safely); `isValidTimelineLyric`, the old `select()` entry
point and a stale `CacheAdmissionTest` reference are gone; two `!!` unwraps on translations
became local vals; the two copies of the plain-text check became one; and a failed cache
write no longer counts toward the eviction threshold.

**中文**

本版**不含新功能**。四个缓存滑块与悬浮窗布局中有几处接的是从未真正执行的代码。

**容量滑块现在真的会触发淘汰。** 那段防抖监听的 `LaunchedEffect` 把 key 建在了它自己
要监听的状态上 —— 值一变 effect 就被拆掉，重建的 flow 只发射一次新值，又被 `drop(1)`
丢掉，于是 collect 块**一次都没执行过**。把文件上限从 500 改成 20，在进程重启前什么都
不会发生。现在监听整个页面只建一次，"值到底变没变"的判断移进一个小生产类，测试直接驱动它。

**清理缓存后数字会更新。** 设置页注释声称维护板块清理后会回调，但那个 composable
**根本没有参数**。现在有了，清理后重新从磁盘读取占用。没人用的 `lyricCacheStats()`
被删掉，而不是留着当"第二种创建缓存实例的方式"。

**刷新请求不会再丢失。** "释放执行权"和"检查有没有待处理请求"是两个独立操作，
落在这中间到达的请求会把自己标为 pending，然后**没有执行者来消费它**。
现在这两步是一次原子交接：要么当前执行者继续，要么带着"无待办"释放。

**清理不会再被在途请求撤销。** epoch 原先在词表预热**之后**才取，于是清理前发起的
请求可能读到清理后的新值、照样把结果写下去。现在在函数入口就取，且"校验 epoch + 写入"
在同一临界区内完成，不再有窗口。

**过期读取不会删掉更新的条目。** 过期判断在锁外做、然后无条件按 key 删除，
并发写入可能被一次"已经判定旧条目过期"的读取删掉。现在删除前要求该 key 仍是同一个对象。

**悬浮窗永远能触到自己的按钮。** 色轮面板的固定高度开销原估 110dp，按实际组件结构测量
约 166dp（面板顶栏和颜色预览这两块**完全没算**）。而那个常量同时决定"要不要滚动"的
阈值，于是在约 310~366dp 之间会被判为**不需要滚动**从而溢出。现在滚动始终存在
（内容短就不会滚），拖窗口手势移到父节点，滚动与拖窗口不再在同一节点抢同一批事件。

**其他**：pin 来源的结果现在会从内存缓存读，而不只是往里写；按曲目的锁表改成固定的
64 分片数组（原来无界增长且无法安全回收）；`isValidTimelineLyric`、旧 `select()` 入口
与一处失效的 `CacheAdmissionTest` 引用已删除；两处翻译的 `!!` 改为局部变量；
两份纯文本判据合并为一处；写入失败不再计入淘汰阈值。

---

## v1.19.78 · build156

### Fixes: settings page now reports and enforces the same files / 设置页现在报告并约束同一批文件

**English**

No new features. This closes the loop on the cache sliders.

**The usage figure describes the lyrics cache, not the whole cache directory.** It used
to sum everything under `cacheDir` — dominated by cover images — while the limits only
managed `cacheDir/lyrics`. A phone with 100 MB of covers and a few hundred KB of lyrics
would show "100 MB used" next to a 20 MB limit and never evict anything. It now shows
lyric bytes / file count against the configured caps, and says explicitly that covers are
not counted.

**Lowering a limit takes effect immediately.** The two capacity sliders previously only
affected the next process start. Changing either one now triggers a debounced eviction
(400 ms after the user stops dragging, so a drag does not fire dozens of directory scans)
and the usage figure refreshes afterwards.

**The README no longer claims a 30-day default.** The lyric cache lifetime has defaulted
to *unlimited* since it became configurable; the disk table still said 30 days. The table
now states unlimited, notes that the two disk lifetimes are independent, and documents
that eviction is access-based while expiry is creation-based.

**中文**

本版**不含新功能**。把缓存滑块的闭环补齐。

**占用数字描述的是歌词缓存，不是整个缓存目录。** 原来统计 `cacheDir` 下所有东西
（大头是封面图），而容量上限只管 `cacheDir/lyrics`。封面 100MB、歌词几百 KB 的手机，
会显示"已用 100MB"配一个 20MB 的上限，却永远不会淘汰任何东西。现在显示的是
歌词字节数 / 文件数 对照配置的上限，并明确标注不含封面。

**调小上限立即生效。** 两个容量滑块原来只影响下次进程启动。现在改动任一项都会触发
一次防抖淘汰（用户停手 400ms 后，避免一次拖动触发几十次目录扫描），完成后刷新占用数字。

**README 不再声称默认 30 天。** 歌词有效期自从可配置以来默认就是**无限**，
而磁盘表格还写着 30 天。现在表格写明无限，并说明两个磁盘有效期相互独立、
淘汰按访问时间而过期按创建时间。

---

## v1.19.77 · build155

### Fixes: disk cache tests were not feeding the TTL they asserted on / 磁盘缓存测试没有把被断言的 TTL 喂进去

**English**

Test-only change. No production behaviour differs from v1.19.76.

Eight disk-cache tests constructed the cache with the default policy and then created a
local `Settings(cacheTtlDays = 30, ...)` at the assertion site -- but `read()` obtains its
settings from the policy lambda passed to the constructor, not from anything at call time.
So every one of those tests was reading with the *default* lifetime (unlimited), and any
assertion about expiry could never hold. A `cacheWithTtl(...)` helper now wires the
lifetime into the constructor, which is where the code actually reads it.

This is worth stating plainly: the assertions were right, the *setup* was wrong. The
failure looked like "the fix does not work" when in fact the test never exercised the
parameter at all.

**中文**

仅测试改动。生产行为与 v1.19.76 相同。

八个磁盘缓存测试用默认 policy 构造缓存，然后在断言处另建了一个局部
`Settings(cacheTtlDays = 30, ...)` —— 但 `read()` 的 settings 来自**构造时传入的
policy lambda**，不是调用时的任何东西。于是这些测试实际上都在用**默认有效期
（不限）**读取，任何关于过期的断言都不可能成立。现在用 `cacheWithTtl(...)`
把有效期接到构造函数里 —— 那才是代码真正读取它的地方。

这点值得直说：断言是对的，**构造错了**。失败看起来像"修复没生效"，
实际是测试根本没把那个参数喂进去。

---

## v1.19.76 · build154

### Fixes: build errors from the cache rework, plus disk TTL/LRU/capacity tests / 缓存改造的编译修复 + 磁盘 TTL/LRU/容量测试

**English**

Fixes compile errors introduced by the previous two commits and adds the disk-side
regression tests. No behaviour change beyond what v1.19.74/v1.19.75 already described.

Compile fixes: `AsyncPrune` was missing its coroutine import; the settings snapshot
returns `Settings` directly (not wrapped); the performance stage constant is
`DISK_CACHE`, not `CACHE`; and `LyricCacheStats` had been inserted *inside*
`LyricDiskCache` instead of beside it.

**中文**

修复前两个提交引入的编译错误，并补上磁盘侧的回归测试。
除 v1.19.74/v1.19.75 已说明的内容外，行为无变化。

编译修复：`AsyncPrune` 缺协程 import；设置快照直接返回 `Settings`（无包装层）；
性能阶段常量是 `DISK_CACHE` 而非 `CACHE`；`LyricCacheStats` 被误插到
`LyricDiskCache` **类内部**而不是类旁边。

---

## v1.19.75 · build153

### Fixes: real disk LRU, runtime capacity upkeep, honest cache figures / 真正的磁盘 LRU、运行期容量维护、诚实的缓存数字

**English**

No new features. The disk cache claimed to evict "least recently used" but evicted
"least recently written", the two capacity sliders only took effect after a process
restart, and the "currently used" figure on the settings page measured a different set
of files than the sliders controlled.

**Eviction is now actually access-based.** Reads never updated a file's timestamp, so
`prune()` sorted by *write* time: a song played every day could be evicted while a cache
entry written once and never used again stayed. Reads now mark the file's access time,
and eviction sorts by it. The trap here is that the old code also used that same
timestamp to decide expiry — so naively touching it on read would have made every cache
entry immortal. Creation time (`ts` inside the JSON) now governs expiry only, and file
mtime governs eviction only; the two are fully separated.

**Capacity is enforced while the app runs.** `prune()` used to run once, at startup. Change
500 files to 50 and nothing happened until the next process start — and a foreground
service can keep the process alive for days. Writes are now counted and trigger a
background prune every eighth write, with a guard so two prunes never scan the same
directory at once. Eight is a deliberate trade-off: at a 500-file cap it bounds the
overshoot to eight files while cutting the scan rate to one eighth.

**The settings page no longer lies about usage.** `CacheCleaner.sizeBytes()` summed the
whole `cacheDir`, which Coil's cover images dominate, while eviction only managed
`cacheDir/lyrics`. A 100 MB cover cache with a few hundred KB of lyrics would display
"100 MB used" and never trip a 20 MB lyric limit. The lyric cache now reports its own
counts through the same filter eviction uses.

**"Clear all caches" now clears the lyric memory cache too.** It previously cleared Coil
and the cache directory but left the 64-entry in-memory LRU intact, so after clearing,
other songs still resolved from stale memory. Clearing also bumps a cache epoch, so a
lyric request that was already in flight when the user hit clear cannot write its result
back and quietly undo the clear.

**Pinned-source results no longer leak into automatic search.** A pinned result was
written under the same key automatic matching reads, so unpinning a source and getting a
poor result meant automatic search hit that result forever and never tried the eight-round
match. Pinned results now live under `forced:<sourceId>:<key>`, which also means pinning a
different source no longer reuses the previous source's result.

**Time anomalies are handled explicitly.** A missing or non-positive creation timestamp
counts as invalid; a negative age (system clock moved backwards) also counts as invalid.
Both degrade to "no cache" — one extra network call — rather than silently treating a
corrupt entry as permanently valid.

**Stale temp files are reclaimed.** Temp files are excluded from capacity accounting by
design, which also meant they could never be evicted and would accumulate forever after a
process kill. Startup now removes temp files older than a minute; at that point the
current process has not yet written any cache, so no live write can be hit.

**中文**

本版**不含新功能**。磁盘缓存声称淘汰"最久未使用"，实际淘汰的是"最久未写入"；
两个容量滑块要等进程重启才生效；设置页的"当前占用"统计的是另一批文件。

**淘汰现在真的按访问时间。** 读取从不更新文件时间戳，于是 `prune()` 排的是**写入**
时间：每天播的歌可能被删，而只写了一次再没用过的却留着。现在读取会更新访问时间，
淘汰按它排序。这里的陷阱是——旧代码用的**同一个时间戳**来判定过期，
所以"读取时顺手 touch 一下"会让所有缓存**永不过期**。现在创建时间（JSON 里的 `ts`）
只负责过期，文件 mtime 只负责淘汰，两者彻底分开。

**运行期间就会执行容量限制。** `prune()` 原来只在启动时跑一次。把 500 个文件改成 50 个，
在下次启动前什么都不发生 —— 而前台服务能让进程活好几天。现在写入会计数，
每 8 次触发一次后台 prune，并有防重入保护，两个 prune 不会同时扫同一目录。
取 8 是有意的折中：500 上限下最多超额 8 个文件，扫描频率降到 1/8。

**设置页不再虚报占用。** `CacheCleaner.sizeBytes()` 统计整个 `cacheDir`
（大头是 Coil 封面），而淘汰只管 `cacheDir/lyrics`。封面占 100MB、歌词只有几百 KB 时，
界面显示"已用 100MB"，却永远不会触发 20MB 的歌词上限。现在歌词缓存用与淘汰
完全相同的过滤口径报告自己的数字。

**「清理全部缓存」现在也会清歌词内存缓存。** 之前清了 Coil 和缓存目录，
却把 64 条内存 LRU 留在原地，所以清理完切到别的歌仍命中旧的缓存。
清理还会递增一个缓存代号，于是"清理时已经在飞的取词请求"无法把结果写回去、
悄悄撤销这次清理。

**pin 的结果不再泄漏进自动搜索。** pin 的结果写在自动搜索读的同一个 key 上，
于是取消 pin 拿到较差结果后，自动搜索会永远命中它、再也不跑八轮匹配。
现在 pin 的结果放在 `forced:<sourceId>:<key>` 下，这也意味着换 pin 到另一个源
不会复用前一个源的结果。

**时间异常有明确处理。** 创建时间戳缺失或非正数 → 视为无效；
年龄为负（系统时间被往回调）→ 也视为无效。两者都降级成"无缓存"（多联网一次），
而不是悄悄把损坏条目当成永久有效。

**残留临时文件可回收。** 临时文件按设计不参与容量统计，这也意味着它们永远不会
因超限被删，进程被杀后会一直累积。启动时现在会删除超过一分钟的临时文件；
此刻本进程还没写过任何缓存，不会误伤活跃写入。

---

## v1.19.74 · build152

### Fixes: the four cache sliders now actually govern the cache / 四个缓存滑块真正约束整个缓存

**English**

No new features. Every one of the four cache settings under **Settings → Advanced**
previously managed only part of the cache, or nothing at all.

**The memory cache ignored its own expiry.** It was a bare
`LinkedHashMap<String, LyricResult>` — no timestamp. `memoryGet` returned on hit without
consulting `CachePolicy`, so with a one-day lyric lifetime and a process that stays alive
for longer (trivial with a foreground service) replaying a song handed back a result that
had expired a day ago. The negative cache behaved the same, which is why unresolved songs
could stay "no lyrics" forever: `retryIfUnresolved()` uses `forceRefresh = false` and kept
hitting the stale negative entry. Entries now carry a monotonic creation time and are
judged against the positive/negative lifetime on every read; an expired entry is dropped
individually rather than clearing the whole list. The lifetime is read from settings on
each access, so moving a slider takes effect on the next lookup instead of the next
process start.

**Two lifetimes, actually two.** Positive results (with a timeline) use the lyric
lifetime; negative results use their own, longer default. They are evaluated separately —
a three-day negative entry is no longer killed by a one-day positive lifetime.

**Plain-text results stay out of the cache.** A result with text but no timestamps is a
fallback, not a hit; caching it would permanently forfeit the chance of finding a
scrollable version later.

**Also in this release**: `CacheCleaner.sizeBytes()` measured the whole `cacheDir` (which
Coil's cover images dominate), while eviction only managed `cacheDir/lyrics` — so the
"currently used" figure and the two capacity sliders were never talking about the same
files. That is corrected in the following commit together with real access-based
eviction.

**中文**

本版**不含新功能**。**设置 → 高级**里的四个缓存设置，此前每一个都只管住了缓存的一部分，
或者完全没起作用。

**内存缓存不认自己的有效期。** 它原来是一个裸的
`LinkedHashMap<String, LyricResult>`——不带时间戳。`memoryGet` 命中就返回，
从不查 `CachePolicy`。于是把歌词有效期设为一天、而进程连续活着超过一天
（有前台服务，这很容易），再播那首歌就会拿到**一天前就已过期**的结果。
负缓存完全一样，这正是"某首歌永远显示没歌词"的成因：`retryIfUnresolved()` 用的是
`forceRefresh = false`，反复命中那条过期负缓存。现在每条记录带单调时钟的创建时刻，
每次读取都按正/负有效期判定；过期条目**单独移除**，而不是清空整张表。
有效期在每次访问时从设置里读，所以拖动滑块在**下一次查词**就生效，不必等进程重启。

**两个有效期，真的分开。** 有时间轴的正结果用歌词有效期；"确实没有"的负结果用
它自己那个更长的默认值。两者分开判定——3 天的负缓存不会再被 1 天的正缓存有效期误杀。

**纯文本结果不进缓存。** 有文字但没有时间轴属于降级结果，不是命中；
缓存它等于永久放弃之后找到可滚动版本的机会。

**另外**：`CacheCleaner.sizeBytes()` 统计的是整个 `cacheDir`（其中大头是 Coil 的封面图），
而淘汰只管 `cacheDir/lyrics` —— "当前占用"和两个容量滑块从来不是在说同一批文件。
该问题与"真正的按访问时间淘汰"在下一个提交里一并修正。

---

## v1.19.73 · build151

### Fixes: real generation check for playback refresh, notification-path Binder / 播放刷新的真实代号校验、通知路径 Binder

**English**

No new features. This release fixes a **non-functional implementation** left over from
the previous round, plus three paths that still performed cross-process work on a
callback/main thread.

**The generation check is now real.** The previous release added
`refreshGeneration`, `currentRefreshGen` and `isStale(gen)` and the comments claimed
that a slow old query could not overwrite newer state. In fact `isStale` was never
called, `currentRefreshGen` was written but never read, and `applySession` performed no
check at all — so the protection **did not exist**. It is now enforced at the actual
write-back point: every `update()` takes a generation, and `applySession` /
`applyFallback` return early if a newer one has started. The "last one to *start* wins"
rule is deliberate: the query that started last read the freshest player state; the
last to *finish* may simply have had a slower Binder.

**Coalescing is now atomic.** `requestRefresh` used
`if (inFlight) { pending = true; return }` followed by `inFlight = true` — a read-check-write
that two threads can pass simultaneously, each starting its own run. It now uses an
atomic compare-and-set, so exactly one caller wins and the rest only leave a "run once
more" mark.

**Three more main-thread Binder paths closed.** The session-changed callback called
`PlaybackMonitor.update()` directly (that listener fires repeatedly on some ROMs), and
`refreshArtwork()` — called from `AlbumBackdrop`'s `LaunchedEffect` — called `update()`
synchronously during composition. Both now go through the single background entry
point. `update()` itself is no longer public, so a future caller cannot accidentally
bypass the scheduler.

**Test quality.** Two tests were rewritten because they asserted on *copies* of the
production logic rather than the logic itself — which means they would keep passing if
production broke. The refresh scheduler is now a production class (`RefreshCoordinator`)
that `PlaybackMonitor` actually uses and tests instantiate directly. Theme resolution
moved to `ThemeResolution`, used by both `MainActivity` and the tests.

**中文**

本版**不含新功能**。修复上一轮留下的一个**空实现**，以及三处仍在回调/主线程做
跨进程调用的路径。

**代号校验现在是真的了。** 上一版加了 `refreshGeneration`、`currentRefreshGen` 和
`isStale(gen)`，注释里声称"慢的旧查询不会覆盖新状态"。实际上
`isStale` **从未被调用**、`currentRefreshGen` 只写不读、`applySession` 完全没校验
—— 这个保护**根本不存在**。现在在校验真正的写回点执行：每次 `update()` 领一个代号，
`applySession` / `applyFallback` 发现已有更新的代号就直接返回。
规则是「**最后开始的**赢」：最后开始的查询读到的是最新的播放器状态；
最后**完成**的可能只是它的 Binder 更慢。

**合并现在是原子的。** `requestRefresh` 原来是
`if (inFlight) { pending = true; return }` 再 `inFlight = true` ——
读-判-写，两个线程可以同时通过，各自启动一轮。现在用原子 CAS，
只有一个调用方拿到执行权，其余只留一个"再跑一轮"的标记。

**又关掉三条主线程 Binder 路径。** 会话变更回调直接调了
`PlaybackMonitor.update()`（该监听器在部分 ROM 上会被频繁回调），
而 `refreshArtwork()`（由 `AlbumBackdrop` 的 `LaunchedEffect` 调用）
在组合期**同步**调了 `update()`。两条都改走唯一的后台入口。
`update()` 本身不再是 public，将来也无法绕开调度器。

**测试质量。** 有两个测试重写了：它们断言的是生产逻辑的**副本**而不是逻辑本身，
意味着生产坏掉它们照样通过。刷新调度器现在是一个生产类（`RefreshCoordinator`），
`PlaybackMonitor` 真正持有它、测试直接实例化它。主题解析移到 `ThemeResolution`，
`MainActivity` 与测试共用同一份。

---

## v1.19.72 · build150

### Fixes: theme consistency, floating-window layout, playback monitoring / 主题一致性、悬浮窗布局、播放监控

**English**

No new features. This release fixes the dark/light theme being inconsistent across
the app, a theme button that appeared broken, a colour picker that could push its own
buttons off-screen, and playback monitoring that did cross-process work on the main
thread. It also fixes several silent data-layer bugs found while doing so.

**One source of truth for light/dark.** Three different values were in play:
`darkMode` (the user's manual choice), `darkModeFollowSystem`, and what is actually
on screen. `effectiveDark` was computed independently in three places, and one of
them was wrong — `AppearancePage` hard-coded light whenever "follow system" was on.
The visible symptom: system goes dark, the app follows, the settings shell stays
light, and the lyrics page picks the light theme. There is now a single
`LocalEffectiveDark` provided once at the top, and every consumer reads it.
`darkMode` is still stored — it is only the *manual* value, never "what is showing".

**The theme button actually switches now.** `toggleDarkMode()` flipped the *manual*
value. With system-dark + follow-on + manual `false`, the icon showed "sun" (tap to go
light) but tapping it left the screen dark. It now takes the target state and writes
it together with "stop following" in one update — no intermediate frame, no flip of a
value the user never set.

**OLED true-black works while following the system.** The MIUIX branch decided
"is it dark" from the manual value, so pure black never applied in the
follow-system case. It now uses the effective state.

**The floating window no longer guesses sizes.** The colour wheel was sized by
`if (landscape) 110dp else 180dp` — and `wheelSize` only controls the wheel, not the
whole panel (the two sliders and the button row add about 110dp on top). Split screen,
free-form windows and 21:9 all fell through the cracks. The panel now measures the
actual available height, derives the wheel size from it, and falls back to vertical
scrolling when even the minimum does not fit — so Cancel and OK stay reachable instead
of the wheel shrinking forever. The toolbar switches to two rows when the width is not
enough (it used to overflow, cutting off exactly "transparent" and "lock"). Window
clamping now uses dp plus real `WindowInsets` (system bars **and** display cutout)
instead of 200 raw pixels against the full screen rectangle.

**Playback monitoring moved off the main thread.** Three notification callbacks called
`PlaybackMonitor.update()` directly, and `update()` reads `MediaController` metadata
over Binder. `onNotificationPosted` fires roughly once a second on many players — one
main-thread IPC per second. They now all go through a single background entry point
that coalesces bursts (ten triggers become two runs) and carries a generation number so
a slow old query cannot overwrite a newer result. The ticker's generation token is now
created and swapped inside the same lock as the job replacement, closing a window where
no collector was running.

**Silent cache bugs fixed.** The rule "the disk cache must not delete temporary files"
was written with `endsWith(".tmp")`, but temporary files are actually named
`….tmp7` — the check never matched, so it had never worked. Separately, plain-text
lyrics (no timestamps) were being written into the normal 30-day timeline cache, so
re-fetching hit the same non-scrolling result. They are no longer cached at all.

**Also**: lyric search now finishes all eight matching rounds before falling back to
timestamp-less plain text (previously round one could return it and skip the rest);
the index heartbeat only advances when the index was actually computed; generation
counters are atomic; pinned-source failures no longer poison the negative cache;
unknown durations no longer cost points; and the default dark-mode switch now
reports the state that is actually on screen.

**中文**

本版**不含新功能**。修复了明暗主题全局不一致、主题按钮看起来失效、取色盘把自身按钮
挤出屏幕、播放监控在主线程做跨进程调用，以及顺带发现的数据层静默缺陷。

**明暗状态只有一个来源。** 代码里有三个不同的值：`darkMode`（用户手动选择）、
`darkModeFollowSystem`（是否跟随）、以及真正显示的状态。`effectiveDark` 被独立
计算了三遍，其中 `AppearancePage` 那处**是错的**——只要开了"跟随系统"就硬编码成浅色。
用户可见症状：系统转夜间、App 跟了，但设置壳仍是浅色、歌词页选了浅色主题。
现在顶部只提供一个 `LocalEffectiveDark`，所有消费方都读它。`darkMode` 仍保留存储，
它只是**手动值**，永远不等于"当前显示的是什么"。

**主题按钮现在真的会切换。** `toggleDarkMode()` 翻的是**手动值**。在
「系统夜间 + 跟随开 + 手动 false」下，图标显示"太阳"（按下去变浅色），
但按完屏幕还是深的。现在它接收目标状态，并在**一次**更新里同时写入
"停止跟随"，没有中间帧，也不会去翻一个用户从没设过的值。

**跟随系统时 OLED 纯黑也能生效。** MIUIX 分支用**手动值**判断"是不是深色"，
所以跟随系统时纯黑从不生效。现在用有效状态。

**悬浮窗不再靠猜尺寸。** 取色盘按 `if (横屏) 110dp else 180dp` 定尺寸——
而 `wheelSize` 只控制圆盘，不代表整个面板（两条滑条加按钮行还要再加约 110dp）。
分屏、自由窗口、21:9 全都没覆盖到。现在按**实际可用高度**算圆盘尺寸，
连最小尺寸都放不下时退回**垂直滚动**——这样取消/确定始终可达，而不是把圆盘一直缩小。
工具栏宽度不够时改成两行（原来会溢出，切掉的正好是"透明"和"锁定"）。
窗口边界从 200 **像素** + 整个屏幕矩形，改为 dp + 真实 `WindowInsets`
（系统栏**和**刘海/挖孔）。

**播放监控离开主线程。** 三个通知回调直接调 `PlaybackMonitor.update()`，
而 `update()` 会通过 Binder 读 `MediaController` 元数据。很多播放器的
`onNotificationPosted` 大约每秒触发一次——等于每秒一次主线程 IPC。
现在全部走统一的**后台**入口：合并密集触发（十次变两次），并带代号，
慢的旧查询不会覆盖新结果。ticker 的换代令牌现在与 Job 替换在**同一把锁**内完成，
补上了一个"没有任何收集器在跑"的窗口。

**静默的缓存缺陷已修。** "磁盘缓存不得删除临时文件"那条规则写的是
`endsWith(".tmp")`，但临时文件实际叫 `….tmp7`——这个判断**从来没匹配过**，
所以它一直没生效。另外，无时间轴的纯文本歌词被写进了普通的 30 天时间轴缓存，
导致重取也命中同一条不滚动的结果；现在这类结果**完全不缓存**。

**其他**：歌词检索现在会跑完八轮后才降级到无时间轴纯文本（以前第一轮就可能返回它、
跳过后面七轮）；下标心跳只在真正算出结果后推进；代号改为原子；pin 失败的源不再
污染负缓存；时长未知不再扣分；深色开关显示的状态与实际屏幕一致。

---

## v1.19.71 · build149

### Fixes: lyric false-hits, index heartbeat, cache pollution, navigation / 歌词假命中、下标心跳、缓存污染、导航串页

**English**

No new features. This release fixes five real defects plus one UI navigation bug, all
with tests that would fail without the fix.

**Plain-text lyrics no longer count as a hit.** A source returning lyrics with no
timestamps made `isPlaceholder()` return `false` ("has plain text, so it's a hit"),
so the result was returned immediately — no further sources were tried — and written to
the normal 30-day cache. Symptom: lyrics never scroll, and re-fetching hits the same
cache entry. Now plain text is kept only as a *fallback*: the search continues for a
timeline version, and the plain text is returned only if nothing better exists.
Separately, the disk cache was serialising plain-text lyrics as an empty string
(their `lines` list is empty; the content lives in `plainText`), so a cached plain-text
lyric came back as "no lyrics" and stayed that way for 30 days.

**The index heartbeat was reporting health while the index was frozen.**
`indexHeartbeatAt` and `indexHeartbeatCount` were assigned *after* the
`runCatching {}.onFailure{}.onSuccess{}` block, i.e. unconditionally. When `indexAt()`
threw on every frame the heartbeat still updated, so the watchdog never detected it.
`onSuccess { lastIndexError = null }` also erased the failure state after any single
success. Both fixed: the heartbeat advances only on success, and the error is cleared
only on success. Old index coroutines are now actually cancelled (`indexJob.cancel()`)
instead of being left spinning on a `return@collect`.

**Generation counters are atomic.** `++loadGeneration` is a read-modify-write; two
concurrent requests could receive the same generation, defeating the stale-result guard
and letting an old request overwrite a new one — the "I switched songs but the lyrics
are from the previous one" bug.

**Pinned-source failures no longer poison the negative cache.** Pinning a source that
returns "no results" wrote that empty result to the negative cache (3 days). After
unpinning, the automatic search hit that entry and never went online. Cache writes are
also atomic now (temp file + rename), so a kill mid-write can no longer truncate a
previously valid cache file.

**Unknown duration no longer costs points.** `durationScore` returns 0.5 when either
side's duration is unknown, but the weight was still 0.20 — so a perfect title+artist
match scored 0.90, below the first threshold of 1.00, and the correct song was
eliminated in round one. Weights are now renormalised when duration is unknown.
Known-but-mismatched durations are still penalised.

**Navigation fix.** Tapping Settings could land on About, and tapping Lyric sources
could land on Lab. `AnimatedContent` had no `contentKey`, so during the transition the
content lambda slot was reused across different pages (`ShellTarget.Sub(ABOUT)` and
`Sub(LAB)` are the same type) and read the previous enum value.

**中文**

本版**不含新功能**。修复五个真实缺陷 + 一个界面导航 bug，每个都有"不修就会失败"的测试。

**纯文本歌词不再算命中。** 某个源返回没有时间戳的歌词时，`isPlaceholder()`
第一行是「有纯文本 ⇒ 不是占位 ⇒ 算命中」，于是立刻返回、不再试后面的源，
并写进普通 30 天缓存。症状：歌词永远不滚动，重取也命中同一缓存。
现在纯文本只作**降级**：继续找时间轴版本，全部找不到才返回它。
另外磁盘缓存此前把纯文本歌词序列化成空串（它的 `lines` 是空的，内容在
`plainText` 里），读回来变成"没有歌词"，而且 30 天不过期。

**下标心跳在索引已冻结时仍上报健康。** `indexHeartbeatAt` 与 `indexHeartbeatCount`
写在 `runCatching{}.onFailure{}.onSuccess{}` **之后**（无条件执行），所以 `indexAt()`
每帧抛异常时心跳照样更新，看门狗永远发现不了；`onSuccess { lastIndexError = null }`
还会在任意一次成功后抹掉失败状态。现已改为只在成功时推进心跳、只在成功时清错误。
旧的下标协程现在会真正被 `indexJob.cancel()` 取消，而不是留在 `return@collect` 上空转。

**generation 改为原子。** `++loadGeneration` 是读-改-写，两个并发请求可能拿到
相同代号，使「过期结果保护」失效、旧请求覆盖新请求——就是"切了歌歌词还是上一首的"。

**pin 失败不再污染负缓存。** pin 一个返回"无结果"的源，会把空结果写进负缓存（3 天）；
取消 pin 后自动搜索命中该条目，再也不联网。缓存写入也改为原子（临时文件 + rename），
写到一半被杀不会再把原有有效缓存截断。

**时长未知不再扣分。** `durationScore` 在时长未知时返回 0.5，但权重仍占 0.20，
于是"标题+歌手全对"只有 0.90，低于首轮阈值 1.00，正确的歌在第一轮就被淘汰。
现在时长未知时重新归一化权重。**时长已知但不匹配仍然扣分**。

**导航修复。** 点「设置」可能进「关于」、点「歌词源」可能进「实验室」。
`AnimatedContent` 缺 `contentKey`，过渡期间 content lambda 的槽位被不同类型相同的
页面复用（`ShellTarget.Sub(ABOUT)` 与 `Sub(LAB)` 是同一个类型），读到了上一个枚举值。

### Release hygiene / 发布卫生

Same-version rebuilds no longer pile up APKs in one Release page. The workflow now
deletes assets from the same tag that do not match the current build SHA, and does so
**after** a successful upload so the page is never left empty.

同一版本重复构建不再把包堆进同一个 Release 页面。工作流现在会删除同 tag 下
**文件名不含本次构建 SHA** 的资产，且放在上传**之后**执行，避免页面变空。

---

## v1.19.70 · build148

### Engineering: closure of phase-2 open items / 第二阶段遗留事项闭环（无新功能）

**English**

No user-facing features. This closes the items phase 2 left open.

**The headline: Android instrumentation tests now actually run in CI.** In phase 2 I
reported this as "cannot evaluate". That was wrong, and the reason was not the
absence of a JDK — it was that `testInstrumentationRunner` had never been declared,
so `connectedDebugAndroidTest` was silently skipped even if tests existed. Once
declared, two real blockers surfaced and were fixed by measurement, not guesswork:

1. `/dev/kvm` exists on `ubuntu-latest` but is `crw-rw---- root:kvm`, and the runner
   user is not in the `kvm` group → `usermod -aG kvm` + `chmod 666`.
2. The first CI run reported **success** while the log said
   `Timeout waiting for emulator to boot` — my own `continue-on-error` was
   manufacturing a green. Removed it; a boot failure now fails the job.

The suite runs on an API 30 emulator and **8/8 tests pass**, verified from the JUnit
XML artifact (`tests=8 failures=0 errors=0`), not from the job colour.

**An instrumentation test found a real defect on its first run**: `resetRuntimeFields()`
never cleared `outputMode`, so after turning the feature off the diagnostics page kept
showing the previous output mode. Fixed.

**Release gate for signing certificates.** The workflow now verifies the release APK's
certificate SHA-256 against `RELEASE_CERT_SHA256` (a secret — not committed). When the
secret is missing, a push-triggered release **fails** instead of silently skipping;
a manual `workflow_dispatch` degrades to a warning recorded in the job summary. A
missing `apksigner` on a build that should be signed now fails rather than warns.

**Performance baseline, not optimisation.** 8 benchmarks for LRC parsing,
serialisation, candidate scoring, normalisation, similarity, FFT, and the full
analysis chain. No algorithm was changed. Items that cannot be measured here (cold/
warm cache, multi-source search, long-run power, allocation) are listed as such
instead of being faked.

**HomeScreen**: the previous claim "too optimised to split" was wrong on causality.
Page-level recomposition is ~0.2/s across all three precision modes because every
stream is a `MutableStateFlow` and de-duplicates by `equals` — tick rate is
irrelevant. The real fix found along the way: `SettingsStore.settings` was subscribed
**twice**, and the second one re-composed the whole 451-line lyric list on every
settings change. Now passed down from the single parent subscription.

**中文**

本版**不含任何新功能**，闭环了第二阶段遗留的未完成事项。

**最重要的结论：Android instrumentation 测试真的在 CI 里跑起来了。**
第二阶段我写的是「无法评估」——那是错的。原因不是没有 JDK，而是
`testInstrumentationRunner` 从来没有声明过，所以即使写了 androidTest，
`connectedDebugAndroidTest` 也会被**静默跳过**。补上声明后暴露出两个真实阻塞，
都靠实测而非猜测解决：

1. `ubuntu-latest` 上 `/dev/kvm` 存在，但权限是 `crw-rw---- root:kvm`，
   runner 用户不在 `kvm` 组 → `usermod -aG kvm` + `chmod 666`。
2. 第一次 CI 的结论是 **success**，日志里却是
   `Timeout waiting for emulator to boot`——是我自己加的 `continue-on-error`
   制造了假绿。已移除；模拟器起不来现在会让 job 变红。

测试跑在 API 30 模拟器上，**8/8 全部通过**，依据是 JUnit XML artifact
（`tests=8 failures=0 errors=0`），不是 job 的颜色。

**instrumentation 测试第一次跑就抓到一个真实缺陷**：`resetRuntimeFields()`
从未清空 `outputMode`，所以关掉功能后诊断页仍显示上次的输出模式。已修复。

**签名证书发布闸门。** 现在比对 release APK 的证书 SHA-256 与
`RELEASE_CERT_SHA256`（放在 secret，不进仓库）。secret 缺失时，
push 触发的正式发布**失败**而不是静默跳过；手动 `workflow_dispatch`
降级为警告并记入 job summary。本该签名的构建若找不到 `apksigner`，
现在直接失败而非警告。

**性能基准，不是优化。** 8 项基准：LRC 解析、序列化、候选评分、归一化、
相似度、FFT、完整分析链路。**没有改动任何算法**。这里测不了的项
（冷/热缓存、多源搜索、长时间功耗、内存分配）如实列出，不伪造。

**HomeScreen**：此前「因为优化太好所以不能拆」的因果判断是错的。
页面级重组约 **0.2 次/秒**，三个精度档完全一样——因为所有流都是
`MutableStateFlow`，按 `equals` 去重，**与 tick 频率无关**。
过程中找到的真问题：`SettingsStore.settings` 被订阅了**两次**，
第二次会让整个 451 行歌词列表在每次改设置时重组。现由父层单次订阅下发。

---

## v1.19.69 · build147

### Engineering: phase 2 remediation, no new features / 第二阶段整改（无新功能）

**English**

No user-facing features. Second batch of quality work; audit and plan are
committed as `docs/QUALITY_AUDIT_PHASE2.md` and `docs/REFACTOR_PLAN_PHASE2.md`.

**Release gates were actually broken, and are now fixed.** Four checks I added in
the previous round turned out to be able to pass silently. All four were verified by
deliberately breaking things:

- Deleting a row from the README tech table used to pass — the checker only compared
  *when it found* a value. Removing the AGP version from Gradle also passed with just
  a note. Both now fail.
- The JDK check read `JavaVersion.VERSION_21` (the compile target) while the README
  means the JDK CI actually installs. It now reads `java-version` from the workflow.
- `BUILD.md` declared the full toolchain but was never checked. Now included.
- APK verification was skipped entirely when no signing key was present, and a missing
  `aapt2` was downgraded to a warning. It now always runs, fails if the tool is
  missing, and checks signature state **both ways** — a release APK that should be
  unsigned but isn't means someone else's package got in.

**One structural refactor: `LyricResultSelector`.** Extracted from
`LyricRepository` (807 → 715 lines). The motivation was **testability, not line
count**: `SourcePool` was `private`, so tests could not construct a candidate pool at
all, which meant the eight-round threshold descent, placeholder filtering, and
fetch-failure handling had zero automated protection. All of it is now covered by
11 new tests. Behaviours deliberately pinned: pool iteration order, `markTried`
happening *before* the fetch (so a failure does not retry forever), `onFetchFailed`
fire conditions, and `CancellationException` propagation.

**Haptics testability.** Added a thin `AudioCapture` interface plus `FakeAudioCapture`
so the state machine can be driven from JVM tests with scripted reads (silence, sine,
zero bytes, error codes). `AudioCaptureSession` implements it with no behaviour
change. 9 contract tests added. Real `AudioRecord` and `MediaProjection` remain
untestable here and are listed for device verification — the tests do not pretend
otherwise.

**Test count 68 → 88.**

**中文**

本版**不含任何新功能**，是第二阶段整改；审计与计划见
`docs/QUALITY_AUDIT_PHASE2.md` 与 `docs/REFACTOR_PLAN_PHASE2.md`。

**发布闸门之前确实是坏的，现在修好了。** 上一轮我加的四道检查竟然都能静默通过，
四个场景全部用「故意弄坏」的方式实测确认：

- 删掉 README 技术栈表格的一行，过去会通过——因为校验器只在**找到时**才比对；
  把 gradle 里的 AGP 版本删掉也只打一句提示就通过。两者现在都会失败。
- JDK 检查读的是 `JavaVersion.VERSION_21`（编译目标），而 README 指的是 CI
  实际安装的 JDK。现在改为从 workflow 的 `java-version` 读取。
- `BUILD.md` 声明了完整技术栈却从未被检查，现已纳入。
- APK 核验在没有签名密钥时**整段跳过**，`aapt2` 缺失也只降级为警告。
  现在无条件执行、工具缺失即失败，并且**双向**核验签名状态——
  本该未签名却已签名，说明混进了别人的包。

**一次结构重构：`LyricResultSelector`。** 从 `LyricRepository` 抽出
（807 → 715 行）。动机是**可测试性而非行数**：`SourcePool` 原来是 private，
测试根本构造不出候选池，于是八轮阈值递降、占位过滤、取词失败处理
完全没有自动化保护。现在由 11 项新测试覆盖。刻意钉死的行为包括：
池遍历顺序、`markTried` 在取词**之前**（否则失败会无限重试）、
`onFetchFailed` 触发条件、`CancellationException` 透传。

**触感可测试性。** 新增薄接口 `AudioCapture` 与 `FakeAudioCapture`，
让状态机能被 JVM 测试用脚本化读取驱动（静音/正弦/零字节/错误码）。
`AudioCaptureSession` 实现该接口，行为零改动。新增 9 项契约测试。
真实 `AudioRecord` 与 `MediaProjection` 在这里仍然测不了，已列入真机验收
——测试里没有任何一处假装覆盖了它们。

**测试数 68 → 88。**

---

## v1.19.68 · build146

### Engineering: quality remediation, no new features / 工程质量整改（无新功能）

**English**

This release contains **no user-facing features**. It is the first batch of the
quality remediation described in `docs/QUALITY_AUDIT.md` and
`docs/REFACTOR_PLAN.md`, both committed to the repo.

**P0 — CI now runs the unit tests.** 31 tests existed in the repository but the
pipeline never executed them, so any change that broke algorithm correctness could
ship. The step `./gradlew testDebugUnitTest` now runs before compilation and a
failure blocks the whole release chain. This was verified in practice: a run with
failing tests skipped build, artifact upload and Release creation entirely. The
historical "no tests in CI" rule targeted the old network-dependent tests; every
test in the repo today is pure JVM with no network or device access, which was
checked file by file before changing the pipeline.

**P0 — two real defects in the haptics service.** The lyric-assist loop caught
`Throwable`, which swallowed `CancellationException` and made `cancel()` ineffective;
`AudioRecord` read errors were collapsed into a single opaque error code, discarding
the original cause. Both are fixed, and the diagnostic screen now shows the actual
exception.

**P1 — documentation was a full major version out of date.** README claimed Kotlin
2.0.21 / AGP 8.6.1 / Gradle 8.7 / compileSdk 34 / JDK 17; the real configuration is
Kotlin 2.4.21 / AGP 9.4.1 / Gradle 9.6.0 / compileSdk 37.1 / targetSdk 35 / JDK 21
(with Compose BOM 2026.09.00 also stale). Anyone following the old README would fail
to build. Corrected, and `check_version.py` now **derives** these values from the
Gradle files and compares them against the docs, so this cannot silently rot again.

**P1 — 36 new tests for the lyric core, which had none.** `TextMatch`,
`CandidateMatcher` and `LyricParser` were completely uncovered despite being the
gate that decides "right lyrics vs wrong lyrics". Notably, two pre-existing audio
tests were found to have **wrong assumptions** the moment they first executed — they
had been sitting in the repo, never run, asserting things the implementation never
promised. That is concrete proof of what "CI does not run tests" costs.

**P2 — haptics state is now more honest.** Initialization failure and analysis
failure are separate states, and "this device has no vibrator" is surfaced as its own
row instead of hiding inside a technical string — so users can tell "analysis never
started" from "analysis runs but nothing will ever vibrate".

**P2 — release gate.** Before publishing, the workflow now reads each APK with
`aapt2 dump badging` and verifies package name, versionName and versionCode against
the Gradle configuration, independently of what the build script claims.

**中文**

本版**不含任何新功能**，是 `docs/QUALITY_AUDIT.md` 与 `docs/REFACTOR_PLAN.md`
所述质量整改的第一批（两份文档已入库）。

**P0 —— CI 终于执行单元测试。** 仓库里有 31 个测试，但流水线从不运行，
任何破坏算法正确性的改动都能直接发布。现在编译前会跑
`./gradlew testDebugUnitTest`，失败则整条发布链阻断。这不是纸面承诺：
实测有一次测试失败，构建、产物上传、Release 创建**全部被跳过**。
历史上「测试不进 CI」针对的是依赖真网的旧测试；现今仓库内每个测试
都是纯 JVM、无网络无设备依赖，这条在改流水线前已逐文件核实。

**P0 —— 触感服务两个真实缺陷。** 歌词辅助循环用 `catch (Throwable)`
吞掉了 `CancellationException`，使 `cancel()` 失效；`AudioRecord` 读取错误
被折叠成一个不透明的错误码，丢失了原始原因。两处均已修复，
诊断页现在会显示真实异常。

**P1 —— 文档落后整整一个大版本。** README 写 Kotlin 2.0.21 / AGP 8.6.1 /
Gradle 8.7 / compileSdk 34 / JDK 17，实际是 Kotlin 2.4.21 / AGP 9.4.1 /
Gradle 9.6.0 / compileSdk 37.1 / targetSdk 35 / JDK 21（Compose BOM
2026.09.00 也是过时的）。照旧文档配环境根本编不过。已更正，且
`check_version.py` 现在**从 Gradle 文件解析真实值**再与文档比对，
不会再悄悄腐坏。

**P1 —— 为歌词核心补了 36 个测试，此前零覆盖。** `TextMatch` /
`CandidateMatcher` / `LyricParser` 是「拿对歌词 vs 拿错歌词」的闸门，
却完全没有测试。特别值得一提的是：两条**早已存在**的音频测试在
第一次真正执行时就暴露了**假设错误**——它们一直躺在仓库里、从没跑过，
断言的是实现从未承诺过的东西。这就是「CI 不跑测试」的实际代价，
不是理论风险。

**P2 —— 触感状态更诚实。** 初始化失败与分析失败拆成两个状态；
「此设备无振动器」单独成行提示，而不是藏在技术描述里——
用户能分辨「分析根本没起来」和「分析在跑但永远不会震」。

**P2 —— 发布闸门。** 发布前用 `aapt2 dump badging` 读取每个 APK，
独立核验包名 / versionName / versionCode 与 Gradle 配置是否一致，
不依赖构建脚本自己的报告。

---

## v1.19.67 · build145

### Change: Music haptics moved into a new Labs section / 音乐触感移入新的「实验室」

**English**

A new top-level **Labs** entry sits between Advanced and About (as requested).
Music haptics now lives there instead of being a peer of the stable settings pages,
which reflects its actual state: still being tuned against real-device feedback.

The page opens with an explicit notice — the feature is unfinished, behaviour may
change between versions, and it may not work on every device or player. The notice
also lists the three concrete limitations rather than leaving users to discover them:

1. some players disallow audio capture (Spotify is one), in which case only lyric
   assist is available, and lyric assist is **not** music analysis;
2. captured audio is a mix — vocals and instruments cannot be separated;
3. tempo detection may be unstable on speech, classical, or drum-light content.

**中文**

按你的要求新增一级入口「实验室」，位置在「高级」之后、「关于」之前。
音乐触感移入其中，不再与稳定设置项并列——这也更符合它真实的成熟度。

页面顶部有一段明确的说明：功能尚未完成，行为可能随版本变化，
也可能在某些设备或播放器上不可用。说明里同时列出三条已知限制，
而不是让用户自己去撞：

1. 部分播放器禁止被捕获音频（Spotify 就是），此时只能用歌词辅助，
   而歌词辅助**不是**音乐分析；
2. 捕获到的是混合音频，无法分离人声与乐器；
3. 节奏识别在口播、古典等弱鼓点内容上可能不稳定。

---

## v1.19.66 · build144

### Fix: lyric assist never fired — it depended on a loop that may not run / 修复：歌词辅助从不触发

**English**

The page said "using lyric assist" but nothing vibrated. Root cause found: the fallback
read `LyricEngine.index`, a StateFlow driven by `startIndexLoop` inside
`LyricsForegroundService`. If you have not enabled any lyric feature, that loop never
runs, so the index stays `-1` and the fallback returns early every single poll.

The fallback now computes the current line itself from `LyricEngine.state` plus
`PlaybackMonitor.positionMs`, so it works regardless of whether lyric features are on.

Sensitivity was also raised (0.16 → 0.28/0.34) and an in-line pulse was added: one
vibration per lyric line meant an event every 3–5 seconds, which reads as "nothing is
happening". A 500 ms light pulse now runs while a line is displayed.

### Fix: request full-display projection explicitly / 显式请求整屏投影

**English**

Android 14+ lets the user pick "a single app" in the capture dialog. With that choice
`AudioPlaybackCapture` only sees that one app's audio — a plausible cause of "works in
TikTok, not in Spotify". The request now explicitly asks for the default-display
configuration.

### Diagnostics: report the peak energy actually seen / 诊断：报出实际峰值

**English**

The silent-capture message now includes the peak RMS observed, which separates two very
different situations that previously looked identical:

- peak `0.000` → truly all-zero PCM: the player disallows capture (Spotify's case).
- peak `0.4xx` → the pipeline works; that passage was simply quiet.

**About Spotify specifically**: it sets `allowAudioPlaybackCapture=false`. Both it and
TikTok use `USAGE_MEDIA`, so this is not a usage-matching problem — Spotify opts out of
capture at the app level. Listening to it therefore runs on lyric assist, which the UI
states plainly. There is no supported way around it; attempting one would also violate
the platform policy this project explicitly respects.

**中文**

界面显示「当前使用歌词辅助」却完全没有振动。根因已定位：
回退逻辑读的是 `LyricEngine.index`，而那个 StateFlow 由
`LyricsForegroundService` 里的 `startIndexLoop` 驱动。用户若没开启任何
歌词功能，该循环根本不运行，index 永远是 `-1`，回退每次都提前返回。

现在回退改为**自己算**：从 `LyricEngine.state` + `PlaybackMonitor.positionMs`
就地求当前行，不依赖任何外部循环。

同时提高了强度（0.16 → 0.28/0.34）并加入行内脉冲：只按换行触发时
一句歌词 3~5 秒才振一次，主观上就是「没有任何反应」。现在一句歌词显示期间
会以 500ms 间隔补一次轻脉冲。

### 修复：显式请求整屏投影

Android 14+ 的授权弹窗允许用户选「单个应用」。一旦选了这个，
`AudioPlaybackCapture` 只能看到那一个应用的音频——这正是「抖音行、
Spotify 不行」的一种可能成因。现在显式请求默认显示器配置。

### 诊断：报出实际峰值

静音捕获的提示现在会带上观测到的峰值 RMS，区分两种此前看起来一样的情况：

- 峰值 `0.000` → PCM 确实全零：播放器禁止捕获（Spotify 属于此类）。
- 峰值 `0.4xx` → 链路正常，只是那一段安静。

**关于 Spotify**：它设置了 `allowAudioPlaybackCapture=false`。它与抖音
都用 `USAGE_MEDIA`，所以这不是用途匹配的问题——是 Spotify 在应用层面
主动退出捕获。因此听 Spotify 时走的是歌词辅助，界面已如实标注。
没有受支持的绕过方式；尝试绕过也会违反本项目明确遵守的平台策略。

---

## v1.19.65 · build143

### Fix: test vibration cancelled itself / 修复：测试振动自己把自己取消了

**English**

`testHaptic()` called `engine.play(...)` and then immediately `engine.release()`,
and `release()` calls `cancel()` → `Vibrator.cancel()`. The vibration was cancelled
the instant it started, which is exactly why the test button felt dead. The engine is
now kept alive (cached for reuse) and never released right after playing. Verified by
inspecting the call chain, not by guessing.

### Fix: haptics felt random on speech-heavy content / 修复：口播内容触感无规律

**English**

Energy was non-zero (0.56/0.89) so capture worked, but BPM confidence sat at 0.17 and
the vibration felt arrhythmic. Two causes:

- **beat detection listened to the wrong band.** Spectral flux was computed over the
  whole spectrum, so in a talking-head video the vocals and sibilants dominated and
  the detected onsets were speech syllables, not drums. Added a dedicated
  low-frequency flux (`bassFlux`, 20–150 Hz) and a second onset detector tuned for
  it; beat detection now runs on bass only.
- **the interval histogram could not represent real rhythm.** Real drum patterns are
  *periodic*, not fixed-interval (200/400/200/600 ms is normal), so "most frequent
  interval" never converged. Replaced with phase-coherence search over candidate
  tempi: project every onset onto a candidate grid and take the resultant vector
  length. Validated offline against synthetic signals — steady 120 BPM → 1.00,
  120 BPM with fills → 0.53, ±20 ms jitter → 0.99, pure random → rejected.

Unreliable rhythm no longer drives rhythmic haptics: without a confident BPM the
onset gate rises sharply and only very light hints are allowed, so speech-heavy
content stops buzzing randomly instead of pretending to have a beat.

### Change: fallback now actually switches / 回退现在真的会切换

**English**

When capture is confirmed silent (a player that disallows capture — your Spotify case),
the service now switches to lyric assist and says so, and switches back when audio
returns. Previously the loop could start and never stop, producing doubled haptics.

**Honest note about your recording experiment**: being able to record system audio
with the screen recorder does not imply a third-party app can capture it. The recorder
may use a different path (and on some ROMs microphone re-capture). `AudioPlaybackCapture`
is gated per-app by `allowAudioPlaybackCapture`; when a player sets it to false the
system returns **silence, not an error**. That is what the 0.00 energies on Spotify
mean.

**中文**

`testHaptic()` 在 `play()` 之后**立刻** `release()`，而 `release()`
会调 `cancel()` → `Vibrator.cancel()`，振动刚发出就被取消——这正是
「点测试振动完全没反应」的直接原因。现在引擎改为缓存复用，
播完不再立刻释放。这是顺着调用链查出来的，不是猜的。

### 修复：口播内容触感无规律

能量非 0（0.56/0.89）说明捕获正常，但 BPM 置信度只有 0.17、触感没节奏。
两个原因：

- **节拍检测听错了频段**：谱通量算的是全频段，口播视频里人声与齿音
  占主导，检出的瞬态是说话音节不是鼓点。新增仅低频段（20~150Hz）的
  `bassFlux` 与专用瞬态检测器，节拍只认低频。
- **间隔直方图无法表达真实节奏**：真实鼓点是**周期性**而非固定间隔
  （200/400/200/600ms 很常见），"最高频间隔"永远不会收敛。
  改为候选拍速的相位一致性搜索（把每个 onset 投影到候选网格，
  取合向量长度）。已用合成信号离线验证：稳定 120BPM → 1.00、
  带加花 120BPM → 0.53、±20ms 抖动 → 0.99、纯随机 → 被拒绝。

不可靠的节奏不再驱动节拍触感：没有可信 BPM 时瞬态门槛大幅提高、
只允许极轻的提示，口播内容因此不再乱振。

### 变更：回退现在真的会切换

捕获被确认静音时（即你的 Spotify 场景——播放器禁止捕获），
服务会切到歌词辅助并明确告知，声音恢复时切回。
此前循环可能启动后永不停止，导致双重振动。

**关于你录屏的疑问**：能用录屏录到系统声音，不代表第三方 App 能捕获。
录屏器可能走别的通道（部分 ROM 甚至是麦克风回采）。`AudioPlaybackCapture`
是**按应用**由 `allowAudioPlaybackCapture` 决定的，播放器设为 false 时
系统返回的是**静音而不是报错**——这就是 Spotify 那些 0.00 的含义。

---

## v1.19.64 · build142

### Fix: no vibration at all — four real defects / 修复：完全没有振动（四个真实缺陷）

**English**

Your screenshot was decisive: `5.4 Hz` frame rate with every energy value at
`0.00` pointed at three concrete bugs plus one missing permission request.

**1. `RECORD_AUDIO` was never requested at runtime.**
It is a dangerous permission — declaring it in the manifest is not enough. Without
it `AudioRecord` can still be constructed and "recording" while returning pure
zeros, which is exactly what "authorized but captured audio is near-silent" was
reporting. The switch now requests record-audio first, then screen capture, and the
service re-checks the permission before starting and refuses with a clear message.

**2. The analysis loop discarded almost all PCM.**
`process(bytes, length)` only decoded the first `fftSize` samples of each batch,
but one `read()` returns far more. The audio was being cut off mid-stream, so energy
collapsed toward zero. The analyzer is now genuinely streaming: everything read is
decoded, appended to a sliding buffer, and every complete window produces a frame.

**3. Frame rate was miscounted and pinned at ~5 Hz.**
`accumulated += filled` conflated "samples processed" with "samples buffered", and
the loop only ever inspected the last frame of a batch. The rate is now measured as
frames-per-second over a one-second window. 5.4 Hz was in fact 160 ms of audio per
`read()` — one frame per buffer.

**4. Read chunk was as large as the recorder buffer, adding ~160 ms latency.**
`read()` blocks until the whole buffer fills, so haptics lagged far behind the beat.
Reads are now ~23 ms each while the recorder keeps its larger internal buffer to
avoid underruns.

**Diagnostics improved**: the test button now reports what actually happened
(no vibrator / call failed / which output mode was used) instead of firing silently,
and it deliberately uses high intensity so a low user setting cannot make it look
broken.

**中文**

你的截图很关键：帧率 `5.4 Hz`、能量全为 `0.00`，直接指向三个具体 bug 与一个
漏掉的权限请求。

**1. `RECORD_AUDIO` 从未在运行时申请。**
它是危险权限，只在 Manifest 声明远远不够。缺了它，`AudioRecord` 仍能构造成功、
看似在录音，但读到的全是 0——这正是界面报「已授权但捕获到的音频接近静音」
的真实原因之一。现在开关会先申请录音权限、再申请屏幕录制，服务启动前
再校验一次，不满足就明确拒绝并说明原因。

**2. 分析循环丢掉了绝大部分 PCM。**
`process(bytes, length)` 只解码每批的前 `fftSize` 个样本，而一次 `read()`
返回的远多于此。音频被中途切断，能量自然趋近 0。分析器已改为真正的流式：
读到的全部解码、追加进滑动缓冲，每个完整窗口产出一帧。

**3. 帧率统计错误且被压在 ~5Hz。**
`accumulated += filled` 把「处理了多少样本」当成「缓冲了多少样本」，
且循环只取每批的最后一帧。现在按「一秒窗口内的帧数」计算真实帧率。
5.4 Hz 其实是「每次 read 拿到 160ms 音频 = 每个缓冲一帧」。

**4. 读取块等于录音器缓冲，带来约 160ms 延迟。**
`read()` 要等整块填满才返回，触感因此严重滞后于节拍。现在每次只读约 23ms，
录音器内部仍保留较大缓冲以避免 underrun。

**诊断增强**：测试按钮现在会如实报告结果（无振动器／调用失败／使用了哪种输出模式），
不再是按了没反应；并且刻意使用高强度，避免被当前的低强度设置掩盖成「坏了」。

---

## v1.19.63 · build141

### New: Music Haptics — system-level haptics from captured audio / 新增：音乐触感（系统级）

**English**

A new standalone module `music/haptics/` that reads capture-permitted system
playback audio and drives the vibration motor from real-time DSP analysis. It runs
in its own foreground service, independent of the lyrics overlay — nothing needs to
be on screen.

Pipeline: `MediaProjection` → `AudioPlaybackCapture` → `AudioRecord` → ring buffer →
DSP (`FFT` → band energies → spectral flux → onset → BPM) → `MusicFeatureFrame` →
`MusicHapticMapper` → rate limiting → vibrator.

Settings → Music haptics adds: master switch, intensity (light/medium/strong),
sensitivity 0–100, lyric-assist fallback, power saving, test button, and collapsible
diagnostics (sample rate, analysis rate, cost per frame, BPM, confidences, energies,
output mode).

**Honest limits, shown in the UI rather than hidden:**

- `AudioPlaybackCapture` yields a **mix of capture-permitted apps**, not separate
  vocal/drum/bass tracks. Low-frequency energy is labelled "bass energy", never
  "bass track detected".
- A player with `allowAudioPlaybackCapture=false` produces silence, not an error. The
  state machine distinguishes `NO_AUDIO_DATA` from `CAPTURE_NOT_ALLOWED` and
  `PROJECTION_REVOKED` so the diagnostics say which one actually happened.
- No BPM is reported below a confidence threshold — the estimate is suppressed
  rather than fabricated.
- Lyric assist is explicitly a **fallback**, marked in the UI as "not music
  analysis".

**DSP notes**: 2048-sample window / 512 hop at 44.1 kHz (~86 frames/s), Hann
window, adaptive peak tracking for band normalisation, Spectral-Flux onset with a
mean+k·σ adaptive threshold, and BPM from an interval histogram. All buffers are
allocated once; the steady-state path allocates nothing, and nothing touches the
main thread.

**Tests**: `AudioAnalysisTest` and `HapticEngineTest` cover FFT correctness, PCM16
signed decoding, stereo→mono averaging, band separation with synthetic sines,
silence handling, event priority, the 100 ms rate limit, the 10-per-second cap, and
mapper reset semantics. These run locally (`./gradlew test`); CI deliberately does
not run tests, per the existing project rule.

**中文**

新增独立模块 `music/haptics/`：读取系统允许捕获的播放音频，
经实时 DSP 分析驱动振动马达。跑在独立前台服务里，与歌词悬浮窗完全解耦——
不需要任何界面在前台。

链路：`MediaProjection` → `AudioPlaybackCapture` → `AudioRecord` → 环形缓冲 →
DSP（`FFT` → 频段能量 → 谱通量 → 瞬态 → BPM）→ `MusicFeatureFrame` →
`MusicHapticMapper` → 限流 → 振动器。

设置 → 音乐触感 提供：总开关、强度（轻柔/适中/强烈）、灵敏度 0~100、
歌词辅助回退、省电模式、测试按钮，以及可折叠的诊断信息
（采样率、帧率、单帧耗时、BPM、置信度、能量、输出模式）。

**把限制写在界面上，而不是藏起来：**

- `AudioPlaybackCapture` 拿到的是**符合条件应用的混音**，不是人声/鼓/贝斯分轨。
  低频能量只叫「低频能量」，绝不宣称「识别出贝斯轨」。
- 播放器设 `allowAudioPlaybackCapture=false` 时得到的是**静音而不是报错**。
  状态机区分 `NO_AUDIO_DATA` / `CAPTURE_NOT_ALLOWED` / `PROJECTION_REVOKED`，
  诊断页显示具体是哪一种。
- 置信度不足时**不输出 BPM**，宁可显示「不足以判定」也不编造数值。
- 歌词辅助明确标为**降级方案**，界面上写清「这不是音乐分析」。

**DSP 参数**：44.1kHz 下窗 2048 / 步长 512（约 86 帧/秒）、Hann 窗、
自适应峰值归一化、谱通量瞬态检测（均值 + k·σ 自适应阈值）、
间隔直方图估 BPM。所有缓冲一次分配，稳态零分配，全流程不碰主线程。

**测试**：`AudioAnalysisTest` 与 `HapticEngineTest` 覆盖 FFT 正确性、
PCM16 有符号解码、双声道混单声道、合成正弦的频段分离、静音处理、
事件优先级、100ms 限流、每秒 10 次上限、映射器重置语义。
本地 `./gradlew test` 运行；按项目既有约定，CI 不执行测试。

### Note: Android 16 Envelope API not used / 说明：未采用 Android 16 Envelope API

**English**

The spec asks for Envelope-based haptics on supported devices. The builder API for
it (`VibrationEffect.startWaveform().addControlPoint(long, int, float)`) is `@hide`,
not public SDK — implementing it literally would not compile. This release therefore
uses only public API: `createWaveform(long[], int[])` with a four-segment amplitude
envelope to approximate the same "attack-sustain-release" feel, and falls back to
single-shot `createOneShot` when the device lacks amplitude control. Frequency
profiles are not guessed; they wait for a confirmed public API.

**中文**

规格要求在有支持的设备上使用 Envelope 触感，但它的 builder API
（`VibrationEffect.startWaveform().addControlPoint(long, int, float)`）属于
`@hide`，不在公开 SDK 内，照字面实现根本编译不过。
因此本版只用公开 API：`createWaveform(long[], int[])` 配四段振幅包络，
近似同一种「起振—保持—收尾」手感；设备不支持振幅控制时退回 `createOneShot`。
频率相关能力不做猜测性实现，等确认公开 API 后再补。

---

## v1.19.62 · build140

### New: Traditional Chinese (Taiwan) — fully translated, not character conversion / 新增繁体中文（台湾）：逐条翻译，不是字形转换

**English**

A fourth language option, **Traditional Chinese**, added right after Simplified
Chinese as requested. Crucially, this is **not** a simplified→traditional
character conversion: Taiwan uses different vocabulary (快取/缓存, 設定/设置,
字型/字体, 螢幕/屏幕…), so a glyph converter would produce text that reads
wrong to Taiwanese users.

Every one of the 328 `tr()` call sites now carries a third argument with a
hand-written Taiwan-style translation (289 unique strings, 1:1 coverage). `tr()`
picks: English → English, Traditional → third argument, Simplified → first.
Language names themselves deliberately stay in their own script
("简体中文" is not rewritten, so the picker stays unambiguous).

**中文**

新增第四种语言「繁體中文」，按你的要求排在简体之后。关键点：这**不是**
简→繁字形转换——台湾用词不同（快取／缓存、設定／设置、字型／字体、
螢幕／屏幕…），字形转换出来的文字台湾用户读起来会很别扭。

328 处 `tr()` 调用全部补上第三个参数，填入逐条手写的台湾惯用译文
（289 条唯一文案，全覆盖）。`tr()` 按语言取：英文取第二参数、
繁体取第三参数、简体取第一参数。语言名本身刻意保持各自写法
（「简体中文」不被改写），这样选择器里四个选项不会混淆。

### Change: "Maintenance" moved to the bottom of the Advanced page / 维护板块移到高级页底部

**English**

The Maintenance group (clear all caches, clear cache and refetch current
lyrics, delete custom font) moved from the About page to the bottom of
Settings → Advanced, next to the cache rules it operates on.

**中文**

「维护」组（清理全部快取、清除快取并重新取得目前歌词、删除自订字型）
从关于页移到「设置 → 高级」页最底部，与它操作的快取规则放在一起。

### Build gate: three-language completeness check / 发版闸门：三语完整性检查

**English**

`scripts/check_i18n.py` now checks both that every Chinese literal is inside
`tr()` **and** that every `tr()` has a third (Traditional) argument. The script
is wired into CI as a hard gate before compilation, so a newly added string
missing its Taiwan translation blocks the build instead of reaching users as
Simplified Chinese. Data-only strings use a precise inline `I18N_DATA` marker
rather than whole-file exemptions, so new omissions in those files are still
caught.

**中文**

`scripts/check_i18n.py` 现在同时检查「中文文案是否被 tr() 包住」和
「每个 tr() 是否有第三个繁体参数」。脚本已作为编译前的硬闸门接入 CI，
新增文案漏写繁体译文会阻断构建，而不是让繁体用户看到简体。
纯数据文案用精确的行内 `I18N_DATA` 标记豁免（不是整文件豁免），
所以那些文件里将来新增的漏译照样能被抓到。

---

## v1.19.61 · build139

### Fix: tap-to-type on the Advanced sliders never opened the keyboard / 修复：高级页点数字唤不出输入法

**English**

The value was tappable and turned into a text field, but `onFocusChanged` fired
once with `isFocused=false` the moment the field entered composition (before focus
was established), which immediately called `commit()` and closed the field — the
keyboard never had a chance to open.

Now only "had focus, then lost it" commits (`hadFocus` flag), focus is requested
one frame after entering edit mode so the field is actually in composition, and the
keyboard is shown explicitly.

### Fix: top-right light/dark button did nothing when "follow system" was on / 修跟随系统时右上角明暗开关失效

**English**

`toggleDarkMode()` flipped `darkMode` but left `darkModeFollowSystem` on, and the
latter actually decides the theme — so the button looked broken. Manual toggling now
turns "follow system" off as well (same behaviour as the Appearance page switch),
and the button icon reflects the **effective** dark state (`systemDark` when
following) instead of the stored preference.

### Fix: duplicate category icons / 修设置页图标重复

**English**

Artist aliases and App scope both used `ic_cat_apps`; Lyric engine and Advanced both
used `ic_cat_engine`. Added two dedicated icons: `ic_cat_alias` (tag) and
`ic_cat_advanced` (sliders).

### P2: extracted `CandidateMatcher` / P2：拆出候选匹配器

**English**

The pure scoring logic (`score` / `scoreMerged`, the eight-tier ladder and
thresholds) moved out of `LyricRepository` into a standalone `CandidateMatcher`.
Repository keeps its public `score()` entry as a delegating wrapper, so the debug
page and existing callers are unchanged. Scoring is now a pure, single-purpose unit
that can be reviewed and tested on its own.

The search-pipeline half of the split is deliberately left in Repository for now —
it owns mutable per-request state (`SourcePool.tried`, attempts) and is coupled to
network concurrency; extracting it without a behaviour change needs its own pass.

### P2: targetSdk 34 → 35 / targetSdk 升级

**English**

One step only, not jumping to 36/37: each level tightens foreground-service and
notification behaviour, which are core to this app, and bundling several levels
would make any regression impossible to attribute. The main Android 15 change
(forced edge-to-edge) is already covered — the app has used `enableEdgeToEdge` plus
status/navigation bar padding since v1.19.x.

⚠️ Real-device verification needed: foreground service persistence on Android 15,
notification buttons, and overlay display.

**中文**

只升一级、不直接跳 36/37：每升一级都会收紧前台服务与通知行为，而这两项是
本 App 的核心；一次跨多级会让回归问题无法归因。Android 15 最主要的
edge-to-edge 强制变化已被现有代码覆盖（v1.19.x 起已启用 enableEdgeToEdge
与状态栏/导航栏 padding）。

⚠️ 需真机验证：Android 15 上前台服务常驻、通知按钮、悬浮窗显示。

**中文**

修复高级页点数字唤不出输入法（焦点时序）、跟随系统时右上角明暗开关失效
（手动切换现在会关掉跟随，图标显示实际明暗）、设置页四枚重复图标；
拆出纯评分器 `CandidateMatcher`；targetSdk 34 → 35（保守一级）。

---

## v1.19.60 · build138

### Fix: documentation version and size numbers were out of sync / 修复：文档版本号与体积数字不一致

**English**

An external audit of the repository caught two concrete documentation errors that
the version check did not cover:

- `BUILD.md` said `v1.19.60-build138` in its artifact table but
  `versionCode 135 / versionName 1.19.57` in the package section below — stale by two
  releases, and invisible to a check that only looks for `vX.Y.Z-buildN` strings;
- `README.md` (English) listed `~2.8 MB release / ~13.9 MB debug` while the Chinese
  version and BUILD.md both said `2.2 / 18.1 MB` — same APK, different numbers.

Both are corrected, and `scripts/check_version.py` now checks these two additional
invariants: the explicit `versionCode/versionName` line in BUILD.md, and equality of
the size numbers across README.md / README_ZH.md. Verified in reverse: reintroducing
either error makes the check fail.

**中文**

外部审计指出两处版本校验没覆盖的文档错误：

- `BUILD.md` 产物表写着 `v1.19.60-build138`，但下面包信息里是
  `versionCode 135 / versionName 1.19.57`——落后两个版本，
  只查 `vX.Y.Z-buildN` 格式的校验脚本根本发现不了；
- `README.md`（英文）写 `~2.8 MB release / ~13.9 MB debug`，
  中文版与 BUILD.md 却写 `2.2 / 18.1 MB`——同一个 APK，数字不一样。

两处已修正；`scripts/check_version.py` 新增两条校验：BUILD.md 里明示的
versionCode/versionName 行，以及 README 中英两版体积数字必须相等。
已反向验证：把错误改回去，脚本会正确拦截。

### New: R8 mapping files archived as private artifacts / 归档 R8 映射表

**English**

Release builds enable R8, so production crash stacks show obfuscated names like
`a.b.c`. Until now the repo kept no `mapping.txt`, making those stacks effectively
untraceable.

Every build now uploads `mapping.txt` (plus `configuration.txt`, `seeds.txt`,
`usage.txt`) as a **private Actions artifact** named `mapping-<version>-<sha>` with
90-day retention. Deliberately **not** attached to public Releases — anyone can
download Release assets, but mapping files require repository access. BUILD.md's
obfuscation note was updated in both languages accordingly.

**中文**

release 包开启 R8，线上崩溃堆栈里的类名是 `a.b.c` 这种乱码，
此前仓库没有 `mapping.txt`，等于丧失还原能力。

现在每次构建把 `mapping.txt`（连同 configuration / seeds / usage）上传为
**私有 Actions artifact** `mapping-<版本>-<SHA>`，保留 90 天。刻意**不**放进
公开 Releases——Release 资源任何人都能下载，而 mapping 文件需要仓库权限。
BUILD.md 的混淆说明也已中英双语同步更新。

---
## v1.19.59 · build137

### New: tap the value to type an exact number / 新增：点数值可手输

**English**

The four sliders on the Advanced page now show a tappable value. Tap it, type a
number, confirm — the slider jumps to that position. Previously the only way to
pick a value was dragging, which on a 0–5000 range cannot land on an exact number
such as 1200.

- the value is underlined while tappable, so it reads as editable;
- input accepts digits and a decimal point only, and is clamped to the slider's
  range on commit;
- invalid input is silently discarded (the value stays as it was) — a dialog for
  a mistyped digit would be more disruptive than no response;
- a confirm button sits next to the field because some IMEs do not fire the
  "done" action when the keyboard is dismissed.

Dragging still snaps to the slider's step (5 days / 100 files / 10 MB), while
typed input accepts any integer in range — typing 1200 files is a legitimate need
that a 100-step slider cannot express.

**中文**

高级页的四个滑条现在都会显示一个可点的数值。点它、输入数字、确认，滑条自动
跳到对应位置。此前只能拖动，在 0–5000 这种量程上根本停不到 1200 这样的准确值。

- 可点时数值下方有下划线，暗示「这里能改」；
- 输入只接受数字与小数点，提交时夹到滑条量程内；
- 非法输入静默丢弃（保持原值）——为输错一个数字弹对话框比没反应更烦；
- 输入框旁有「确定」按钮，因为部分输入法在收起键盘时不触发「完成」。

拖动仍然吸附到刻度（5 天 / 100 个 / 10 MB），手输则接受量程内任意整数——
「设成 1200 个文件」是真实需求，100 步一档的滑条表达不出来。

### Docs: more changelog back-translation / 文档：继续回译

**English**

Back-translated v1.19.35 through v1.19.43, bringing the English coverage to 21 of
104 historical sections. The rest follow the same format.

**中文**

已完成 v1.19.35 至 v1.19.43 的回译，历史段英文覆盖达到 21/104。其余按同格式继续。

---

## v1.19.58 · build136

### New: "Advanced" settings page with user-defined cache rules / 新增：高级页与可自定义缓存规则

**English**

The 30-day lyric cache expiry is now **unlimited by default**, and every cache
rule is user-adjustable from a new *Advanced* page (Settings → Advanced):

- **Lyric cache lifetime** — 0–365 days, leftmost = unlimited (default).
- **No-lyrics record lifetime** — 0–90 days, default 3.
- **File count limit** — 0–5000, default 500.
- **Storage limit** — 0–500 MB, default 20.

Every slider carries a one-line explanation of what it controls. `0` means
unlimited throughout, so "no limit" and "a very large number" are the same
action instead of making users guess whether 999 equals infinity.

The page is built from the same `GroupHeader` / `SettingCard` / `SliderRow`
components as every other page, so it follows the M3E/Miuix style switch,
light/dark, accent colour, OLED black and dynamic colour with no extra work.

Old behaviour is preserved as the default for every rule except the positive
TTL, which the user asked to change to unlimited.

**中文**

歌词缓存有效期改为**默认无限**，并且所有缓存规则都能在新开的「高级」页
（设置 → 高级）里调整：

- **歌词缓存有效期** —— 0–365 天，最左为无限（默认）；
- **无歌词记录有效期** —— 0–90 天，默认 3；
- **文件数上限** —— 0–5000，默认 500；
- **占用空间上限** —— 0–500 MB，默认 20。

每个滑条下面都有一句话解释它管什么。全部遵循「0 = 无限」，让「不想被限制」
和「不想填一个很大的数」是同一个操作，而不用去猜 999 算不算无限。

本页复用 `GroupHeader` / `SettingCard` / `SliderRow`，因此自动跟随
M3E/Miuix 两套界面风格，以及明暗、强调色、OLED 纯黑、动态取色。

除正缓存有效期按你的要求改为无限外，其余规则的默认值全部保持原样。

### English-mode audit: no Chinese left in any UI string / 英文模式全量审计

**English**

Added `scripts/check_i18n.py`, which scans every Kotlin string literal for CJK
characters and reports any that is **not** wrapped in `tr()`, skipping comments
and known data-only files. It found 184 suspects; after classification, the ones
that actually reach the screen were fixed:

- player controls, overlay toasts, permission card, rebind hint, minimal toggle;
- settings category summaries (these look like logic, not copy — the easiest to
  miss, and they render directly on the top-level list);
- the open-source licence page's 22 library descriptions (now a `usageEn` field
  with a `displayUsage` getter and a Chinese fallback);
- lyric source display names, notification placeholder, error reasons shown in
  the About dialog, and the debug page's labels;
- `PrecisionMode` labels/descriptions, which had the same
  one-time-evaluation problem as the other enums.

Two checks now run before release: this audit, and the CHANGELOG language gate.

**中文**

新增 `scripts/check_i18n.py`：扫描所有含中文的字符串字面量，报告**没有**被
`tr()` 包裹的那些（跳过注释与已知的数据文件）。共报出 184 处嫌疑，逐条分类后，
凡是真正会显示到界面的都已修掉：

- 播放器控制、悬浮窗 Toast、权限卡、重新绑定提示、精简模式切换；
- 设置目录的状态摘要（它们长得像逻辑而不像文案，最容易漏，实际直接渲染在
  一级列表上）；
- 开源许可页 22 条库说明（改为 `usageEn` 字段 + `displayUsage` getter，
  英文缺失时回退中文）；
- 歌词源显示名、通知占位文案、关于页对话框里的失败原因、调试页标签；
- `PrecisionMode` 的标签与说明，它存在与其他枚举相同的「启动时求值一次」问题。

发版前现在有两道检查：本审计，以及 CHANGELOG 双语闸门。

### Docs: back-translated changelog history / 文档：历史版本回译

**English**

Older changelog sections are being back-translated to English (English first,
Chinese below), newest first. The most recent releases are done; the rest follow
the same format.

**中文**

历史更新日志正在逐段回译（英文在上、中文在下），从最新往回推进。
最近几个版本已完成，其余按同样格式继续。

---

## v1.19.57 · build135

### Refactor: introduce `LyricRequestSettings` / 重构：取词设置改为可替换接口

**English**

`LyricRepository` used to call `SettingsStore.current()` directly. Two problems
with that: the data layer depended on UI-maintained global state, and the three
lookups were **separate reads**, so a settings change in between could yield a
half-old/half-new snapshot — a candidate from source A while source A is no
longer enabled.

Now it takes one `LyricRequestSettings.snapshot()` per request. The interface
exposes only the fields fetching needs, and `requestSettings` is a `var` so a
test double can be swapped in without touching the global store. Behaviour is
unchanged.

**中文**

`LyricRepository` 原先直接调 `SettingsStore.current()`。两个问题：数据层反向
依赖 UI 维护的全局状态；而且那三个字段是**分三次读**的，中间若有设置变更，
会拿到一半新一半旧的快照——出现「候选属于 A 源、但 A 源已不在启用列表」。

现在每次请求只取一次 `LyricRequestSettings.snapshot()`。接口只暴露取词真正
需要的字段，`requestSettings` 是 `var`，换测试替身不必动全局存储。行为不变。

### Change: move "Center lyrics" to the Lyrics page / 调整：歌词居中开关移到歌词页

**English**

Moved from *Appearance → Details* to *Lyrics page → Lyric content*, next to
word-by-word coloring and translation — it is a layout preference for the lyric
body, so it belongs with the other lyric-content switches.

**中文**

从「外观 → 详细设置」移到「歌词页 → 歌词内容」，与逐字染色、显示译文并列——
它管的是歌词正文排版，归在歌词内容里更符合「改歌词长什么样就去歌词页找」。

### Fix: redundant nested `tr()` calls / 修复：多余的嵌套 tr() 调用

Nine `tr(tr(...), ...)` call sites in AppearancePage had a translation wrapped
around another. Displayed text was correct, but the outer call was dead weight
and made the English strings look duplicated. Collapsed to a single `tr()`.

AppearancePage 里有 9 处 `tr(tr(...), ...)` 嵌套。显示结果是对的，但外层调用
完全是冗余，还让英文串看起来重复了一遍。已折叠成单个 `tr()`。

---

## v1.19.56 · build134

### Refactor: split oversized core files / 重构：拆分过大的核心文件

**English**

`LyricRepository.kt` (984 lines) and `HomeScreen.kt` (1617 lines) were doing
too many unrelated things. Two extractions, both with zero behaviour change:

- **`LyricDiskCache.kt`** — all disk-cache read/write/eviction logic
  (TTL, negative-cache TTL, size cap, mtime-based pruning, format dispatch).
  `LyricRepository` keeps only a one-line delegate plus the *business* rule
  "network failures must not be cached". Cache logic can now be changed
  without reading the fetch pipeline.
- **`LyricPageWidgets.kt`** — permission card, rebind hint, corner actions,
  minimal-mode toggle, `findActivity()`. These take only parameters and read
  no page state, so they were the safest thing to move; `HomeScreen` is now
  1367 lines and its state orchestration fits on one screen.

`CACHE_FORMAT` was verified to still be `2` — bumping it would invalidate every
user's on-disk cache and silently re-download on each track change.

**中文**

`LyricRepository.kt`（984 行）与 `HomeScreen.kt`（1617 行）混了太多互不相关
的职责。这次做了两处抽取，**行为零变化**：

- **`LyricDiskCache.kt`** —— 磁盘缓存的读写与淘汰全部移入（TTL、负缓存 TTL、
  容量上限、按 mtime 淘汰、格式分派）。`LyricRepository` 只留一行委托，以及
  「网络失败不落盘」这条**业务规则**。以后改缓存策略不必再翻取词管线。
- **`LyricPageWidgets.kt`** —— 权限卡、重新绑定提示、角落按钮、精简模式切换、
  `findActivity()`。它们只吃入参、不读页面状态，是最安全的外移对象；
  `HomeScreen` 降到 1367 行，状态编排一屏能看完。

`CACHE_FORMAT` 已核对仍为 `2`——加一会让所有用户现网缓存作废，
表现为每次切歌都重新联网。

### Build: official Maven repositories as fallback / 构建：官方源兜底

`settings.gradle.kts` declared **only** Aliyun mirrors. That works well in
China but breaks elsewhere and hides real errors: when a mirror lags behind,
the build fails with "Could not find xxx", which reads like a typo in the
dependency rather than a mirror-sync delay.

Aliyun mirrors stay first (China speed unchanged, Gradle stops at first hit),
with `google()` / `mavenCentral()` / `gradlePluginPortal()` appended as
fallback.

`settings.gradle.kts` 原先**只有**阿里云镜像。国内很快，但海外环境会变慢，
而且镜像同步延迟时会报「Could not find xxx」——看起来像依赖写错了，
实际是镜像还没同步到。

现在镜像仍排在前面（国内速度不变，Gradle 命中即止），后面追加
`google()` / `mavenCentral()` / `gradlePluginPortal()` 兜底。

### CI: version consistency gate / CI：版本一致性前置校验

`scripts/check_version.py` runs before packaging and fails the build when
`versionName`/`versionCode`, the CHANGELOG top heading, the version strings in
README/BUILD, or the artifact-name template disagree. A CHANGELOG section that
is only a heading (empty body) is also rejected.

This class of mistake compiles fine and only shows up as a wrong Release page,
which nobody notices until a user asks "which version am I on?".

`scripts/check_version.py` 在打包前执行：`versionName`/`versionCode`、
CHANGELOG 顶部标题、README/BUILD 里的版本串、产物命名模板，四者不一致就
让构建失败；CHANGELOG 段落只有标题没有内容也会被拦下。

这类错误照样能编译，只会在 Release 页面上体现为「更新日志对不上版本」，
而那个错要等用户问「我装的是哪版」才会发现。

### Docs: English first, Chinese second / 文档：默认英文、中文在后

Since the project is usable outside China, English is now the default
presentation language:

- `README.md` is **English**; the Chinese version moved to `README_ZH.md`,
  both carrying a language switcher;
- `CHANGELOG.md` / `BUILD.md` cannot host a switcher, so each keeps English on
  top and Chinese below;
- Release notes follow the same rule via the CHANGELOG section.

项目已不只面向中文用户，所以英文改为默认展示语言：

- `README.md` 为**英文**，中文版移到 `README_ZH.md`，两份都带语言切换；
- `CHANGELOG.md` / `BUILD.md` 放不了切换器，改为英文在上、中文在下；
- Release 正文通过 CHANGELOG 段落继承同一规则。

---

## v1.19.55 · build133

### Fix: wrong `feat.` handling dropped songs during cross-source matching / 修复：`feat.` 处理顺序错误导致跨源匹配漏歌

**English**

`TextMatch.normalize` ran `replace("feat.", " ")` before the noise-suffix
regex (SUFFIX). But SUFFIX's `feat\.?.*` branch needs to **match `feat` itself**
in order to swallow the artist name that follows; once it has already been
replaced, all that remains is bare text like " somebody" and SUFFIX has nothing
to anchor on.

Result: `"Shape of You feat. Somebody"` normalised to `"shape of you somebody"`,
which no longer equals `"Shape of You"` — the matcher concluded they were
different songs and **silently dropped it**, so users saw "there are lyrics but
this song finds none".

Fixed by running SUFFIX first and demoting `replace` to a fallback.

> Found while writing parser/matching regression tests: the assertion
> `normalize("Shape of You feat. Somebody") == normalize("Shape of You")`
> failed outright. The tests were later rolled back as requested (verified
> locally), but the defect fix was kept.

**中文**

### 修复：`feat.` 处理顺序错误导致跨源匹配漏歌

`TextMatch.normalize` 先用 `replace("feat.", " ")` 抹掉 feat 标记，再跑
噪音后缀正则（SUFFIX）。而 SUFFIX 里的 `feat\.?.*` 需要**匹配到 feat 本身**
才能把后面那一整段歌手名一起吃掉；先抹掉之后就只剩「 somebody」这种
裸文本，SUFFIX 无从下手。

结果：`"Shape of You feat. Somebody"` 归一化成 `"shape of you somebody"`，
与 `"Shape of You"` 不相等 —— 匹配阶段认为不是同一首，**直接漏掉这首歌**，
用户看到的现象是「明明有歌词却搜不到」。

已调整为 SUFFIX 先行、`replace` 降为兜底。

> 这个 bug 是在写解析器/匹配回归测试时发现的：断言
> `normalize("Shape of You feat. Somebody") == normalize("Shape of You")`
> 直接失败。测试本身随后按要求回滚（本地已验证），但缺陷修复保留。

---

## v1.19.54 · build132

### New: full English UI + language picker / 新增：全英文界面 + 语言选择

**English**

The Appearance page gained a *Language* section: **System / 简体中文 /
English**, defaulting to System (Chinese if the system is Chinese, English
otherwise). Switching applies immediately, no restart.

- About 160 UI strings are now bilingual, covering settings, the lyrics page,
  the overlay, notifications, About, lyric sources, aliases and the engine;
- Enum text (UI style, player theme, settings categories) evaluates lazily —
  enum entries are computed once at class init, so putting `tr()` in the
  constructor would freeze them at the launch language.

### New: custom font (takes over all app text) / 新增：自定义字体

**English**

Appearance → *Font* lets you pick a local ttf/otf:

- it is **copied into app-private storage** (`files/fonts/`), so deleting the
  original file has no effect;
- applied through both Typography and LocalTextStyle, so **the lyrics page and
  the desktop overlay switch too** (they set font sizes directly and do not read
  Typography);
- the font name is shown in settings; the delete entry lives in
  *About → Maintenance* and labels the button with the font name.

### New: dark mode follows the system / 新增：夜间模式跟随系统

**English**

Appearance → *Appearance mode* gained a *Follow system* switch (on by default),
driven by the system dark mode. Toggling light/dark manually turns following
off. The sun/moon button on the top-level page stays where it was.

### Fix: second-level pages returned to the wrong parent / 修复：返回不回到来源页

**English**

Entering Settings → Appearance → Lyrics page and pressing back jumped straight
to the **top-level settings page**, skipping Appearance. It now remembers the
origin page and returns there.

### Change: About page and the maintenance section / 调整：关于页与维护板块

**English**

- "Personal blog" renamed to **Author blog** and moved below the contact email;
- the "Community" group is gone (QQ group and its entry removed);
- *Lyric engine → Maintenance* moved wholesale to the About page: clear all
  caches, clear cache and refetch, and delete the custom font (labelled with its
  name).

### Note: track-change crossfade and mesh presets (already shipped) / 说明

**English**

Verified in v1.19.53: the 500 ms crossfade and per-cover mesh rotation had
already landed in v1.19.33/34; nothing changed here.

**中文**

### 新增：全英文界面 + 语言选择

外观页新增「语言」板块：**跟随系统 / 简体中文 / English**，默认跟随系统
（系统为中文显示中文，其余一律英文）。切换即时生效，不需要重启。

- 约 160 条界面文案完成双语化，覆盖设置、歌词页、悬浮窗、通知、关于、
  歌词源、别名、引擎等全部界面；
- 枚举项文案（界面风格、播放器主题、设置分类）改成惰性求值，
  避免「类初始化时算一次、切语言不跟着变」的经典陷阱。

### 新增：自定义字体（接管全 App 文字）

外观页「字体」板块可选本地 ttf / otf 文件：

- 选中后**复制到应用私有目录**（`files/fonts/`），用户删除原文件也不影响；
- 通过 Typography + LocalTextStyle 双通道覆盖，**歌词页歌词与桌面悬浮窗
  也一并换字体**（它们不读 Typography，是直接写字号的那类 Text）；
- 字体名会显示在设置里；删除入口在「关于 → 维护」，按钮上标注字体名。

### 新增：夜间模式跟随系统

外观页「明暗」板块新增「跟随系统」开关（默认开启）：由系统深色模式决定。
手动切白天/夜间会自动关闭跟随。一级页右上角的太阳/月亮按钮保留原位。

### 修复：二级页返回不回到来源页

从「设置 → 外观 → 歌词页」进入后按返回，旧实现直接跳回设置**一级页**，
跳过了外观页一层。现在记录来源页，「从哪来的回哪去」。

### 调整：关于页与维护板块

- 「个人博客」改名「**作者博客**」，移到「联系邮箱」下方；
- 删除「交流」分组（QQ 群与交流入口整体移除）；
- 「取词引擎 → 维护」整组搬到「关于」页：清理全部缓存、清除缓存并重取、
  删除自定义字体（标注字体名）都在这里。

### 说明：换歌交叉淡化与 mesh 预设（此前已实现）

v1.19.53 已核实：500ms 交叉淡化与 mesh 按封面哈希轮换在 v1.19.33/34
即已落地，本版无改动。

---

## v1.19.53 · build131

### Removed the Salt Classic style; default is now Material 3 Expressive / 删除 Salt 经典风格

**English**

Salt Classic overlapped heavily with M3E, and keeping both only made the choice
harder. The interface style is back to **two options**:

- **Material 3 Expressive** (default): tuned spring transitions plus 20 dp
  rounded cards;
- **Miuix style**: MIUI/HyperOS look.

Users who had picked Salt land on M3E automatically after upgrading — the two
were always the same lineage, so the look stays continuous.

### New: OLED true black / 新增：OLED 纯黑模式

**English**

Appearance → *Appearance mode* gained a switch (only shown in dark mode): the
night background goes from dark grey to **true black**, and unlit pixels draw no
power on OLED. Surface tiers are lifted slightly (#0A0A0A / #131313 / #1C1C1C)
so grouping stays readable. Miuix backgrounds are wired up as well.

### New: centre lyrics / 新增：歌词居中显示

**English**

New switch on the Appearance page: centre every lyric line horizontally. Off by
default (left-aligned, matching Salt / Apple Music reading layout). Applies to
word-by-word lines, plain lines and translation lines alike.

### Appearance page gains a light/dark switch / 外观页补白天黑夜切换

**English**

The dark-mode switch moved into the Appearance page's *Appearance mode* group,
writing the same setting as the sun/moon button on the top-level page (which
stays where it was).

### Fix: predictive back (in-app follow-the-finger animation, per docs) / 修正

**English**

v1.19.51 only opted in via the manifest, so the page still closed instantly —
that is not what the platform defines as predictive back. This version implements
the documented behaviour:

- three callbacks on `OnBackPressedCallback` (`handleOnBackStarted` /
  `handleOnBackProgressed` / `handleOnBackCancelled`) capture the gesture
  **progress**;
- overlay pages (settings home and sub-pages, lyric sources) translate with the
  finger, direction decided by the starting edge
  (`translationX = ±width × progress`, the formula from the official sample),
  with a slight fade;
- cancelling mid-gesture springs the page back; crossing the threshold
  completes the transition.

**中文**

### 删除 Salt 经典风格，默认改为 Material 3 Expressive

Salt 经典与 M3E 观感高度重合，保留两套只是让选择变复杂。界面风格回到**二选一**：

- **Material 3 Expressive**（默认）：可调数值弹簧转场 + 20dp 大圆角卡片；
- **Miuix 风格**：MIUI/HyperOS 观感。

曾选过 Salt 的用户升级后自动落到 M3E（观感连续，两者本就一脉）。

### 新增：OLED 纯黑模式

外观页「明暗」分组新增开关（仅夜间模式显示）：夜间背景由深灰换成**纯黑**，
OLED 屏幕上黑色像素不发光，夜间更省电。分组卡片按层级微抬升
（#0A0A0A / #131313 / #1C1C1C），保持可辨。Miuix 风格的 miuix 底色同样接上。

### 新增：歌词居中显示

外观页新增开关：每行歌词水平居中；默认居左（与 Salt / Apple Music 的
阅读型排版一致）。逐字染色行、普通行、译文行三处同时生效。

### 外观页补白天/黑夜切换

外观页「明暗」分组内新增夜间模式开关，与一级页右上角的太阳/月亮按钮
写同一个设置（该按钮保留原位不动）。

### 修正：预测性返回手势（按官方文档实现 App 内跟手动画）

v1.19.51 只做了 manifest opt-in，返回时页面仍是瞬间关闭——那不是官方
定义的预测性返回。本版按官方文档补齐：

- 用 `OnBackPressedCallback` 的 `handleOnBackStarted` / `handleOnBackProgressed`
  / `handleOnBackCancelled` 三段回调接住手势**进度**；
- 覆盖页（设置一级/二级页、歌词源页）随手指平移，方向按手势起始边缘决定
  （`translationX = ±width × progress`，官方示例公式），并轻微淡出；
- 手势中途取消 → 页面弹回原位；滑过阈值 → 弹簧退出动画接管；
- 开关关闭时仍保持旧版「立即退出」，行为完全不变。

> 实现细节：androidx 兼容层里边缘属性叫 `swipeEdge`（不是 `touchEdge`），
> 值是 Int 常量而非枚举——已按实际签名核对。

### 开源许可审核

- 版本号全面刷新：Compose 1.7.5→1.12.1、material3 1.3.1→1.4.0、
  activity-compose 1.9.2→1.13.0、core-ktx 1.13.1→1.18.0、
  lifecycle 2.8.7→2.9.4、coroutines 1.8.1→1.9.0、Kotlin 2.0.21→2.4.21；
- 新增 **Miuix 0.9.3**（Apache-2.0）条目；
- 删除 **Accompanist Drawable Painter**：SaltUI 2.0.10 的 POM 已不含它，
  代码里也没有任何引用——列着一个未使用的库属于错误署名；
- 确认 Glasmio / Emil 在代码、README、致谢表中均无残留；
- 修正 README 里「为引入 Glasmio 升级构建链」的过时表述、Metrolist 的
  「AGSL 实现」描述（实际是 CPU 逐帧合成）。

### 说明：换歌交叉淡化与 mesh 预设轮换（此前已实现）

这两项在 v1.19.33/34 就已落地，本版只做核实：

- **换歌 500ms 交叉淡化**：换封面时保留旧帧，`crossFade` 500ms 线性推进，
  Salt 的 `AlphaAnimation(1.0→0.0)` 同款（`FlowingLightFrames`）；
- **不同歌曲流光形状不同**：Salt 的 5 组 mesh 预设（6×6 顶点，反编译自
  `ju3`）按封面哈希轮换，同一首歌保持稳定（`FlowingMeshPresets.pick`）。

---

## v1.19.52 · build130

### Settings restructure: new "Appearance" section / 设置页重构

**English**

A new Appearance entry on the settings home gathers everything about how the app
looks:

- **Interface style**: Salt Classic / Miuix / Material 3 Expressive;
- **Accent colour**: dynamic colour (Material You) switch plus six preset dots;
- **System**: predictive back gesture switch (Android 13+);
- **Display**: master switch for desktop overlay lyrics (the old standalone
  Display page only had this one item, so it was merged in and removed);
- **Details**: navigation into the lyrics page and overlay settings (each has a
  dozen options, so they stay separate sub-pages instead of becoming three
  screens of scrolling).

The top level is now: Appearance / Lyric sources / App scope / Artist aliases /
Lyric engine / About.

### New: accent colour / 新增：强调色

**English**

When dynamic colour is off (or the device is below Android 12) you can pick one
of six presets (steel blue / blue / purple / teal / orange / magenta) to override
the app accent (switch thumb, titles, outlines). With dynamic colour on, the
accent follows the wallpaper; a custom value is remembered but paused.

### Copy review / 文本审核

**English**

- The lyrics page's "Appearance" group header is now "Theme & colors", so it no
  longer collides with the top-level Appearance page;
- the overlay's "Lock position" subtitle said "unlock by returning to this page",
  which went stale once the notification unlock button returned in v1.19.46 — it
  now reads "unlock from the notification or here";
- the auto-colour explanation on the lyrics page went from three lines to one,
  keeping the essentials (Salt-style translucent text, varies per cover).

### Fix: notification stuck on "Starting…" (regression since v1.19.46) / 修复

**English**

Since v1.19.46 the foreground notification never updated after the "Starting…"
placeholder — track name and buttons all missing. Root cause: when v1.19.46 added
a third listener (lock state) and refactored the `combine`, the trailing
**`.collect` was dropped entirely**. `combine(...)` is a cold flow; building it
without subscribing means the whole chain silently dies — it compiles, throws
nothing, and only shows up on a real device. The original v1.18.7 code always had
the collect; restored here with a regression note.

### New: Material 3 Expressive interface style / 新增：M3E 界面风格

**English**

A third interface style:

- **no new dependency**: material3 1.4.0 stable pulled
  `MaterialExpressiveTheme` / `MotionScheme` back to internal (confirmed by a CI
  error on the first attempt), so the expressive look is implemented locally —
  motion parameters taken from androidx's official ExpressiveMotionTokens, value
  for value;
- page transitions and press feedback use the official expressive springs
  (dampingRatio 0.8 / stiffness 380), noticeably springier than Miuix;
- cards use 20 dp corners (M3E's shape language is rounder than the 12 dp
  default);
- staggered list entry and press-scale feedback share code with Miuix.

### New: Monet dynamic colour (Material You, Android 12+) / 新增：动态取色

**English**

On by default: accent and surface colours derive from the wallpaper
(`dynamicLight/DarkColorScheme`). The lyrics page's Salt palette and the overlay
are unaffected. The switch is hidden below Android 12.

### New: predictive back switch (Android 13+) / 新增：预测性返回开关

**English**

On by default: at the root level, pressing back plays the system "peek at the
home screen" preview animation; off restores the old instant exit. The manifest
enables `enableOnBackInvokedCallback`; back handling on overlay pages is
unaffected (in-app back logic still takes priority). Hidden below Android 13.

**中文**

### 设置页重构：新增「外观」分区（用户指定收纳清单）

设置首页新增「外观」入口，把所有「长什么样」的设置收进一处：

- **界面风格**：Salt 经典 / Miuix / Material 3 Expressive 三选一；
- **强调色**：动态取色（Material You）开关 + 六档预设强调色圆点；
- **系统**：预测性返回手势开关（Android 13+）；
- **显示方式**：桌面悬浮窗歌词总开关（原「显示方式」独立页面只有这一项，已并入并删除）；
- **详细设置**：歌词页 / 桌面悬浮窗的导航入口（两者各有十几个设置项，摊平会让外观页变成三屏长，保持独立二级页）。

一级目录相应精简为：外观 / 歌词源 / 监听范围 / 歌手别名 / 取词引擎 / 关于。

### 新增：强调色（Accent Color）

「动态取色」关闭（或设备低于 Android 12）时可从六档预设（钢蓝 / 蓝 / 紫 /
青绿 / 橙 / 玫红）中选一个覆盖 App 强调色（开关选中态、标题、描边等）；
开启动态取色时强调色跟随壁纸，自定义值保留但暂停生效。

### 文本审核（去冗杂、纠过时）

- 歌词页里原「外观」分组标题改为「主题与颜色」，避免与一级「外观」页重名；
- 悬浮窗「锁定位置」副标题「解锁需回到此页面」已过时（v1.19.46 通知栏解锁按钮回归），
  改为「可在通知栏或此处解锁」；
- 歌词「自动取色」说明从三行压缩到一句，保留关键信息（Salt 同款半透明字色、随封面变化）。

### 修复：通知永远卡在「正在启动…」（v1.19.46 起的回归）

自 v1.19.46 起，前台服务通知在发出「正在启动…」占位后就**永远不再更新**——
歌名、按钮全部消失。根因：v1.19.46 给通知更新链加第三个监听源（锁定状态）
重构 `combine` 时，把末尾的 **`.collect` 整个弄丢了**。`combine(...)` 是冷流，
只构建不订阅的话整条链静默死亡——编译通过、无任何报错，只有真机观察能发现。
v1.18.7 原版写法一直带着 collect，本次恢复并补上防回归注释。

### 新增：Material 3 Expressive 界面风格（三选一）

「界面风格」加入第三项 **Material 3 Expressive**：

- **零新增依赖**：material3 1.4.0 稳定版把 `MaterialExpressiveTheme` /
  `MotionScheme` 收回了 internal（首次提交实测 CI 报错确认），
  故 expressive 观感为自实现——动效参数取自 androidx 官方
  ExpressiveMotionTokens，与官方 expressive 方案一字不差；
- 页面转场与按压反馈使用官方 expressive 弹簧（dampingRatio 0.8 /
  stiffness 380），比 Miuix 风格更「弹」一档；
- 卡片换 20dp 大圆角（M3E 的形状语言比默认 12dp 圆润一档）；
- 列表错峰入场、按压缩放反馈与 Miuix 风格同源。

### 新增：Monet 动态取色（Material You，Android 12+）

「动态取色」开关默认开启：强调色与表面色跟随系统壁纸自动生成（`dynamicLight/DarkColorScheme`）。歌词页的 Salt 配色与
桌面悬浮窗不受影响。Android 12 以下设备不显示此开关。

### 新增：预测性返回手势开关（Android 13+）

「预测性返回手势」开关默认开启：开启后，在应用根层级按返回会播放系统「预览回桌面」的预测动画；关闭则回到旧版的立即退出。
manifest 已开启 `enableOnBackInvokedCallback`，覆盖页返回不受影响
（仍由应用内返回逻辑优先处理）。Android 13 以下设备不显示此开关。

---

## v1.19.50 · build128

### Removed the Emil and Glasmio styles: APK drops from 74.9 MB back to ~3 MB / 删除两套风格

**English**

After Glasmio landed the release APK **ballooned from 2.8 MB to 74.9 MB**
(debug: 102 MB) — its dependency chain pulls in multi-ABI native rendering
libraries (.so), the full SF Symbols icon set and navigation3. R8 cannot strip
native libraries or resources, so the size could not be recovered. Decision:
**remove both the Emil motion and Glasmio glass styles entirely**, along with
their dependencies, manifest exemptions, lint config and motion tokens.

The interface style is back to **two options**:

- **Salt Classic** (default): the original interface language;
- **Miuix style**: MIUI/HyperOS look (miuix itself is ~1 MB, so it stays).

Users who had picked Emil/Glass fall back to Salt Classic automatically (the old
value matches no enum entry and is safely ignored on read — no migration
needed). The v1.19.47 toolchain upgrade (Gradle 9.6 / AGP 9.4 / Kotlin 2.4 /
compileSdk 37.1) **stays** — it costs no size and is the necessary foundation
for Miuix and future component libraries.

### Size comparison

| Version | release | debug |
| --- | --- | --- |
| v1.19.46 (before) | 2.8 MB | 14.0 MB |
| v1.19.48–49 (with Glasmio) | 74.9 MB | 102.6 MB |
| v1.19.50 (after removal) | **2.18 MB** | 18.1 MB |

**中文**

### 删除 Emil 与 Glasmio 两套风格：安装包从 74.9MB 回落到 3MB 级（用户拍板）

Glasmio 引入后 release APK **从 2.8MB 暴涨到 74.9MB**（debug 102MB）——
它的依赖链带着 native 多架构渲染库（.so）、SF Symbols 完整图标库、
navigation3 等一整套新组件，R8 混淆裁不掉 native 库与资源，减不回去。
用户拍板：**Emil 动效与 Glasmio 玻璃两套风格整体移除**，连带依赖、
manifest 豁免、lint 配置、动效 token 一起清理。

界面风格回到**二选一**：

- **Salt 经典**（默认）：原版界面语言；
- **Miuix 风格**：MIUI/HyperOS 观感（miuix 自身只有 1MB 级，保留）。

曾选过 Emil/Glass 的用户升级后自动回退 Salt 经典（旧值无法匹配新枚举，
读取时安全回退，无需迁移）。v1.19.47 的构建链升级（Gradle 9.6 / AGP 9.4 /
Kotlin 2.4 / compileSdk 37.1）**保留**——它本身不占体积，且是
Miuix 与未来组件库的必要地基。

### 体积对照

| 版本 | release | debug |
| --- | --- | --- |
| v1.19.46（引入前） | 2.8 MB | 14.0 MB |
| v1.19.48~49（Glasmio 在） | 74.9 MB | 102.6 MB |
| v1.19.50（本次删除后） | **2.18 MB** | 18.1 MB |

---

## v1.19.49 · build127

### Fourth interface style: Miuix (MIUI/HyperOS look) / 第四套界面风格：Miuix

**English**

The interface style card went from three options to **four**, adding **Miuix
style** — [compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix),
a Compose reproduction of MIUI/HyperOS: MIUI's large-corner cards, switches with
drag gestures and haptic feedback, springy press feedback, and spring-driven
page transitions.

- version 0.9.3 is exactly the transitive dependency Glasmio already used, so no
  second copy of miuix is introduced — the runtime dependency is simply promoted
  to a direct one;
- miuix has no minSdk floor, so **every device can pick it** (unlike Glasmio,
  which needed Android 12+);
- MiuixTheme is independent of MaterialTheme: text colours still follow the
  app's light/dark theme, while cards and switches use MIUI's own palette.

The four styles: **Salt Classic** (default) / **Emil motion** (same look, new
motion) / **Glasmio glass** (Android 12+) / **Miuix style** (all devices). Scope
is unchanged: in-app screens only; the lyrics page and overlay are unaffected.

**中文**

### 第四套界面风格：Miuix（MIUI/HyperOS 观感，用户指定）

「界面风格」卡片从三选一扩为**四选一**，新增
**Miuix 风格**——[compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix)
（MIUI/HyperOS 的 Compose 复刻）：MIUI 大圆角卡片、带拖动手势与触感反馈的
MIUI 开关、弹性按压反馈、页面转场为弹簧推入。

- 版本 0.9.3 与 Glasmio 的传递依赖完全一致（Glasmio 内部就用它），
  不引入第二份 miuix，只把 runtime 依赖提升为可直引；
- miuix 无 minSdk 门槛，**全部设备可选**（不像 Glasmio 要 Android 12+）；
- MiuixTheme 独立于 MaterialTheme，壳内文字颜色仍跟随项目的白天/夜间主题，
  卡片与开关用 MIUI 官方配色。

四种风格小结：**Salt 经典**（默认）/ **Emil 动效**（外观不变只换动）/
**Glasmio 玻璃**（Android 12+）/ **Miuix 风格**（全设备）。
范围约定不变：只作用于 App 内界面，歌词页与桌面悬浮窗不受影响。

---

## v1.19.48 · build126

### Three interface styles: Salt Classic / Emil motion / Glasmio glass / 三套界面风格

**English**

The settings home gained an *Interface style* card with three options, applied
immediately:

- **Salt Classic** (default): the current interface language, no extra motion;
- **Emil motion**: applies Emil Kowalski's (emilkowalski/skills) motion
  engineering principles — EASE_OUT curves, press-scale (0.97), asymmetric
  enter/exit transitions (250 ms in / 160 ms out), staggered list entry. Same
  look, different *feel*;
- **Glasmio glass**: brings in [NEORUAA/Glasmio](https://github.com/NEORUAA/Glasmio)
  (a 1:1 Compose reproduction of iOS 27 Liquid Glass, Apache-2.0) — glass-material
  settings cards (background sampling blur + refraction + specular highlight),
  GlasmioSwitch with the iOS-native look, iOS spring page transitions, and iOS
  colours.

**Scope**: in-app screens only. The lyrics page's Salt flowing background and
translucent text, and the overlay, are **unaffected by any style**. Glasmio
requires Android 12 (API 31+), so the option is hidden on older devices and
falls back to Salt Classic when config migrates to one.

### Supporting changes

- Settings rows, switch rows and option rows gained press-scale feedback under
  Emil/Glass (SALT keeps native ripple — zero behaviour change);
- the build-chain upgrade from the previous build (build125) is fully in use:
  Glasmio's AAR is shrunk by R8, keeping release growth in check.

**中文**

### 三套界面风格：Salt 经典 / Emil 动效 / Glasmio 玻璃（用户指定）

设置首页新增「界面风格」卡片，三选一，即点即生效：

- **Salt 经典**（默认）：现状界面语言，零花哨动效；
- **Emil 动效**：应用 Emil Kowalski（emilkowalski/skills）的动效工程原则
  ——EASE_OUT 曲线、按压缩放（scale 0.97）、页面转场进出不对称
  （进入 250ms / 退出 160ms）、设置目录行错峰入场。外观不变，只换「动」；
- **Glasmio 玻璃**：引入 [NEORUAA/Glasmio](https://github.com/NEORUAA/Glasmio)
  （iOS 27 Liquid Glass 的 Compose 1:1 复刻，Apache-2.0）——
  设置卡片换玻璃材质（背景采样模糊 + 折射 + 高光），开关换 iOS 原生观感
  的 GlasmioSwitch，页面转场是 iOS 推入弹簧，配色自动切 iOS 色。

**范围约定**：三套风格只作用于设置页 / 歌词源页等 App 内界面；
歌词页的 Salt 流光背景与半透明字色、桌面悬浮窗**不受任何风格影响**
（核心对标场景不动）。Glasmio 组件要求 Android 12（API 31+），
低版本设备上该选项不出现；配置迁移到旧设备时自动回退 Salt 经典。

### 配套

- 设置目录行与开关行、选项行在 Emil/Glass 风格下有按压缩放反馈
  （SALT 保持原生 ripple，行为零变化）；
- 上一版（build125）升级的构建链在本版完整投入使用：
  Glasmio AAR 依赖随 R8 混淆自动裁剪，release 体积增长可控。

---

## v1.19.47 · build125

### Toolchain upgrade (groundwork for the next UI change) / 构建链整体升级

**English**

**No user-visible change** — this release replaces the foundation only. The next
version introduces Glasmio (a Compose reproduction of iOS 27 Liquid Glass) as a
third optional interface style, and its AAR requires the compileSdk 37.1 /
Kotlin 2.4 / Compose 1.12 toolchain; the old one simply would not compile it. The
version combination below mirrors Glasmio's own build config — the fact that it
compiles there is proof the combination works:

- Gradle 8.7 → 9.6.0, AGP 8.6.1 → 9.4.1, Kotlin 2.0.21 → 2.4.21;
- compileSdk 34 → 37.1 (AGP 9 DSL: `release(37) { minorApiLevel = 1 }`);
- JDK 17 → 21 (CI updated too);
- Compose BOM 2024.10.01 → 2026.09.00, activity-compose → 1.13.0;
- AGP 9 bundles Kotlin: the `org.jetbrains.kotlin.android` plugin is removed and
  Kotlin compilation comes from the com.android plugin, with jvmTarget aligned to
  compileOptions.

minSdk stays 26 (Android 8.0+ still supported), targetSdk stays 34 (no
behavioural difference). SaltUI stays at 2.0.10; compatibility with Compose 1.12
is verified by this release's CI.

**中文**

### 构建链整体升级（为下一版 UI 改造铺路）

本版**没有任何用户可见的功能变化**，纯粹是换地基——下一版将引入
Glasmio（iOS 27 Liquid Glass 的 Compose 复刻）作为第三套可选界面风格，
而它的 AAR 硬性要求 compileSdk 37.1、Kotlin 2.4、Compose 1.12 时代的
构建链，旧链编不过去。本次升级的版本组合直接对齐 Glasmio 仓库自己的
构建配置（它能编过自己就是组合可行的证明）：

- Gradle 8.7 → 9.6.0，AGP 8.6.1 → 9.4.1，Kotlin 2.0.21 → 2.4.21；
- compileSdk 34 → 37.1（AGP 9 新 DSL `release(37) { minorApiLevel = 1 }`）；
- JDK 17 → 21（CI 同步）；
- Compose BOM 2024.10.01 → 2026.09.00，activity-compose → 1.13.0；
- AGP 9 内建 Kotlin：`org.jetbrains.kotlin.android` 插件移除，
  Kotlin 编译由 com.android 插件自带，jvmTarget 随 compileOptions 对齐。

minSdk 26 不变（Android 8.0+ 照旧可装），targetSdk 34 不变（行为无差异）。
SaltUI 保持 2.0.10，与 Compose 1.12 的兼容性由本版 CI 验证。

---

## v1.19.46 · build124

### Faster cover re-check: every 0.2 s / 封面重比对提速

**English**

The content-fingerprint comparison inside the observation window is shortened
from 0.5 s to **0.2 s**, so the placeholder-to-real-artwork swap keeps up
better. The power-saving gate is unchanged: once a song's cover has **changed
once** (typically placeholder → real), re-checking stops for that song
permanently; the high frequency only applies during the window where it has not
changed yet. The flag resets on track change, so previous/next track still fetch
their own artwork.

### New notification button: lock/unlock overlay lyrics / 通知栏新增锁定按钮

**English**

When locked, the overlay passes all taps through, and the in-app unlock chip was
removed back in v1.18.8, so unlocking previously meant returning to settings. The
notification now carries a second persistent button: "Lock overlay lyrics" when
unlocked, "Unlock overlay lyrics" when locked — no need to leave the current app.

**中文**

### 封面重比对提速：0.2 秒一次（用户拍板）

观察窗内的内容指纹比对间隔从 0.5 秒缩短到 **0.2 秒**——占位图换真图
跟得更紧。省电闸不变：同一首歌封面**换过一次**（典型：占位图 → 真图）
就永久停止这首歌的重比对，高频只发生在「还没换过」的观察期内；
切歌时标记自动复位，上一首/下一首照常取新封面。

### 通知栏新增「锁定/解锁桌面歌词」按钮

锁定后悬浮窗整体点击穿透，且 v1.18.8 起解锁小窗已按用户要求删除、
此前解锁只能回设置页。现在通知栏常驻第二个按钮：没锁给
「锁定桌面歌词」、锁着给「解锁桌面歌词」，解锁不用离开当前 App。

---

## v1.19.45 · build123

### Cover re-check strategy adjusted / 封面重比对策略调整

**English**

- Within the 30-second observation window after artwork arrives, the
  fingerprint comparison interval goes from 3 s to **0.5 s** (the placeholder
  should be replaced as soon as possible);
- **comparison stops for a song once its cover has changed once** — real artwork
  rarely changes again, and calling getBitmap/downsample every 0.5 s is wasted
  CPU;
- track changes are unaffected: the cache entry is rebuilt wholesale (different
  fingerprint), so a new song still runs the full "retry without artwork, then
  observe with artwork" flow and never inherits the previous cover.

### Other sources checked for missing translations / 其他源译文排查

**English**

Checked the translation path for NetEase / Kugou / Kuwo / Lrclib one by one —
**none has the QQ bug**: NetEase's `tlyric` plus transliteration fallback,
Kugou's `[language:]` tag extraction from KRC, Kuwo's `<0,0>` translation-line
collection all extract and pass translations correctly. Lrclib's API does not
offer translations at all (only synced/plain originals), so there is nothing to
fetch.

**中文**

### 封面重比对策略调整（用户拍板）

- 拿到封面后的 30 秒观察窗内，内容指纹比对间隔 **3 秒 → 0.5 秒**
  （占位图换真图要尽快跟上）；
- **同一首歌换过一次封面后就此停止比对**——真图到位后基本不会再变，
  继续每 0.5 秒 getBitmap/downsample 是白烧 CPU；
- 切歌不受影响：换歌时缓存条目整体重建（指纹不同），新歌照常走
  完整的「无封面重试 + 带封面重观察」流程，不会沿用上一首的图。

### 其他歌词源译文排查结果

逐一核对了网易/酷狗/酷我/Lrclib 的译文链路，**没有 QQ 那样的丢译文
bug**：网易 `tlyric` + 音译兜底、酷狗 KRC `[language:]` 标签提取、
酷我 `<0,0>` 译文行收集，全都正确提取并传递；Lrclib 接口本身不提供
译文（只有原文 synced/plain），无可取。

---

## v1.19.44 · build122

### Fix: QQ Music silently dropped translations for foreign songs / 修复：QQ 译文被丢弃

**English**

Measured with `scripts/qq_qrc_probe.py`, two things were confirmed:

1. **Chinese songs never had translations** — the QQ API simply does not return
   a `trans` field for them (verified with a mainland track), so that was never
   our bug;
2. **foreign songs do have translations, but our code dropped them** — QQ's
   decrypted `trans` is a **ready-made LRC** (`[00:01.54]...`), not QRC, and it
   was being fed into `qrcToLrc`, which only understands `[number,number]` lines.
   Nothing matched, it returned null, and the translation was empty.

Now the form is detected: LRC goes straight to the parser (`//` placeholder lines
are filtered so the first line does not receive a "/" translation), the QRC form
keeps the old path defensively, and the plaintext fallback channel now also
carries the translation that was previously never fetched.

### Colour picker: default thumb position and visibility / 调色盘滑条

**English**

In every colour panel (lyrics page / overlay settings, overlay popup) the
brightness and opacity thumbs **now start at the far right** when their value was
at the far left (brightest / fully opaque), instead of opening in the invisible
"black thumb on black bar" state. The thumb itself is white with a black outline
so it reads at both ends. Note this changes the initial colour when a panel opens
at pure black / fully transparent (black → white, transparent → opaque); only
confirming commits, and cancelling writes nothing.

**中文**

### 修复：QQ 音乐外语歌译文被静默丢弃

实测（`scripts/qq_qrc_probe.py`）确认两件事：

1. **中文歌本来就没有译文** —— QQ 接口对中文歌根本不返回 `trans`
   字段（晴天实测），不是软件的问题；
2. **外语歌有译文，但被我们的代码丢掉了** —— QQ 的 `trans` 解密后
   是**现成的 LRC**（`[00:01.54]如果只是一场梦`），不是 QRC；此前
   一律塞进只认 `[数字,数字]` 行格式的 `qrcToLrc`，一行都匹配不上
   → 返回 null → 译文为空。

现在按实际形态分流：LRC 直接交给解析器（滤掉 `//` 占位行，避免
首句配上一条「/」译文），QRC 形态防御性保留老路径；明文回退通道
也补上了此前一直没取的译文。

### 调色盘：滑条小三角默认位置与可见性

所有取色面板（歌词页/悬浮窗设置、悬浮窗弹出）：明度条与透明度条
的小三角**顶在最左端时默认移到最右端**（明度最亮 / 完全不透明），
不再以「黑三角贴黑条」的不可见状态开场；三角本身改为白底黑描边，
明暗两端都看得清。注意：这会改变面板以纯黑/全透明开场时的初始
颜色（黑→白、全透明→不透明），点「确定」才落盘，「取消」无写入。

---

## v1.19.43 · build121

### Fix: overlay could not be dragged, and jumped to the left edge after resizing / 修复拖不动与跳左

**English**

- Root cause was a v1.19.10 regression: dragging updated the window coordinates
  but only committed layout when the bounds were clamped, so normal dragging did
  nothing visible. The horizontal offset silently accumulated, and the next
  layout change — pressing A+/A− to change text size — applied it all at once,
  sliding the full-width window to the left screen edge.
- Dragging now applies immediately, and horizontal bounds are clamped so at least
  200 px of the window stays on screen.

### Fix: cover stuck on the placeholder after a track change (players with slow artwork such as Spotify) / 修复封面卡在占位图

**English**

- Root cause: on track change these players first emit a *placeholder* image —
  which is a successful, non-null read — so the retry logic, which only looked
  for "no artwork at all", was blocked. When the real artwork arrived the track
  fingerprint was unchanged, the cache still hit, and the placeholder was pinned
  permanently; only backgrounding and reopening fixed it.
- Now, for 30 seconds after artwork arrives, the content fingerprint is compared
  every 3 seconds: real artwork is swapped in automatically, and unchanged
  content causes no disruption. The URI-observation window was also extended from
  20 s to 60 s.

### Fix: candidate list squeezed on the manual lyric search page / 修复候选区被挤压

**English**

"Last automatic fetch" at the bottom is now collapsed by default and expands on
tapping the title, with a capped height and its own scrolling, so the candidate
list regains its full scrollable space.

### Copy updates / 文本更新

**English**

- The *Display* summary no longer mentions the removed notification-bar lyrics;
- the "Flowing background" subtitle no longer mentions a colour extractor (the
  implementation is Salt-style CPU synthesis);
- "Freeze background while paused" now matches the actual behaviour (freezes
  about 2 s after pausing);
- the Display page hint states the notification contains no lyrics;
- the "Lyrics page theme" subtitle explains the text-colour mechanism
  (Salt-style translucent text).

**中文**

### 修复：桌面悬浮窗拖不动、字号缩放后跳到屏幕左边

- 根因是 v1.19.10 的回归：拖动时改了窗口坐标却只在「越界被夹」时才提交布局，
  正常拖动窗口纹丝不动；横向位移一直暗中累积，直到按 A+/A− 改字号触发
  布局变化时被一次性应用 —— 全宽窗口整体横移，看起来就是「突然靠到左侧屏幕边框」。
- 现在拖动即时生效；横向也加了边界，窗口至少留 200px 在屏内，不会再整条跑没影。

### 修复：切歌后封面一直显示占位图（Spotify 等封面来得慢的播放器）

- 根因：播放器切歌时先发一张「占位图」（这是一次成功的读取，非空），
  此前的重试只认「完全没有封面」，被占位图堵死；之后真图就绪时曲目指纹
  不变，缓存照旧命中，占位图被永久钉住 —— 只能切后台重进。
- 现在拿到封面后的 30 秒内每 3 秒比对一次内容指纹：真图到了自动换上，
  内容没变则零扰动。封面 URI 路径的观察窗也从 20 秒延长到 60 秒。

### 修复：歌词源手动搜索页候选区被挤压

- 底部「上次自动取词过程」改为默认折叠、点标题展开，展开后限高滚动，
  候选列表恢复完整的可滚动空间。

### 文本更新

- 设置目录「显示方式」摘要去掉已下线的「通知栏」；「流动背景」副标题不再
  提着色器（现行实现是 Salt 式 CPU 合成流光）；「暂停时冻结背景动画」副标题
  与新行为（暂停约 2 秒后冻结）对齐；显示方式页提示明确「通知不含歌词」；
  「歌词页主题」副标题说明字色机制（Salt 同款半透明字色）。

---

## v1.19.42 · build120

### Fix: "Freeze background while paused" switch did nothing / 修复冻结开关失效

**English**

Reported from real use: switch on, playback paused, background still animating.

**Root cause**: since v1.8.2 the freeze condition read
`freezeBackdropOnPause && !playing && state.track == null`. While paused the
track is still there (`track != null`, the title is still on screen), so the
condition could never hold and the switch was inert.

**Fix**: freeze only after `!playing` has lasted **2 seconds**
(`PAUSE_FREEZE_DELAY_MS`). Freezing on `!playing` alone would be wrong: external
players (Spotify and friends) briefly stop reporting STATE_PLAYING between
tracks, so the background would stutter during normal playback. Freezing after a
genuine 2-second pause works, while track gaps (far shorter than 2 s) are
unaffected.

- `ui/screen/HomeScreen.kt`: freeze decision is now delay-confirmed
  (`LaunchedEffect` + `pausedLongEnough`), with the dead `state.track == null`
  condition removed.

**中文**

### 修复：「暂停时冻结背景动画」开关失效

用户实测：开关开着、暂停播放，背景照样在动。

**根因**：v1.8.2 起冻结条件写成了
`freezeBackdropOnPause && !playing && state.track == null` ——
暂停时曲目明明还在（`track != null`，界面还显示着歌名），这个条件
永远不成立，开关形同虚设。

**修法**：`!playing` **持续 2 秒**才真正冻结（`PAUSE_FREEZE_DELAY_MS`）。
不能直接改成 `!playing` 就冻结 —— 外部播放器（Spotify 等）的
MediaSession 在切歌间隙会短暂不报 STATE_PLAYING，直接冻结会让背景在
正常播放中反复卡住；真暂停 2 秒后画面停下，切歌间隙（远短于 2 秒）
不受影响。

- `ui/screen/HomeScreen.kt`：冻结判定改为延迟确认
  （`LaunchedEffect` + `pausedLongEnough`），去掉失效的
  `state.track == null` 条件。

---

## v1.19.41 · build119

### Lyric text colour now structurally identical to Salt: truly translucent text over the flowing light / 歌词字色与 Salt 同构

**English**

v1.19.40 already matched Salt for base colour and alpha solving, but one
structural difference remained: we **pre-composited** the translucent colour with
the background and returned a fixed opaque colour, so the text was a flat, static
block. Salt draws **genuinely translucent text** straight onto the flowing light,
so every pixel shows the background directly beneath it — that is where the
"text has colour, different per song, and the surface moves with the flow" look
comes from. This release closes that last gap:

- `util/AlbumTextColor.kt`: added `translucentTextColorFor` (keeps alpha; binary
  search on a white base → black fallback → opaque fallback colour when neither
  works). `textColorFor` (the opaque composited version) stays for solid UI;
- `ui/screen/HomeScreen.kt`: lyric body and lyrics-page text now use the
  **translucent** colour drawn directly over the flowing background; solid
  controls such as player-bar buttons keep the pre-composited opaque version
  (`themeLyricColorSolid`) so stacked transparency cannot make them unreadable
  (the v1.19.36 lesson);
- reference point unchanged: the background colour being solved against is the
  live visible average after the theme scrim (reported twice per second), with a
  WCAG contrast target of 5.5 (Salt's own level).

**中文**

### 歌词字色与 Salt 完全同构：真·半透明字直接画在流光上

v1.19.40 已把基准色与 alpha 求解做到与 Salt 一致，但仍有一个结构性差异：
我们把「半透明色」**预先与背景合成**，返回一块固定不透明色 —— 字色成了
平的、不动的色块。而 Salt 是**真正的半透明字**直接画在流光上，每个像素
透出它正下方那块背景的颜色 —— 这才是「字有颜色、每首歌不同、字面跟着
流光起伏」的观感来源。本版补上这最后一环：

- `util/AlbumTextColor.kt`：新增 `translucentTextColorFor`（保留 alpha，
  白基准二分 → 黑兜底 → 中间灰无解时返回不透明兜底色）；
  `textColorFor`（不透明合成版）保留，供实心 UI 使用。
- `ui/screen/HomeScreen.kt`：歌词正文与歌词页文字改用**半透明色**直接
  画在流光背景上；播放条按钮等实心控件改用预合成的不透明版
  （`themeLyricColorSolid`），避免透明度叠加导致看不清（v1.19.36 教训）。
- 对照物不变：求解背景色 = 叠加主题蒙层后的实时可见平均色（2 次/秒上报），
  WCAG 对比度目标 5.5（Salt 同款档位）。

---

## v1.19.40 · build118

### Lyric colour: faithful reproduction of SaltPlayer's "translucent white/black over the cover" / 严格复刻 Salt 字色

**English**

User feedback: "I remember my Salt has coloured text in light mode, and it
differs per song." The observation was right — **v1.19.39's conclusion that it is
plain black-or-white was wrong**.

**Full decompilation evidence chain** (SaltPlayer 12.9.0):

1. the lyrics entry receives the cover bitmap:
   `k81.Ԯ(ʝ, fa0, float, boolean, Song, Bitmap cover, long, qa0, fa0, tb0, int)`;
2. cover → AndroidX Palette: `v7_14 = new …(p29)` — the class holds a Bitmap, its
   `Ϳ()` returns `Bitmap.getConfig()`, `Ԩ(...)` reads pixels internally, exactly
   matching `androidx.palette.graphics.Palette`;
3. colour is bound to the cover (`f25.Ԩ`, the scrolling lyrics view):
   `remember(Palette, cover)`;
4. text colour = translucent colour with a dynamic alpha: `m83.Ϳ()` (a variant of
   Material Color Utilities' `TextColorUtil`) binary-searches the minimum alpha
   on a **white** base, falling back to black when white fails;
   `ʝ.Ԩ(default, range)` = `default.copy(alpha = dynamic)`;
5. the dominant colour is chosen with Material Color Utilities' swatch selection
   (`l92.ԩ` compares population and saturation).

**⭐ Key point: Salt's text has colour and differs per song because the text is
translucent** — translucent white over a colourful cover picks up the cover's
tint after compositing.

**Changes** (`util/AlbumTextColor.kt` rewritten):

- base colour is **always pure white** (not `#282828`, and not black/white by
  theme);
- binary-search the minimum alpha that meets the WCAG contrast target against the
  background; if white cannot, fall back to black (Salt's own fallback);
- return an **opaque** colour after compositing with the background — visually
  equivalent to Salt's translucent version, but safe to use as a solid UI colour
  (the v1.19.36 pitfall).

Measured (light flowing background, 9 cover hues): text hue differs from cover
hue by **0.0°–1.6°**, every song gets its own colour, and contrast is ≥5.5
throughout.

**中文**

### 歌词颜色：严格复刻 SaltPlayer 的「半透明白/黑压在封面上」

用户反馈：「我记得我的 Salt 在白天模式下，字体是有颜色的，不同歌的还不同」——
用户观察是对的，**v1.19.39 推翻成「纯黑/纯白二选一」是错的**。

**完整反编译证据链**（SaltPlayer 12.9.0）：

1. **播放页歌词入口接收封面**：
   `k81.Ԯ(ʝ, fa0, float, boolean, Song, Bitmap 封面, long, qa0, fa0, tb0, int)`
2. **封面 → AndroidX Palette**：`v7_14 = new …(p29)` —— 该类字段是 Bitmap、
   `Ϳ()` 返回 `Bitmap.getConfig()`、`Ԩ(...)` 内部取像素，与
   `androidx.palette.graphics.Palette` 结构完全一致。
3. **颜色与封面绑定**（`f25.Ԩ`，滚动歌词视图）：
   ```java
   lp5 v9_3 = nh0.ޢ(state, "Cover artwork", tb0, 48);
   ৡ v15_3 = (tb0.Բ(Palette) | tb0.Ԭ(v9_3));   // remember(Palette, 封面)
   ```
4. **字色 = 半透明色 + 动态 alpha**：`m83.Ϳ()`（Material Color Utilities 的
   `TextColorUtil` 变体）以**白**为基准二分求最小 alpha，白不行换黑基准；
   `ʝ.Ԩ(default, 范围)` = `default.copy(alpha = 动态值)`。
5. **取主色的算法**是 Material Color Utilities 的 swatch 选择
   （`l92.ԩ` 比较 population 与 saturation）。

**⭐ 关键：Salt 的字「有颜色、每首歌不同」，是因为字是半透明的** ——
半透明白压在彩色封面上，合成后自然带上封面的色调。

**改动**（`util/AlbumTextColor.kt` 重写）：

- 基准色**恒为纯白**（不是 `#282828`、也不是按主题切黑白）；
- 二分求最小 alpha，使「白带该 alpha」与背景的 WCAG 对比度达标；
  白基准无解则换黑基准（与 Salt 同款兜底）；
- 与背景**合成**后返回**不透明**色（观感等价 Salt 的半透明版，
  但可安全当实心 UI 色用 —— v1.19.36 的坑）。

实测（浅色流光，9 种色调封面）：字色色相与封面色相相差 **0.0°~1.6°**，
每首歌的字色都不同；对比度全部 ≥5.5。

## v1.19.39 · build117

### Lyric colour aligned exactly with SaltPlayer: black/white base plus dynamic alpha (overturns v1.19.38) / 严格对齐 Salt：推翻 v1.19.38

**English**

User feedback: "your lyric colour still differs from Salt in both light and dark
mode — go decompile and work out how its text colour is actually computed, don't
guess."

**Complete decompilation finding** (SaltPlayer 12.9.0, play-page lyric component
`androidx.media3.kh3`):

```java
// ① read the user-configured lyric colour (default pure black)
yg2 base = ((ʝ) config).Ԩ(vg2.Ԯ, l64.ՠ);

// ② force it to greyscale: red=0, blue=0, keep only green, zero the alpha
//    (mask=13 → bit0 red / bit2 blue / bit3 alpha, green keeps its value)
yg2 gray = wh0.ࡤ(base, 0, k, 0, 0, 13);

// ③ apply the dynamically computed alpha (mask=10 → green and alpha set to k)
yg2 c = cu4.ׯ(gray, k);
```

where `k = uh0.ދ(of(ʝ.Ԫ() - 64.0f), of(v4_7 - 12.0f))` (a division, floored at
0) — an alpha **computed at runtime**.

**So Salt's lyric colour = one base colour (default pure black, user-changeable)
plus a dynamic alpha. It is not derived from the cover's hue.**

One key fact also confirmed: **`PlayerTheme.playerActivityMainColor` (pure white for
dark flowing, #282828 for light) has zero call sites in 12.9.0** — the play page
never uses it as text colour. The light/dark difference is expressed in the
**background scrim** (dark `#52000000`/`#1A000000` darkening, light
`#95FFFFFF`/`#2AFFFFFF` brightening), which we already reproduce.

**Therefore "different songs have different lyric colours" comes from differing
background brightness, not from one hue per song.**

**Changes**:

- `util/AlbumTextColor.kt` rewritten: pick the base colour by **theme tendency**
  (light flowing → black text, dark flowing → white text), fall back to the
  opposite extreme when background contrast is insufficient, and return an
  **opaque** colour (a translucent colour multiplied by alpha again in the UI
  becomes invisible — the v1.19.36 pitfall);
- `ui/screen/HomeScreen.kt`: lyric colour uses that logic and tracks the live
  background (twice per second);
- removed v1.19.38's "derive from cover hue" implementation (wrong direction).


**中文**

### 歌词颜色严格对齐 SaltPlayer：纯黑/纯白 + 动态透明度（推翻 v1.19.38）

用户反馈「你的歌词字体颜色在白天模式和黑夜模式下还是和 Salt 不一样，去反编译搞清楚
他的字体颜色是怎么计算出来的，不要猜」。

**完整反编译结论**（SaltPlayer 12.9.0，播放页歌词组件 `androidx.media3.kh3`）：

```java
// ① 取用户配置的歌词色（默认纯黑 Color.Black）
yg2 base = ((ʝ) config).Ԩ(vg2.Ԯ, l64.ՠ);

// ② 强制成「灰阶」：red=0、blue=0，只保留 green 通道，alpha 归零
//    （mask=13 → bit0 red / bit2 blue / bit3 alpha 生效，green 保持传入值）
yg2 gray = wh0.ࡤ(base, 0, k, 0, 0, 13);

// ③ 补上动态算出的 alpha（bu4 的 mask=10 → green 与 alpha 同时设为 k）
yg2 c = cu4.ׯ(gray, k);
```

其中 `k = uh0.ދ(of(ʝ.Ԫ() - 64.0f), of(v4_7 - 12.0f))`（一个除法，下限 0）
—— 是**运行时算出来的**透明度。

**因此 Salt 的歌词色 = 「一个基准色（默认纯黑，用户可改）+ 动态 alpha」，
不按封面色相算。**

同时确认了一件关键事实：
**`PlayerTheme.playerActivityMainColor`（深色流光 = 纯白、浅色流光 = #282828）
在 12.9.0 里零调用** —— 播放页根本没拿它做字色。深浅主题的差别体现在
**背景蒙层**（深色 `#52000000`/`#1A000000` 压黑、浅色 `#95FFFFFF`/`#2AFFFFFF`
提白），这部分我们已经复刻。

**所以「不同歌曲歌词颜色不同」的来源是背景明暗不同**，而不是每首歌一个色相。

**改动**：

- 新增 `util/AlbumTextColor.kt`（重写）：按**主题倾向**（浅色流光 → 黑字、
  深色流光 → 白字）选基准色，若背景对比度不够则自动换另一种极端色兜底，
  返回**不透明**色（半透明色在 UI 里再乘一次 alpha 会不可见 —— v1.19.36 的坑）。
- `ui/screen/HomeScreen.kt`：歌词色改用上述逻辑，跟随实时背景（2 次/秒）。
- 删除 v1.19.38 的「按封面色相算」实现（方向错了）。

## v1.19.38 · build116

### Fix: no artwork after a track change (only recovered by backgrounding) / 修切歌拿不到封面

**English**

User report: "switching to the next track often gets no artwork; I have to go to
the background and come back for it to load."

**Root cause**: players generally publish metadata **in several steps** (title
and artist first, artwork one beat later). The cache decided on "same fingerprint
plus the current metadata carries an artwork key", so when the follow-up step
**still had no artwork**, the "no artwork" result was pinned permanently — there
was no third chance.

Backgrounding and returning worked because `metaCache.clear()` inside
`MediaSessionWatcher.start()` forced a re-parse.

**Changes**:

- `media/MediaSessionWatcher.kt`: cache entries record when they were parsed;
  **a cached entry without artwork is re-parsed once 1.5 s have passed** (time
  throttled, not every tick — that would deserialise a 4 MB bitmap each time);
  added `invalidateArtworkCache()` which clears only the no-artwork entries
  (targeted, so other sessions' text caches are untouched);
- `media/PlaybackMonitor.kt`: added `refreshArtwork()` = targeted invalidation
  plus an immediate re-fetch;
- `ui/components/AlbumBackdrop.kt`: when both sources fail to provide artwork,
  retry four times 1.2 s apart, covering "artwork is late" without the user
  having to background the app.

### Change: lyric colour derived from the album's dominant colour (differs per song) / 改按专辑主色算

**English**

User report: "in light mode Salt gives each song a different lyric colour, worked
out from the album art; yours is the same for everything."

**Confirmed by decompilation**: `androidx.media3.m83` is **AndroidX Palette's
Swatch** (`toString()` prints `Swatch [RGB: #…] [HSL: …] [Population: …]
[Title Text: #…] [Body Text: #…]`, matching Palette.Swatch exactly), and
`m83.Ϳ()` computes two text colours from that swatch. The previous version
mistook it for a plain Swatch.

v1.19.37 instead picked colours by **background lightness** — brightness only, no
hue — and under the light flowing theme the background is constantly brightened
by a white scrim, so every song ended up nearly the same colour.

**Changes**:

- new `util/AlbumTextColor.kt`: take the cover's **dominant Palette colour** and
  binary-search lightness in its **hue/saturation** until WCAG contrast against
  the background is met, so **the text carries the cover's tint and adapts in
  lightness**. Measured: warm red album → `#A53223`, bright yellow → `#60550F`,
  blue → `#3357B1`, purple → `#733BB7`, all with contrast ≥5.5;
- `ui/components/AlbumBackdrop.kt`: `rememberAlbumPalette` also returns
  `swatchColor`, still running Palette only once per page;
- `ui/screen/HomeScreen.kt`: lyric colour comes from `AlbumTextColor`, animated
  with `animateColorAsState` (350 ms) on track change so it does not flash.

The colour is **fixed per song and does not jitter with the flowing light** —
the user wanted "different per song", not "flickering within one song".

**中文**

### 修：切歌后拿不到封面（要切后台才恢复）

用户反馈「经常切换下一首歌时获取不到封面，一定要切到后台再重新进才能获取到」。

**根因**：播放器切歌普遍**分几步发 metadata**（先歌名/歌手，隔一拍再补封面）。
缓存的判据只有「指纹相同 + 当前 metadata 带封面键」，一旦播放器补的那一步
**仍没带封面**，那份「无封面」的结果就被永久钉死 —— 没有第三次机会。

而「切后台再进来」能拿到，是因为 `MediaSessionWatcher.start()` 里的
`metaCache.clear()` 强制重解析了一次。

**改动**：

- `media/MediaSessionWatcher.kt`：
  - 缓存条目记下解析时刻；**缓存里无封面且距上次解析超过 1.5 秒**时
    也重解析（时间节流，不是每 tick 都做 —— 那会每次反序列化 4MB 位图）；
  - 新增 `invalidateArtworkCache()`：只清「无封面」的条目（定向失效，
    不误伤其它会话的文本缓存）。
- `media/PlaybackMonitor.kt`：新增 `refreshArtwork()` = 定向失效 + 立刻重拉。
- `ui/components/AlbumBackdrop.kt`：两条来源都没拿到封面时，主动重试
  4 次（每次间隔 1.2 秒）—— 覆盖「封面迟到」的情况，不必用户切后台。

### 改：歌词颜色按「专辑主色」算（不同歌曲不同颜色）

用户反馈「Salt 白天模式下不同歌曲歌词颜色也是不同的，他是根据专辑图片之类
的算出来的，而现在你给我的是所有都相同」。

**反编译确认**：`androidx.media3.m83` 就是 **AndroidX Palette 的 Swatch**
（`toString()` 输出 `Swatch [RGB: #…] [HSL: …] [Population: …]
[Title Text: #…] [Body Text: #…]`，与 Palette.Swatch 标准格式一致），
`m83.Ϳ()` 为该 swatch 色算出两档文字色。上一版误判它只是 Swatch。

而 v1.19.37 的实现按**背景明暗**取色 —— 只用亮度不用色调，浅色流光主题下
背景一直被白蒙层提亮，结果所有歌的字色几乎一样。

**改动**：

- 新增 `util/AlbumTextColor.kt`：取封面的 **Palette 主色**，在它的
  **色相/饱和度**下二分明度，使与背景的 WCAG 对比度达标 ⇒
  **字色带封面色调，且深浅自适应**。
  实测：暖红专辑 → `#A53223`、明黄 → `#60550F`、蓝 → `#3357B1`、紫 → `#733BB7`，
  对比度均 ≥5.5。
- `ui/components/AlbumBackdrop.kt`：`rememberAlbumPalette` 顺带返回
  `swatchColor`（dominant swatch），整页仍只跑一次 Palette。
- `ui/screen/HomeScreen.kt`：歌词色改由 `AlbumTextColor` 推导；
  切歌时用 `animateColorAsState`（350ms）平滑过渡，避免闪一下。

字色**按歌确定、不随流光实时跳动**（用户要的是「不同歌曲不同」，
不是「同一首歌乱闪」）。

## v1.19.37 · build115

### Lyric colour now truly varies continuously with the background / 字色随背景连续变化

**English**

User report: "the lyric colour is still fixed, not solved from the artwork like
Salt."

**Decompiling SaltPlayer 12.9.0 revealed the exact mechanism**: the play page's
text colour is

```
le0.ޓ(baseColor, colorLambda) = baseColor.copy(alpha = lambda())
```

where the lambda binary-searches alpha against the WCAG contrast target. The key
point: **it has no shortcut for "contrast is already sufficient, just use the
base colour" — it always binary-searches.**

This project had that shortcut, hence:

| Light theme (base = dark grey #282828) | before | after (Salt's way) |
| --- | --- | --- |
| background (250,245,240) | `#282828` | `#646362` |
| background (230,220,210) | `#282828` | `#565452` |
| background (200,190,180) | `#282828` | `#434140` |
| background (170,160,150) | `#282828` | `#2B2B2B` |

The first four rows were identical — the direct cause of "the colour is fixed".

**Changes**:

- `util/ContrastColor.kt`: removed both shortcuts ("contrast is enough, return
  the base colour") from `foregroundFor` and `solveMinAlpha`, so everything goes
  through binary-searching alpha. It still returns a **composited opaque** colour,
  visually equivalent to Salt's translucent one but safe as a solid UI colour (so
  the v1.19.36 pitfall cannot recur);
- `ui/components/FlowingLightFrames.kt`: sampling now only covers **the band
  where lyrics sit** (25 %–75 % of the height) instead of the whole image
  average — the flowing light is a gradient, so the global average can differ
  noticeably from the actual brightness behind the text;
- `ui/screen/SettingsPages.kt`: the colour wheel now starts from the currently
  effective text colour instead of the theme's fixed base.

Measured with a probe: contrast ≥5.5 on every background, colour varies
continuously, and word-level highlight is clearly distinct from the sung part.

**中文**

### 歌词字色改成真正「随背景连续变化」（不再是固定色）

用户反馈「歌词字体颜色还是固定的，不像 Salt 那样是取色算出来的」。

**反编译 SaltPlayer 12.9.0 找到了确切机制**：播放页的字色是

```
le0.ޓ(基准色, 取色lambda) = 基准色.copy(alpha = lambda())
```

其中 lambda 用 WCAG 对比度**二分**求出 alpha。
关键点：**它没有「对比度已经够就直接用基准色」这条捷径 —— 总是二分。**

而本项目之前有那条捷径，于是：

| 浅色主题（基准 = 深灰 #282828） | 改前 | 改后（Salt 方式） |
| --- | --- | --- |
| 背景 (250,245,240) | `#282828` | `#646362` |
| 背景 (230,220,210) | `#282828` | `#565452` |
| 背景 (200,190,180) | `#282828` | `#434140` |
| 背景 (170,160,150) | `#282828` | `#2B2B2B` |

前四行完全一样 —— 这就是「颜色是固定的」的直接原因。

**改动**：

- `util/ContrastColor.kt`：去掉两条捷径（「对比度够就直接返回基准色」，
  在 `foregroundFor` 与 `solveMinAlpha` 里各有一条），统一走二分求 alpha。
  仍返回**合成后的不透明色**，观感等价于 Salt 的半透明色，但可安全当实心
  UI 色用（v1.19.36 修过的那个坑不会重演）。
- `ui/components/FlowingLightFrames.kt`：取色只统计**歌词所在区域**
  （画面 25%~75% 高度那一段），不再用整张图的平均色 —— 流光是有渐变的，
  全局平均色与歌词那一块的实际明暗可能差不少。
- `ui/screen/SettingsPages.kt`：色轮初值改用当前实际生效的字色（原先用
  主题的固定基准色，与实际不符）。

实测（探针）：所有背景下对比度均 ≥ 5.5，字色随背景连续变化，逐字高亮与
已唱部分区分明显。

## v1.19.36 · build114

### Fix: colour picking zeroed the alpha, making the title and buttons invisible and word highlighting dark / 修复 alpha 被清零

**English**

User report: "word-by-word lyrics no longer light up, the song title is gone, and
the previous/next buttons are gone too."

**Root cause was one line** (in the colour picking added by v1.19.34):

```kotlin
// prefer the base colour; if it already contrasts enough, return it opaque
if (contrast(baseColor, background) >= ratio) {
    return baseColor and 0x00FFFFFF      // comment says opaque; alpha is zeroed
}
```

`and 0x00FFFFFF` **zeroes the alpha**, returning a fully transparent colour — and
this was the **most common branch** (the base colour usually contrasts enough).

Three symptoms follow:

| Symptom | Mechanism |
| --- | --- |
| **Title missing** | the title uses `lyricColor` = the picked colour → alpha 0 → transparent |
| **Prev/next buttons missing** | button tint = `onTextColor.copy(alpha = 0.3f)` → the base is transparent, so 0.3 of it is still transparent; the middle button uses an opaque `accent` and stayed visible |
| **Word highlight dark** | `LyricText(highlightColor = picked /* transparent */, dimColor = copy(0.45))` made the highlight fainter than the sung part — exactly backwards |

The lyric lines themselves looked fine because the whole line used
`color.copy(alpha = if (isActive) 1f else 0.45f)`, and `copy` overwrote the alpha,
bypassing the bug.

**Fix**: `foregroundFor` now **returns an opaque colour** (translucent foreground
composited over the background). Visually identical, but safe as a solid UI colour
and safe to derive 0.45 / 0.3 secondary alphas from.

Also fixed a performance problem: the background colour was reported **every
frame** (24 fps), recomposing the whole page 24 times a second (flowing
background, lyric list and player bar all re-run), which made the word animation
drop frames. It is now throttled to **twice per second** — colour picking only
needs to track the slow brightness drift.

**中文**

### 修复：歌词颜色取色把 alpha 清零，导致歌名/按键不可见、逐字不亮

用户反馈「逐字歌词不会亮了、歌曲名字也没有了、上一首和下一首的按键也没有了」。

**根因是一行代码**（v1.19.34 引入的取色功能里）：

```kotlin
// 首选基准色；若它本身与背景的对比度就够，则返回不透明的基准色。
if (contrast(baseColor, background) >= ratio) {
    return baseColor and 0x00FFFFFF      // ← 注释说"不透明"，实际 alpha 被清成 0
}
```

`and 0x00FFFFFF` 把 alpha **清零**了，返回的是**完全透明**的颜色。
而这偏偏是**最常见的分支**（基准色与背景对比度本来就够）。

三个症状由它派生：

| 症状 | 机制 |
| --- | --- |
| **歌曲名字不见了** | 歌名用 `lyricColor` = 取色结果 → alpha 0 → 完全透明 |
| **上一首/下一首按键不见了** | 按钮 tint = `onTextColor.copy(alpha = 0.3f)` → 底色透明，改成 0.3 也还是透明；中间那枚用 `accent`（不透明）所以看得见 |
| **逐字不亮** | `LyricText(highlightColor = 取色结果 /* 透明 */, dimColor = copy(0.45))` → **高亮部分反而比已唱部分更淡**，正好反了 |

歌词行本身看起来正常，是因为整行 Text 用了 `color.copy(alpha = if (isActive) 1f else 0.45f)`
—— `copy` 把 alpha 覆盖掉了，绕过了这个 bug。

**修法**：`foregroundFor` 现在**返回不透明色**（半透明前景与背景合成后的结果）。
观感与半透明版完全一致，但可以被安全地当作实心 UI 颜色使用，也能正常派生出
0.45 / 0.3 这样的次级透明度。

顺带修掉一个性能问题：背景色原先**每帧**（24fps）上报，导致整页每秒重组 24 次
（流光背景 + 歌词列表 + 播放条全被拖着重算），逐字动画也跟着掉帧。
现限流到 **2 次/秒** —— 取色只需跟上背景明暗的缓慢变化。

## v1.19.35 · build113

### Cover fetching reworked so artwork updates promptly on track change / 优化封面获取

**English**

User report: "switching to the next track the album art does not arrive in time
and never updates." This pass went through the whole artwork path and found three
real defects:

**① Artwork had no ownership, so the UI could not tell which track it belonged to**

Artwork was a single global StateFlow, and on a track change the old and new
metadata arrived out of order: the new track's artwork had not been reported yet
while the old one was still in the flow, and the UI only received a bare Bitmap
with no way to attribute it. Added `TrackCover` (artwork plus the owning track
key), where the ownership comes from the **same** MediaMetadata as the artwork, so
mismatches cannot happen; a mismatch is dropped rather than showing the wrong
cover.

**② The image-loading key was wrong — the actual cause of "never updates"**

`remember(uri)` / `LaunchedEffect(uri)` keyed on the URI. But **many players reuse
the same art URI between tracks** (same album, or a constant placeholder URI): the
URI does not change, so remember never resets, the loading coroutine never
restarts, and the artwork stays on the previous track. Now keyed on the **track**,
which always changes.

**③ A MediaSession bitmap blocked the URI path entirely**

The old `bitmap ?: loaded` meant that as soon as MediaSession supplied any bitmap
(including a placeholder drawn by the music app), the URI path was never used and
the placeholder stayed forever. Both sources now participate, with a content
fingerprint deciding which is newer.

Three UX refinements:

- the old artwork is **kept** on track change instead of flashing blank, pairing
  with the background's 500 ms crossfade;
- the first comparison in the observation window is **moved up to 400 ms**
  (previously a fixed 2 s), so placeholder → real artwork no longer lags by 2 s;
- ownership is based on `PlaybackMonitor.track` (the same source as the artwork
  data) rather than the lyric engine's track, which only updates after lyrics are
  matched and therefore lags a beat.


**中文**

### 优化封面获取：切歌时封面及时更新

用户反馈「切换下一首歌的时候来不及获取封面专辑，也不会自动更新」。这轮把
封面链路从头梳理了一遍，找到三个真实缺陷：

**① 封面没有归属，认不出是上一首还是这一首**
封面是全局单一 StateFlow，切歌那一瞬新旧元数据错位到达：新歌的封面还没
上报，旧歌的还挂在流里。UI 侧拿到的是裸 Bitmap，无从判断归属。
现新增 `TrackCover`（封面 + 归属曲目 key），归属来自与封面**同一份**
MediaMetadata，天然不会错配。对不上就丢弃，不显示错的封面。

**② 取图的 key 错了 —— 这是「不会自动更新」的根因**
原来 `remember(uri)` / `LaunchedEffect(uri)` 的 key 是 uri。问题是**很多
播放器切歌时沿用同一个 art URI**（同一专辑或常量占位 URI）：uri 没变 →
remember 不重置 → 取图协程根本不重启 → 封面停在上一首。
现改为以**曲目**为 key，切歌必变。

**③ MediaSession 的图把 URI 那条路完全挡死**
旧写法 `bitmap ?: loaded`：MediaSession 只要给了任何 Bitmap（包括音乐 App
画的占位图），URI 加载那条路就完全用不上，占位图会一直显示。
现改为两条来源都参与，用内容指纹判断谁是更新的。

另外三处体验优化：
- 切歌时**保留旧封面**而不是闪空白，配合背景的 500ms 交叉淡化平滑过渡；
- 观察窗口的**首次比对提前到 400ms**（原来固定 2 秒），「占位图 → 真图」
  的切换不再有 2 秒迟滞；
- 归属基准用 `PlaybackMonitor.track`（封面数据的同一来源），而不是歌词
  引擎的 track（要等歌词匹配才更新，会慢一拍）。

## v1.19.34 · build112

### Lyric colour now derived from the background; player theme follows the global light/dark switch / 按背景取色

**English**

This release dug one level deeper into Salt's flowing-light mechanism, with three
findings from decompilation:

**① Lyric colour is derived from the background, not fixed**

In Salt 12.9.0, `PlayerTheme.playerActivityMainColor` (the fixed `#282828`) has
**zero call sites** — Salt long ago moved to dynamic colour. The algorithm lives
in `androidx.media3.ෂ` plus `m83.Ϳ()`:

```
ෂ.Ԫ(fg, bg)             : WCAG contrast
ෂ.ԯ(base, alpha)        : set alpha on base
ෂ.Ԭ(base, ratio, target): binary-search the smallest alpha meeting the ratio
```

Reproduced here in `util/ContrastColor.kt`: bright background → dark text, dark
background → light text, alpha solved automatically from the contrast target.
Lyric colour, player-bar text and the fade masks at both ends are **all** computed
against the actual background (including the theme scrim), so a dark cover under a
light theme still stays readable.

**② Player theme follows the global light/dark switch**

Flipping the sun/moon button to light gives the lyrics page the light flowing
light; dark gives the dark one. Two manual overrides remain available in the
lyrics-page settings. The old single theme picker was replaced.

**③ Added mesh warping and the 500 ms crossfade**

- **mesh**: decompiling `androidx.media3.ju3` yielded **five 6×6 vertex presets**
  (float[72], for `drawBitmapMesh(bitmap, 5, 5, verts)`). The vertices are
  **static** presets (`setMeshVertices` is only called when the cover changes, not
  recomputed per frame — an earlier claim in this file was wrong and is
  corrected). Software Canvas draws mesh as solid black on this machine, so
  `util/MeshWarp.kt` implements forward rasterisation in pure CPU, rotating the
  preset by cover hash.
- **crossfade**: Salt drives "old fades out, new fades in" with
  `AlphaAnimation(1.0f → 0.0f)` over 500 ms (two shaders stacked). Same 500 ms
  here.

**中文**

### 歌词颜色改成「按背景取色」，歌词页主题跟随全局

这一版把 Salt 的流光机制又挖深了一层，反编译拿到了三处实证：

**① 歌词颜色是按背景取的，不是固定色**
Salt 12.9.0 里 `PlayerTheme.playerActivityMainColor`（那个固定的 `#282828`）
**零调用点** —— Salt 早已改成动态取色。算法在
`androidx.media3.ෂ` + `m83.Ϳ()`：

```
ෂ.Ԫ(fg, bg)             : WCAG 对比度
ෂ.ԯ(base, alpha)        : 给 base 设 alpha
ෂ.Ԭ(base, ratio, target): 二分找最小 alpha，使对比度 ≥ ratio
```

本项目还原为 `util/ContrastColor.kt`：背景亮 → 取深色字，背景暗 → 取浅色字，
alpha 按对比度要求自动定。歌词色、播放条文字、歌词两端渐隐遮罩**统一**
按实际背景（含主题蒙层）计算，浅色主题遇到深封面也不会看不清。

**② 歌词页主题跟随全局白天/夜间**
设置页右上角那个太阳/月亮切到白天，歌词页就是浅色流光；切到夜间就是深色
流光。歌词页设置里另有两档可强制（深色/浅色）。旧的单一主题选择器已替换。

**③ 补上 mesh 变形与 500ms 交叉淡化**
- **mesh**：反编译 `androidx.media3.ju3` 拿到 **5 个 6×6 网格顶点预设**
  （float[72]，对应 `drawBitmapMesh(bitmap, 5, 5, verts)`）。顶点是**静态**预设
  （`setMeshVertices` 只在换封面时调用，不是每帧重算 —— 此前的说法有误，
  已修正）。本机软件 Canvas 画 mesh 是纯黑，故新增 `util/MeshWarp.kt`
  用纯 CPU 正向光栅化实现，按封面哈希轮换预设。
- **交叉淡化**：Salt 换封面时用 `AlphaAnimation(1.0f → 0.0f)`（500ms）驱动
  「旧图淡出 + 新图淡入」（双 shader 叠画）。本项目同样 500ms。

## v1.19.33 · build111

### Faithful reproduction of Salt's flowing-light pipeline: colour blocks actually flow, colours vivid / 真正复刻流光管线

**English**

User feedback: "it never feels like it flows", "all songs look the same in light
mode", "lyrics are still white". This pass fully decompiled Salt's flowing-light
class `androidx.media3.c10` and extracted every exact constant.

**① Lyrics still white** — a migration bug of ours. The default white
`0xFFFFFFFF` stored by v1.19.30 was treated as a user-customised value by the
v1.19.32 migration, so switching to the light theme left the text colour
unchanged. The old default white is now also recognised as "never customised",
discarded and handed back to the theme.

**② Every song the same colour** — two causes:
- **saturation boost was missing**. Salt applies
  `ColorMatrix.setSaturation(2.5)` (`c10.ֈ`, initial value 2.5f) to the cover
  when drawing — the root cause of its vivid colours and clearly different hues
  per song. Now applied (luminance-preserving linear stretch, equivalent to the
  ColorMatrix formula);
- **the scrim was calibrated wrong**. Salt's `#95FFFFFF` is drawn **onto the
  offscreen buffer, before blurring**, so it does not end up looking that white;
  copying it straight onto the screen washed the cover out (probe: 12 → 4 hue
  buckets). Recalibrated to screen-equivalent 0.30 / 0.12.

**③ It does not flow** — the root cause was structural. Salt's real pipeline:
```
small buffer (width/20 or width/32 + 58; 1080×2400@32 → 92×133)
  → three cover layers composited with offset rotation (extra translation
    -0.95/-0.70 and -0.50/+0.70 times buffer size)
  → blur the whole thing at r=25 → upscale to fill the screen
```
A tiny buffer with the cover magnified several times means what you see is a
**zoomed-in fragment** of the cover, so rotation shifts colour blocks across the
screen in large steps. The previous approach ("fill the screen with the whole
cover, then rotate") only spun the whole image in place.

Rewritten to that structure: `FlowingLightSynthesizer` (pure-CPU per-pixel
synthesis) and `FlowingLightFrames` (frame loop at 24 fps, matching Salt's
`postInvalidateDelayed(42)`). Because Salt blurs **after** compositing, layer
boundaries are completely erased; stacking three layers in plain Compose cannot
do that (translation pushes layers off-screen and exposes hard edges and right
angles), and software Canvas / mesh / RenderScript all produce solid black on this
machine, so CPU synthesis was the only option.

Verified with probe scripts: inter-frame difference 29.5 (versus 14.8 for the old
implementation), no hard edges, visible colour-block displacement.

**中文**

### 真正复刻 Salt 的流光管线：色块流动 + 色彩浓烈

用户反馈「总觉得没流动起来」「浅色流光所有歌同色」「歌词还是白色」。
这轮把 Salt 流光类 `androidx.media3.c10` 完整反编译，拿到了全部精确常量。

**① 歌词还是白色** —— 自己的迁移 bug。v1.19.30 存的默认白 `0xFFFFFFFF`
被 v1.19.32 的迁移逻辑当成「用户自定义」保留，导致切浅色主题时字色不变。
现把旧默认白也识别为「没调过」，丢弃并交给主题自带。

**② 所有歌曲同色** —— 两个原因：
- **漏了饱和度提升**。Salt 在 drawBitmap 时用
  `ColorMatrix.setSaturation(2.5)`（`c10.ֈ` 初值 2.5f）处理封面，这是它色彩
  浓烈、每首歌色相明显不同的根本原因。现补上（保亮度线性拉伸，等价
  ColorMatrix 公式）。
- **蒙层浓度定标错了**。Salt 的 `#95FFFFFF` 是画在**离屏 buffer 上、模糊之前**，
  最终并不显得那么白；直接照搬到屏幕上会把封面洗掉（探针实测色相桶 12→4）。
  改按屏幕等效浓度 0.30/0.12 定标。

**③ 没流动起来** —— 根因是结构不对。Salt 的真实管线是：
```
小 buffer（宽/20 或 宽/32 + 58，1080×2400@32 → 92×133）
  → 三层封面错位旋转合成（额外平移 -0.95/-0.70、-0.50/+0.70 倍 buffer 尺寸）
  → 整张 blur r=25 → 放大铺屏
```
buffer 极小、封面被放大好几倍 ⇒ 屏幕上看到的是封面的**放大局部**，旋转时
色块在画面里大幅位移。之前用「整张封面铺满全屏再旋转」，看到的只是整张
封面原地打转。

现已按该结构重写：新增 `FlowingLightSynthesizer`（纯 CPU 逐像素合成）与
`FlowingLightFrames`（逐帧循环，24fps，与 Salt 的 postInvalidateDelayed(42)
一致）。因为 Salt 是「合成完才模糊」，层间边界被彻底糊掉；纯 Compose 叠三层
做不到（平移会让图层移出屏幕露出硬边直角），而本机软件 Canvas / mesh /
RenderScript 全出纯黑，只能自己 CPU 合成。

探针 scripts/ 逐步验证：帧间差异 29.5（vs 旧实现 14.8）、无硬边、色块
明显位移。

## v1.19.32 · build110

### Lyrics page recoloured after Salt's "paired theme" model / 按 Salt 分控主题重做配色

**English**

Decompiling SaltPlayer 12.9.0's play-page theme classes
(`com.salt.music.ui.player.PlayerTheme` and `androidx.media3.qj3`) gave
source-level evidence: Salt has **two play-page themes**, each pairing a
background scrim with a lyric text colour:

| Theme | Text colour | Background scrim |
| --- | --- | --- |
| Dark flowing (default) | white `#FFFFFF` | black `#52000000` + `#1A000000` |
| Light flowing | dark grey `#282828` | white `#95FFFFFF` + `#2AFFFFFF` |

The key is that **the scrim goes over the flowing background first, pushing the
cover either dark or bright, and the text colour is paired to that** — which is
why any cover stays readable.

Changes:
- new `PlayerTheme` enum (dark / light flowing), **independent** of the global
  light/dark switch;
- both the flowing and static backgrounds apply the matching scrim, with the
  vertical gradient using the same colour family;
- lyric text uses the theme's own colour by default, overridable in settings
  (with one-tap restore);
- the fade masks at both ends, glass buttons, permission card and player-bar text
  all follow the theme (they were fixed black, which left black smudges and bars
  on a light background);
- reverted the v1.19.31 approach of two text colours keyed to light/dark — that is
  not how Salt works.

Switch at Settings → Lyrics page → "Lyrics page theme".

**中文**

### 歌词页按 Salt 的「分控主题」重做配色

反编译 SaltPlayer 12.9.0 的播放页主题类（`com.salt.music.ui.player.PlayerTheme`
与 `androidx.media3.qj3`）取得源码级依据，发现 Salt 的机制是**两套播放页主题**，
每套把「背景蒙层色」与「歌词字色」**成套绑定**：

| 主题 | 字色 | 背景蒙层 |
| --- | --- | --- |
| 深色流光（默认） | 白 `#FFFFFF` | 黑 `#52000000` + `#1A000000` |
| 浅色流光 | 深灰 `#282828` | 白 `#95FFFFFF` + `#2AFFFFFF` |

关键在于**蒙层先叠在流光背景上，把封面压成暗底/亮底，字色再配套**，
所以任何深浅的封面都看得清。

本次改动：
- 新增 `PlayerTheme` 枚举（深色流光 / 浅色流光），与全局白天/夜间开关**无关**；
- 流动背景与静态背景都按主题叠加对应蒙层，上下渐变改用主题同色系；
- 歌词字色默认取主题自带值，用户可在设置里覆盖（可一键恢复）；
- 歌词两端渐隐遮罩、玻璃片按钮、权限卡片、播放条文字一并跟随主题
  （原先固定黑色，浅色主题下会在亮底上留下黑斑与黑条）；
- 撤销 v1.19.31 那套「按白天/夜间分两套字色」的做法 —— 那不是 Salt 的机制。

设置 → 歌词页 → 「歌词页主题」可切换。

## v1.19.31 · build109

### Lyrics page gets light/dark colour pairs (matching SaltPlayer) / 改成白天夜间两套

**English**

Salt uses two lyric text colours — near-black in light mode, near-white in dark —
switching with the theme. This project had a single user-picked primary colour
(default pure white) for both. Now:

- added `inAppTextColorLight` (default `0xFF1E1715`) and `inAppTextColorDark`
  (default `0xFFEBEEF1`), taken from SaltUI's
  `lightSaltColors.text` / `darkSaltColors.text`;
- the lyrics page picks by `darkMode`, and both colours are customisable with
  their own colour wheel in settings;
- the "Lyric colour" section now shows two wheels and marks which one is active;
- migration: if the user had customised the lyric colour (not the default white),
  both new values inherit it; otherwise Salt's defaults apply;
- **in-app lyrics page only** — the desktop overlay keeps its independent
  `overlayTextColor` and is unaffected.


**中文**

### 歌词页配色改成白天/夜间两套（对齐 SaltPlayer）

Salt 的歌词字色是两套：白天近黑、夜间近白，随主题自动切。原来本项目
歌词页只有一个自选主色（默认纯白），白天黑夜都用同一个。本次：

- 新增 `inAppTextColorLight`（默认 `0xFF1E1715`）与 `inAppTextColorDark`
  （默认 `0xFFEBEEF1`），取自 SaltUI 的 lightSaltColors.text / darkSaltColors.text；
- 歌词页按 `darkMode` 自动选色，两套颜色都能在设置页各自用取色盘自定义；
- 设置页「歌词颜色」区改为两套取色盘，并标出当前哪套生效；
- 旧配置迁移：用户改过歌词色（非默认白）则两套沿用旧值，没改过则用 Salt 默认；
- **只作用于 App 内歌词页**，桌面悬浮歌词仍是独立的 `overlayTextColor`，不受影响。

## v1.19.30 · build108

### Fix: v1.19.29 still exposed diagonal edges — the scale floor was miscalculated / 修缩放算错

**English**

After v1.19.29 raised scale from 1.22 to 1.55, the background still showed
diagonal straight edges and corner colour differences. The root cause was a wrong
lower bound: I used the square case √2 ≈ 1.414, but a portrait view has an aspect
ratio around 0.45 (w=1080 / h=2400), so covering the screen after rotation needs
`sqrt(1 + (h/w)²)` = **2.437** (worst angle atan(h/w) ≈ 65.8°), not 1.414.

The pure-Python probe `salt_probe.py` reproduces Compose's
`Crop(square → portrait view) + graphicsLayer(scale, rotate)` exactly on a large
red canvas: at scale 1.55 three of four corners leaked and the reproduction
matched the device screenshot; only at 2.4 was everything covered.

The three layer scales are now 2.6 / 2.7 / 2.8 (all above 2.437, with margin), so
diagonal edges and borders should be gone entirely. This is a pure bug fix (a
wrong number); the mechanism is unchanged and still avoids mesh / Canvas /
RenderScript.

**中文**

### 修正 v1.19.29 仍露斜边/「边框」的缩放计算错误

v1.19.29 把 scale 从 1.22 提到 1.55 后，背景仍有斜的直边与角落色差。
根因是缩放下限算错了：我用正方形的 √2≈1.414，但竖屏 view 的宽高比约
0.45（w=1080/h=2400），旋转后盖满屏需要 `sqrt(1+(h/w)^2)` = **2.437**
（最坏角度 atan(h/w)≈65.8°），不是 1.414。

纯 Python 探针 `salt_probe.py` 用红底大画布精确复刻 Compose 的
`Crop(方图→竖屏 view) + graphicsLayer(scale,rotate)`：scale=1.55 时 4 个角
露了 3 个、复刻图与真机斜边一致；scale=2.4 才全部盖住。

本次把三层 scale 提到 2.6/2.7/2.8（均 > 2.437，留余量），斜边/边框应彻底消失。
这是纯 bug 修复（数值算错），机制不变，仍无 mesh / Canvas / RenderScript。

## v1.19.29 · build107

### Fix: large triangular hard edges in the flowing background (finally matching Salt) / 修大三角形硬边

**English**

v1.19.28 removed the tearing, but the image still had big triangles and diagonal
hard cuts. This pass found the real root cause, with both source and probe
evidence:

Decompiling SaltPlayer 12.9.0's flowing-light class `c10.onDraw` shows it first
composites three covers into one small buffer with Matrix, blurs that whole
buffer with a large radius (r=25), and finally draws **a single** bitmap through
BitmapShader. Our implementation rotated three square images and stacked them
directly on screen with scale only 1.06/1.14/1.22 — the corners exposed by
rotating squares formed large triangular hard edges between layers. The Python
probe `salt_probe.py`, using a test image with light and dark blocks, reproduced
it: a small scale produced the same triangles as the device screenshot, while
scaling to 1.55+ with heavier blur made the triangles disappear into soft flowing
light.

Fixes:
- the three layer scales 1.06/1.14/1.22 → 1.55/1.7/1.9 (√2 ≈ 1.414 is the no-corner
  floor, with margin added);
- blur radius 6 → 14, closer to Salt's heavy blur;
- kept the 100/70/40 s rotations and the average-colour base.

Everything stays on CPU plus Compose, with no software Canvas / mesh /
RenderScript that would produce a black image.

**中文**

### 修复流动背景的大三角形硬边（真正对齐 Salt 观感）

v1.19.28 去掉了撕裂，但画面仍有大片三角形、斜向硬切割——这次找到了真正根因，
并有源码 + 探针双重证据：

反编译 SaltPlayer 12.9.0 的流光类 `c10.onDraw` 发现：它先把三张封面用 Matrix
合成到一张小 buffer，再整张做大半径模糊（r=25），最后只用 BitmapShader 画**一张**。
而本实现是三张方图各自旋转直接叠屏，且 scale 只有 1.06/1.14/1.22——方图旋转
露出的直角，在层间形成大三角形硬边。纯 Python 探针 `salt_probe.py` 用带明暗块的
测试图复现：小 scale 得到和真机截图一样的三角形，放大到 1.55+ 并加大模糊后
三角形完全消失，变成柔和流光。

本次修复：
- 三层 scale 1.06/1.14/1.22 → 1.55/1.7/1.9（√2≈1.414 是不露角下限，留余量）；
- 模糊半径 6 → 14，更接近 Salt 的大模糊观感；
- 保留 100/70/40s 三层旋转与平均色底。
全程纯 CPU + Compose，不引入会出黑图的软件 Canvas / mesh / RenderScript。

## v1.19.28 · build106

### Fix: v1.19.27's flowing background tore into triangular colour blocks / 修撕裂

**English**

The `SaltMesh.warp` introduced by v1.19.27 tore the cover into large triangular
blocks and smeared them together. Two layers of root cause:

1. **the data was misread**: `ju3`'s five float[72] arrays are **absolute vertex
   coordinates** for `drawBitmapMesh` (including out-of-range values such as
   -0.3768 and 1.6892), not "offsets from a regular grid". Treating them as
   offsets and inverse-sampling pulled sample points out of bounds, and
   `coerceIn` clamping produced torn white blocks and triangular cuts.
2. **the mechanism was misread**: Salt **recomputes** mesh vertices every frame
   from ValueAnimator angles before feeding `drawBitmapMesh` — it is not "warp
   once statically, then rotate three layers".

Damage control: `SaltMesh.kt` and its warp call were deleted and the texture
returned to a regular blurred image (the v1.19.26 "it moves" baseline), keeping
the average-colour base and the 100/70/40 s rotations, with the three-layer scale
switched from `FillBounds` back to `Crop`. **This is a regression fix, not a new
approach**; Salt's real dynamic mesh mechanism needs a fresh investigation.

**中文**

### 修复 v1.19.27 流动背景撕裂成三角形色块

v1.19.27 引入的 `SaltMesh.warp` 会把封面撕成大片三角形色块、糊成一片。
根因有两层：

1. **数据理解错了**：`ju3` 的 5 组 float[72] 是 `drawBitmapMesh` 的**绝对顶点坐标**
   （含 -0.3768、1.6892 这类越界值），不是"相对规则网格的偏移"。当成偏移做
   反采样会把采样点拉出边界，`coerceIn` 夹断后就成了撕裂白块与三角切割。
2. **机制理解错了**：Salt 每帧由 ValueAnimator 角度**实时重算** mesh 顶点再喂给
   `drawBitmapMesh`，不是"静态扭一次 + 三层旋转"。

本次止损：删除 `SaltMesh.kt` 与 warp 调用，纹理回到规则模糊图（v1.19.26 的
"会动"基线），保留平均色底与 100/70/40s 三层旋转，三层缩放从 `FillBounds`
改回 `Crop`。**这是回归修复，不是新方案**；Salt 真正的动态 mesh 机制留待重新研究。

## v1.19.27 · build105

### Filled in three of Salt's mechanisms / 补齐 Salt 的三项机制

**English**

1. **meshVertices**: uses the five preset vertex sets decoded from SaltPlayer's
   `ju3` enum directly (6×6 vertices / 5×5 grid). Because software Canvas drawing
   yields a black image on this ROM, it is implemented as a pure-CPU displacement
   field: offsets from the regular grid are bilinearly interpolated, then
   inverse-sampled — visually equivalent and never black.
2. **three ValueAnimators**: `0→360°/100 s`, `0→-360°/70 s`, `0→-360°/40 s`, with
   LinearInterpolator and infinite looping — parameters identical to the bytecode.
3. **three layers from one bitmap**: Salt actually draws the same `currentBitmap`
   three times with three Matrixes; we likewise reuse one warped texture with
   different angles, scales and alphas.

Also added Salt's key detail: **the base colour is the cover's average colour**.
Corners exposed during rotation are the same colour, so the hard diagonal bands
seen in the screenshot do not appear.

**中文**

### 补齐 Salt 的三项机制

1. **meshVertices**：直接使用 SaltPlayer `ju3` 枚举里解出的 5 组预设顶点
   （6×6 顶点 / 5×5 网格）。因为本机 ROM 上软件 Canvas 绘制会得到纯黑图，
   改为纯 CPU 的位移场实现：顶点相对规则网格的偏移做双线性插值后反采样，
   视觉等价且不会黑。
2. **三个 ValueAnimator**：`0→360°/100s`、`0→-360°/70s`、`0→-360°/40s`，
   LinearInterpolator，无限循环——参数与字节码一致。
3. **三层同源 Bitmap**：Salt 实际是把同一张 currentBitmap 用三个 Matrix
   画三次；我们同样用同一张扭曲纹理，三层不同角度/缩放/透明度。

另外补上 Salt 的关键细节：**底色用封面平均色**。旋转时露出的边角是同色，
不会出现你截图里那种硬边斜带。

## v1.19.26 · build104

### Back to pure Compose drawing; custom View removed / 回到纯 Compose 绘制

**English**

A consistent rule emerged: **every step that draws into a software Bitmap Canvas
produces a black image** (pre-processing saturate / overlayByLuma / meshWarp, and
the offscreen sceneCanvas in the View), while pure-CPU `BitmapBlur` and Compose's
hardware drawing always work — the static background is drawn by Compose, which is
why it was always correct.

This release:

- removed `FlowingLightView` (custom View plus offscreen Canvas);
- `FluidBackdrop` returns to pure Compose: CPU-blur three textures, then three
  `Image` layers rotated via `graphicsLayer`;
- three `Animatable`s: linear infinite rotation at 100 / 70 / 40 s, matching
  SaltPlayer;
- dropped every Canvas-involving step: mesh, saturation, luma, RenderScript;
- kept the vertical gradient scrim.

Goal: first get a stable "has colour + blurred + rotating" baseline.

**中文**

### 回到纯 Compose 绘制，删除自定义 View

排查出统一规律：**凡是往软件 Bitmap Canvas 里画的步骤都会产出纯黑图**
（预处理的 saturate / overlayByLuma / meshWarp、View 里的离屏 sceneCanvas），
而纯 CPU 的 `BitmapBlur` 和 Compose 的硬件绘制始终正常——
静态背景正是 Compose 画的，所以它一直是对的。

这一版：

- 删除 `FlowingLightView`（自定义 View + 离屏 Canvas）；
- `FluidBackdrop` 回到纯 Compose：CPU 模糊出三张纹理，
  三层 `Image` + `graphicsLayer` 旋转；
- 三个 `Animatable`：100s / 70s / 40s 线性无限旋转，与 SaltPlayer 一致；
- 去掉 mesh / 饱和度 / luma / RenderScript 等所有 Canvas 参与的处理；
- 保留上下渐变遮罩。

目标：先稳定拿到「有颜色 + 有模糊 + 会旋转」。

## v1.19.25 · build103

### Reduced to the minimum viable pipeline / 收敛到最小可用管线

**English**

The black image persisted after removing the mesh pre-processing, so there was
more than one source. Rather than stacking more features, this release keeps only
verified operations:

- pre-processing: `centerCrop → BitmapBlur(64,4)` (exactly the same path as the
  static background), with no ColorMatrix or luma overlay;
- per frame in the View: `3 rotated layers → 512 scene → BitmapBlur(160,5) → fill`,
  **not using drawBitmapMesh** for now;
- when a cover is missing, fall back to its dominant colour instead of black.

First guarantee "colour + blur + rotation"; mesh and saturation will be verified
separately and added back later.

**中文**

### 收敛到最小可用管线

黑图在移除预处理 mesh 后依旧存在，说明黑源不止一处。这次不再叠加功能，
只保留已经验证过的操作：

- 预处理：`centerCrop → BitmapBlur(64,4)`（与静态背景完全同一条路径），
  不做 ColorMatrix / luma 叠加；
- View 每帧：`3 层旋转 → 512 scene → BitmapBlur(160,5) → 铺满`，
  **暂不使用 drawBitmapMesh**；
- 没有封面时用封面主色兜底，不再是纯黑。

先确保「有颜色 + 有模糊 + 有旋转」，mesh 与饱和度后续单独验证再加回。

## v1.19.24 · build102

### Fix: removed software drawBitmapMesh from pre-processing / 预处理移除软件 mesh

**English**

Turning the flowing background off made the static background render correctly,
proving the cover and BitmapBlur were fine and that the black came from the new
`FlowingArtwork.process` path. `AndroidCanvas(out).drawBitmapMesh(...)` in
pre-processing outputs solid black on some ROMs; pre-processing now only does
BitmapBlur plus saturation, and mesh is left to the View's onDraw.

Each frame also falls back in order:

1. blur result not black → use it;
2. otherwise mesh result not black → use mesh;
3. otherwise scene not black → use scene;
4. only if everything is black, paint black.

So even if one stage fails on a particular ROM, the whole screen does not go
black. The order "3 rotated layers → composite → mesh → blur → alpha-64 crisp
layer" is preserved.

**中文**

### 修复：预处理阶段移除软件 drawBitmapMesh

关掉流动背景开关后静态背景正常，说明封面和 BitmapBlur 都没问题，
黑色来自 `FlowingArtwork.process` 这条新链路。预处理里的
`AndroidCanvas(out).drawBitmapMesh(...)` 在部分 ROM 上会输出纯黑；
现在预处理只做 BitmapBlur + 饱和度，mesh 统一交给 View 的 onDraw。

同时每帧按顺序兜底：

1. 模糊结果非黑 -> 用模糊结果；
2. 否则 mesh 结果非黑 -> 直接用 mesh；
3. 否则 scene 非黑 -> 直接用 scene；
4. 全黑才画黑底。

这样即使某一级在特定 ROM 上失败，也不会整屏全黑；同时保留
“3 层旋转 → 合成 → mesh → 模糊 → alpha64 清晰层”的顺序。

## v1.19.23 · build101

### Fix: background turned solid black / 修复背景纯黑

**English**

Platform RenderScript returns a **solid black bitmap** on some ROMs. The old check
only asked whether "output differs from input", and a black image differs a lot,
so it was misread as a successful blur — all three bitmaps ended up black. The
colour glimpsed during a track change was the leftover old/placeholder image.

Platform RenderScript is now removed entirely:

- both pre-processing and per-frame blur use `BitmapBlur` (box blur);
- the per-frame order is still: 3 rotated layers → composite → 5×5 mesh → blur →
  alpha-64 crisp layer;
- there is no path left where a black image can be mistaken for a blur result.

It is not SaltPlayer's Toolkit, but it is deterministic — first make sure colour
and blur both appear.

**中文**

### 修复：背景变纯黑

平台 RenderScript 在部分 ROM 上会返回**纯黑 Bitmap**。旧检测只比较
“输出与输入是否不同”，黑图差异很大，被误判为模糊成功，于是三张
Bitmap 全是黑的；切歌瞬间看到颜色，是旧图/占位图的残留。

现在彻底移除平台 RenderScript：

- 预处理和每帧模糊都走 `BitmapBlur`（Box blur）；
- 每帧顺序仍是：3 层旋转 → 合成 → 5×5 mesh → 模糊 → alpha64 清晰层；
- 不再有“黑图被当成模糊结果”的路径。

不是 SaltPlayer 的 Toolkit，但它是确定性的；先保证颜色和模糊都出来。

## v1.19.22 · build100

### Rewritten to follow SaltPlayer's real draw order / 按真实绘制顺序重写

**English**

Decompiling `onDraw` confirmed the previous order was completely wrong.
SaltPlayer does:

1. composite the three rotating layers into a buffer;
2. run `drawBitmapMesh` on the composited buffer;
3. **blur the whole mesh result**;
4. overlay an alpha=64 crisp copy;
5. finally draw the scrim.

I had been blurring the cover first and drawing layers/mesh afterwards, so nothing
blurred dynamically and sharp edges survived.

Now `FlowingLightView` does this per frame:

- draw the three layers (100/70/40 s angles) into a 512×512 scene;
- apply a static 5×5 mesh to the scene;
- `BitmapBlur` the mesh result (160 px / radius 5);
- fill the screen with the blurred result, then overlay the alpha=64 crisp layer;
- draw the top/bottom gradient.

**中文**

### 按 SaltPlayer 的真实绘制顺序重写

反编译 `onDraw` 后确认，之前顺序完全错了。SaltPlayer 是：

1. 3 个旋转层先合成到 buffer；
2. 对合成后的 buffer 做 `drawBitmapMesh`；
3. **对整个 mesh 结果做模糊**；
4. 叠一层 alpha=64 的清晰图；
5. 最后画遮罩。

我之前是“先模糊封面，再画层/网格”，所以既不会动态糊，也会保留锐边。

现在 `FlowingLightView` 每帧：

- 把 3 层（100/70/40 秒角度）画进 512×512 scene；
- 对 scene 做静态 5×5 mesh；
- 对 mesh 结果 `BitmapBlur`（160px / radius 5）；
- 将模糊结果铺满屏幕，再叠 alpha=64 的清晰层；
- 顶部/底部渐变。

## v1.19.21 · build99

### Two definite mistakes fixed / 修两处确定错误

**English**

1. **the final three bitmaps were never blurred twice** — `finalize()` only scaled
   the 720 px mesh image down to 96/128/64 without blurring again, so when
   RenderScript did not take effect the edges stayed sharp. A `BitmapBlur`
   (radius=4) now runs after scaling, guaranteeing no sharp edges survive.

2. **an extra `visible` term in the start condition** — SaltPlayer's `Ϳ()` only
   checks `paused / allowDynamicRunning / dynamic`, expressing visibility through
   `setPaused(true)`. The extra `visible` locked the animation on the first
   `onVisibilityChanged`. It is now `visibilityPaused` and no longer blocks.

3. **playback state wrongly freezing the background** — `freezeBackdropOnPause`
   defaulted to true, so when an external player briefly stopped reporting PLAYING
   the background froze. It now freezes on pause only when there is **no current
   track**.

**中文**

### 修两处确定错误

1. **最终三张 Bitmap 没有二次模糊**  
   之前 `finalize()` 只把 720px mesh 图缩到 96/128/64，没有再糊。
   RenderScript 一旦没生效，边缘就是清晰的。现在缩放后再做一次
   `BitmapBlur`（radius=4），保证不会保留锐边。

2. **启动条件多加了 `visible`**  
   SaltPlayer 的 `Ϳ()` 只检查 `paused / allowDynamicRunning / dynamic`；
   可见性通过 `setPaused(true)` 表达。多出的 `visible` 在初次
   `onVisibilityChanged` 时会把动画锁死。现在改为 `visibilityPaused`，
   不再额外阻断。

3. **播放状态误冻结**  
   `freezeBackdropOnPause` 默认 true，外部播放器短暂不报 PLAYING 时
   背景会冻死。现在只有「没有当前歌曲」时才因暂停冻结。

## v1.19.20 · build98

### Matched SaltPlayer's start condition / 对齐启动条件

**English**

There was only a `paused` flag, unlike SaltPlayer's `Ϳ()`. Now added:

- `dynamic`
- `allowDynamicRunning`
- `visible`

The start condition is:

```
visible && !paused && allowDynamicRunning && dynamic && attached
```

If any term fails, the three ValueAnimators are `pause()`d; they `resume()` when it
holds again. `onAttachedToWindow` / `onVisibilityChanged` / `setArtwork` and the
three setters all recompute — the same trigger points as SaltPlayer.

`FluidBackdrop` explicitly passes `setDynamic(true)` and
`setAllowDynamicRunning(true)`.

### Blur

`androidx.renderscript:renderscript-toolkit` is not pulled in — that artifact
exists on neither Google Maven nor Maven Central; SaltPlayer embeds the source.
Platform RenderScript plus an 8×8 sampling check stays, falling back to Box blur
(160/7) when ineffective.

**中文**

### 对齐 SaltPlayer 的启动条件

之前只有 `paused` 一个开关，和 SaltPlayer 的 `Ϳ()` 不一致。现在补上：

- `dynamic`
- `allowDynamicRunning`
- `visible`

启动条件改为：

```
visible && !paused && allowDynamicRunning && dynamic && attached
```

任一不成立就 `pause()` 三个 ValueAnimator；恢复时 `resume()`。
`onAttachedToWindow` / `onVisibilityChanged` / `setArtwork` / 三个 setter
都会重新计算，和 SaltPlayer 的触发点一致。

`FluidBackdrop` 明确传入 `setDynamic(true)` 和 `setAllowDynamicRunning(true)`。

### 模糊

不引入 `androidx.renderscript:renderscript-toolkit`——该 artifact 在
Google Maven / Maven Central 都不存在，SaltPlayer 是内嵌源码。
继续使用平台 RenderScript + 8×8 采样检测；无效时退回 Box blur（160/7）。

## v1.19.19 · build97

### Back to three real ValueAnimators / 换回三个 ValueAnimator

**English**

v1.19.18 replaced the animators with a Choreographer frame loop and the result was
frozen again on your device. This release restores the original parameters from
SaltPlayer's bytecode:

- three `ValueAnimator`s: `0→360 / 100 s`, `0→-360 / 70 s`, `0→-360 / 40 s`;
- all `LinearInterpolator`, `repeatCount = INFINITE`;
- pause/resume call `pause()` / `resume()` directly; `onDetached` cancels them.

### Blur fix

The background was still sharp in the screenshot, meaning platform RenderScript
"succeeded but did not blur" on this ROM. `rsBlur` now samples and compares input
against output; an average difference below 1.5 is judged ineffective and falls
back to Box blur (160 px / radius 7).

**中文**

### 换回 3 个真正的 ValueAnimator

v1.19.18 用 Choreographer 帧循环替代动画器，结果在你机器上又静止了。
这次按 SaltPlayer 字节码的原始参数恢复：

- 3 个 `ValueAnimator`：`0→360 / 100s`、`0→-360 / 70s`、`0→-360 / 40s`；
- 全部 `LinearInterpolator`、`repeatCount = INFINITE`；
- 暂停/恢复直接调用 `pause()` / `resume()`；`onDetached` 取消。

### 修模糊

截图里背景还是清晰的，说明平台 RenderScript 在这台 ROM 上“成功但没糊”。
现在 `rsBlur` 会采样比较输入/输出；平均差 < 1.5 就判定无效，
自动退回 Box blur（160px / radius 7）。

## v1.19.18 · build96

### Rebuilt from SaltPlayer's real mechanism / 按真实机制重做

**English**

Key facts confirmed from the APK bytecode:

- the mesh is **five static preset vertex arrays** (6×6 vertices / 5×5 grid), one
  chosen at random per `setArtwork` — it is not deformed per frame;
- the motion comes from **three linearly rotating, infinitely repeating
  ValueAnimators**: 0→360° / 100 s, 0→−360° / 70 s, 0→−360° / 40 s;
- three independent bitmaps, each scaled and rotated by its own Matrix;
- RenderScript Toolkit for blur; AlphaAnimation for the cover crossfade.

Implemented accordingly:

- the five real vertex arrays decoded from the APK, one selected by cover hash;
- three angle accumulators advancing independently at 100/70/40 s;
- three independent bitmaps (96/128/64, different saturations), one per layer;
- RenderScript `ScriptIntrinsicBlur`, falling back to Box blur;
- power-saving mode at 30 fps rendering only the bottom layer.

Per-frame mesh fluctuation and sine swaying are gone.

**中文**

### 按 SaltPlayer 的真实机制重做

从 APK 字节码里确认到的关键事实：

- mesh 是 **5 组静态预设顶点数组**（6×6 顶点 / 5×5 网格），
  每次 setArtwork 随机选一组，不是逐帧变形；
- 流动来自 **3 个线性无限旋转的 ValueAnimator**：
  0→360° / 100s、0→−360° / 70s、0→−360° / 40s；
- 三张独立 Bitmap，各自 Matrix 做 scale + rotate；
- RenderScript Toolkit 模糊；AlphaAnimation 做封面淡化。

本版按此实现：

- 使用解出的 5 组真实顶点数组（按封面 hash 选一组）；
- 三个角度累加器按 100/70/40 秒独立推进；
- 3 张独立 Bitmap（96/128/64，不同饱和度），三层分别使用；
- RenderScript `ScriptIntrinsicBlur`（失败回退 Box blur）；
- 省电模式 30fps、只画底层。

不再使用逐帧 mesh 波动，也不再使用正弦摆动。

## v1.19.17 · build95

### Fix: custom View did not animate, and the background was too "solid" / 修不动与太实

**English**

Two problems:

- `ValueAnimator` did not keep producing frames on this device, so the image was
  static;
- the final 240 px texture still showed obvious bright columns, whereas SaltPlayer
  is blurrier.

Now:

- phase advances via `Choreographer`: as long as the View is attached and not
  paused, it calls `invalidate()` every frame, independent of ValueAnimator
  pause/resume state;
- final texture 240 px → **96 px**, blur radius 3 → **5**, saturation 1.65 → 1.45,
  keeping only large colour blocks;
- layer scales are 1.20 / 1.50 / 1.80 with speeds 1.0 / −0.83 / 0.67 instead of one
  shared speed;
- the grid stays 12×12 with `(x+y)` delay.

**中文**

### 修复：自定义 View 不动，且背景太“实”

两个问题：

- `ValueAnimator` 在这台机器上没有持续出帧，画面静止；
- 最终纹理 240px 仍保留明显亮柱，SaltPlayer 实际更糊。

现在：

- 改成 `Choreographer` 逐帧推进相位：只要 View 附着且未暂停，
  每帧 `invalidate()`，不依赖 ValueAnimator 的暂停/恢复状态；
- 最终纹理 240px → **96px**，模糊半径 3 → **5**，饱和度 1.65 → 1.45，
  只保留大色块；
- 三层缩放改为 1.20 / 1.50 / 1.80，三层速度 1.0 / -0.83 / 0.67，
  不再是同一套速度；
- 网格仍是 12×12、按 `(x+y)` 延迟。

## v1.19.16 · build94

### Switched entirely to a SaltPlayer-style custom View / 完全改为自定义 View

**English**

AGSL is gone. New `FlowingLightView`, structured after SaltPlayer's
`androidx.media3.c10`:

- `drawBitmapMesh` inside `onDraw` deforms a 12×12 grid;
- each vertex is delayed by `(x+y)`, producing a travelling wave rather than the
  whole block shaking in sync;
- three independent bitmaps, each with its own Matrix for scale / rotate /
  translate;
- `ValueAnimator` drives the phase, with pause/resume control;
- bottom/top gradient darkening, keeping the complementary colour.

`fluid_warp.agsl` and the whole AGSL/Compose animation path were deleted. API 26+
uses the custom View uniformly.

**中文**

### 完全改为 SaltPlayer 式自定义 View

不再使用 AGSL。新增 `FlowingLightView`，结构对照 SaltPlayer 的
`androidx.media3.c10`：

- `onDraw` 内 `drawBitmapMesh` 做 12×12 网格形变；
- 每个顶点按 `(x+y)` 延迟，形成延迟波，不是整块同步抖；
- 3 层独立 Bitmap，各自 Matrix 做 scale / rotate / translate；
- `ValueAnimator` 驱动相位，暂停/恢复控制；
- 底部/顶部渐变压暗，保留补充色。

删除 `fluid_warp.agsl` 与全部 AGSL/Compose 动画路径。
API 26+ 统一走自定义 View。

## v1.19.15 · build93

### Flowing light rebuilt after SaltPlayer's structure / 按结构重做流光

**English**

Unpacking the SaltPlayer 12.9.0 APK confirmed it is not a whole-image translation
but:

- a blurred cover as the content layer;
- a noise texture overlaid with `softLight`;
- grid vertices displaced over time (`meshVertices` / `meshDelayCounter`);
- optionally a cover-derived accent colour.

Implemented with the same structure:

- **grid vertex animation**: UV split into 10×10 / 6×6 grids, each vertex with its
  own phase, bilinearly interpolated and summed — not a whole-image pan, not a
  single sine wave;
- **noise soft-light**: a 64 px greyscale noise layer adds grain and depth and
  removes the "plastic gradient" look;
- **accent colour**: a cover-derived colour mixed in at a low ratio;
- time still accumulates monotonically with non-integer frequency ratios, so it
  never repeats after 20 s.

**中文**

### 按 SaltPlayer 的结构重做流光

拆 SaltPlayer 12.9.0 APK 后确认它不是整图平移，而是：

- 模糊封面作为内容层；
- 噪声纹理用 `softLight` 叠加；
- 网格顶点随时间位移（`meshVertices` / `meshDelayCounter`）；
- 可附加封面衍生色。

这一版按同样的结构实现：

- **网格顶点动画**：UV 切成 10×10 / 6×6 网格，每个顶点有独立相位，
  双线性插值后叠加；不是整张图平移，也不是单一正弦波；
- **噪声 soft-light**：64px 灰度噪声叠加，增加颗粒与层次，去掉“塑料渐变”；
- **补充色**：封面衍生色以低比例混入；
- 时间仍是单调累加、非整数比频率，不会 20 秒复原。

## v1.19.14 · build92

### Removed the 20-second loop, killing both repetition and the 20-second jump / 去掉 20 秒循环

**English**

You were right: a 20-second cycle repeats, and the implementation had a harder
problem too — the shader's time coefficients are `0.9 / 0.55 / 0.8 …`, not integer
multiples of 2π. When `phase -= 2π` wrapped, the waveform did not return to its
original phase, so it jumped every 20 seconds.

Now:

- time **accumulates seconds monotonically**, with no short-cycle wrapping;
- deformation frequencies are 0.37 / 0.23 / 0.31 / 0.19 / 0.47 / 0.29, deliberately
  free of simple integer ratios;
- each song seeds its phase from the cover hash, so the same waveforms do not
  repeat identically per song;
- pausing freezes the seconds, resuming continues accumulating.

The loop is imperceptible within tens of seconds, and even over long sessions
there is no fixed-period "formula" feel.

**中文**

### 去掉 20 秒循环，消除重复感与 20 秒一次的跳变

你问得对：20 秒一圈会重复，而且当前实现还有更硬的问题——
shader 的时间系数是 `0.9 / 0.55 / 0.8 …`，不是 2π 的整数倍。
`phase -= 2π` 回绕时，波形并不回到原相位，所以每 20 秒会跳一下。

现在改成：

- 时间**单调累加秒数**，不做短周期回绕；
- 形变频率改成互不成简单整数比的 0.37 / 0.23 / 0.31 / 0.19 / 0.47 / 0.29；
- 每首歌用封面 hash 生成相位种子，同一套波形不会在每首歌上完全重复；
- 暂停冻结秒数，恢复继续累加。

几十秒内不会察觉循环；长时间也不会出现固定周期的"套路感"。

## v1.19.13 · build91

### Reworked: from "whole-image sway" to "deformation inside the frame" / 改为画面内部形变

**English**

You described the previous release as "the album art enlarged, blurred, then
swaying around" — accurate. Translating or scaling the whole image always looks
like a photo being shaken, never like flowing light, no matter the parameters.

This release uses AGSL on Android 13+ to deform UVs **per frame** over the cover
texture:

- two sine waves at different frequencies and directions distort the sampling
  coordinates simultaneously;
- main deformation 7 %, secondary 5 % (texture scale) — combined, colour blocks
  stretch, misalign and convect on their own;
- almost no translation, only deformation;
- on older versions or when AGSL fails to compile, it falls back to the gentler
  whole-image drift of the v1.19.12 converged version.

The timeline is still a 20-second loop; pausing freezes it and resuming continues.

**中文**

### 重做：从「整图摆动」改为「画面内部形变」

你把上一版描述成「专辑图放大、模糊，然后上下左右摆动」——这是准确的。
整图平移/缩放无论参数怎么调，都只会像照片在晃，不可能是流光。

这一版在 Android 13+ 改用 AGSL，对封面纹理做**每帧 UV 形变**：

- 两组不同频率/方向的正弦波同时扭曲采样坐标；
- 主形变 7%、副形变 5%（纹理尺度），叠加后色块会自己拉伸、错位、对流；
- 整体几乎不平移，只有形变；
- 低版本或 AGSL 解析失败时，退回幅度更小的整体漂移（v1.19.12 的收敛版）。

时间轴仍是 20 秒一圈；暂停冻结，恢复续走。

## v1.19.12 · build90

### Motion curve reworked: random Ken Burns replaced by a continuous circular orbit / 改为连续圆轨道

**English**

The problem with "random target plus timed transition": the new target can be
opposite to the current direction, so it looks like circling in place; then the
next target pulls away and it looks like a sudden reset.

Now a single 20-second phase axis drives everything, each position a periodic
function of it:

- horizontal: `0.18·sin(p) + 0.04·sin(3p)`, up to ±22 % of screen width;
- vertical: `0.12·cos(p) + 0.03·cos(2p)`, up to ±15 % of screen height;
- scale: `1.72 + 0.20·sin(2p) + 0.05·cos(3p)`, range 1.47–1.97.

At the end of a cycle the phase subtracts 2π rather than resetting to zero, so
sin/cos are strictly continuous — no sudden reset. Pausing freezes the phase and
resuming continues from where it was.

**中文**

### 重做运动曲线：随机 Ken Burns 改为连续圆轨道

「随机目标 + 定时过渡」的问题是：新目标可能和当前方向相反，
观感就是在原地小范围打转；下一次目标拉远时又像突然复位。

现在改成一条 20 秒一圈的相位轴，所有位置都是它的周期函数：

- 横向：`0.18·sin(p) + 0.04·sin(3p)`，最大 ±22% 屏宽；
- 纵向：`0.12·cos(p) + 0.03·cos(2p)`，最大 ±15% 屏高；
- 缩放：`1.72 + 0.20·sin(2p) + 0.05·cos(3p)`，范围 1.47~1.97。

周期结束时相位减 2π 而不是归零，sin/cos 严格连续，所以没有「突然复位」。
暂停冻结相位，恢复从当前位置继续。

## v1.19.11 · build89

### Adjusted: faster and larger-amplitude flowing / 流光更快幅度更大

**English**

The flow is there but feels slow and subtle:

- scale 1.28–1.50 → **1.42–1.90**;
- translation ±10 %/±8 % → **±16 %/±13 %**;
- transition 3.6 s → **2.2 s**, dwell between targets 600 ms → **200 ms**.

The 1.42 scale floor keeps a 16 % translation from exposing image edges. If it is
still too slow, the next step is a "flow intensity" setting rather than more
hard-coded numbers.

**中文**

### 调整：流光更快、幅度更大

流动已经有了，但观感偏慢、变化小：

- 缩放 1.28~1.50 → **1.42~1.90**；
- 平移 ±10%/±8% → **±16%/±13%**；
- 过渡 3.6s → **2.2s**，目标间停顿 600ms → **200ms**。

缩放下限 1.42 保证平移 16% 时仍不会露出图片边缘。
如果还嫌慢，下一步可以加一个「流光强度」设置，而不是继续写死参数。

## v1.19.10 · build88

### Fix: background still static / 修复背景仍然静止

**English**

Reading `Animatable.value` inside the `graphicsLayer` block also does not
guarantee layer invalidation. The animation value is now read during
**composition** and passed into `graphicsLayer`:

```kotlin
val scaleValue = scale.value   // read in composition, triggers recomposition
...
.graphicsLayer { scaleX = scaleValue }
```

Random scale 1.28–1.50 and translation ±10 %/±8 % every 3.6 s — this time it should
actually be visible.

### Fix: overlay content clipped in landscape / 修复横屏悬浮窗被裁

**English**

Two causes:

- landscape height is half of portrait, and a 180 dp colour wheel pushed the window
  off screen; it is now 110 dp in landscape;
- the window's saved y coordinate (from portrait) fell below the bottom edge in
  landscape; added `clampWithinScreen()`, which pulls the window back on screen
  after showing, dragging or layout changes.

### New: Settings → Lyric engine → Clear all caches / 新增清理全部缓存

**English**

Shows the current cache size; tapping clears lyric JSON, cover images and Coil
temporary files, then reports the freed space in a toast and refetches the current
lyrics.

Difference from the existing "clear cache and refetch current lyrics": that one
only bypasses the cache for the current song, while this button actually deletes
the on-disk cache. Settings and user data (`filesDir`) are untouched.

**中文**

### 修复：背景仍然静止

`graphicsLayer` 的块里读 `Animatable.value` 同样不保证图层失效。
改为在**组合期**读取动画值，再传给 `graphicsLayer`：

```kotlin
val scaleValue = scale.value   // 组合期读，触发重组
...
.graphicsLayer { scaleX = scaleValue }
```

每 3.6 秒随机缩放 1.28~1.50、平移 ±10%/±8%，这次应该能看见。

### 修复：横屏悬浮窗内容被裁掉

两个原因：

- 横屏高度只有竖屏一半，180dp 取色盘把窗口撑出屏幕；
  横屏时改为 110dp。
- 竖屏保存的窗口 y 坐标在横屏会超出屏幕底部；新增 `clampWithinScreen()`，
  在显示、拖动、布局变化后把窗口夹回屏幕内。

### 新增：设置 → 取词引擎 → 清理全部缓存

显示当前缓存大小，点击后清理歌词 JSON、封面图片与 Coil 临时文件，
完成后 Toast 报告释放空间，并重取当前歌词。

与原有「清除缓存并重新获取当前歌词」的区别：后者只绕过缓存重取这一首，
新按钮会真正删除磁盘缓存。设置与用户数据（`filesDir`）不会被碰。

## v1.19.9 · build87

### Fix: background still static / 修复背景仍然是静态的

**English**

v1.19.8 read the clock in the `Canvas` draw phase, but in Compose that does not
reliably trigger per-frame redraw: the parameters change while the frame is not
necessarily repainted. The user's measurement was that it was completely static.

Switched to **Ken Burns plus graphicsLayer**:

- every 3.6 s a new random target: scale 1.28–1.50, translation ±10 % / ±8 %;
- transitions via `Animatable` with `FastOutSlowInEasing`;
- scale/translation applied through `Modifier.graphicsLayer` — property animations
  are driven by the render layer, bypassing recomposition and not relying on draw
  phase state subscription;
- pausing cancels the coroutine, leaving `Animatable` frozen at its current value.

This version should make the slow zoom/pan clearly visible.

**中文**

### 修复：背景仍然是静态的

v1.19.8 把运动放在 `Canvas` 的 draw 阶段读时钟，但这在 Compose 里不能稳定
触发逐帧重绘：参数在变，画面不一定重画。用户实测就是完全静态。

改为 **Ken Burns + graphicsLayer**：

- 每 3.6 秒随机一组目标：缩放 1.28~1.50、平移 ±10% / ±8%；
- 用 `Animatable` + `FastOutSlowInEasing` 过渡；
- 通过 `Modifier.graphicsLayer` 应用缩放/位移 —— 属性动画由渲染层驱动，
  不经过重组，也不依赖 draw 阶段的 State 订阅；
- 暂停时取消协程，`Animatable` 冻结在当前值，画面原地停住。

这版应该能明显看出背景在缓慢放大/移动。

## v1.19.8 · build86

### Reworked: "cover pre-processing plus Ken Burns" instead of AGSL / 改用封面预处理

**English**

Two rounds of AGSL tuning missed the mark (washed out, no visible motion), so the
approach changed: **stop rebuilding colours from procedural noise and process the
cover bitmap directly**.

- centre-crop to a square → scale to 160 px → Gaussian blur;
- `drawBitmapMesh` 5×5 grid distortion to break up repetition;
- upscale to 720 px → distort again → blur down to 240 px;
- saturation 1.65, plus a thin black/white scrim depending on overall brightness;
- only pan/zoom per frame (30 s / 20 s periods, seamless 60 s wrap).

Colours come straight from the cover and are no longer washed out by Palette's
saturation cap; motion is a whole-image translation of about 1–2 % of screen width
per second, visible within seconds.

Pausing still freezes the timeline: `elapsed` stops, the frame stays put, no jump
and no flat fill. API 26+ uses this path; the old AGSL path and colour-block
fallback are removed.

### References

A public reverse-engineering write-up of SaltPlayer's older `FlowingLightView`
provided the idea (closed source, no code copied); Metrolist remains listed on the
licence page as a shape reference for the flowing background.

**中文**

### 重做：改用「封面预处理 + Ken Burns」的流光

AGSL 调参两版都没达到目标（发灰、看不出在动），这次换实现路线：
**不再用程序噪声重建颜色，直接处理封面位图**。

- 中心裁方 → 缩到 160px → 高斯模糊；
- `drawBitmapMesh` 5×5 网格扭曲，打散重复感；
- 放大到 720px → 再扭曲 → 模糊到 240px；
- 饱和度 1.65，按整体亮度补一层薄黑/薄白蒙层；
- 每帧只做平移/缩放（30s / 20s 周期，60s 回绕无缝）。

颜色直接来自封面，不再被 Palette 饱和度封顶洗灰；运动是整图位移，
约每秒 1~2% 屏宽，几秒内就能看出来。

暂停仍冻结时间轴：`elapsed` 不动，画面停在原处，不跳变、不变平涂。
API 26+ 统一走这套，旧的 AGSL 路径与色块降级已删除。

### 参考

SaltPlayer 旧版 `FlowingLightView` 的公开逆向分析提供了思路（闭源，未复制代码）；
Metrolist 作为流动背景形态参考保留在许可页。

## v1.19.7 · build85

### Reworked: flowing background now uses the cover itself as texture / 改为封面纹理流光

**English**

The background used to be "3 colours sampled from the cover plus procedural
noise", with two problems now fixed:

- **washed out**: during colour extraction saturation was pinned to 0.30 and
  brightness to 0.32, turning vivid red into a dark grey-red like (97,68,67). The
  **blurred cover** is now the texture directly, sampled three times at different
  angles/scales, adjusting only lightness and never saturation, so colour survives;
- **jump on pause**: pausing no longer switches to a separate frozen flat image;
  it freezes the timeline and recomputes the same frame with the same `uTime`. The
  image stays put instead of flashing and then going flat.

The Canvas path for older versions (Android 12 and below) also dropped its "don't
draw at all when paused" `return`, redrawing the same frame with frozen elapsed
time so the darker blurred base image is not exposed.

### Credits and licensing

The background idea references Metrolist's (GPL-3.0) `LiquidBackground`: multi-layer
sampling of a blurred cover plus a dark scrim. This project is an independent
Android-only AGSL implementation; it is listed on the About → Open-source licences
page and in the README acknowledgements.

**中文**

### 重做：流动背景改为「封面纹理流光」

之前背景是「取封面 3 个色 + 程序噪声」，两个问题都已修：

- **发灰**：取色阶段饱和度被钉到 0.30、亮度压到 0.32，鲜红会变成 (97,68,67)
  这类暗红灰。现在直接用**模糊后的封面**做纹理，三层不同角度/缩放错位采样，
  只压明度、不动饱和度，颜色能保住。
- **暂停跳变**：暂停不再切到一张独立的 frozen 平涂图，而是冻结时间轴、
  用同一个 `uTime` 重算同一帧。画面停在原处，不会先闪一下再变单色。

低版本（Android 12 及以下）的 Canvas 路径同步去掉了「暂停就直接不画」的
`return`，改为用冻结的 elapsed 重画同一帧，避免露出更暗的模糊底图。

### 参考与许可

背景思路参考 Metrolist（GPL-3.0）的 `LiquidBackground`：
模糊封面多层采样 + 暗色蒙层。本项目是 Android-only AGSL 独立实现，
已加入「关于 → 开源许可」页与 README 致谢表。

## v1.19.6 · build84

### Licences: added LDDC / 开源许可补入 LDDC

**English**

The licence page and the README acknowledgements now list
<https://github.com/chenmozhijin/LDDC> (GPL-3.0):

- the original documentation of Kuwo's encryption protocol and the
  `[kuwo:xxx]` word-level conversion;
- its `core/decryptor/tripledes.py` is the **same family of implementation** as
  the 3DES used for QQ QRC decryption (GPL-3.0), with comments tracing it back to
  the C# version in WXRIW/QQMusicDecoder.

This also explains why standard DES libraries cannot decrypt QQ payloads: it is a
private variant.

> Attribution and documentation only; no functional change.

**中文**

### 开源许可：补入 LDDC

许可页与 README 致谢表新增 <https://github.com/chenmozhijin/LDDC>（GPL-3.0）：

- 酷我加密协议与 `[kuwo:xxx]` 逐字换算的原始说明来源；
- 其 `core/decryptor/tripledes.py` 是 QQ QRC 解密所用 3DES 的**同族实现**
  （GPL-3.0），注释注明可追溯到 WXRIW/QQMusicDecoder 的 C# 版本。

这也解释了为什么标准 DES 库解不开 QQ 载荷：它是私有变体。

> 本项只涉及署名与说明，功能无任何变化。

## v1.19.5 · build83

### Fix: lx-music-desktop licence description / 修正许可证描述

**English**

The About page and README had it as "Apache-2.0 (**additional restrictions**)".
Checking the upstream `LICENSE` text, it is **standard Apache-2.0 with no
additional terms**. Corrected in three places: the licence page field, the About
page copy, and the README acknowledgements.

The licence type itself did not change; a non-existent restriction was removed.

**中文**

### 修正：lx-music-desktop 的许可证描述

此前在关于页与 README 里把它标为「Apache-2.0（**附加限制条款**）」。
核对上游 `LICENSE` 原文，是**标准 Apache-2.0，没有任何附加条款**。
已改正三处：许可页字段、关于页说明文字、README 致谢表。

许可证类型本身没变，只是去掉了不存在的限制描述。

## v1.19.4 · build82

### New: personal blog on the About page / 新增个人博客

**English**

Added <https://blog.dinghongyu.eu.org/> to the "Community" group:

- **tap** opens it in the system browser;
- **long-press** copies the address to the clipboard with a confirmation toast.

### Maintenance: GitHub Actions moved to Node 24 / Actions 升到 Node 24

**English**

GitHub warned that `checkout@v4`, `setup-java@v4`, `upload-artifact@v4` and
`setup-gradle@v4` still run on Node 20. It is not an error yet (they are forced
onto Node 24), but they will break once Node 20 is removed, so everything moved
to the minimum compliant versions:

`checkout@v5` · `setup-java@v5` · `upload-artifact@v6` (v5 is still node20) ·
`cache@v5` · `setup-gradle@v5` · `action-gh-release@v3`

Deliberately not jumping to the newest majors (such as checkout@v7) to limit
unrelated breaking changes.

**中文**

### 新增：关于页「个人博客」

「交流」分组里加入 <https://blog.dinghongyu.eu.org/>：

- **单击**用系统默认浏览器打开；
- **长按**复制地址到剪贴板，并弹提示确认。

### 维护：GitHub Actions 升到 Node 24

GitHub 提示 `checkout@v4`、`setup-java@v4`、`upload-artifact@v4`、
`setup-gradle@v4` 仍在 Node 20 上运行。现在不报错（被强制用 Node 24 跑），
但 Node 20 彻底移除后会失效，因此统一升到「最低达标版本」：

`checkout@v5` · `setup-java@v5` · `upload-artifact@v6`（v5 仍是 node20）·
`cache@v5` · `setup-gradle@v5` · `action-gh-release@v3`

没有跳到最新大版本（如 checkout@v7），以减少无关的破坏性变更风险。

## v1.19.3 · build81

### Fix: QQ word-by-word lyrics lost the first character of every line / 修复每行少第一个字

**English**

QQ's QRC puts **text before the timing tag**:

```
[0,3210]红(0,300)豆(300,280)生(580,200)…
```

The parser read it the NetEase way (tag first, text after), so each character's
text was assigned to the previous time slice and **the first character of every
line was dropped** — "红豆" showed as "豆", "作词: 林夕" became ": 林夕".

The parser now detects which convention the document uses and supports both, and
an untagged tail at the end of a line is no longer lost either.

> Lyrics cached before this fix are still wrong; tap "Refetch" on the lyrics page
> to refresh.

**中文**

### 修复：QQ 音乐逐字歌词每行少第一个字

QQ 的 QRC 是「**文字在前、时间标签在后**」：

```
[0,3210]红(0,300)豆(300,280)生(580,200)…
```

而解析器按网易云正文的写法（标签在前、文字在后）读取，于是每个字的文本
被配给了前一个时间片，**行首那个字整行丢掉** —— 你会看到「红豆」只剩「豆」、
「作词: 林夕」变成「: 林夕」。

现在解析器会先按整份文档判断属于哪种写法，两种都支持；
行末未打标签的尾巴也不再丢失。

> 之前缓存过的 QQ 歌词仍是错的，更新后在歌词页点「重取」即可刷新。

## v1.19.2 · build80

### Cleanup: dead code from earlier refactors removed / 删除死代码

**English**

No functional impact; readability only.

- six declared-but-never-called symbols: `NotifyLyrics.jobRunning`,
  `PlaybackMonitor.listenerConnectedFlow`, `OverlayController.isShowing`,
  `Http.postFormOrNull`, `ChineseConverter.containsTraditional`, `Lyric.hasTimings`
  — leftovers from the removed health panel, QR login and an old variant
  optimisation;
- the `SourceAttempt.wordLevel` field: assigned twice, never read;
- four old tab-bar icons (`ic_tab_*`, `ic_tune`) and the whole adaptive-icon chain
  (`mipmap-anydpi-v26/ic_launcher*.xml`, `ic_launcher_foreground.xml`,
  `color/ic_launcher_background`, `color/ic_launcher_note`) — unreachable since the
  app icon became a bitmap.

### Tooling and docs

- `tools/render_logo.py` rewritten: no longer renders the removed vector icon, it
  generates the 192/512 sizes for the README from `assets/icon-master.png`;
- `BUILD.md` corrected two obsolete conclusions ("QQ/NetEase word-level not
  supported", "NetEase QR login retained") that stated the opposite of reality,
  rewritten to match the current implementation with the old text marked invalid.

**中文**

### 清理：删除历次改造留下的死代码

不影响任何功能，纯为可读性。

- 6 个「声明了但没人调用」的符号：`NotifyLyrics.jobRunning`、
  `PlaybackMonitor.listenerConnectedFlow`、`OverlayController.isShowing`、
  `Http.postFormOrNull`、`ChineseConverter.containsTraditional`、`Lyric.hasTimings`。
  它们分别是已删除的健康面板、扫码登录、旧变体优化留下的观测者。
- `SourceAttempt.wordLevel` 字段：两处赋值、无人读取。
- 4 个旧底栏图标（`ic_tab_*`、`ic_tune`）与整条旧自适应图标链
  （`mipmap-anydpi-v26/ic_launcher*.xml`、`ic_launcher_foreground.xml`、
  `color/ic_launcher_background`、`color/ic_launcher_note`）——
  应用图标改为位图后这些已无入口。

### 工具与文档

- `tools/render_logo.py` 重写：不再渲染已删除的矢量图标，
  改为从 `assets/icon-master.png` 生成 README 用的 192/512 两档。
- `BUILD.md` 修正两段已作废的结论：「QQ/网易云逐字不做」「网易云扫码登录保留」
  与现状相反，已按当前实现改写并标注原文失效。

## v1.19.1 · build79

### Fix: artwork sometimes stayed blank forever / 修复封面有时一直空白

**English**

The image-retry ladder gave up after five steps (about 10 seconds) and never tried
again — so if the music app reported artwork slightly late, or those requests hit
network jitter, the artwork stayed blank permanently. Your observation that
"backgrounding and returning" or "switching away and back" fixed it matches exactly:
that retriggers a fetch. Now, after the fast ladder is exhausted, it keeps trying
every 3 seconds within a total window widened to 60 seconds.

### Fix: source buttons clipped on the Lyric sources page / 修复源按钮被裁掉

**English**

Five sources in a single `Row` overflowed horizontally and the tail was clipped —
it looked like "only three or four". Now it wraps, so every source is fully visible.

### Change: default lyric source order / 变更默认顺序

**English**

Now **QQ Music → NetEase → Kugou → Kuwo → Lrclib (overseas fallback)**. Existing
users are reordered only when their order happens to equal one of the historical
defaults; any manually customised order is preserved.


**中文**

### 修复：封面有时一直空白

取图重试原本走完 5 档（约 10 秒）就放弃，之后不再尝试 ——
所以音乐 App 上报封面稍晚、或那几次请求赶上网络抖动，封面就永久空着。
你观察到的「切后台再回来」「切走再切回」能恢复，正是因为那会重新触发一次取图。
现在快阶梯用尽后每 3 秒继续试，总窗口放宽到 60 秒。

### 修复：歌词源页的源按钮被裁掉

五个源放在单个 `Row` 里横向溢出，后半截直接被裁 —— 看起来像「只有三四个」。
改为可换行布局，所有源都能完整显示。

### 变更：歌词源默认顺序

改为 **QQ 音乐 → 网易云 → 酷狗 → 酷我 → Lrclib（海外兜底）**。
老用户只有在顺序「恰好等于某个历史默认值」时才会跟着重排，
自己手动调过的顺序保留。

## v1.19.0 · build78

### Fix: About page icon rendered as a black block / 修复图标黑块

**English**

The page header used `Icon`, which tints the painter with the current content colour
(`onSurface`, i.e. black) by default, so a colour PNG became a solid black block.
Rendering with `Image` restores the original colours.

### Update: open-source licences / 更新开源许可

**English**

- added **Lyrico-Plugins**: the protocol reference for Kuwo's encrypted channel and
  QQ QRC decryption (this project is a Kotlin rewrite and copies no code from it);
- OkHttp's description now mentions Kuwo and QQ Music (it previously listed only
  three sources);
- the licence page has 20 projects, in sync with the README acknowledgements.

### Confirmed: Kuwo word-level lyrics work / 确认酷我支持逐字

**English**

Measured: Kuwo's encrypted channel returns `[kuwo:111]` plus `<p1,p2>` tags, and
converting by the octal ratio yields word timings, matching the v1.18.19
implementation.

### Docs

**English**

README / BUILD / CHANGELOG fully reconciled to the current version (1.19.0 / build
78).

**中文**

### 修复：关于页图标显示成黑块

页头用的是 `Icon`，它默认会把 painter 染成当前内容色（`onSurface`，即黑色），
于是彩色 PNG 被染成一整块纯黑。改用 `Image` 渲染后恢复原色。

### 更新：开源许可

- 补入 **Lyrico-Plugins**：酷我加密通道与 QQ QRC 解密的协议参考
  （本项目为 Kotlin 重写，未复制其代码）。
- OkHttp 的用途描述补上酷我与 QQ 音乐（原先只写了三个源）。
- 许可页共 20 个项目，与 `README` 致谢表同步。

### 确认：酷我已支持逐字

实测酷我加密通道返回 `[kuwo:111]` + `<p1,p2>` 标签，
按八进制比例换算后即为逐字时间，与 v1.18.19 的实现一致。

### 文档

README / BUILD / CHANGELOG 全量核对到当前版本（1.19.0 / build 78）。

## v1.18.20 · build77

### Fix: NetEase returned no lyrics / 修复网易云取不到歌词

**English**

The `yrc` field returned by NetEase's `/api/song/lyric/v1` is actually a **mixed
format**: the first lines are metadata like
`{"t":0,"c":[{"tx":"Lyricist: "}]}`, while the body is QRC-style
`[lineStart,duration](charStart,charDuration,0)char`. The old implementation fed
the entire `yrc` to the YRC parser, which only recognises lines starting with `{`
and only reads `c` (not `tx`) for character text — so the body was discarded
wholesale: the song was found, but had no lyrics.

It now decides by content: if QRC body lines are present, parse as QRC (yielding
word-level timings); otherwise treat it as YRC-JSON. The YRC parser now also
accepts both `tx` and `c` as the character text field.

> Songs previously marked "no lyrics" still have a 3-day negative cache on device;
> tap "Refetch" on the lyrics page after updating to restore them immediately.

**中文**

### 修复：网易云取不到歌词

网易云 `/api/song/lyric/v1` 返回的 `yrc` 字段其实是**混排格式**：
前几行是 `{"t":0,"c":[{"tx":"作词: "}]}` 这类元信息，
正文却是 `[行起,时长](字起,字长,0)字` 的 QRC 风格。
旧实现把整份 `yrc` 都交给 YRC 解析器，而它只认 `{` 开头的行、
字文本也只读 `c` 不读 `tx` —— 正文被整段丢掉，于是「能搜到、但没歌词」。

现在按内容判断：出现 QRC 正文行就走 QRC 解析（拿到逐字），
否则才按 YRC-JSON 处理；YRC 解析器同时兼容 `tx` 与 `c` 两种字文本字段。

> 之前被判成「无歌词」的歌，本机还留着 3 天负缓存，
> 更新后在歌词页点「重取」即可立刻恢复。

## v1.18.19 · build76

### New: Kuwo and QQ Music now provide word-level lyrics / 改为逐字

**English**

The previous release only gave line-level lyrics for these two sources. Both now
go through their own encrypted channels and support word-by-word colouring:

- **Kuwo**: the encrypted payload from `newlyric.kuwo.cn` (XOR + zlib + GB18030);
  the decoded `[mm:ss.mmm]<p1,p2>char` is converted to word timings using the
  octal ratio from `[kuwo:xxx]`.
- **QQ**: the 3DES + zlib payload from `crypt=1&qrc=1`; the decoded QRC XML goes
  to the existing QRC parser.

When either channel fails, it falls back to the plain line-level lyrics, so a
decryption failure never means no lyrics at all.

> APK size is essentially unchanged (both are pure Kotlin, no crypto library
> added).

**中文**

### 新增：酷我与 QQ 音乐改为逐字

上一版这两个源只给整行歌词。现在都走各自的加密通道，支持逐字染色：

- **酷我**：`newlyric.kuwo.cn` 的加密载荷（XOR + zlib + GB18030），
  解出的 `[mm:ss.mmm]<p1,p2>字` 按 `[kuwo:xxx]` 八进制比例换算成逐字时间。
- **QQ**：`crypt=1&qrc=1` 的 3DES+zlib 载荷，解出 QRC XML，
  交给已有的 QRC 解析器。

两条通道都没通时自动回退到原来的明文整行歌词，不会因为解密失败就没词。

> 包体积基本不变（都是纯 Kotlin 实现，没有引入加密库）。

## v1.18.18 · build75

### New: Kuwo and QQ Music as built-in lyric sources / 新增两个内置源

**English**

Following the same integration as the three existing built-in sources, Kuwo and QQ
Music were added as Kotlin implementations, placed last by default as fallbacks and
reorderable on the Lyric sources page.

Both **avoid copying upstream scripts and avoid pulling in a decryption engine**:
- Kuwo uses the public mobile endpoint, which returns plain line-level lyrics,
  bypassing the encrypted channel;
- QQ sets `crypt=0/qrc=0`, and the public gateway returns base64 plain LRC with no
  3DES decryption.

So these two sources produce **line-level lyrics without word-by-word colouring**.
Word-level would require porting Kuwo's encrypted channel and QQ's 3DES, with high
complexity and breakage risk, so it is deferred.

APK grows by about 0.1 MB.

**中文**

### 新增：酷我与 QQ 音乐两个内置歌词源

沿用那三个内置源的接入方式，新增酷我、QQ 音乐两个 Kotlin 实现，
默认排在顺序末尾当兜底，可在「歌词源」页调整。

两个源都**不照搬上游脚本、不引入解密引擎**：
- 酷我走移动端公开接口，返回明文逐行歌词，绕开加密通道；
- QQ 设 `crypt=0/qrc=0`，公开网关返回 base64 明文 LRC，不做 3DES 解密。

因此这两个源产出的是**整行歌词，不带逐字染色**。想要逐字的话，
酷我需移植加密通道、QQ 需移植 3DES，复杂度与失效风险都高，暂不做。

包体积增加约 0.1 MB。

## v1.18.17 · build74

### Change: plugins and subscriptions removed, back to built-in sources / 移除插件与订阅

**English**

As you decided, the entire plugin system is gone: the "Plugins" entry in settings,
the subscription directory, local ZIP install, the Rhino engine, the seven bundled
plugin ZIPs and all their unit tests.

Lyric sources are back to three built-in implementations: **Kugou → NetEase →
Lrclib**, reorderable on the Lyric sources page. They ship with the app, do not
download lyric source code from the network, and need no external subscription
links.

APK size is back to pre-plugin levels: about 2.9 MB release / 14.6 MB debug.

> "Lyrics still arrive with every source disabled" was not a bug: a track change
> reads the local cache first (30-day validity), and a cache hit issues no network
> request. Disabling sources only blocks new network fetches; it does not clear
> cached lyrics.

**中文**

### 变更：移除插件与订阅，回到内置歌词源

按你的决定，整套插件系统已删除：设置页的「插件」入口、订阅目录、
本地 ZIP 安装、Rhino 引擎、随包分发的七个插件 ZIP，以及全部相关单测。

歌词源恢复为三个内置实现：**酷狗 → 网易云 → Lrclib**，顺序可在
「歌词源」页调整。它们随应用一起发布，不从网络下载歌词源代码，
也不再需要外部订阅链接。

包体积回到插件前的水平：release 约 2.9 MB / debug 约 14.6 MB。

> 之前「关掉所有歌词源还能取到歌词」不是 bug：切歌会先读本地缓存
> （命中有效期 30 天），缓存命中根本不发网络请求。关源只阻止新的联网取词，
> 不清除已缓存歌词。

## v1.18.16 · build73

### Fix: all lyrics empty / 修复歌词全空

**English**

v1.18.14 removed the built-in sources (Kugou / NetEase / Lrclib), and on a real
device **every song showed "no lyrics found"**. The reason: lyrics had always been
coming from the built-in sources — the plugin sources were last in order and had in
fact never succeeded. Removing the built-in sources tore out the only working path.

Built-in sources are restored as a **fallback**: plugins still get tried first, and
the built-in ones take over when every plugin fails. If plugins work again they
naturally take priority, and in the meantime not a single song is left without
lyrics.

### Fix: About page icon / 修复关于页图标

**English**

The About page still used the old vector icon; it now uses the green note icon
matching the new launcher icon.

> The seven bundled lyric sources from v1.18.15 remain in place and can still be
> uninstalled, restored and updated.

**中文**

### 修复：歌词全空

v1.18.14 把内置源（酷狗 / 网易云 / Lrclib）全部移除了，结果真机上
**所有歌都显示「没找到歌词」**。原因是此前能取到歌词一直是内置源在起作用，
插件源排在最后，实际上从未真正成功过 —— 移除内置源等于把唯一能用的路拆了。

现在内置源恢复，作为**兜底**：插件仍排在前面优先尝试，
内置源在所有插件都取不到时才接手。这样插件哪天能用了自然顶上，
眼下也不至于一首歌都拿不到。

### 修复：关于页图标

关于页还在用旧的矢量图标，现在换成和新启动图标一致的绿色音符图。

> v1.18.15 随包分发的七个歌词源仍保留，可照常卸载、恢复、更新。

## v1.18.15 · build72

### New: common lyric sources bundled with the app / 常用歌词源随应用自带

**English**

Seven common sources (Kugou, NetEase, QQ, Qishui, Apple Music, LrcShare,
MusicBrainz) are now packed into the app and installed and enabled on first launch.
They work offline or when GitHub is unreachable, with no manual plugin download.

They are ordinary plugins: they can be disabled, uninstalled or updated from the
subscription directory under Settings → Plugins, and more can be added. After
uninstalling they are **not** reinstalled on the next launch; instead the page's
bottom shows "restorable built-in plugins" and one tap brings them back. Plugins you
have already upgraded are never downgraded to the version inside the package.

The cost is a bigger APK: about +1.7 MB release and +1.7 MB debug (the seven plugin
ZIPs total 1.7 MB, already compressed).

**中文**

### 新增：常用歌词源随应用自带

七个常用源（酷狗、网易云、QQ、汽水、Apple Music、LrcShare、MusicBrainz）
现在打包在应用里，首次启动自动装好并启用。断网或连不上 GitHub 也能直接用，
不用再手动下载插件包。

这些就是普通插件：可以在「设置 → 插件」里关掉、卸载、从订阅目录更新，
也能继续新增别的插件。卸载后**不会**在下次启动被装回来；想用回来，
页面底部会出现「可恢复的内置插件」，点恢复即可。
已经被你升级过的插件不会被包里的旧版本覆盖降级。

代价是安装包变大：release 约 +1.7 MB、debug 约 +1.7 MB
（七个插件 ZIP 合计 1.7 MB，本身就是压缩过的）。

## v1.18.14 · build71

### Fix: plugin names no longer all read `@plugin.name` / 修复插件名占位符

**English**

A batch of upstream plugins have a placeholder `name` in their manifest, with the
real name in `locales`. The plugins page and lyric sources page displayed the
placeholder directly, so four plugins collapsed into the same name and were
impossible to tell apart. Both now resolve localisation, showing real names such as
"Kugou Music" and "NetEase Music" on a Chinese system.

### Change: built-in sources all removed; lyrics come entirely from plugins / 内置源全部移除

**English**

Kugou / NetEase / Lrclib no longer participate. After installing and enabling at
least one plugin with lyric capability under Settings → Plugins, lyrics arrive;
leftover built-in source ids in old configs are cleared automatically. Order is
still adjustable on the Lyric sources page.

**The app icon changed to the new green note icon.**

> With every plugin disabled or none installed, lyrics will be empty — the direct
> consequence of going fully plugin-based. Restoring built-in sources would require
> rolling back to v1.18.13.

**中文**

### 修复

**插件名字不再全叫 `@plugin.name`。**
上游一批插件的 manifest 里 `name` 写的是占位符，真实名字放在 `locales` 里。
插件页和歌词源页之前直接显示了占位符，四个插件挤成同一个名字、完全分不清。
现在两处都走本地化解析，中文系统下会显示「酷狗音乐」「网易云音乐」这些真名。

### 变更

**内置歌词源已全部移除，歌词源完全由插件提供。**
酷狗 / 网易云 / Lrclib 不再参与取词。设置 → 插件里安装并启用至少一个
带取词能力的插件后才会拿到歌词；老配置里残留的内置源 id 会自动清掉。
顺序仍可在「歌词源」页调整。

**应用图标换成新的绿色音符图标。**

> 如果插件全部关掉或没装，歌词会为空 —— 这是「全面插件化」的直接结果。
> 想恢复内置源需要回退到 v1.18.13。

## v1.18.13 · build70

### New: plugin lyric sources (off by default) / 新增插件歌词源

**English**

Settings gained a "Plugins" entry. You can install lyric sources from a local ZIP,
or give a subscription URL so the app checks for updates periodically; once
installed, enable the ones you need and they take part in fetching according to the
order on the Lyric sources page. Everything is off by default, so an upgrade never
silently starts making network requests.

Two catalogue formats are supported. The `catalog.json` mentioned in the upstream
README is a 404 in every released version of it, so the app automatically retries
with the `release-manifest.json` that actually exists — no need to edit the URL
yourself. Downloaded packages are SHA-256 verified and rejected on mismatch.

Plugin sources hand back structured word-level lyrics which are written as the YRC
text the project already supports before going downstream, so caching, offsets and
word colouring behave exactly like built-in sources.

The engine is Rhino 1.9.1 (no native libraries), and it also handles the ES modules
(`import` / `export`) that upstream adopted from QQ 0.6.0. The cost is size: about
+0.3 MB release, +0.9 MB debug.

> Some upstream plugins use syntax this engine cannot interpret (Apple Music,
> Musixmatch). They install fine but fail on fetch after being enabled and fall back
> to the next source — no crash.

### Other

- Plugin sources are wired into the existing fallback chain and scoring; cache rules
  are unchanged.
- Plugin sources were added to the Lyric sources ordering list.

**中文**

### 新增：插件歌词源（默认关闭）

设置页多了一个「插件」入口。你可以从本地 ZIP 装歌词源，也可以填一条订阅链接
让 App 定期检查更新；装好之后在列表里把需要的源打开，它就会按你在
「歌词源」里排的顺序参与取词。默认全是关的——升级后不会凭空多出网络请求。

订阅链接支持两种目录格式，上游 README 写的那个 `catalog.json` 在它已发布的
所有版本里都是 404，App 会自动换成实际存在的 `release-manifest.json` 再试一次，
不用你自己改链接。下载的包会先验 SHA-256，校验不过不会装。

插件源拿到的是结构化逐字歌词，会被写成项目原本就支持的 YRC 文本再交给下游，
所以缓存、偏移、逐字染色这些行为跟内置源完全一致。

引擎用 Rhino 1.9.1（不引 native 库），上游从 QQ 0.6.0 起采用的 ES 模块
（`import` / `export`）也能跑。代价是包体积增加：release 约 +0.3 MB，
debug 约 +0.9 MB。

> 部分上游插件用了当前引擎解释不了的语法（Apple Music、Musixmatch）。
> 它们装得上，但启用后会取词失败并自动回退到下一个源，不会导致崩溃。

### 其它

- 插件歌词源接进既有回退链与打分体系，缓存规则不变。
- 新增插件来源页时同步把插件源接进「歌词源」排序列表。

## v1.18.12 · build69

### Fix: the flowing background "does not move" — it was not frozen, just too slow to perceive / 修复背景不会流动

**English**

User report: "I feel like my background does not flow any more."

I first investigated it as a regression and ruled things out one by one: the
settings (both switches on), `visible` (the app was on screen), the Android version
(13+, on the AGSL shader path, so the Canvas fallback's defects do not apply).
**None of them.**

Reproducing `fluid_bg.agsl` frame by frame in pure Python
(`scripts/fluid_probe.py`) and measuring the difference between adjacent frames
found the real cause:

| Interval | Mean frame difference | Verdict |
| --- | --- | --- |
| 1 frame (1/60 s) | 0.011 / 255 | invisible |
| 1 second | 0.542 / 255 | **below threshold** |
| 3 seconds | 1.437 / 255 | barely perceptible |

The human eye needs roughly 1.0–1.5 / 255 to notice change across a large colour
field. In other words **you had to stare for 3 seconds to just about see "something
moved"** — the animation was running, only slow enough to equal static. The old
coefficients moved the noise domain 0.031 grid cells per second, so a full shape
change took 32 seconds.

**Fix: change the domain offset from linear to a circular orbit with radius 0.9**

```glsl
float ang = 6.2831853 * (iTime / 60.0);
float2 orb1 = float2(cos(ang), sin(ang)) * 0.9;
float2 orb2 = float2(cos(ang * 2.0), sin(ang * 2.0)) * 0.9;
```

Measured at 1/3/10 seconds: **1.81 / 4.71 / 4.54** — all above threshold, no
overshoot.

### Also fixed an existing defect

On the Kotlin side `rememberFluidClock` reset `iTime` to zero at
`FLUID_PERIOD=60s`, and at that instant the domain offset jumped back to 0, so
**the entire pattern swapped once every 60 seconds** — measured at 5.8/255, ten
times a normal one-second change. This is an independent defect from "too slow"; it
was just never noticed because everything was so slow.

A circular orbit is naturally seamless: at `ang = 2π` cos/sin return exactly to
their initial values, **measured wrap difference 0.0000/255**.

> Two dead ends, both recorded in the shader comments:
> ① the intuition that "integer multiples of the coefficient make it seamless" —
> **wrong**; `gnoise` grid gradients come from `hash21(integer coordinates)`, a
> pseudo-random distribution with **no integer-domain period** (measured: shifting
> by 1/2/3/4/12 cells all give different fbm values).
> ② using the golden ratio 1.618 to offset the second phase — **also wrong**;
> `1.618 × 2π` is not a multiple of `2π`, so the second path drifts to
> (-1.48, -1.35) at the wrap point and the difference jumps from 0 to 2.9/255.
> Integer multiples are mandatory.

### Other

- Fixed corrupted characters on line 16 of `fluid_bg.agsl`: the file contained
  three real U+FFFD replacement characters (`EF BF BD` × 3) inside a comment,
  harmless at runtime, dating from the initial commit.

**中文**

### 修复

**流动背景「不会动」—— 不是被冻结，是慢到肉眼分辨不出**

用户反馈「我怎么觉得我的背景不会流动了」。

先按回归排查，逐一排除：设置项（两项都开着）、
`visible`（正在看App）、Android 版本（13+，走 AGSL 着色器路径，
不涉及 Canvas 降级路径的缺陷）。**都不是**。

用纯 Python 逐帧复刻 `fluid_bg.agsl`（`scripts/fluid_probe.py`），
实测相邻画面差，找到了真因：

| 时间间隔 | 画面平均差 | 判定 |
| --- | --- | --- |
| 1 帧(1/60s) | 0.011 / 255 | 看不出来 |
| 1 秒 | 0.542 / 255 | **低于阈值** |
| 3 秒 | 1.437 / 255 | 勉强可辨 |

人眼在同一片大色域上察觉变化约需 1.0~1.5 / 255。
也就是说**要盯满 3 秒才刚能看出「好像动了一下」**——
动画一直在跑，只是慢到等同于静态。旧系数让噪声域每秒只走 0.031 格，
一次完整形态变化要 32 秒。

**改法：域偏移从线性改为圆轨道，半径 0.9**

```glsl
float ang = 6.2831853 * (iTime / 60.0);
float2 orb1 = float2(cos(ang), sin(ang)) * 0.9;
float2 orb2 = float2(cos(ang * 2.0), sin(ang * 2.0)) * 0.9;
```

实测档位（1/3/10 秒）：**1.81 / 4.71 / 4.54** —— 全部越阈值且不过冲。

### 顺带修掉一个既有缺陷

Kotlin 侧 `rememberFluidClock` 在 `FLUID_PERIOD=60s` 处把 `iTime` 归零，
归零那一刻域偏移量同时跳回 0 ⇒ **每 60 秒整屏图案瞬换一次**，
实测幅度 5.8/255，是「1 秒正常变化」的 10 倍。
这是与「太慢」完全独立的缺陷，只是慢到从未被发现。

圆轨道天然无缝：`ang=2π` 时 cos/sin 精确回到初值，
**实测回绕差 0.0000/255**。

> 走过的两条弯路，都记在 shader 注释里：
> ① 直觉上想「把系数取整数倍就无缝」——**错**，
> `gnoise` 的格点梯度来自 `hash21(整数坐标)`，是伪随机分布，
> **不存在整数域周期**（实测平移 1/2/3/4/12 格，fbm 值全都不同）。
> ② 第二路相位用黄金比 1.618 让图案错开——**也错**，
> `1.618 × 2π` 不是 `2π` 的整数倍，第二路在回绕点偏到 (-1.48, -1.35)，
> 回绕差立刻从 0 跳到 2.9/255。必须取整数倍。

### 其他

- 修掉 `fluid_bg.agsl` 第 16 行的损坏字符：
  文件里存的是 3 个真实的 U+FFFD 替换字符（`EF BF BD` × 3），
  位于注释里、不影响运行，源自初版提交。

### 兼容性

仅着色器参数变更，无功能与配置项改动。

---

## v1.18.11 · build68

### Fixes / 修复

**English**

**Open-source licence page: missing entries filled in, one wrong description
corrected**

User question: "is every open-source project used actually listed on the licence
page, or are some missing?" Comparing the `dependencies` block against the licence
list confirmed there were gaps.

**Added to the licence page:**

- **three reference projects for the parsing flow** — `lx-music-desktop`,
  `ESLyric-LyricsSource`, `QQMusicApi`. They had only been mentioned in source-file
  headers and the README acknowledgements, so **users who install the app never saw
  them**, and two of them are GPL-3.0. GPL-3.0 §5(d) requires preserving copyright
  notices and statements; hiding them in source comments is not attribution to end
  users. They now have their own group, "Lyric parsing referenced these projects",
  noting that they were used only to understand protocols and formats and that all
  parsers are independent implementations.
- **`androidx.palette`** — a direct dependency used to extract the dominant colour
  from album art, called directly in code, previously absent.
- **direct AndroidX dependencies** — Core KTX, Lifecycle, Activity Compose and
  SavedState had all been skipped as "internal modules", but they are named
  explicitly in `dependencies`, so they were added.

**Wrong description corrected:**

The entry for "Compose Multiplatform" claimed "the whole interface is built on it",
but in fact:

- the interface is built on **androidx.compose** (BOM 2024.10.01 → ui 1.7.5 /
  material3 1.3.1);
- `org.jetbrains.compose` was **never declared directly** — it arrives transitively
  through SaltUI.

In other words the Jetpack Compose actually in use was missing, while a
transitively-included JetBrains build was listed and described as the interface
foundation. Corrected, with Jetpack Compose and Compose Material 3 listed
separately.

**Other:**

- the page footer said "mostly Apache License 2.0 and MIT", lumping GPL-3.0 in with
  Apache/MIT; it now describes each case accurately;
- `OssLib.version` is now nullable — reference projects have no "version used by
  this project", so listing one is misleading, and `OssRow` no longer reserves space
  for a null version;
- the About page subtitle counts "dependencies + references".

### Compatibility

No functional change; no data-format or config migration.

**中文**

### 修复

**开源许可页面补齐漏标，并纠正一处错误描述**

用户提问：「所有用了的开源项目都标在开源许可页面上去了吗，
有没有漏标的」。逐条比对 `dependencies` 与许可清单后确认确有遗漏。

**补进许可页的：**

- **三个解析流程参考项目** —— `lx-music-desktop`、
  `ESLyric-LyricsSource`、`QQMusicApi`。此前只写在源码头部注释与
  README 致谢表里，**装App 的用户在许可页完全看不到**，
  而其中两个是 GPL-3.0。GPL-3.0 §5(d) 要求保留版权标注与声明，
  只藏在源码注释里对最终用户不构成署名。
  已单开「歌词解析流程参考了以下开源项目」分组，并注明
  「仅用于理解协议与格式，解析器均为独立实现」。
- **`androidx.palette`** —— 从专辑封面提取主色的直接依赖，
  代码里直接调用，此前未收录。
- **AndroidX 直接依赖** —— Core KTX、Lifecycle、Activity Compose、
  SavedState 此前按「内部模块」一概未列，但它们都是
  `dependencies` 里点名声明的，予以补齐。

**纠正的错误描述：**

清单里的「Compose Multiplatform」原本写着
「本项目全部界面基于它构建」，但实际上：

- 界面是基于 **androidx.compose**（BOM 2024.10.01 → ui 1.7.5 /
  material3 1.3.1）构建的
- `org.jetbrains.compose` **从未直接声明**，是 SaltUI 传递带入的

即：真正在用的 Jetpack Compose 没列，反而列了个顺带引入的
JetBrains 版，还把它说成了界面基础。已改为如实描述，
并单列 Jetpack Compose 与 Compose Material 3 两条。

**其他：**

- 许可页底部提示语原写「多为 Apache License 2.0 与 MIT」，
  把 GPL-3.0 归进了 Apache/MIT，已改为逐条如实说明。
- `OssLib.version` 改为可空 —— 参考项目没有「本项目用的版本」
  这回事，列版本号反而误导；`OssRow` 对 null 版本不占位。
- 「关于」页副标题的计数改为「依赖 + 参考」总数。

### 兼容性

无功能变更，不涉及数据格式与配置项迁移。

---

## v1.18.10 · build67

### Removed: no probe or diagnostic logging ships in release builds / 正式版不再携带探针日志

**English**

User feedback: "this page is not cleaned up — I do not need any probe logs in the
released build" — with a screenshot showing the Lyric sources page still carrying a
"background pipeline health" panel and a "probe log: 172167 lines / refresh / clear
/ export" row.

That machinery was added in v1.18.4–v1.18.6 to diagnose "notification lyrics stall
in the background". That feature was removed in v1.18.7 as requested, so the
diagnostic UI lost its purpose.

Removed:

- the whole `util/Trace.kt` file (ring buffer plus file writing);
- the whole `ui/screen/HealthPanel.kt` file (the health panel);
- the `HealthPanel()` and `TraceExportRow()` blocks in `DebugScreen` and their
  imports;
- all eleven `Trace.*` call sites (`App` / `LyricEngine` /
  `LyricsForegroundService` / `PlaybackMonitor` / `MainActivity`);
- two probe-only functions in `MediaSessionWatcher`, `hasAnySession()` and
  `describeSessions()`;
- the empty `onPause` / `onStop` overrides in `MainActivity` (after the call sites
  were removed they held nothing but `super`).

**⚠️ The heartbeat variables and watchdog logic all stay** —
`indexHeartbeatAt` / `indexRunning` / `lastHeartbeatAt` / `tickerRunning` /
`restartCount`, plus the watchdog coroutine in `LyricsForegroundService`. They are
part of the **self-healing** mechanism: removing the display is not removing the
recovery.

**Manual search and source pinning on the Lyric sources page are fully intact**;
only those two diagnostic blocks stopped being shown.

**中文**

### 移除

**正式版里不再携带任何探针 / 诊断日志**

用户反馈：「这个页面没有删干净啊，我现在不需要什么探针日志了，
在正式发布的版本里」——截图显示「歌词源」页顶部仍有
「后台链路健康」面板与「探针日志：172167 行 / 刷新 / 清空 / 导出」一整行。

这套东西是 v1.18.4~v1.18.6 为排查「通知栏歌词后台停住」临时加的。
那个功能已按用户要求在 v1.18.7 删除，诊断界面随之失去意义。

已删除：

- `util/Trace.kt` 整个文件（环形缓冲 + 文件写入）
- `ui/screen/HealthPanel.kt` 整个文件（后台链路健康面板）
- `DebugScreen`里的 `HealthPanel()` 与 `TraceExportRow()` 两块 UI
  及相关 import
- 全部 11 处 `Trace.*` 埋点（`App` / `LyricEngine` /
  `LyricsForegroundService` / `PlaybackMonitor` / `MainActivity`）
- `MediaSessionWatcher` 里两个仅为探针存在的函数
  `hasAnySession()` / `describeSessions()`
- `MainActivity` 的 `onPause` / `onStop` 空壳重写
  （删除埋点后只剩 `super` 调用，已无内容）

**⚠️ 心跳变量与看门狗逻辑本身全部保留** ——
`indexHeartbeatAt` / `indexRunning` / `lastHeartbeatAt` /
`tickerRunning` / `restartCount` 以及 `LyricsForegroundService`
里的看门狗协程都还在，因为它们是**自愈机制**的一部分：
删掉展示 ≠ 删掉自愈。

「歌词源」页的**手动搜索与来源锁定功能完整保留**，
只是不再显示那两块诊断信息。

---

## v1.18.9 · build66

### Fixes / 修复

**English**

**Desktop lyrics never reappear after being interrupted by a blocked music
source — even changing tracks does not help**

User report:

> While music is playing, if another **blocked** music source interrupts it, then
> when playback resumes the desktop lyrics do not appear, and changing to the next
> track does not bring them back either. But if the interruption comes from an
> **unblocked** source, the lyrics do appear after resuming.

The root cause: the coroutine in `OverlayController` that decides whether the
overlay should be visible **was running on the main thread** — the last background
pipeline still on `AppScope.main` (v1.18.5 moved playback polling, fetching and
indexing to IO, but missed this one).

The difference between the two interruption paths is exactly what decides whether
the bug fires:

| Interrupting source | what `best()` picks | `isPlaying` | Window |
| --- | --- | --- | --- |
| Not blocked | switches to the new source (playing) | stays true | never hidden |
| Blocked | filtered out, stays on the original session (paused) | **flips false** | **gets hidden** |

The chain breaks like this:

```
blocked source interrupts → isPlaying flips false → autoHideOnPause fires → window hide()
  → the process has no visible window
  → Android restricts when main-thread messages get processed
  → after resuming, isPlaying is true again (on the IO thread),
    but the coroutine responsible for calling show() is itself waiting to be scheduled
  → the window can never be attached again
```

**The blocking feature itself is fine** — it is the trigger of this path, not the
cause.

The symptom "changing to the next track does not help" is itself decisive
evidence: the data side (fetching, indexing, progress) is all running fine on IO;
what is missing is one `show()` call. Changing tracks only touches data, never the
window, so it cannot help — meaning the problem is in the **window layer**, not the
data layer.

Fix: the decision coroutine moved to `AppScope.io`, decoupling the decision from
IO; window `addView`/`removeView`/`updateViewLayout` run through
`withContext(Dispatchers.Main)` (WindowManager must be touched on the main thread;
that existing constraint is unchanged).

"Auto-hide when paused" **behaves exactly as before** — it is intentional design
from v1.6.1; this release only fixes the real bug of "it does not come back after
resuming".

**The overlay's "word-by-word" button colour was inconsistent and unreadable on
dark lyrics**

User report: "in the desktop lyrics overlay the 'word-by-word' colour differs from
the others, which makes it hard to see in some cases."

Two causes:

1. the on-state of "word-by-word" was hard-coded to ivory `Color(0xFFE8E4DC)`,
   while every other button in the same toolbar uses the user-chosen `textColor`.
   After the user set the lyric colour to orange, "word-by-word" became ivory on
   orange and was nearly invisible on a dark background. It now follows
   `textColor`, with **state expressed by font weight instead** (Bold when on,
   Normal when off) — weight is independent of colour and distinguishable with any
   lyric colour.
2. The colour wheel's "Cancel", "OK" and readout were using
   `MaterialTheme.colorScheme.onSurface` / `primary`, but the overlay wraps itself
   in `darkColorScheme(primary = ivory)`, so the wheel showed ivory rather than the
   user's orange. Added a `textMainOverride` parameter, with call sites passing the
   current lyric colour.

### Build fix / 构建修复

**English**

The first commit wrote
`Dispatchers.Main.immediate.isDispatchNeeded(false)` inside `applyOnMain()`, and
CI failed to compile:

```
Argument type mismatch: actual type is 'kotlin.Boolean',
but 'kotlin.coroutines.CoroutineContext' was expected.
```

`isDispatchNeeded` takes a `CoroutineContext`, not a `Boolean`.

Simplified to plain `withContext(Dispatchers.Main.immediate)` —
`Main.immediate` already carries the "do not dispatch if already on the main
thread" optimisation, so the manual check was redundant; one less line is one less
place to get a signature wrong.

### Fix: the "transparent" and "lock" buttons disappeared in transparent mode / 透明模式下按钮消失

**English**

When v1.18.7 moved these two switches from the notification into the overlay, they
were placed on the **title row**, which is wrapped in `if (!transparent)`. Hence:

```
enable overlay → title row shows → tap "transparent" → the whole title row stops rendering
  → both switches vanish → impossible to tap back
```

User report: "after turning on desktop lyrics and tapping transparent, the lock
button is invisible and untappable".

**Fix: both switches moved to the toolbar.** The toolbar is unaffected by
`transparent` (it merely loses its background), so the switches exist in both
states and are always reachable.

> Lesson: putting a switch inside a container that may not render at all is a death
> sentence for that switch. Switch controls belong on a layer that **always**
> renders.

### Change: only the lyrics remain when locked / 锁定时只剩歌词

**English**

As requested, locking hides everything except the lyrics:

| Element | When locked |
| --- | --- |
| Title row (song name, close X) | hidden |
| Toolbar (size, word-by-word, colour, transparent, lock) | hidden |
| Source label (line · NetEase Music) | hidden |
| Top/bottom padding | zeroed (otherwise the lyrics look pushed down) |
| Top-right unlock chip | **removed** |

The only remaining way to unlock is Settings → Display → Lock position, and that
page's subtitle now says "unlock by returning to this page".

⚠️ v1.18.7 had added an "unlock chip" (a two-character button in the top-right
corner); this release **removes it** — it was exactly the kind of "extra thing"
the user did not want. Locking means "I want to focus on the lyrics", and a box in
the corner does not belong there.

### The overlay's current structure / 现在的悬浮窗结构

**English**

Bottom toolbar when unlocked (both transparent and opaque):

```
A-  18sp  A+    word    colour    transparent    lock
```

Title row (opaque only): `≡ song name` + `✕`

When locked: **lyrics only**.


**中文**

### 修复

**被已设置屏蔽的音乐源打断后，桌面歌词再也不出现（切歌也没用）**

用户报告：

> 当我的音乐播放途中，被另一个**已设置屏蔽**的音乐源打断，
> 然后再恢复播放的时候，桌面歌词不会出现，
> 这个时候就算切换了下一首也不会出现。
> 但如果被另一个**未设置屏蔽**的音乐源打断，然后再恢复播放，桌面歌词就会出现。

根因是 `OverlayController` 里判定「悬浮窗该不该显示」的那个协程
**挂在主线程上**——它是全项目最后一个还留在 `AppScope.main` 的后台流水线
（v1.18.5 已把播放轮询、取词、下标都搬去了 IO，唯独漏了它）。

而两条打断路径的差别恰好决定了这个 bug 会不会触发：

| 打断源 | `best()` 选谁 | `isPlaying` | 窗口 |
| --- | --- | --- | --- |
| 未屏蔽 | 切到新源（有播放态） | 始终 true | 从不隐藏 |
| 已屏蔽 | 过滤掉，仍是原会话（已暂停） | **翻 false** | **被隐藏** |

链条是这样断的：

```
屏蔽源打断 → isPlaying 翻 false → autoHideOnPause 触发 → 窗口 hide()
          → 进程没有任何可见窗口
          → Android 限制主线程消息队列的处理时机
          → 恢复播放后 isPlaying 已翻回 true（IO 线程上），
            但负责重新 show() 的协程自己正等着被调度
          → 窗口再也挂不回屏幕
```

**屏蔽功能本身是好的**，它只是这条路径的触发条件而不是原因。

「切下一首也没用」这条现象本身就是决定性证据：歌词数据侧
（取词、下标、播放进度）全都在 IO 上好好跑着，缺的只是一次 `show()`。
切歌只改数据、不碰窗口，所以毫无帮助——这说明问题在**窗口层**而非数据层。

修法：把判定协程搬到 `AppScope.io`，判定与 IO 解耦；
窗口的 `addView`/`removeView`/`updateViewLayout` 通过 `withContext(Dispatchers.Main)`
执行（WindowManager 必须在主线程操作，这条既有约束未变）。

「暂停时自动隐藏」的行为**保持不变**——它是有意设计（v1.6.1），
本次只修「恢复了却不回来」这个真 bug。

**悬浮窗内「逐字」按钮颜色与整体不一致，深色歌词下看不清**

用户报告：「桌面歌词悬浮窗中『逐字』颜色有其他的不同，
这导致在有些情况下看不清楚」。

两处病因：

1. 「逐字」的开启态硬编码了象牙白 `Color(0xFFE8E4DC)`，
   而同一工具栏里其他按钮都走用户选的 `textColor`。
   用户把歌词色改成橙色后，「逐字」就变成米白配橙色，深底上几乎看不见。
   改为颜色跟随 `textColor`，**状态改用字重表达**（开启 Bold / 关闭 Normal）——
   字重不受颜色影响，任何歌词色下都能分辨。
2. 顺带发现取色盘（`ColorWheel`）里的「取消」「确定」「读数」
   走的是 `MaterialTheme.colorScheme.onSurface` / `primary`，
   而悬浮窗自己包了一层 `darkColorScheme(primary = 象牙白)`，
   于是取色盘里是一套米白、与用户选的橙色不是一回事。
   新增 `textMainOverride` 参数，调用点传入当前歌词色。

### 构建修复

首次提交时 `applyOnMain()` 里写了
`Dispatchers.Main.immediate.isDispatchNeeded(false)`，
CI 编译失败：

```
Argument type mismatch: actual type is 'kotlin.Boolean',
but 'kotlin.coroutines.CoroutineContext' was expected.
```

`isDispatchNeeded` 的参数是 `CoroutineContext` 而非 `Boolean`。

现已简化为直接 `withContext(Dispatchers.Main.immediate)` ——
`Main.immediate` 本身就带「已在主线程则不 dispatch」的优化，
那层手工判断本就是多余的，少写一行就少一处可能写错签名的地方。

### 修复

**透明模式下「透明」「锁定」两个按钮消失，无法切回**

v1.18.7 把这两个开关从通知栏搬进悬浮窗时放在了**标题行**，
而标题行被 `if (!transparent)` 包着。于是出现这个链条：

```
开启桌面歌词 → 标题行显示 → 点「透明」→ 标题行整个不渲染
            → 两个开关一起消失 → 再也点不回来
```

用户报告：「当打开桌面歌词并且点击透明后，
锁定那两个字的按钮看不见也点击不了」。

**修法：把两个开关挪到工具栏。** 工具栏不受 `transparent` 影响
（透明时只是没有底色块），所以两种状态下都在 ⇒ 开关永远可达。

> 教训：把开关放进一个「可能整体不渲染」的容器里，
> 等于给这个开关判了死刑。开关类控件要放在**永远渲染**的那一层。

### 变更

**锁定时屏幕上只剩歌词**

按要求，锁定状态下隐藏除歌词外的一切：

| 元素 | 锁定时|
| --- | --- |
| 标题行（歌名、关闭叉） | 隐藏 |
| 工具栏（字号、逐字、颜色、透明、锁定） | 隐藏 |
| 来源标签（整行 · 网易云音乐） | 隐藏 |
| 上下留白 | 归零（否则歌词显得偏下） |
| 右上角解锁小窗 | **已删除** |

解锁入口因此只剩**设置 → 显示 → 锁定位置**一处，
设置页副标题已改为「解锁需回到此页面」把这件事说清楚。

⚠️ v1.18.7 曾加过一个「解锁小窗」（屏幕右上角两字的「解锁」按钮），
本版**删掉**——它本身就是用户不要的那类「多余的东西」。
锁定本来就是「我要专心看歌词」的状态，屏幕角落不该再挂一个方块。

### 现在的悬浮窗结构

未锁定时的底部工具栏（透明/不透明都有）：

```
A-  18sp  A+    逐字    颜色    透明    锁定
```

标题行（仅不透明时）：`≡ 歌名` + `✕`

锁定时：**只有歌词**。

---

## v1.18.7 · build64

### Removed: notification-bar lyrics and its switch / 删掉通知栏歌词

**English**

The notification no longer shows lyrics — only the current track
(title "song - artist", subtitle album name) plus one "enable/disable desktop
lyrics" button.

Also removed:

- the "notification-bar lyrics" switch in settings;
- the `Settings.notificationEnabled` field and its `notify` persisted key;
- the channel name changed from "Lyrics" to "Playing info", description updated;
- the subtitle's old "notification-bar lyrics off" → album name.

**The notification itself stays**, for two reasons:

1. it is the **foreground identity** of `LyricsForegroundService`. Removing it
   would strip the service of its foreground notification, letting the system
   reclaim the process — which would also stop lyric fetching for the desktop
   overlay, a much bigger loss;
2. it is the entry point for turning the overlay on and off.

### Change: three notification buttons reduced to one / 三个按钮只剩一个

**English**

"Transparent lyric background" and "lock/unlock desktop lyrics" moved into the
overlay's own title row, **sharing the same `SettingsStore` data** as the settings
page, so the two sides can never disagree and there are never two conflicting
switches.

Copy shortened as requested:

| Switch | Old notification copy | New overlay copy |
| --- | --- | --- |
| Transparent background | Transparent / Opaque lyric background | Clear / Solid |
| Lock | Lock / Unlock desktop lyrics | Lock / Locked |

The copy is still **state-describing** ("what happens if I tap"), so the user does
not have to work out the current state first.

**Added an "unlock chip"**

**English**

Locking uses `FLAG_NOT_TOUCHABLE`, which applies to the **whole window** — Android
cannot make one region tappable while the rest passes through. The unlock entry
used to live in the notification; now that only one button remains there, a
separate small window was created: top-right, `WRAP_CONTENT`, a two-character
"Unlock" button, sharing the same `OverlayLifecycleOwner` and existing only while
locked.

**Enabling the overlay from the notification resets lock and transparency**

**English**

Every enable starts clean: draggable, opaque background. Transparency especially
must reset — in transparent mode there is no background panel, so a lingering
transparent state would make the user think "enable" did nothing.

### Side optimisation / 顺带优化

**English**

The notification's collect now subscribes only to `state.map { it.track }`, not to
the lyrics.

Reason: `State` carries `lyric / attempts / message`, and a lyric line changes
every few hundred milliseconds, so the whole `State` differs and `combine` emits —
running the same deduplication check **a dozen times a second**. Subscribing only
to `track` reduces wake sources to "track changed" and "overlay switch changed",
i.e. close to zero.

The number of notifications is unchanged (there was always one), but per-song
notify calls drop from dozens to one or two.

### Fix (self-check tooling) / 修复（自查工具）

**English**

`check_kotlin.py` gained `check_collect_destructuring`, catching errors like
"`combine` produces 2 values but the downstream `collect` destructures 3".

I hit this while writing this release — the code read
`combine(A, B) { a, b -> Pair(a, b) }.collect { (state, playing, settings) -> }`,
which cannot compile. The existing `check_map_destructuring` only covered
`map`/`let`, not `collect`, and did not compare arity, so it slipped through.


**中文**

### 移除

**删掉「通知栏歌词」功能及其开关**

通知栏不再显示歌词，只显示当前正在播放的歌曲信息
（标题「歌名 - 歌手」，副标题专辑名），并保留一个
「开启/关闭桌面歌词」按钮。

同时删除：

  - 设置页的「通知栏歌词」开关
  - `Settings.notificationEnabled` 字段与持久化项 `notify`
  - 通知渠道名从「歌词」改为「播放信息」，描述同步改写
  - 副标题原本的「通知栏歌词已关闭」→ 改成专辑名

**通知本身保留**，两个理由：

  1. 它是 `LyricsForegroundService` 的**前台身份载体**。
     撤掉等于让服务失去前台通知、进程被系统回收，
     于是连桌面歌词的取词也会停 —— 那是更大的损失。
  2. 它是桌面歌词的开启/关闭入口。

### 变更

**通知栏的三个按钮只剩一个**

「歌词背景透明」与「锁定/解锁桌面歌词」已迁进悬浮窗内部的
标题行，与设置页**共用同一份`SettingsStore` 数据**，
所以两边状态永远一致，不存在两套开关打架。

文案按要求压缩：

|开关 | 通知栏原文案 | 悬浮窗内新文案 |
| --- | --- | --- |
| 透明背景 | 歌词背景透明 / 歌词背景不透明 | 透明 / 不透明 |
| 锁定 | 锁定桌面歌词 / 解锁桌面歌词 | 锁定 / 已锁 |

仍是**双向**文案：写「点一下会发生什么」，用户不用先判断当前状态。

**新增「解锁小窗」**

锁定是通过 `FLAG_NOT_TOUCHABLE` 实现的，而它**整窗生效**——
Android 没有「窗口内某区域可点、其余穿透」的能力。
以前解锁入口必须放通知栏，现在通知栏只剩一个按钮，
于是另开一个独立小窗：右上角、`WRAP_CONTENT`、一个两字的「解锁」按钮。
它与主窗共用同一个 `OverlayLifecycleOwner`，只在锁定时存在。

**从通知栏开启桌面歌词时，锁定与透明都归零**

每次开启都是干净的可拖动、不透明背景状态。
透明尤其要归零：透明模式下没有底框，若残留为透明，
用户会以为「开启」没生效。

### 顺带优化

通知的 collect 现在只订阅 `state.map { it.track }`，不再订阅歌词。

原因：`State` 里带着 `lyric / attempts / message`，歌词每隔几百毫秒换一行，
整个 `State` 就不同，combine 随之发射 —— 相当于**每秒十几次**地
走一遍相同的去重判断。只取 `track` 之后，唤醒源只剩
「换歌」与「悬浮窗开关变化」，频率降到接近零。

通知数量级没变（本来就只有一个），但每首歌的notify 次数从数十次降到 1~2 次。

### 修复（自查工具）

`check_kotlin.py` 新增 `check_collect_destructuring`：
拦「`combine` 产出 2 个、下游 `collect` 却解构 3 个」这类错误。

本次改写时就踩到了 —— 写成了
`combine(A, B) { a, b -> Pair(a, b) }.collect { (state, playing, settings) -> }`，
编译期必然报错。原有的 `check_map_destructuring` 只管 `map`/`let`，
不管 `collect`，也不比对元数，所以放过去了。

---

## v1.18.6 · build63

### Diagnostics: stop guessing, start measuring (probe build) / 放弃猜测改为取证

**English**

Three fixes had all missed:

| Version | Root cause I concluded | Reality |
| --- | --- | --- |
| v1.18.2 | process frozen | wrong |
| v1.18.4 | coroutine silently died | wrong |
| v1.18.5 | main thread throttled | wrong |

All three failed in the same way: **I kept verifying whether the code was
written correctly**, while the user had given one clue I kept discounting —

> **earlier versions from a few days ago did not have this problem.**

That reframes the issue from "a new bug" into a **regression**. If it were a new
bug the previous three lines of reasoning would have been right; if it is a
regression, then **this code was correct all along and something else changed** —
so the whole "find the mistake in this code" direction was wrong from the start.

So this release **contains no fix at all**; it does one thing: measure **which
stage stops**.

### Instrumentation: five event streams, all timestamped

New `util/Trace.kt`. Three design points:

1. **write to a file, not Logcat** — this bug happens exactly when the user
   switches to another app, which is when Logcat is most likely to be flushed by
   other apps;
2. **record changes only, not "no change"** — every record carries
   `[+ms since previous]`, so a stall needs no inference: an interval suddenly
   stretching to seconds shows immediately which stage stopped;
3. **ring buffer, 4000 lines max** — the probe itself must not become a new bug.

| tag | Location | Question answered |
| --- | --- | --- |
| `ticker` | PlaybackMonitor | is the progress polling coroutine alive |
| `upd` | PlaybackMonitor | did `best()` get a session or fall to FALLBACK |
| `idx` | LyricEngine | is the lyric line index still advancing |
| `ncollect` / `npost` | NotifyLyrics | did rendering receive a frame, was it posted or deduplicated |
| `lifecycle` | MainActivity | exact onResume / onPause / onStop moments |
| `service` / `watchdog` | LyricsForegroundService | is the foreground service alive, is the watchdog spinning |

Plus two new methods aimed at the prime suspect:
`MediaSessionWatcher.refresh()` **clears controllers** when `getActiveSessions()`
returns empty. If that misfires, `best()` returns null and `update()` takes the
FALLBACK path — which has no real playback position, so lyrics **stick on one line
forever**, unaffected by track changes. That matches the symptom exactly, hence
dedicated probes: `hasAnySession()` and `describeSessions()`.

### Export entry

The debug page gained a top row showing the live line count with "refresh", "clear"
and "export" buttons. Export uses the system share sheet to send the whole
`trace.log` (no storage permission needed).

### Reproduction steps

1. install this build, open a music app and start playing;
2. open AutoLyrics and confirm notification lyrics are scrolling;
3. **switch to another app** (do not stop the music);
4. wait 30+ seconds so the stall fully develops;
5. **change track once** during that wait, then wait 10 more seconds;
6. switch back to AutoLyrics → debug page → "Export" → send it back.

**Do not open any AutoLyrics screen before step 3**, or `onResume`'s
`PlaybackMonitor.update()` will mask the problem.

### This release contains no "fix"

That is deliberate. Until the failing stage is measured, any change is just another
guess.

**中文**

### 诊断

**通知栏歌词后台停住 —— 放弃猜测，改为取证（探针版）**

前三次修复全部落空：

| 版本 | 我判断的根因 | 实际 |
|---|---|---|
| v1.18.2 | 进程被冻结 | 错 |
| v1.18.4 | 协程静默死亡 | 错 |
| v1.18.5 | 主线程被节流 | 错 |

三次错在同一个地方：**我一直在验证「代码有没有写错」**，
而用户这次给出了一条我一直没重视的线索——

> **在前几天以前的版本的通知栏歌词就不会这样子出这个问题。**

这句话把问题从「新 bug」变成了**回归（regression）**。
如果是新 bug，前三轮的推理方向是对的；
如果是回归，说明**这段代码本来就是对的，是别的东西变了**，
那继续在代码里找错的推理方向从一开始就错了。

所以本版**不做任何修复**，只做一件事：把「到底哪一级停了」测出来。

### 埋点：五路事件，全部带时间戳

新增 `util/Trace.kt`。核心设计是三点：

  1. **写文件，不写 Logcat。** 这个 bug 恰好发生在「用户切到别的 App」时，
     那正是 Logcat 最容易被别的 App 冲掉的时候。
  2. **只记变化，不记「没变化」。** 每条记录都带
     `[+距上条多少ms]`，于是「停摆」不用推理——间隔突然拉长到几秒，
     一眼就能看到停在哪一级。
  3. **环形缓冲，最多 4000 行。** 探针本身不能成为新的 bug。

| tag | 位置 | 回答什么问题 |
|---|---|---|
| `ticker` | PlaybackMonitor | 进度轮询协程还活着吗 |
| `upd` | PlaybackMonitor | `best()`拿到会话了，还是走了 FALLBACK |
| `idx` | LyricEngine | 歌词行下标还在推进吗 |
| `ncollect` / `npost` | NotifyLyrics | 通知渲染收到了帧吗，是真发了还是被去重挡掉 |
| `lifecycle` | MainActivity | onResume / onPause / onStop 的确切时刻 |
| `service` / `watchdog` | LyricsForegroundService | 前台服务生死，看门狗还在转吗 |

外加两个新方法专门查头号嫌疑：

`MediaSessionWatcher.refresh()` 在 `getActiveSessions()` 返回空时会
**清空 controllers**。如果这一步被误触发，
`best()` 就会返回 null，`update()` 走 FALLBACK——
而 FALLBACK 拿不到真实播放进度，于是歌词**永远停在同一句**，
连切歌都不会变。这与症状完全吻合，所以单独加了探针：

  - `hasAnySession()` —— controllers 是否已被清空
  - `describeSessions()` —— 当前有几个、包名是什么

### 导出入口

排查页（DebugScreen）顶部新增一行：实时显示日志行数，
带「刷新」「清空」「导出」三个按钮。点「导出」走系统分享，
把 `trace.log` 全文发出来（不需要存储权限）。

### 复现步骤

  1. 安装本版，打开音乐软件并开始播放
  2. 打开 AutoLyrics 确认通知栏歌词在正常滚动
  3. **切到其他 App**（不要关掉音乐播放）
  4. 等 30 秒以上，让停摆充分暴露
  5. 期间**切一次歌**，再等 10 秒
  6. 切回 AutoLyrics → 排查页 → 点「导出」→ 把内容发回来

**注意：第 3 步之前不要打开 AutoLyrics 的任何页面**，
否则会被 `onResume` 的 `PlaybackMonitor.update()` 掩盖掉。

### 这一版没有任何「修复」

这是刻意的。没有测出停在哪一级之前，
任何改动都只是又一次猜测。

---

## v1.18.5 · build62

### Fix: notification lyrics advanced one line then stalled after switching apps (third attempt) / 第三次修这个问题

**English**

The symptoms differed from the previous two attempts, so both earlier conclusions
were invalid:

> Notification lyrics play the current line, then advance to the next, then stop —
> staying on that line forever, even when the music app changes track. Reopening
> the app and entering **any** screen, or opening desktop lyrics from the
> notification, makes scrolling resume.

Two new facts were decisive:

- **"advances one line then stalls"** — the data flow **did work**, so it did not
  die at some instant;
- **"any page recovers it"** — no lyrics-page-specific logic is needed, merely *any*
  visible UI.

Both point to one mechanism: **the main thread's message queue has its processing
throttled when the app is backgrounded with no visible window**. Queued messages
get processed for one or two items (hence "advances one line"), then the queue stops
being processed (hence "completely stuck"); any Activity or overlay raises process
visibility and the queue resumes (hence "any page fixes it").

### Key finding: the self-healing mechanism was itself on the throttled thread

v1.18.4 added a watchdog checking the heartbeat every 3 seconds and restarting on
stall. The logic was correct, but it ran on `AppScope.main`
(`Dispatchers.Main.immediate`) — **the same thread as the coroutine it was
watching**. When the main thread is throttled, the watchdog does not run either.

That is the direct reason "a self-healing mechanism that does nothing": not a wrong
predicate, but never executed once.

### Changes

- `LyricEngine`'s index coroutine moved from `Dispatchers.Main` to
  `Dispatchers.Default` (pure computation, no blocking; not IO, to avoid competing
  with the fetch thread pool);
- `NotifyLyrics`'s notification-assembly collect moved to `AppScope.io`;
- the foreground service watchdog moved to `AppScope.io`;
- `PlaybackMonitor`'s precision collect moved to `AppScope.io` with its caller;
- `lyricPosition` changed from a Compose state (`mutableLongStateOf`) to a
  `@Volatile Long`;
- the watchdog gained a second-level check (lyric line index) and now judges by
  "heartbeat stalled";
- the diagnostic panel expanded to three levels: ① playback progress
  ② lyric line index ③ notification rendering.

`OverlayController` **stays on the main thread** — it drives `WindowManager`, which
requires it.

**中文**

### 修复

**切到别的 App 后通知栏歌词只切一句就停住（第三次修这个问题）**

这次的症状和前两次不一样，所以前两次的结论都不成立：

> 通知栏歌词会放当前这一句，然后再切换到下一句，然后就不切换，
> 一直停留那一句，即使后面音乐软件切换了歌曲，它也不会变动。
> 重新打开软件，进入到软件内部的**任意**页面，
> 或者从通知栏打开桌面歌词，通知栏开始正常滚动更新了。

两条新信息是决定性的：

  - **「先切一句再卡住」** —— 数据流是**开始工作过**的，
    不是「从某一刻起死掉」。
  - **「任意**页面都恢复」—— 不需要歌词页特有逻辑，
    只要出现**任何**可见界面就好。

这两条指向同一个机制：**主线程消息队列在 App 退到后台、
没有可见窗口时会被系统限制处理时机**。积压的消息先被处理掉一两条
（所以「先切一句」），之后队列不再被处理（所以「彻底卡住」）；
任何 Activity 或悬浮窗出现会让进程可见性提升，队列随之恢复
（所以「任意页面都好了」）。

### 关键发现：自愈机制自己也在被节流的线程上

v1.18.4 加了看门狗，每 3 秒检查心跳、停滞就重启。
逻辑一行没错，但它跑在 `AppScope.main`（`Dispatchers.Main.immediate`）上——
**和被它检测的协程在同一根线程**。主线程被限制时，看门狗自己也没被执行。

这就是「加了自愈机制却一点用没有」的直接原因：
不是判定逻辑写错了，是它一次都没跑起来。

### 改动

  - `LyricEngine` 下标计算协程从 `Dispatchers.Main` 移到 `Dispatchers.Default`
    （纯计算、无阻塞，不用 IO 以免占用取词请求的线程池）
  - `NotifyLyrics` 的通知组装 collect 移到 `AppScope.io`
  - 前台服务的看门狗移到 `AppScope.io`
  - `PlaybackMonitor` 的档位 collect 随调用方移到 `AppScope.io`
  - `lyricPosition` 从 Compose State（`mutableLongStateOf`）改为 `@Volatile Long`
  - 看门狗新增第二级检查（歌词行下标），并改用「心跳停滞」判定
  - 诊断面板扩展为三级：① 播放进度　② 歌词行下标　③ 通知渲染

`OverlayController` **仍留在主线程**——它要操作 `WindowManager`，必须如此。

### 为什么 `lyricPosition` 要从 Compose State 改成 volatile

它的两个消费点（`OverlayContent.kt`、`HomeScreen.kt`）都是
`remember { { LyricEngine.lyricPositionSample() } }` 的**lambda 形式**，
**不订阅 State**，只在逐帧动画里按需读一次。既然没有订阅者，
Compose 快照就是纯开销——更要紧的是，**后台线程写 Compose 快照并不安全**。

### 诊断面板：每级都要有自己的心跳

v1.18.4 的面板只观测第一级，于是「第一级正常、第二级已停」
这种情况显示为**一片正常**——比没有面板更误导，因为它给了虚假的安心感。
现在每一级都有独立心跳与展示位。

复现后打开「调试 → 后台链路健康」即可看出是哪一级：
① 停= 播放轮询停；② 停 = 下标计算停；③ 停 = 通知渲染停。

### 踩过的坑（勿回退）

  - **不要把后台流水线放回主线程**。看着「反正只是读几个 State」，
    但后台可见性变化时它们随时可能停摆，且症状与协程抛异常一模一样。
  - **自愈机制必须与被自愈对象在不同线程上**，
    否则「检测并修复」在根因是线程停摆时会完全失效。
  - **重启一个协程不要连带重启整条链路**。早期版本让重启直接调 `start()`，
    于是每次自愈都会多挂一条取词协程——取词要发网络请求，
    等于看门狗每救一次火就多泄漏一个协程。现已拆成
    `startFetchPipeline` 与 `startIndexLoop` 两条独立入口。

---

## v1.18.4 · build61

### Fix: notification lyrics still frozen after switching apps (second attempt) / 第二次修这个问题

**English**

The previous release (1.18.2) concluded "the app is frozen by the system" and added
a background service, but that did not fix it. This time the real cause was found.

The background service does keep the app from being frozen, but **it cannot keep a
coroutine from being killed**.

Playback progress comes from querying the music app's state **10–20 times per
second**, and that query crosses process boundaries. If the music app's process is
reclaimed by the system, the query throws. That loop **had no exception handling**,
so a throw ended the loop — and it ended **silently**: no crash, no error, just no
more progress updates from that moment on.

So the symptom was **identical** to "the app is frozen": lyrics stuck on one line,
not even changing with the track. That coincidence misled the previous release.

Two changes:

1. **the loop now handles exceptions**; a single failed query is no longer fatal and
   the next round continues;
2. **a background self-check was added**: if the playback-query loop really stops, it
   is detected and restarted automatically — no user action, no app restart.

### New: "background pipeline health" panel on the Lyric sources page

**English**

After reproducing the problem, this page shows directly:

- whether playback polling is "running" or "stopped";
- whether the foreground service is alive;
- whether session capture is connected;
- how many automatic restarts have happened;
- what the most recent exception was.

The panel refreshes every second. Next time something stops updating, one glance
shows which part to suspect instead of guessing.

**中文**

### 修复

**切到别的 App 后通知栏歌词还是不动（第二次修这个问题）**

上一版（1.18.2）判断是「App 被系统冻结」，加了后台常驻服务，
但没有修好。这次找到了真正的原因。

后台常驻服务确实保证了 App 不被冻结，但**它保证不了协程不被杀死**。

这个 App 的播放进度是**每秒查10~20 次**音乐App 的状态得来的，
而这个查询要跨进程通信。如果音乐 App 的进程被系统回收了，
这次查询会直接抛异常。而那个循环**之前完全没有异常保护**，
异常一抛，循环就结束了——而且是**悄悄结束**：不崩溃、不报错，
只是从那一刻起进度再也不更新了。

所以症状跟「App 被冻结」**一模一样**：歌词停在那一句不动、
连切歌都没反应。这个巧合骗过了上一版的判断。

现在做了两件事：

1. **循环有了异常保护**，单次查询失败不再致命，下一轮继续；
2. **加了后台自查**：如果播放查询的循环真的停了，
   会自动发现并重启它，你不用管，也不用重开App。

### 新增

**歌词源页顶部加了「后台链路健康」面板**

复现问题后打开这一页，能直接看到：

- 播放轮询是「运行中」还是「已停止」
- 前台服务有没有活着
- 会话抓取有没有连上
- 自动重启过几次
- 最近一次异常是什么

面板每秒刷新。以后再遇到「不更新」这类问题，
看一眼就知道该怀疑哪一块，不用再靠猜。

## v1.18.3 · build60

### New: tapping the notification opens the lyrics page / 点通知栏直接进歌词页

**English**

Tapping the notification used to do nothing. Now it opens the app **straight on the
lyrics page** — even if you were on the "Settings → Lyrics page" sub-page, it
returns to the lyrics page first. Opening it also forces a fresh lyric fetch, so you
never stare at an empty page.

### New: a "lock desktop lyrics" button in the notification / 新增锁定按钮

**English**

The notification now has three buttons:

- enable / disable desktop lyrics;
- transparent / opaque lyric background;
- **lock / unlock desktop lyrics** (new).

Once locked, the overlay becomes click-through (cannot be tapped or dragged), and
**this notification button is the only way to unlock**.

### Fix: disabling notification lyrics should not remove the whole notification / 修复通知整个消失

**English**

"Hide lyrics" had been implemented as "remove the entire notification" — leaving
just a bare "notification lyrics off", with song name, artist and all three buttons
gone.

Now: with notification lyrics off, **the notification stays**, showing
"song - artist" instead of lyrics, with all three buttons still working.

In other words the switch controls only "show lyrics or not"; the notification and
the desktop-lyrics remote stay. Same when paused: the notification is not collapsed,
it shows the song and artist.

**中文**

### 新增

**点通知栏直接进入歌词页**

以前点通知没有任何反应。现在点一下就打开 App 并**直接定位到歌词页** ——
哪怕你之前正停在「设置 → 歌词页」那个二级页上，也会先退回歌词页。
点进去的同时会强制重新取一次歌词，不会让你对着空页面等。

**通知栏多了一个「锁定桌面歌词」按钮**

通知栏现在有三个按钮了：

- 开启 / 关闭桌面歌词
- 歌词背景透明 / 不透明
- **锁定 / 解锁桌面歌词**（新增）

锁定之后桌面歌词会变成点击穿透（点不动、拖不了），
这时候**通知栏这个按钮就是唯一的解锁入口**。

### 修复

**关掉「通知栏歌词」时，通知不该整个消失**

之前把「不显示歌词」做成了「关掉整条通知」——
关掉后通知栏只剩一句干巴巴的「通知栏歌词已关闭」，
歌名、歌手、三个按钮全没了。

现在改成：关掉通知栏歌词之后，**通知仍然在**，
只是不显示歌词，改显示「歌名 - 歌手」，三个按钮照常能点。

也就是说这个开关管的只是「显不显示歌词」，
通知本身和桌面歌词遥控器都一直在。

暂停时同理：不会再把通知收起来，而是显示歌名歌手。

## v1.18.2 · build59

### Fix: notification lyrics stopped updating after switching apps / 切到别的 App 后不更新

**English**

Notification lyrics used to freeze on the line shown when leaving the app,
permanently, unaffected by track changes — while opening the app to the lyrics page
worked fine.

The cause: the app had **no background keep-alive at all**. Once backgrounded, the
process could be frozen at any moment, stopping every background coroutine:
progress, lyric line index and notification refresh all ceased.

A background service now keeps the app running, so notification lyrics scroll with
the song while you use other apps, and switch tracks immediately.

Also note: if you had turned notification lyrics off manually, it becomes a
persistent "AutoLyrics running" notification (held by the background service, as
Android requires). Re-enable "notification lyrics" in settings and it returns to
showing lyrics.

- the background service and the lyric notification **share one** notification, so
  there is no extra one;
- with notification lyrics off, that notification shows "notification lyrics off"
  rather than disappearing (the service needs it to stay in the background).

**中文**

### 修复

**切到别的App 之后，通知栏歌词不再更新**

之前通知栏歌词会一直停在退出 App 时的那一句，永久不动，
连切歌也不变。而打开 App 进歌词页又是正常的。

原因是这个 App 之前**没有任何后台保活手段**。
退到后台后进程随时可能被系统冻结，所有后台协程跟着停摆——
歌词进度、歌词行下标、通知刷新全都停止执行。

现在新增了一个后台服务来保持App 运行，通知栏歌词会在
你用别的 App 时照常跟着歌滚动，切歌也会立刻切到新歌词。

顺带说明：如果你之前手动关掉了通知栏歌词，现在它会变成一条
「AutoLyrics 运行中」的常驻通知（由后台服务持有，Android 要求）。
在设置里把「通知栏歌词」重新打开，它就恢复成显示歌词。

- 后台服务与歌词通知**共用一条**，不会多出一条通知
- 通知栏歌词关闭时，那条通知改为显示「通知栏歌词已关闭」，
  而不是直接消失（服务需要它才能保持后台运行）

---

## v1.18.1 · build58

### Fix: album art stayed on the "record icon" placeholder until the next track / 修复封面卡占位图

**English**

v1.18.0 claimed this was fixed; it was not — that release's diagnosis was wrong.

It assumed "image fetch failed → got null" and added backoff retries. In reality
**an image was read successfully** — it was just the music app's own placeholder
(a grey record icon). The code judged "got it", stopped, and none of the three
retries ever ran.

The placeholder gets replaced by real art once it is ready. Now, after obtaining an
image, the app keeps observing for **20 seconds**, asking the music app every 2
seconds; if the cover for the same song changes, the new one is used. Measured: real
artwork appears about 2 seconds after a track change.

Three problems that v1.18.0 introduced were also fixed:

1. **retries only actually covered 2.5 seconds**, not the 7.5 seconds the comment
   claimed — the final wait was skipped by a `break`;
2. **the placeholder was cached**: v1.18.0 stated "Coil does not cache failures so
   nothing to do", but a placeholder is a **successful** load and Coil caches it
   normally. Observation must bypass the cache to see the real artwork;
3. **the empty cover at the moment of a track change was swallowed as jitter**: the
   second-level debounce compared against the **previous** track's artwork state, so
   at the switch instant it blocked the new track's empty cover and the fetch logic
   never even received a URL.

### Technical detail

**No image recognition** is used to decide "is this a placeholder", because it proved
infeasible in practice: that placeholder has average saturation 0.000 and is 100 %
greyscale, which looks trivially detectable — but the project's own logo has average
saturation 0.048 with 93.8 % low-saturation pixels and **would be misclassified**,
while the placeholder's edge energy is actually higher than real artwork, contrary to
intuition. Vinyl-style real covers would be killed by such a predicate.

So the approach is "observe whether the cover changed" — relying only on the fact
"the cover for the same song changed", never guessing image content, which is safe
for any artwork (including solid colour, monochrome or tiny images).

Image comparison also avoids `Bitmap.equals()`: on Android that compares pixel by
pixel, 100 000 pixels for a 320 px image. It uses 5×5 sampling plus an FNV hash — 25
`getPixel` calls.

### Also

README and BUILD.md were brought up to date — both had been a dozen versions behind.

**中文**

### 修复

- **切歌后专辑封面一直是那张「唱片图标」，直到下一首**

  v1.18.0 说这个问题已经修了，没修好—— 那一版的判断方向就错了。

  当时以为「取图失败 → 拿到空值」，于是加了退避重试。但实际上
  我们**成功读到了一张图**，只是那张图是音乐 App 自己画的占位图
  （一张灰底的唱片图标）。于是代码判定「取到了」，直接收工，
  后面三次重试一次都没跑。

  占位图在专辑图就绪之后会被真图顶掉。现在取到图之后会继续观察
  **20 秒**：每 2 秒重新问一次音乐 App，同一首歌的封面一旦变了就换成新的。
  实测切歌后约 2 秒就能补上真图。

  顺带修了 v1.18.0 自己埋下的三个问题：

  1. **重试实际只覆盖 2.5 秒**，不是注释里写的 7.5 秒 —— 最后一次等待
     被一句 `break` 跳过了。
  2. **占位图被缓存**：v1.18.0 写「Coil 失败不缓存所以不用动缓存策略」，
     但占位图是一次**成功**的加载，Coil 会正常缓存它。观察时必须
     跳过缓存才能问到真图。
  3. **切歌瞬间的空封面被当成抖动吞掉**：第二层防抖判据用的是
     **上一首**的封面状态，切歌那一瞬会把新歌的空封面拦掉，
     导致取图逻辑连封面地址都收不到。

### 技术细节

判断「这是不是占位图」**没有走图像识别**，因为实测不可行：

那张占位图平均饱和度 0.000、100% 纯灰阶，看着很好判别。但项目自己的
logo 平均饱和度只有 0.048、93.8% 像素低饱和，**会被误判成占位图**；
而占位图的边缘能量反而比真实封面更高，与直觉相反。黑胶类真实封面
会被这套判据杀掉。

所以改用「观察封面有没有变」—— 只依赖「同一首歌封面换了」这个事实，
不猜测图像内容，对任何封面（含纯色、单色、小图）都安全。

比图也不用 `Bitmap.equals()`：Android 上它是逐像素比较，320px 图
一次要走 10 万像素。改成 5×5 采样 + FNV 哈希，25 次 `getPixel`。

### 附带

同步更新了 README 与 BUILD.md—— 这两份文档此前已落后十几个版本
（详见 README 的「发布新版本的三步」）。

---

## v1.18.0 · build57

### Fixes / 修复

**English**

**With NetEase selected as the lyric source: no lyrics, not even "no lyrics
available", and refetching does nothing**

The most serious one — the UI looked frozen.

Root cause: "fetch failed" was treated as "there really are no lyrics".

NetEase's three API domains all need cookies and are frequently rate-limited. On
failure the code returned null, and the layer above recorded every null as "this song
has no lyrics", **writing a 3-day negative cache** — so tapping Refetch afterwards hit
the cache immediately and displayed nothing.

In the same code path, "threw an exception" was correctly reported as a failure; only
the "returned null" route was missed. All three lyric sources had the problem, fixed
together.

The fetch stage now distinguishes "really nothing" from "could not fetch", just as the
search stage does: a failed fetch writes no negative cache and retries with backoff
(3 s → 10 s → 30 s → 60 s → 120 s). No need to tap Refetch; it fixes itself.

**Album art showed the default image after a track change until the next track**

The player's artwork URL points into the music app's own image store. At the instant
of a track change the music app may not have written the album art yet, so we read
null and never retried — even though the music app finished loading it later.

Failed fetches now retry three times (0.5 s / 2 s / 5 s), stopping on success. In the
vast majority of cases the artwork appears within a second of the track change.

### Optimisation: NetEase and Kugou search simplified Chinese only / 只发简体

**English**

Chinese entries on these two platforms are themselves simplified (maintained
centrally by the platform, with no traditional variants), so searching traditional
always misses — an extra request that only lengthens the wait.

The overseas fallback's catalogue does contain traditional entries, so it is
**unchanged**.

A related issue was also fixed: artist aliases used to follow the title's
traditional/simplified conversion, so domestic sources generated combinations like
"traditional title + alias" that could never be sent. Only combinations that will
actually be sent are generated now.

### Technical detail

**English**

The fetch interface changed from `RawLyric?` to `FetchOutcome`, mirroring
`SearchOutcome` from the search stage. Such a change must be done in all four places
at once (result type, interface declaration, three source implementations, two call
sites); missing one fails to compile.

Verification: both versions of `searchVariants` were reproduced in Python and run over
the same inputs, comparing variant lists and asserting "overseas fallback behaviour is
completely unchanged". The first implementation was rejected by the assertion
(domestic sources still included traditional alias variants) — something invisible
when reading the code.


**中文**

### 修复

- **选了网易云歌词源，既没歌词也没「暂无歌词」，点重取也一样**

  这是最严重的一个，界面像是卡住了。

  根因是「取词失败」被当成了「确实没有歌词」。

  网易云的三个接口域名都需要 Cookie，经常被风控。取词失败时
  代码直接返回空值，而上层把空值一律记成「这首歌没有歌词」，
  **写进负缓存 3 天** —— 于是之后点重取也会直接命中缓存，
  什么都不显示。

  同一段代码里，「抛异常」是被正确上报成失败的，只有「返回空值」
  这条路漏了。三个歌词源都有这个问题，一并修了。

  现在取词阶段也和搜索阶段一样，区分「确实没有」与「没查成」：
  没查成不写负缓存，并自动退避重试（3秒 → 10 秒 → 30 秒 →
  60 秒 → 120 秒）。你不用点重取，放着不管也会自己好。

- **切歌时专辑封面一直显示默认图，直到下一首**

  播放器的封面地址指向音乐 App 自己的图片库。切歌那一瞬间
  音乐 App 可能还没把专辑图写进去，我们这边读到空，
  就再也不重试了 —— 而音乐 App 后来其实已经加载好了。

  现在取图失败会重试 3 次（0.5 秒 / 2 秒 / 5 秒），
  成功就停。绝大多数情况在切歌后一秒内就能补上。

### 优化

- **网易云、酷狗搜索时只发简体，不再发繁体**

  这两个平台的中文条目本身就是简体（由平台统一维护，不存在繁体版本），
  拿繁体去搜必然扑空，白白多发一次请求，还拉长了等待。

  海外兜底源的曲库里确实有繁体条目，**保持原样不变**。

  顺带修了一个连带问题：歌手别名会跟着歌名一起变简繁，
  之前国内源也会生成「繁体歌名 + 别名」这种永远发不出去的组合，
  现在只生成实际会发出去的那几种。

### 技术细节

取词接口从 `RawLyric?` 改为 `FetchOutcome`，与搜索阶段的 `SearchOutcome`
同一套范式。这类改动必须一次改完四处（结果类型、接口声明、
三个源的实现、两个调用点），漏一处就编译不过。

验证方式：把两版 `searchVariants` 用 Python 复刻跑同一组输入，
对比变体列表并断言「海外兜底行为完全不变」。
第一版实现被断言打回（国内源仍混入了繁体别名变体），读代码时看不出来。

---

## v1.17.0 · build56

### New: keep the screen on while on the lyrics page (switch, off by default) / 歌词页保持屏幕常亮

**English**

Settings → Lyrics page → Appearance → Keep screen on.

When enabled, the screen does not sleep while you stay on the lyrics page, and it
restores the system setting when you leave. It uses the window-level
`FLAG_KEEP_SCREEN_ON` and **does not change the system screen timeout**, so other
apps are unaffected.

Off by default — keeping the screen on drains battery, and only people using it as a
desk lyric sheet need it.

### Fix: pausing made the flowing background "jump" / 修复暂停后背景瞬移

**English**

With the flowing background on, pausing should freeze the animation in place, but
resuming made the whole background **teleport** to another appearance. The longer
the pause, the bigger the jump.

The time source was wrong. The background animation's time came from
`rememberInfiniteTransition`, which **is completely unaffected by the freeze
switch** and kept running while paused. Freezing was implemented as `time × 0`, so:

- at the pause instant the image jumped back to the animation's starting point
  (already wrong — pausing should keep the current appearance);
- time kept accumulating during the pause;
- on resume the switch returned to 1 and time jumped to "after the pause duration"
  ⇒ teleport.

Now the project maintains its own timeline: accumulating per frame while running,
stopping completely when frozen, so the image stays put and continues from where it
stopped. Measured: the jump drops from "pause duration" (possibly tens of minutes) to
under one frame (0.1 s).

Also: while frozen the frame callback is not even registered — previously it merely
skipped drawing while the frame loop kept spinning.

**中文**

### 新增

- **歌词页保持屏幕常亮**（开关，默认关）

  「设置 → 歌词页 → 外观 → 保持屏幕常亮」。

  开启后停留在歌词页时屏幕不会自动熄灭，离开歌词页自动恢复系统设置。
  用的是窗口级 `FLAG_KEEP_SCREEN_ON`，**不会去改系统里的屏幕超时时间**，
  所以不影响你其他App 的表现。

  默认关闭 —— 常亮是耗电大户，只有拿它当桌面歌词本用的人才需要开。

### 修复

- **暂停播放后流动背景会「突然变掉」**

  开着流动背景时暂停歌曲，背景动画本该原地冻住，
  实际却是恢复播放的那一刻整个背景**瞬移**到另一个样子。
  暂停得越久，跳得越远。

  原因是时间源用错了。背景动画的时间来自 `rememberInfiniteTransition`，
  它**完全不受「冻结」开关影响**，暂停期间照样在跑。
  而当时用 `时间 × 0` 来实现冻结，于是：

  - 暂停瞬间画面倒回动画起点（这本身也不对，暂停应该保留暂停前的样子）
  - 暂停期间时间继续累加
  - 恢复播放时开关回到 1，时间瞬间跳到「暂停时长之后」⇒ 画面瞬移

  现在换成本项目自己维护的时间轴：运行时按帧累加，冻结时完全停摆，
  画面停在原处，恢复后从停住的地方接着走。实测跳变从「暂停时长」
  （可能几十分钟）降到一帧（0.1 秒以内）。

  附带：冻结时连帧回调都不注册了 —— 之前只是不画，帧循环仍在空转。

---

## v1.16.0 · build55

### Fix: album art stayed blank after a track change / 修复切歌后封面空白

**English**

Manual previous/next and automatic track changes alike, on every player, until the
next change happened to recover it.

A regression introduced by the v1.13.10 performance work.

That release changed the metadata cache predicate from "compare the metadata
instance" to "compare a content fingerprint", built from title / artist / album /
duration / artwork URL — **but not the artwork itself**. Players generally publish
metadata in two steps: text first (without artwork), artwork one beat later. The text
fields are identical between the two, so the fingerprints match, the cache returned
the "no artwork" result, and the blank was pinned until the next track.

Playing the first track from a cold start was unaffected because the player supplied
artwork all at once.

The hit predicate now has one exception: when the cache holds no artwork but the
current metadata does carry an artwork key, reuse is skipped and the metadata is
re-parsed. Detecting the key uses `containsKey`, an O(1) query that does not
deserialise the bitmap, so the hit rate is essentially unaffected.

**中文**

### 修复

- **切歌后专辑封面一直空白**

  手动切上一首/下一首、自动切歌都一样，所有播放器都一样，
  直到切下一首才可能恢复。

  这是 v1.13.10 那次性能优化引入的回归。

  当时把元数据缓存的判据从「比对metadata 实例」改成「比对内容指纹」，
  指纹由歌名/歌手/专辑/时长/封面地址五项拼成 —— **唯独不含封面本身**。
  而播放器切歌时普遍分两步发元数据：先发文本（封面还没带上），
  隔一拍再补封面。这两次的文本字段一字不差，指纹相同，
  于是缓存直接返回了那份「无封面」的旧结果，把空白钉死到下一首。

  冷启动播放第一首不受影响，因为那时播放器一次性就把封面带上了。

  现在命中判据加了一个例外：缓存里没有封面、而当前元数据带着封面键时，
  不再复用缓存，重新解析。判断封面键存在用的是 `containsKey`，
  是 O(1) 查询且不会反序列化位图，缓存命中率基本不受影响。

---

## v1.15.0 · build54

### New: artist aliases, so lyrics are found when platforms spell names differently / 新增歌手别名

**English**

The same artist is spelled differently in different platforms' metadata, so
searching by the broadcast name misses — whether it works depends on which platform
happens to match, pure luck:

| Artist | NetEase | Kugou |
|---|---|---|
| 周兴哲 | 周兴哲 | **Eric周兴哲** |
| 福禄寿 | 福禄寿 | **福禄寿FloruitShow** |

A new Settings → Artist aliases page lets you add "broadcast name → names used
elsewhere", with multiple aliases per artist (one per platform). A conservative
built-in table ships too (two entries, both empirically confirmed missing).

Two important boundaries:

1. **aliases only widen the search; they never affect candidate selection.** Scoring
   always compares the original broadcast name against candidate artist names, so a
   wrong alias merely wastes a few requests and **cannot pick the wrong song** —
   wrong lyrics are far worse than no lyrics.
2. **songs without aliases cost exactly the same as before.** Variants are only
   generated when the alias table actually matches; request counts for ordinary
   songs are unchanged.

Editing an alias refetches immediately, without waiting for the next track change.

**中文**

### 新增

- **歌手别名：各平台歌手名写法不一时也能取到词**

  同一个歌手在不同平台的元数据里名字不同，用播报名去搜会扑空 ——
  能不能搜到取决于「哪一家的写法恰好和播报方一致」，纯属运气：

  | 歌手 | 网易云 | 酷狗 |
  |---|---|---|
  | 周兴哲 | 周兴哲 | **Eric周兴哲** |
  | 福禄寿 | 福禄寿 | **福禄寿FloruitShow** |

  新增「设置 → 歌手别名」页，可自行添加「播报名 → 其他平台的叫法」，
  一个歌手可以填多个别名（三个平台各一个名字都能填）。
  应用也带一张保守的内置表（目前 2 条，均为实测确认缺失的）。

  机制上有两条重要边界：

  1. **别名只用于「多搜几遍」，不参与选歌判断。**
     打分永远拿播报原名与候选歌手名比对。所以别名填错只是白发几次请求，
     **不会导致选错歌** —— 拿错歌词远比取不到歌词糟糕。
  2. **没有别名的歌曲开销完全不变。**
     别名变体只在确实命中别名表时才生成，普通歌曲的搜索请求数与改动前一致。

- 改完别名立即重新取词，不必等下次切歌。

---

## v1.14.1 · build53

### Fix: the overlay's word-by-word lyrics looked janky / 修复悬浮窗逐字卡卡

**English**

The overlay's word-erase progress read `LyricEngine.lyricPositionSample()` directly,
and that value follows playback polling, whose frequency is capped by the precision
setting (200 ms power-saving / 100 ms standard / 50 ms precise). So a one-second
character advanced in only **ten steps** at standard, five at power-saving, and the
steps were **uneven** (the poll period is out of phase with the character timeline) —
visible as "a character lights to thirty percent then suddenly stops".

The in-app page never had this problem because it uses `rememberKaraokeClock`, which
advances with `withFrameNanos` and uses the low-frequency position only for periodic
calibration. The overlay had skipped the clock to save one `collectAsState`, and
therefore skipped per-frame advancement too.

It now uses the same clock, so advancement matches the in-app page (60–120 fps) and
the low-frequency value returns to its proper role of calibration only. The clock
runs only when "overlay visible + current line + word-by-word on + playing", suspends
on pause, and non-current lines take a solid-colour fast path.

### Fix: About page update copy / 关于页更新提示文案

**English**

"Detected an **already available** new version" → "A new version is available".

### Other

**English**

Corrected a comment about when `LyricText` reads the progress value: it reads during
**composition**, not during drawing. The old comment would have led readers to
misjudge the optimisation.

**中文**

### 修复

- **桌面悬浮窗逐字歌词「卡卡的」**

  悬浮窗的逐字擦除进度原先直接读 `LyricEngine.lyricPositionSample()`，
  而那个值跟着播放位置轮询走，频率受精度档位限制
  （省电 200ms / 标准 100ms / 精准 50ms）。于是一个 1 秒的字在标准档下
  只前进 **10 级台阶**，省电档只有 5 级，而且台阶**不等距**
  （轮询周期与字的时间轴不相位）—— 表现为「某个字亮到三成忽然停住」。

  App 内页一直没这个问题，因为它接了 `rememberKaraokeClock`：用
  `withFrameNanos` 逐帧推进，低频位置值只用来周期性校准。
  悬浮窗当初为了省掉一次 `collectAsState` 而跳过时钟，
  结果把逐帧推进也一起跳过了。

  现在接上同一个时钟，逐帧推进与 App 内页一致（60~120fps），
  低频位置值回归「只做校准」的本来职责。
  时钟仅在「悬浮窗可见 + 当前行 + 逐字开启 + 正在播放」时运行，
  暂停自动挂起，非当前行走纯色快路径。

- **关于页更新提示文案**

  「检测到**已有**新版本」→「检测到新版本」。

### 其他

- 修正一处关于 `LyricText` 读取时机的注释错误：它读进度值是在**组合期**
  而非绘制期，原注释会让后来人误判优化效果。

---

## v1.14.0 · build52

### Optimisation: project-wide performance, battery, memory and frame-rate audit / 全项目性能审查

**English**

This release implements a batch of findings from a full audit of the project. The
report is in `docs/performance-audit-2026-10-04.md` (42 files, 12 883 lines,
complete coverage).

- **APK size 10.50 MB → 2.72 MB (−74%)**

  R8 obfuscation (`isMinifyEnabled`) and resource shrinking (`isShrinkResources`)
  enabled for the first time. Three places in `LyricRepository` that relied on
  `RawFormat.name` were changed to literal constants — enum names are unstable under
  obfuscation, and using `.name` as the on-disk cache format marker makes the cache
  unreadable after obfuscation.

- **Song-info cache hit rate went from ≈0 to actually hitting**

  `MediaSessionWatcher`'s metadata cache used `cached.raw === metadata` for hits, but
  AOSP's `MediaSessionCompat.getMetadata()` deserialises a **new instance** on every
  cross-process Binder call, so reference equality never held and the cache was
  useless. It now computes a content fingerprint over title/artist/album/duration/
  artwork URI (separator `\u0000`, since a space would be genuinely ambiguous), and
  a hit also skips the cross-process `getBitmap()` call.

- **The GPU really stops when animation is disabled**

  Setting the animation scale to 0 only removed the Canvas draw multiplier; the AGSL
  shader still ran the full fbm noise every frame. Added a `uAnimating` uniform; at 0
  it takes the frozen branch (keeping brightness convergence, vignette and the top/
  bottom fade, so the appearance is unchanged).

- **Polling slows down when nothing is playing**

  `PlaybackMonitor`'s ticker woke every `pollMs` (~200 ms) whether or not music was
  playing, even in the background. It now backs off to 1000 ms when idle.

- **High-frequency progress subscription pushed down**

  `positionMs` / `durationMs` were collected at the top of `HomeScreen`, recomposing
  the whole screen every 200 ms. They are now subscribed inside `PlayerBar`, so only
  the progress bar redraws.

- **Memory pressure callbacks**

  Added `onTrimMemory` / `onLowMemory`: moderate pressure clears the metadata cache,
  critical pressure also clears the lyric memory LRU.

- **Disk cache gains a cap**

  It previously only grew. At startup it now prunes by mtime, keeping at most 500
  files / 20 MB.

- **Overlay composition released**

  `OverlayWindow.hide()` now calls `disposeComposition()`, so repeated show/hide no
  longer accumulates compositions.

- **Two existing defects fixed**

  · the lyric `LazyColumn` keyed on index, so item state shifted when lines were
  inserted or removed; now keyed on `line.hashCode()`;
  · lyrics-page visibility in `MainActivity` only checked `overlay == null` and
  ignored the Activity lifecycle, so it still considered the page visible when
  backgrounded; now uses the correctly composed `lyricsPageForeground`;
  · `PlaybackMonitor.applySession`'s `sameTrack` was computed after the track was
  assigned and was therefore always true, so cover debouncing never took effect.

### Known limitations

**English**

Release builds are obfuscated from this version on, so **please do one real-device
regression pass on first install**: track change, overlay show/hide, notification
lyrics, settings navigation, About-page update check. If it crashes, report the
specific screen (that helps locate a missing keep rule) — do not disable
obfuscation, since the size benefit far outweighs the problem.

**中文**

### 优化

本版是一次针对全项目的性能 / 耗电 / 内存 / 帧率审查后的落地批次。
审查报告见仓库 `docs/performance-audit-2026-10-04.md`（42 个文件、12883 行全覆盖）。

- **安装包体积 10.50MB → 2.72MB（-74%）**

  首次开启 R8 混淆（`isMinifyEnabled`）与资源压缩（`isShrinkResources`）。
  配套把 `LyricRepository` 里依赖 `RawFormat.name` 的三处改为字面量常量 ——
  枚举名在混淆下不稳定，直接拿 `.name` 当磁盘缓存格式标记会在清缓存后读不回来。

- **歌曲信息缓存命中率从 ≈0 变成有效命中**

  `MediaSessionWatcher` 的元数据缓存原先用 `cached.raw === metadata` 判命中，
  但 AOSP 的 `MediaSessionCompat.getMetadata()` 每次跨进程 Binder 都反序列化
  出**新实例**，引用相等永不成立，缓存形同虚设。改为对
  标题/歌手/专辑/时长/封面 URI 计算内容指纹（分隔符用 `\u0000`，
  空格会有真实歧义），命中时连`getBitmap()` 的跨进程调用一起省掉。

- **动画关闭时 GPU 真正停止计算**

  设置里把动画缩放调到 0 只关掉了 Canvas 的 Canvas 绘制乘法，
  AGSL 着色器仍在每帧跑完整的 fbm 噪声。给uniform 加 `uAnimating`，
  为 0 时直接走冻结分支（保留亮度收敛、暗角、上下渐隐，画面观感不变）。

- **无播放时轮询降频**

  `PlaybackMonitor` 的协程 ticker 无论有没有在放歌都是 `pollMs`（约200ms）唤醒，
  应用挂后台也照旧。改为无播放时退到 1000ms。

- **进度条高频状态订阅下沉**

  `positionMs` / `durationMs` 原先在 `HomeScreen` 顶层 `collectAsState`，
  每 200ms 触发整屏重组。改为在 `PlayerBar` 内部订阅，只有进度条自己重绘。

- **内存压力回调**

  新增 `onTrimMemory` / `onLowMemory`：轻度压力清元数据缓存，
  临界压力连歌词内存 LRU 一起清。

- **歌词磁盘缓存加上限**

  原先只增不减。现在启动时按 mtime 倒序清理，最多 500 个文件 / 20MB。

- **悬浮窗 Composition 释放**

  `OverlayWindow.hide()` 补`disposeComposition()`，避免反复显示隐藏累积 Composition。

- **修复两个既有缺陷**

  · 歌词列表 `LazyColumn` 用 index 做 key，插入/删除行时item 状态会错位，
    改为 `line.hashCode()`。
  · `MainActivity` 里歌词页可见性只判了 `overlay == null`，漏了 Activity 生命周期，
    退到后台仍认为可见。改用已正确合成的 `lyricsPageForeground`。
  · `PlaybackMonitor.applySession` 的 `sameTrack` 因在切歌赋值之后才计算而恒为 true，
    导致封面防抖逻辑永不生效。

### 已知限制

- 本版起release 包经过混淆，**首次安装请做一轮真机回归**：
  切歌、悬浮窗显示/隐藏、通知栏歌词、设置页跳转、关于页检测更新。
  若崩溃请反馈具体页面（便于定位缺失的 keep 规则），不要自行关闭混淆 ——
  混淆带来的体积收益远大于问题本身。

---

## v1.13.9 · build51

### Optimisation: all three lyric sources searched concurrently / 三个源并发检索

**English**

The three sources were searched one after another although they do not depend on each
other. The worst case (traditional-Chinese title plus NetEase's first domain being
unreachable) added up six waits — "traditional and simplified × three sources"; made
concurrent it becomes the longest single wait. Measured: normal fetch time drops from
2–4 s to under 1 s.

- **traditional/simplified variants also concurrent**: for titles containing
  traditional characters (most Chinese titles), two searches used to run serially —
  the original and the simplified copy. They now go out together. Titles that are
  already simplified or pure ASCII have a single variant and pay no concurrency cost.

- **Kugou FileHash lookups concurrent**: after finding candidates, the first three
  each need a FileHash query to obtain a lyric id. Those three hops are independent,
  so serial execution wasted triple the time.

- **Kugou FileHash mapping cached in memory**: FileHash is an audio fingerprint, unique
  forever — the same song always yields the same lyric id and accesskey. Previously
  those three network hops were redone on every track change. A cache hit now issues
  no request at all, **saving three hops when replaying the same song**. Capacity 512
  songs (LRU, about 150 bytes each). Only successful results are cached: failures are
  usually network jitter, and caching them would turn a transient fault into "this
  song has no lyrics".

### Change: negative caching now requires all sources to fail / 负缓存判定改为全部失败

**English**

While serial, "any source failed" happened to be correct — as soon as one source
returned a result it returned immediately and the flag was never used.

Concurrency forces the change: suppose Kugou and Lrclib correctly return "nothing"
while NetEase times out. The old rule marked the whole result as failed and therefore
**did not write a negative cache**, so a song would re-query all three sources on
every track change even though the network was largely fine — wasted data.

With "all failed", that case caches normally, while **the all-three-down case behaves
exactly as before** (still no negative cache, retried next time), so "could not fetch"
is never turned into "no lyrics".

Matching results are **completely unchanged** — concurrency only changes how long we
wait, not the comparison order: the candidate pool still follows the user's source
order and the eight-tier ladder is untouched.

**中文**

### 优化

- **取词速度：三个歌词源并发检索**

  三个源原本一个搜完再搜下一个，而它们互不依赖。最坏情形（繁体歌名 +
  网易云首个域名不通）是「繁简 × 三源」六段等待**相加**；改成并发后取
  「最长的一段」。实测正常情况下取词耗时可从 2~4 秒降到 1 秒以内。

- **繁简双路改为并发**

  歌名含繁体字时（绝大多数中文歌名都含），原本要搜两遍——原词一遍、
  简体副本一遍，且是串行。现在两遍同时发出。

  歌名本来就是简体或纯英文时只有一个变体，不付并发开销，行为完全不变。

- **酷狗的FileHash 查询改为并发**

  搜到候选后要为前 3 个各查一次 FileHash 换取歌词 id，这三跳互不依赖，
  串行等于白等三倍时间。

- **酷狗 FileHash 映射加内存缓存**

  FileHash 是音频指纹，永久唯一，同一首歌在任何时候查到的歌词 id 与
  accesskey 都一样。而此前每次切歌都要把那3 跳网络重做一遍。

  现在命中缓存时完全不发请求——**重播同一首歌能省掉 3 跳**。
  缓存容量 512 首（LRU，约 150 字节/首）。只缓存成功结果：失败多半是
  网络抖动，缓存下来会把瞬时故障固化成「这首歌没有词元」。

### 改变

- **负缓存判定由「任一源失败」改为「全部源失败」**

  串行时那条「任一失败即失败」碰巧是对的——只要有一个源成功给出结果
  就会直接返回，那个标记根本用不上。

  并发后必须改：假设酷狗与 Lrclib 正常返回「没有」而网易云超时，
  旧判定会给这次结果打上失败标记，于是**不写负缓存**——明明网络大体可用，
  却让这首歌每次切歌都重新联网三个源，白白浪费流量。

  改为「全部失败」后这种情况能正常写负缓存。而**三源全断时行为与旧版
  完全一致**（仍然不写负缓存，下次重试），不会把「没查成」固化成
  「没有歌词」。

  匹配结果**完全不变**——并发只改变等待方式，不改变比对顺序：
  候选池仍按用户设定的源顺序排列，八轮递降的判定逻辑一字未动。

## v1.13.8 · build50

### Change: lyric matching now uses an eight-tier descending threshold ladder / 八轮递降阈值

**English**

Fetching no longer uses a single 0.55 threshold; it relaxes through eight tiers from
high to low:

1.00 → 0.97 → 0.95 → 0.90 → 0.85 → 0.80 → 0.75 → 0.70

Each round rescans from the first source and returns on any hit; only after all eight
come up empty does it report "no matching lyrics".

- **priority flipped from "source order" to "score"**: previously source priority was
  absolute — Kugou's 0.60 result was used directly while NetEase's 0.99 was never
  looked at. Now the globally highest score wins, with earlier sources breaking ties.

- **candidates are fetched once**: the first round records all three sources' search
  results and scores, and the remaining seven rounds only compare against that cache
  with no further network requests. One Kugou search involves three hops (song library
  → hash lookup → krcs metadata), so eight rounds of searching would be 24 hops; it is
  now always one search.

### Notes

**English**

- scoring weights are **unchanged** (title 0.55 / artist 0.25 / duration 0.20); only
  the matching structure changed;
- the 1.00 and 0.97 tiers rarely hit in practice: a 5-second duration difference drops
  it to 0.85, and a perfect score requires title, artist and duration all correct.
  Keeping them is still right — if the weights are ever tuned so that a perfect score
  becomes reachable, the structure needs no change; and since candidates are fetched
  once, a fruitless round costs only a few memory comparisons and no network request;
- the number and order of lyric sources are untouched — still Kugou → NetEase → Lrclib
  (overseas fallback), and user-defined ordering still applies;
- each candidate is fetched at most once: after a round judges it "placeholder
  lyrics only", later rounds skip it;
- the debug page copy was updated, and the threshold numbers are now read from code so
  they cannot drift from the logic.

**中文**

### 改变

- **歌词匹配改为八轮递降阈值**

  取词不再用单一的 0.55 门槛，而是按八档阈值从高到低逐轮放宽：

  1.00 → 0.97 → 0.95 → 0.90 → 0.85 → 0.80 → 0.75 → 0.70

  每一轮都从第一个源重新扫一遍，任一轮命中即返回；八轮都空才提示「暂无匹配到歌词」。

- **匹配优先级从「源顺序」翻转成「分数」**

  以前是「源优先级绝对」：酷狗有 0.60 的结果就直接用，网易云有 0.99 的结果根本不看。
  现在是「全局最高分优先，同分时靠前的源优先」。

- **候选只检索一次**

  第一轮就把三个源的搜索结果与得分全部记下来，后面七轮只拿这份缓存比对，
  不再重复发网络请求。酷狗一次检索要走「歌曲库 → 补 hash → 取 krcs 元」三跳，
  八轮各搜一次是二十四跳；现在恒定只搜一次。

### 说明

- 评分权重**没有改动**（仍是歌名 0.55 / 歌手 0.25 / 时长 0.20），
  只有匹配结构变了。
- 1.00 与 0.97 这两档在真实场景里极少命中：时长项差5 秒就掉到 0.85，
  满分要求歌名、歌手、时长三项全对。但保留它们是对的 —— 一旦日后调过权重
  让满分变得可达，这里无需再改结构；而因为候选只检索一次，
  空转一轮的代价只是几次内存比对，不产生任何网络请求。
- 歌词源的数量与顺序完全没动，仍是酷狗 → 网易云 → Lrclib（海外兜底），
  用户在设置里的自定义排序照旧生效。
- 同一个候选只会被取词一次：某一轮判「仅占位歌词」后，后面几轮不会再试它。
- 调试页文案同步更新，且阈值数字改为从代码读取，日后调档位不会文案与逻辑脱节。

## v1.13.7 · build49

### Fix: song info block no longer hugs the status bar / 歌曲信息块不再贴状态栏

**English**

The song title / artist block at the top of the in-app player moved down by 12 dp, no
longer sitting right under the status bar.

This was fallout from v1.12.9 removing the 38 dp top bar: with the bar gone, the info
block moved up to about 39 dp, leaving only the status-bar safe area above it — i.e.
standing against the status bar.

### Notes

**English**

- the top padding is added at the start of the whole page `Column` rather than to the
  info block itself, because the permission card and refetch hint appear above it and
  would otherwise not shift;
- the position of the highlighted lyric line is **unaffected**: it aligns to
  "7/16 of the window height", independent of where the viewport top is, so however far
  the viewport moves down, the highlight stays put on screen.


**中文**

### 修复

- **歌曲信息块不再贴着状态栏**

  App 内播放页顶部的歌名 / 歌手那一块，往下让了 12dp，不再紧贴状态栏下沿。

  这是 v1.12.9 撤掉顶部 38dp 顶栏时留下的后遗症：顶栏一撤，歌曲信息块
  跟着上移到了约 39dp，而它上方只剩状态栏安全区，等于贴着状态栏站。

### 说明

- 顶部留白加在整页Column 的开头，而不是歌曲信息块自身 —— 权限卡片与
  重取提示出现时排在更上面，加在开头才能一并让位。
- 歌词高亮行的位置**不受影响**：它的对齐基准是「窗口高度的 7/16」，
  与视口顶部位置无关，所以视口下移多少，高亮行在屏幕上就原地不动。

## v1.13.6 · build48

### New: update check on the About page / 关于页可检测更新

**English**

A "Check for updates" action at the right end of the "App version" row queries the
latest official release and compares it with this build, reporting in a dialog:

| Case | Message |
| --- | --- |
| This build is the latest | You are on the latest version. |
| A newer official version exists | A new version is available. Please download it. (with a "Download" button) |
| This build is ahead | Your build is ahead of the official release. |
| Check failed | Check failed; check your network and retry. |

When a newer version exists the dialog includes its version number (e.g.
`1.14.0(49)`) so you can judge whether to upgrade. While checking, the entry shows
"Checking…" and is disabled, preventing repeated taps from hammering the API.

### The repository URL is no longer hard-coded / 仓库地址移入 strings.xml

**English**

It used to be a constant at the top of `AboutPage.kt`; it now lives in
`res/values/strings.xml` as `repo_url`. The GitHub row, the licence page and the
update check share one definition, so moving the repository means editing one XML
value.

**中文**

### 新增

- **关于页可检测更新**

  「应用版本」那一行最右端新增「检测更新」，点一下会去查官方最新发行版
  并与本机比对，结果用对话框告知：

  | 情况 | 提示 |
  | --- | --- |
  | 本机就是最新 | 你的已经是最新版本啦 (＾▽＾) |
  | 官方有新版 | 检测到新版本，请前往下载更新(•﹏•)（附「前往下载」按钮） |
  | 本机更新 |貌似你的Auto Lyrics版本已经领先官方发行版本了呢⊙ω⊙? |
  | 没查成 | 检测失败，请检查网络后重试 |

  有新版时对话框里会附上官方版本号（如 `1.14.0(49)`），方便判断要不要升。
  检测期间入口显示「检测中…」并禁用，防止连点重复打接口。

- **仓库地址不再写死在代码里**

  原来它是 `AboutPage.kt` 顶部的一个常量，现在挪进
  `res/values/strings.xml` 的 `repo_url`。「GitHub」行、开源许可页、
  检测更新三处共用同一份定义，将来换仓库只改 XML 一处。

## v1.13.5 · build47

### Fix: "Cancel" in the colour wheel now really cancels / 调色板取消真的会取消

**English**

Tapping "Cancel" in settings previously did nothing at all — it was wired to an empty
function, while the colour is only written back on "OK", so after dragging the wheel
around there was no way to back out except dragging everything back or leaving the
page and losing the change.

Current behaviour:

| State | Tapping "Cancel" |
| --- | --- |
| untouched (no RGB typed, wheel not dragged) | nothing happens |
| touched | colour and RGB values return to how they were when the panel opened |
| just reverted | nothing happens (does not keep stepping back) |

"Cancel" on the desktop overlay still doubles as collapsing the panel — there the
panel is popped up and needs a way to close; the revert behaviour applies to it too.

### Fix: a chosen colour is no longer lost by "closing too fast" / 选好的颜色不再丢失

**English**

Writing settings to disk has a 300 ms debounce (so dragging a calibration slider does
not write constantly), but picking a colour — a change you might make once a year —
went through the same path, leaving a real loss window: if the process was reclaimed
within 300 ms of picking, reopening the app reverted it.

A "write immediately" variant was added, used by all five colour-changing sites (the
two wheels' OK buttons, the two preset swatch rows, and the overlay wheel). A colour
is worth one extra disk write; it must not be lost.

Colours were already persisted (`textColor` / `inAppTextColor` keys), so closing and
reopening the app keeps the last value; this closes the 300 ms window as well.

**中文**

### 修复

- **调色板的「取消」现在真的会取消**

  之前在设置页点「取消」完全没有反应 —— 那里传的是空函数，
  而颜色只在点「确定」时才写回设置，所以拖了半天色轮，
  想反悔却只能一条条拖回去，或者直接离开页面把改动丢掉。

  现在的行为：

  | 当前状态 | 点「取消」 |
  | --- | --- |
  | 没动过（没输 RGB、没拖色轮） | 什么都不发生 |
  | 动过 | 颜色与 RGB 数值一起回到打开面板时的样子 |
  | 刚还原完 | 什么都不发生（不会一路往回退） |

  桌面悬浮窗上的「取消」仍兼作收起面板——那里面板是弹出来的，
  需要一个收起方式；还原逻辑对它同样生效。

- **选好的颜色不会再因为「关得太快」丢掉**

  设置写盘有 300 毫秒防抖（为的是拖校准滑块时不反复写磁盘），
  但选色这种一年未必改一次的改动也走了同一条路，
  于是留下一个真实的丢失窗口：选完色 300 毫秒内进程被回收，重开就退回去了。

  新增「改完立刻落盘」的写法，五处改颜色的地方（两处色轮的确定、
  两排预设色块、悬浮窗取色）都改用它。颜色宁可多写一次磁盘，也不能丢。

  颜色本来就已经被持久化（`textColor` / `inAppTextColor` 两个键），
  关掉 App 再打开会沿用上次的结果，这次是把那个 300 毫秒的窗口也补上。

## v1.13.0 · build46

### Adjustment: colour wheel shows RGB instead of hex, with manual input / 色轮改为 RGB 读数

**English**

The preview swatch used to show `0xDC8253C3` (ARGB hex). That string is meant for
machines: it neither tells you whether this is the colour you want nor lets you nudge
it.

It now reads `RGB 130, 83, 195` — three decimal components a normal user can relate to.

Three input fields (R / G / B) were also added for direct entry:

| Location | RGB readout | Manual input |
| --- | --- | --- |
| Settings → Lyrics page → Lyric colour | yes | yes |
| Settings → Overlay → Text colour | yes | yes |
| Colour wheel inside the desktop overlay | yes | no, see below |

The overlay's colour wheel is readout-only with no input fields: the overlay is a
`FLAG_NOT_FOCUSABLE` window (it does not steal focus or block the app behind it), so it
cannot receive keyboard input and an input field could never raise the keyboard. Use
Settings → Overlay → Text colour to type values.

Input rules: digits only, at most three, clamped to 255 above that; applied only when
all three are valid, otherwise the colour stays as it is (so editing only R does not
treat G as 0 and make the colour jump). Typing RGB never changes opacity — that is
controlled independently by the checkerboard slider.

- **overlay colour wheel and settings page stay in sync**

  Both already read and wrote the same setting, but the panel's internal state did not
  update when the value changed externally, so: tapping a preset swatch in settings
  changed the colour while the wheel and readout stayed on the old value, and tapping
  "OK" then **reverted** the colour.

  The panel now resets wholesale when the external value changes, so all three
  displays agree.


**中文**

### 调整

- **色轮调色板：十六进制改为 RGB 读数，并支持手动输入数值**

  预览色块旁边原先显示 `0xDC8253C3`（ARGB 十六进制）。
  这串数字是给机器看的：既判断不出「这是不是我要的颜色」，也没法照着微调。

  现在改为 `RGB 130, 83, 195` —— 三个十进制分量，普通用户能直接对上号。

  另外新增三个输入框（R / G / B），可直接键入数值：

  | 位置 | RGB 读数 | 手动输入 |
  | --- | --- | --- |
  | 设置 → 歌词页 → 歌词颜色 | ✅ | ✅ |
  | 设置 → 悬浮窗 → 字体颜色 | ✅ | ✅ |
  | 桌面悬浮窗上的色轮 | ✅ | ❌ 见下 |

  桌面悬浮窗那个色轮只做读数、不放输入框：悬浮窗是
  `FLAG_NOT_FOCUSABLE` 窗口（不抢焦点、不拦截背后 App 的操作），
  收不到键盘输入，摆了输入框也点不出键盘。要手输请到
  「设置 → 悬浮窗 → 字体颜色」。

  输入规则：只接受数字、最多三位、超过 255 自动压到 255；
  三项都合法时才生效，缺项/越界时保持原色不动
  （避免只改 R 时把 G 当 0 处理，颜色突然跳变）。
  输入 RGB 不会改动透明度——它由棋盘格那根条独立控制。

- **桌面悬浮窗色轮与设置页双向同步**

  两处本来就读写同一个设置项，但面板内部状态不会跟随外部变化更新，
  导致：在设置页点旁边的预设色块 → 颜色已经变了，
  但色轮和读数还停在旧值 → 这时点「确定」会把颜色**改回去**。

  现在外部值变化时面板整体重置，三处显示始终一致。

## v1.12.9 · build45

### Fix: title and "Refetch" alignment no longer depends on the source line / 歌名与重取的对齐

**English**

The previous release centre-aligned the song info row, which had a side effect: the
right-hand column (refetch + minimal toggle) is taller than the left text column, so
when the "lyric source" line is not shown (exactly when no lyrics have been fetched
yet) the left column gets shorter, is vertically centred, and the title drops about
6 dp out of line with "Refetch" — precisely when you most need to tap Refetch.

The whole row is now top-aligned: the first line on the left (the title) always sits
against the row's top, so its alignment with "Refetch" in the top-right no longer
depends on how many lines the left column has.

### Notes

**English**

- the previous release's note saying "Refetch moved down" was inaccurate and has been
  corrected: "Refetch" was always at the right end of the top bar, and after the bar
  was removed the row below it moved up, so its screen position barely changed (about
  43 dp → 40 dp). What actually moved was the song info block — the whole block rose,
  with the title going from about 99 dp to about 39 dp.

**中文**

### 修复

- **歌名与「重取」的对齐不再受「歌词源」那行影响**

  上一版把歌曲信息那一行改成居中对齐后有个副作用：右侧竖列（重取 + 精简切换）
  比左侧文字列高，一旦「歌词源」那行不显示（还没取到词时正好没有），
  左列变矮、被垂直居中后歌名就往下掉约 6dp，与「重取」错开 ——
  而没取到词恰恰是最需要点「重取」的时候。

  现在整行改为顶对齐：左侧首行（歌名）永远贴着行顶，
  与右上角「重取」的对齐关系不再受左列行数影响。

### 说明

- 上一版更新日志里「重取下移」的说法不准确，已更正：
  「重取」本来就在顶栏右端，顶栏撤掉后下面一行顶上来，
  它的屏幕位置几乎没变（约 43dp → 40dp）。
  真正在动的是歌曲信息块 —— 整块上提，歌名从约 99dp 提到约 39dp。

## v1.12.9 · build44


### Adjustment: lyrics page header trimmed / 歌词页顶部精简

**English**

With the 38 dp top bar gone, the content below moved up:

- the centred "Now playing" was decoration with no action — removed (it only
  repeated information already on screen and occupied a full row);
- the slider settings entry in the top-right duplicated the "Settings" button in
  the bottom-right — removed. Lyrics page settings remain reachable at Settings →
  Lyrics page.

**"Refetch" stays where it was; the song info block moved up to align with it**

"Refetch" was not removed — it is the only recovery path when fetching fails. It was
already at the right end of the top bar, and with the bar gone the row below moved up,
so its screen position barely changed (about 43 dp → 40 dp).

What actually moved is the **song info block**: cover, title, artist and lyric source
all rose, with the title going from about 99 dp to about 39 dp, landing on the same
horizontal line as "Refetch".

The right side still holds two stacked buttons: "Refetch" above, minimal-mode toggle
below, matching the original layout where the settings entry sat directly above ⋮.

**The highlighted line moved from the vertical centre to about 7/16**

The highlight used to align to the vertical midpoint (8/16), which measured as too
low — song info and "previous line" sit above while only "next line" sits below, so
the visual weight is naturally top-heavy and centring made the line feel pushed into
the lower half.

It now sits at 7/16 from the top (about 43.8 %), leaving 7 parts above and 9 below.
**Applies to both normal and minimal mode.**

The height freed by moving the info block up went to the lyrics area, showing about
one and a half more lines than before.

**中文**

### 调整

- **歌词页顶部精简：去掉「正在播放」与右上角设置入口**

  原来那条 38dp 的顶栏撤掉后，下面整块内容顺势上提：

  - 居中的「正在播放」是纯装饰文案，不提供任何操作 —— 去掉（它只是复述
    屏幕上本来就有的信息，还占着一整行高度）。
  - 右上角那个滑块设置入口与右下角「设置」按钮功能重复 —— 去掉。
    歌词页设置仍可从「设置 → 歌词页」进入。

- **「重取」留在右上角原处，歌曲信息上提与它对齐**

  「重取」没有跟着删 —— 取词出错时它是唯一的补救入口。
  它本来就在顶栏右端，顶栏一撤，下面一行顶上来，
  它的屏幕位置几乎没变（约 43dp → 40dp）。

  真正上移的是**歌曲信息块**：封面、歌名、歌手、歌词源整块上提，
  歌名从约 99dp 提到约 39dp，正好与「重取」落在同一水平线上。

  右侧仍是上下两枚：上面「重取」、下面精简切换
  （与原布局「设置入口在 ⋮ 正上方」的排布一致）。

- **高亮行由屏幕正中上移到约 7/16 处**

  原来高亮行对齐屏幕垂直中线（8/16），实测偏下 ——
  上方要放歌曲信息与「上一句」，下方只有「下一句」，
  视觉重量天然偏上，正中反而显得这一行被压在下半屏。

  现在上移到屏幕从上往下 7/16（约 43.8%）的位置，
  上方留 7 份、下方留 9 份。**普通模式与精简模式同时生效**。

  歌曲信息整体上移后腾出的高度归歌词区，
  可见歌词比原来多出约一行半，填补了上移留下的空间。

## v1.12.8 · build43

### Adjustment: "transparent background" switch added to the notification / 通知栏新增透明背景开关

**English**

The notification now carries two buttons:

| Button | Current state → label |
| --- | --- |
| Overlay toggle | on → "Disable overlay" / off → "Enable overlay" |
| Transparent background | opaque → "Transparent background" / transparent → "Opaque background" |

Both labels describe **what tapping will do**, so you never have to work out the
current state first. This switch is the same setting as "Transparent background" in
settings, kept in sync.

Both buttons use broadcasts, so they work even when the overlay is locked
(untappable, undraggable) — effectively making the notification a remote control for
the overlay.

The overlay toggle's label dropped the word "overlay": "Close/Open desktop lyrics
overlay" became "Disable/Enable desktop lyrics".

**中文**

### 调整

- **通知栏歌词新增「透明背景」开关**

  通知栏那条通知下面现在有两个按钮：

  | 按钮 | 当前状态 → 显示文案 |
  | --- | --- |
  | 悬浮窗开关 | 开着 →「关闭桌面歌词」／关着 →「开启桌面歌词」 |
  | 透明背景 | 不透明 →「歌词背景透明」／透明 →「歌词背景不透明」 |

  文案写的都是「点一下会发生什么」，不用先判断现在是什么状态。
  透明背景与设置页的「透明背景」是同一个开关，两边状态同步。

  两个按钮都走广播，所以悬浮窗被锁定（点不动、拖不了）时照样能调，
  等于把通知栏当成悬浮窗的遥控器。

- 悬浮窗开关的按钮文案去掉「悬浮窗」三字，由
  「关闭／打开桌面歌词悬浮窗」改为「关闭／开启桌面歌词」。

## v1.12.7 · build42

### Fix: lyrics lost after a track change while the screen was locked, fully fixed / 彻底修复锁屏切歌丢词

**English**

Symptom: change tracks while the screen is off and locked; after waking, the lyrics
page shows "No lyrics found; check the Lyric sources page" and the overlay goes blank
too, yet tapping "Refetch" always works.

**Root cause**: lyric sources reported "network failure" as "this song does not
exist".

Every layer had `catch (_: Throwable) { null } ?: return emptyList()` — with the
screen off Android restricts networking, so the request fails outright, but the
exception was swallowed on the spot and turned into an **empty list** handed upward.
The layer above can only conclude "we checked, there really is nothing", and wrote
that into the **negative cache for 3 days**. One lock-screen network outage locked the
song out.

Manual refetch worked because it uses `force = true` to bypass the cache and go back
online — which proves the problem was not the sources but "a bad result cached as a
valid conclusion".

**Changes**:
- added `SearchOutcome`, forcing lyric sources to **report success or failure
  truthfully**, distinguishing "genuinely no candidates" from "the request did not go
  through";
- Kugou / NetEase / Lrclib all adopt the new contract; exceptions are no longer
  swallowed, and a response with the wrong structure (rate-limit HTML, etc.) also
  counts as "could not fetch";
- only "we really checked and found nothing" writes a negative cache; "could not
  fetch" never does;
- added **automatic backoff retry**: while the state is still "not fetched", it
  re-queries after 3 / 10 / 30 / 60 / 120 seconds (about 4 minutes total), then stops
  bothering.

**Why retry matters**: fixing the cache only stops the permanent lockout; that round's
failure state stayed in memory, and since the track had not changed, only "Refetch" or
"open the app" would retrigger it — so a user who only looked at the overlay without
opening the app kept seeing blank lyrics. Now it recovers by itself once the network
is back, app open or not.

### Internal

**English**

The three sources' `search()` return type changed from `List<Candidate>` to
`SearchOutcome`, with callers updated in step (the main fetch flow, the pinned-source
flow, the debug page).

**中文**

### 修复

- **彻底修复「锁屏切歌后歌词丢失」**

  现象：黑屏锁屏期间切歌，亮屏后歌词页显示
  「没找到歌词，去「歌词源」页可手动排查」，悬浮窗也一起空掉；
  手动点「重取」又总能正常拿到。

  **根因**：歌词源把「网络失败」误报成了「没有这首歌」。

  每层实现都写了 `catch (_: Throwable) { null } ?: return emptyList()`
  —— 熄屏时 Android 会限制网络，请求直接失败，
  但异常被就地吞掉、转成了**空列表**往上交。
  上层看到空列表只能判定「查过了，确实没有」，
  于是把这结果写进**负缓存，有效期 3 天**。
  一次锁屏断网就把这首歌锁死了。

  手动重取能好，是因为它走 `force = true` 绕过缓存重新联网——
  这正好反证了问题不在歌词源，而在「坏结果被当成有效结论缓存了」。

  **改法**：
  - 新增 `SearchOutcome`，让歌词源**必须如实上报成败**，
    把「确实没有候选」和「请求没打通」区分开
  - 酷狗 / 网易云 / Lrclib 三个源全部改用新契约，
    异常不再被吞；有响应但结构不对（风控返回 HTML 等）也算「没查成」
  - 只有「确实查过但没有」才写负缓存，「没查成」一律不写
  - 新增**自动退避重试**：状态仍是未取到时，按 3/10/30/60/120 秒
    自动重查（累计约 4 分钟）。超过为止，不再自动惊动用户。

  **为什么加重试**：修掉负缓存只解决「不再被锁死」，
  但那一轮的失败状态仍留在内存里。而曲目没再变过，
  原本只有「手动重取」或「打开 App」才会重新触发——
  用户亮屏后如果只看悬浮窗不进 App，歌词就一直空着。
  现在不管有没有打开 App，网络恢复后都会自己补上。

### 内部

- 三个歌词源的 `search()` 返回类型由 `List<Candidate>` 改为 `SearchOutcome`，
  调用方同步更新（取词主流程、锁定来源流程、调试页）。

## v1.12.6 · build41

### Adjustment: release notes moved to the top of the Releases page / 更新日志移到最上面

**English**

"Changes in this release" used to sit between the version info table and "which APK to
choose", so you had to scroll past two tables to see what changed. The order is now
"title → changes → version info → which APK → install notes": the first thing on the
page is what changed, with version number and commit moved below for lookups.

**中文**

### 调整

- **Release 页面的更新日志移到最上面**
  之前「本次更新」夹在版本信息表和「选择哪个包」之间，
  点进页面得先滚过两张表格才能看到这一版改了什么。
  现在顺序改为「标题 → 本次更新 → 版本信息 → 选哪个包 → 安装说明」，
  打开页面第一眼就是更新内容，版本号、Commit 这些查询用的信息放在下面。

## v1.12.6 · build40


### Fix: lyrics disappeared after a track change with the screen off / 熄屏切歌后歌词消失

**English**

With the phone locked or the app backgrounded, changing tracks left the lyrics page
showing "No lyrics found; check the Lyric sources page" after waking, with the overlay
blank too — yet tapping "Refetch" always worked.

The cause: **network failure was mistaken for "this song has no lyrics"**. With the
screen off Android restricts networking, so every fetch failed, and the old version
wrote those failures into the negative cache (3-day validity), locking the song out
after a single outage.

It now distinguishes "not found" from "could not fetch":
- results that failed due to network or API errors are **no longer cached** and are
  retried later;
- returning to the foreground with the current song still in "not fetched" state
  triggers one automatic retry, so "Refetch" is no longer needed;
- existing caches are invalidated once after upgrading, so songs already locked out
  can recover.

### Adjustment

**English**

- **the overlay's "lock and transparent" reverted to "lock"**: the previous release
  coupled locking with transparency; locking now only makes the overlay ignore taps,
  while transparency remains an independent settings switch;
- **Settings → Display: the "in-app lyrics page" switch removed**: the in-app lyrics
  page is the app's main screen and is always on. That switch was not wired to any
  logic (turning it off still showed the page) and could mislead users into thinking
  lyrics could be turned off. The description below now says "the two are independent".

### Internal

**English**

The lyric cache file gained a format version number, used to invalidate caches written
by older versions in one shot.

**中文**

### 修复

- **熄屏/后台切歌后，歌词消失且重取才能恢复**
  手机锁屏或 App 在后台时切歌，亮屏后歌词页会显示
  「没找到歌词，去「歌词源」页可手动排查」，悬浮窗也一起空掉；
  而手动点一下「重取」又总能正常拿到。

  原因是**网络失败被误当成「这首歌没有歌词」**：
  熄屏时系统会限制网络，取词请求全部失败，
  而旧版把这种失败也写进了「负缓存」（有效期 3 天），
  于是这一次断网就把这首歌锁死了。

  现在区分「没查到」和「没查成」：
  - 因网络/接口异常而失败的结果**不再写入缓存**，下次会重新尝试；
  - 回到前台时若当前这首歌仍是「未取到」状态，会自动补一次重试，
    不用再手动点「重取」；
  - 升级后旧缓存会自动失效一次，避免已经被锁住的歌恢复不了。

### 调整

- **桌面悬浮窗的「锁定并透明」恢复为「锁定」**
  上个版本把锁定和透明背景联动了，现在撤销：
  锁定只负责让悬浮窗不接收点击，透明背景仍是设置里独立的开关。
- **设置 → 显示方式：去掉「App 内歌词页」开关**
  App 内歌词页是本 App 的主界面，恒定开启。
  原来那个开关其实没有接任何逻辑（关掉它歌词页照样显示），
  留着反而会让人误以为能关掉歌词，留着已删除。
  下方说明文字同步改为「两者相互独立」。

### 内部

- 歌词缓存文件加了格式版本号，用于一次性作废旧版本写入的缓存。

## v1.12.5 · build39


### Adjustment: three lines of small print removed from the About page / 关于页去掉三处小字

**English**

Removed: the Issues hint under the QQ group, the "auto-scroll · word-by-word lyrics ·
desktop overlay" tagline under the app name, and the "report bugs or suggest features"
line under the contact email.

**中文**

### 调整

- 关于页去掉三处小字：QQ 群下方关于 Issues 的提示、
  应用名称下方的「自动滚动 · 逐字歌词 · 桌面悬浮窗」、
  联系邮箱下方的「报bug 或提功能建议……」。

## v1.12.0 · build38


### Optimisation: dragging the global-offset slider no longer stutters / 拖动校准滑块不再卡顿

**English**

That slider is stepped (about 60 steps), so dragging from one end to the other fires
about 60 callbacks, and every settings change re-serialises all 30 preferences to disk
and recomputes the whole lyrics page.

It now takes effect **in memory immediately with a 300 ms write debounce** — lyrics
still follow the drag in real time (calibration is a visual, real-time task) without
hammering the disk. A final write happens when the user fully exits the app, so
settings are not lost.

**The traditional/simplified conversion table now loads in the background**, so cold
start no longer waits 30–80 ms for it. The fetch entry waits for the table to be ready
before working, avoiding the "table still loading → traditional title unconverted →
search misses" class of problem that is extremely hard to reproduce.

### Internal

**English**

- the bracket regex used by title normalisation is hoisted to a top-level singleton
  instead of being recompiled on every call;
- HTML entity restoration went from eight full-string copies to a single pass,
  verified equivalent to the old implementation with 20 000 random cases.

**中文**

### 优化

- **拖动「全局偏移」校准滑块不再卡顿**
  那条滑块是分档的（约 60 个整档），从最左拖到最右会触发约 60 次回调；
  而每次改设置都会把全部 30 个偏好重新序列化并写盘，
  顺带让整个歌词页重算一遍。
  现在改为**内存立即生效、写盘防抖 300 毫秒** ——
  拖动时歌词依然实时跟着移动（校准本来就靠肉眼实时看效果），
  但不再反复写磁盘。用户彻底退出 App 时会立刻补写一次，设置不会丢。
- **繁简转换词表改在后台加载**，冷启动不再为此空等 30~80 毫秒。
  取词入口会等词表就绪后再干活，避免「词表还在加载 → 繁体歌名没转换 → 搜索扑空」
  这类极难复现的问题。

### 内部

- 标题归一化用的括号正则提到顶层做单例，不再每次调用重新编译。
- HTML 实体还原从 8 次全串拷贝改为单遍扫描
  （已用两万个随机用例验证与旧实现完全等价）。

## v1.12.0 · build37


### Fix: word highlighting ignored per-character timing and lit the whole line at once / 逐字高亮整行一瞬间亮完

**English**

- **word highlighting ignored individual character timings and lit the whole line
  instantly**: build36 switched to incremental advancement to fix "highlight stuck",
  but the baseline was **only updated in the exception branch** — so each frame
  accumulated the total time since the clock started, growing quadratically and
  crossing a full second of lyrics in about 0.17 s. The baseline is now updated every
  frame, so the delta really is "since the previous frame".
- **pausing cleared all highlighting, and resuming made the line light up entirely**:
  the clock returned a constant `0` while paused, so the current line received `pos=0`
  and hit the "not sung yet" dim fast path; on resume the clock was rebuilt and progress
  reset to the real position, jumping the whole line to fully lit. The clock is now
  **suspended** on pause with progress frozen, resuming from where it was.
- **highlight progress is periodically recalibrated against the real playback
  position** (every 16 frames, corrected only when the deviation exceeds 80 ms).
  Previously it was pure accumulation, so audio-clock drift, playback speed changes or
  seeks left an error that only grew; dragging the progress bar backwards made the
  highlight run past the line end and light the whole line.

### Internal

**English**

The word clock's `positionMs` parameter became an on-demand reader (`() -> Long`), so
calibration can read the real position inside the coroutine without putting it in a
state key — putting it in the key would restart the clock 10–20 times per second and
freeze the word animation.

**中文**

### 修复

- **逐字高亮不遵循单个字的时间，整行一瞬间从左到右亮完**
  上一版（build36）为修「高亮卡住不动」而改用增量式推进，
  但推进基准**只在异常分支里更新**——于是每帧累加的是「距时钟启动」的总时长，
  形成平方级增长：约 0.17 秒就能冲过一整秒的歌词。
  现改为每帧都更新基准，增量才是真正的「距上一帧」。
- **一暂停所有歌词都不高亮，恢复播放时那一行又整行全亮**
  暂停时时钟直接返回常量 `0`，当前行收到 `pos=0` 命中「还没唱到」的暗色快路径；
  恢复时时钟重建、进度被重置为当时的真实位置，于是整行跳成全亮。
  现改为暂停时**挂起时钟**并冻结进度，恢复后接着走，不再跳变。
- 高亮进度会**定期与真实播放位置校准**（每 16 帧一次，偏差超过 80ms 才纠正）。
  此前是纯累加，遇到音频时钟漂移、播放器变速或 seek 后误差只增不减；
  用户往回拖动进度条时，高亮会一直超前到冲出行尾、整行变全亮。

### 内部

- 逐字时钟的 `positionMs` 参数改为按需读取器（`() -> Long`），
  这样校准逻辑能在协程里现读真实位置，同时不必把它放进状态键——
  放进键会让时钟每秒重启 10~20 次，逐字动画会直接卡住。

---

## v1.12.0 · build36


### Fix: word-level highlighting stalled mid-line on long lines / 逐字高亮中途卡住

**English**

The clock's advance cap was written as "at most 1500 ms from the start", which means
**a lyric line could be highlighted for at most 1.5 seconds** and then stopped. The cap
was meant to guard against progress jumping after the screen went off or the app was
backgrounded, but its baseline was constant within a line and never actually took
effect — until the previous release made the baseline fixed and exposed it.

It now advances by frame deltas, discarding a delta only when a single frame gap is
abnormally large (>400 ms, i.e. 20+ dropped frames).

**中文**

### 修复

- **逐字高亮在长句中途卡住不动**
  时钟的推进上限写成了「距离起点最多 1500ms」，
  等价于**一行歌词最长只能高亮 1.5 秒**，超过就再也不动。
  该上限原本是防止息屏/切后台导致进度暴涨；
  但它的基准值在一行内是固定的，从未真正生效，
  直到上一版把基准改为固定值后才暴露出来。
  现改为按帧增量推进，只在单帧间隔异常大（>400ms，即连丢 20 帧以上）时才丢弃增量。

---

## v1.12.0 · build35


### Performance

**English**

- **the lyrics page recomposed 10–20 times per second**: playback position was a state
  flow collected at the page top, while its only consumer (the word animation clock)
  used it once as a baseline. It is now read on demand rather than subscribed
  reactively, so the position value no longer enters the recomposition tree. Word
  highlighting advances every frame on an independent clock, matching the refresh rate
  (60–120 steps) and removing the stepped, stuttering feel caused by the polling
  interval.
- **three bitmap recycling paths could crash**: when the source image is small enough,
  cover scaling returns the original object, so the cache and the playback monitor may
  hold **the same instance**; recycling it then crashes in canvas drawing if a UI
  recomposition is even one frame late. All of them now merely drop the reference and
  let the GC handle it.
- **cross-process calls on the main thread**: the per-second snapshot query read session
  metadata across processes; it is now a zero-call existence check. Media session
  callback registration moved off the main thread, so callbacks do not crowd it out.
  Shared state gained proper concurrency guards, with locks covering memory structures
  only and never spanning a cross-process call.
- **rapid track changes could block for up to 10 seconds**: network requests were not
  cancellable, so an old request kept running after a track change and the new song
  waited for it. They are now cancellable async requests that propagate cancellation
  (previously the cancellation exception was silently swallowed as "not found", making
  the work pointless). Cache locking went from process-wide to per-song, and a race on
  the cache-hit path was fixed. Results of stale lyric requests are discarded by
  sequence number instead of overwriting the new song.

**中文**

### 性能

- **歌词页每秒 10~20 次全页重组**
  播放位置原本是状态流，页面顶层订阅它，
  而它唯一的消费者（逐字动画时钟）只把它当基准值用一次。
  现改为「按需读取」而非响应式订阅，位置值不再进入重组树。
  逐字高亮改用独立时钟逐帧推进，分辨率与刷新率一致（60~120 级台阶），
  消除了原先因轮询间隔造成的台阶卡顿感。
- **三处位图回收有崩溃风险**
  封面缩放在源图足够小时会直接返回原对象，
  缓存与播放监控里存的可能是**同一个实例**；
  回收后只要 UI 重组慢一帧就会崩在画布绘制上。现全部改为仅清引用，交给 GC 处理。
- **主线程上的跨进程调用**
  通知每秒执行的快照查询会跨进程读取会话元数据，
  现改为零调用的会话存在性判断；
  媒体会话回调注册从主线程移到独立线程，避免回调挤占主线程。
  共享状态补齐并发保护，锁只罩内存结构、不跨进程调用。
- **快速切歌最长被阻塞 10 秒**
  网络请求不可取消：切歌后旧请求仍在跑，新歌要等它结束。
  现改为可取消的异步请求，并放行取消信号
  （此前取消异常被当成「查不到」静默吞掉，等于白做）。
  缓存加锁粒度从「进程级」改为「按歌曲」，并修掉缓存命中路径上的竞态。
  多余的歌词请求结果会被按序号丢弃，不再覆盖新歌。

---

## v1.12.0 · build33


### Fix: current line sat too low on the lyrics page / 当前行偏下

**English**

The current playback line was not aligned to the screen centre. After re-checking, the
centre is now aligned using the measured line height, with measurement taken after the
padding is applied so it does not come out 20 dp short.

**中文**

### 修复

- **歌词页当前行偏下**
  当前播放行没有按屏幕中线对齐。重新核对后用实测行高对齐中线，
  并把测量放在内边距之后，避免量到的高度少 20dp。

---

## v1.12.0 · build32


### Adjustment: word-erase feather width changed from 1 dp to 0 dp (hard edge) / 羽化带宽改为 0dp

**English**

Feathering produced a greyish transition ring at the boundary, which looked like an
outline under the light theme.

**中文**

### 调整

- 逐字擦除的羽化带宽度由 1dp 改为 **0dp**（硬边界）。
  羽化会让边界处出现一圈发灰的过渡，在浅色主题下反而像描边。

---

## v1.12.0 · build30


### Fix: word feathering extended beyond the text, especially in the overlay / 羽化超出文字范围

**English**

The feather width is now a fixed 1 dp instead of a percentage of the line width.

**中文**

### 修复

- **逐字羽化超出文字范围**，桌面悬浮窗尤其明显。
- 羽化带宽度改为固定 1dp，不再按行宽百分比计算。

---

## v1.12.0 · build29


### Fix: merged the v1.11.5 changes — word highlight misalignment fixed; default theme is now light / 合入 v1.11.5

**English**

Merged v1.11.5: fixes word-level highlight misalignment; default theme changed to
light.

**中文**

### 修复

- 合入 v1.11.5 改动：修复逐字高亮错位；默认主题改为白天。

---

## v1.11.5 · build27


**English**

- the workflow now publishes a full release instead of a pre-release;
- every build produces its own Release and keeps history, so any older build can be
  retrieved when diagnosing a problem.

**中文**

- 工作流改为发布正式版（不再是预发布）。
- 每次构建生成独立 Release 并保留历史版本，便于回溯任意旧构建排查问题。

---

## v1.11.2 · build25


**English**

Initial public release.

**中文**

- 初始公开发布版本。
