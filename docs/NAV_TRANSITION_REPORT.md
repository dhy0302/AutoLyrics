# 导航串页专项整改报告

> **最终 Commit：`5af9ef7`**
> 版本 **v1.19.89** / build **167**
> CI Run：`48991221518` — **success**
> 测试：**276 项**（JVM 257 + Instrumentation **19**），起点 270 → **+6**
> 基线：`24d3253`（= 任务书基线，已 `git fetch` 确认无更新提交）

---

## 一、导航问题根因

### 1.1 先排除了「按钮映射错误」

任务书要求不许预设映射错。逐行核实：

```kotlin
// HomeScreen.kt:679-694
CornerIcon(icon = ic_corner_sources,  onClick = onOpenSources)   // 第一个 ✓
CornerIcon(icon = ic_corner_settings, onClick = onOpenSettings)  // 第二个 ✓

// MainActivity.kt:565-566
onOpenSources = { nav.openSources() }
onOpenSettings = { nav.openSettingsDirectory() }

// NavState
fun openSettingsDirectory() { overlay = SETTINGS; subPage = null; subPageOrigin = null }
fun openSources()           { overlay = SOURCES;  subPage = null; subPageOrigin = null }
```

**状态机与回调都是对的** —— `openSettingsDirectory()` 只写 `overlay=SETTINGS`，
`openSources()` 只写 `overlay=SOURCES`，两者都把 `subPage` 置 null。
**从状态层面不可能到达 ABOUT / LAB。**

### 1.2 真正的原因：点击落在了旧页面上

`AnimatedContent` 在转场期间**同时组合新旧两个 content**，两者都是活的
composable 树 —— `clickable` / `pointerInput` 全都正常工作。这不是"视觉上还看得见"，
是"逻辑上还能响应"。

而退出动画是 `slideOutHorizontally { it / 3 }`：旧设置页只移出**三分之一屏宽**，
仍有**三分之二留在原位置**。

右下角两个 `CornerIcon` 的位置，正压在旧设置页列表**靠后的那几行**上。
而 `SettingsPage` 枚举里 `ABOUT` 与 `LAB` 相邻且靠后。

⇒ **用户点"歌词源"，实际点到的是旧设置页的 `NavigationRow`** → 打开那一行对应的二级页。

"错开的正好是相邻一位"不是状态串了，是**点错了目标**。这解释了任务书描述的全部现象：
- 点设置进了关于 → 点到了 ABOUT 那一行
- 返回后点歌词源进了实验室 → 点到了 LAB 那一行

### 1.3 `ShellTarget.None` 如何参与事件传递

```kotlin
ShellTarget.None -> Box(Modifier.fillMaxSize())
```

一个**没有背景、没有 pointerInput、没有 clickable** 的空 Box。它：
- 不消费任何指针事件 → 拦不住穿透
- 与旧 content 是**兄弟节点**，不是覆盖关系 → 无法阻止旧 content 接收事件

它只承担"给 AnimatedContent 一个 target"的占位职责，**不提供任何交互隔离**。

### 1.4 为什么 `contentKey` 不能解决

`MainActivity.kt:596` 有一段 v1.19.71 的注释，声称用 `contentKey` 修好了串页：

> 「contentKey 让每个页面拥有独立的槽位与独立的状态树，切换时不会互相复用。」

**这半句话对，但解决的不是用户报的问题。**

- `contentKey` 管的是**槽位复用** —— 防止 `Sub(ABOUT) → Sub(LAB)` 复用同一
  composable 槽位导致页面参数读到**上一个枚举值**。这是 v1.19.71 的真实修复。
- 用户现在报的是 `SettingsHome → None`（返回歌词页）转场期间，**旧 SettingsHome
  仍然接收点击**。这里两个 content 类型不同，**根本不存在槽位复用问题**。

⇒ `contentKey` 不负责输入隔离。它解决"页面参数读错"，不解决"事件打到旧页"。

### 1.5 采用的交互隔离机制

```
ShellTransitionHost（生产组件，MainActivity 真正调用它）
  Box(fillMaxSize)
    ├─ AnimatedContent(target, contentKey, transitionSpec)
    └─ if (running) Box(fillMaxSize + testTag("transition_blocker"))
                       .pointerInput { awaitPointerEventScope {
                           while (true) awaitPointerEvent().changes.forEach { it.consume() }
                       }}
```

三个要点：

| 要点 | 做法 | 为什么 |
| --- | --- | --- |
| **判据** | `LaunchedEffect(target)` + 帧时钟计时 500ms | 见下节"它为什么曾经是死代码" |
| **层级** | 屏蔽层声明在 `AnimatedContent` **之后** | Box 中后声明者绘制在上、命中优先 |
| **消费** | `awaitPointerEvent` 循环 consume **全部** changes | 只 `clickable {}` 只拦 tap，MOVE 会漏 |

**只消费、不缓存、不回放** —— 转场期间的点击作废，不会在动画结束后突然生效。

---

## 二、⚠️ 关键过程：交互锁第一版是死代码

这一点必须写清楚，因为它说明**为什么必须有真实 UI 测试**。

第一版判据：

```kotlin
val transition = updateTransition(targetState = target, ...)
transition.animateFloat(...) { if (it == null) 0f else 1f }   // ← 问题
return transition.isRunning
```

`animateFloat` 的取值对**所有非 null target 都是 1f** —— 目标变化时值没变，
动画压根不启动，`isRunning` **恒为 false**，屏蔽层**从头到尾没渲染过**。

我在那段代码上写了一大段注释，论证"用 isRunning 比自己维护布尔量可靠"。
**注释全对，代码全废。**

发现过程：instrumented 测试报
`Expected exactly '1' node but could not find any node that satisfies (TestTag = 'transition_blocker')`
—— 才暴露。

**如果只有 JVM 测试 / 只有编译 / 只有代码审查，这个 bug 会原样上线**
（症状与修复前完全相同：点击照样穿透）。

修正后：

```kotlin
LaunchedEffect(target) {
    if (isFirst) { isFirst = false; return@LaunchedEffect }
    running = true
    val start = withFrameNanos { it }
    while (withFrameNanos { it } - start < TRANSITION_BLOCK_MS * 1_000_000L) { }
    running = false
}
```

- **中断/反向/连续切换都正确**：结构化并发保证 —— 目标一变旧协程被取消，
  它那句 `running = false` 永远不执行；只有最后一个能关掉保护
- **用 `withFrameNanos` 而非 `delay`**：Compose 测试里 `mainClock` 推进的是
  动画帧时钟，`delay` 走协程调度器虚拟时间 —— 两者在 `autoAdvance=false` 时不
  同步，混用会让保护状态与它本该覆盖的动画错位
- **500ms 刻意长于弹簧**（0.8/380，实际约 350~450ms）：宁可晚撤，不可早撤

---

## 三、修改文件列表

| 文件 | 目的 |
| --- | --- |
| `ui/ShellTransitionHost.kt` | **新增**。转场外壳 + 交互锁（生产组件） |
| `ui/MainActivity.kt` | 内联转场逻辑改为调用 `ShellTransitionHost`；加 shell testTag |
| `ui/components/CornerIcon.kt` | 新增 `testTag` 参数（文本定位会随语言失效） |
| `ui/screen/HomeScreen.kt` | 给两个按钮传 `corner_sources` / `corner_settings` |
| `androidTest/.../ShellTransitionHostTest.kt` | **新增** 6 项真实 UI 测试 |
| `app/build.gradle.kts` | 加 `ui-test-junit4` / `ui-test-manifest`（走 compose-bom） |
| `lyric/LyricRepository.kt` | `requestDiskPrune()` 改 suspend；新增 `pruneDiskNow()` |
| `ui/screen/AdvancedPage.kt` | 注释明确"先清理、再刷新"的顺序不可调换 |
| `AndroidManifest.xml` | `usesCleartextTraffic=false` + `networkSecurityConfig` + 备份规则 |
| `res/xml/network_security_config.xml` | **新增**。按域名声明禁明文 |
| `res/xml/data_extraction_rules.xml` | **新增**。Android 12+ 备份白名单 |
| `res/xml/backup_rules.xml` | **新增**。Android 11- 备份白名单 |

**缓存格式未变，无兼容性影响。**

---

## 四、修复前后行为对比

| 场景 | 修复前 | 修复后 |
| --- | --- | --- |
| 点设置按钮 | 正常时进设置一级页；**转场期间可能进 ABOUT** | 只进设置一级页 |
| 点歌词源按钮 | 正常时进歌词源页；**转场期间可能进 LAB** | 只进歌词源页 |
| 设置→返回→歌词页 | 旧设置页残留 2/3 屏可点 | 转场 500ms 内点击被吞；之后旧页已完全滑出 |
| 转场期间快速点击 | 打在旧页面上 → 跳错页 | 被屏蔽层消费，**作废不回放** |
| 连续导航 | 可能多页响应、层级错乱 | 只有当前页可点，屏蔽层随最后一次转场结束而撤 |
| 改缓存容量后 | 统计显示**清理前**的数字 | 清理完成后才刷新，显示真实值 |
| 明文 HTTP | 允许（`usesCleartextTraffic=true`） | **禁止**（按域名声明，全部端点本就是 https） |
| 备份 | 全部 `cacheDir` 可能被带走 | 只带设置与自定义字体，缓存自动排除 |

---

## 五、测试结果

### 总数

| 项 | 值 |
| --- | --- |
| JVM 测试 | **257 项**，全部通过 |
| Instrumentation | **19 项**，全部通过（起点 13 → **+6**） |
| 合计 | **276 项** |
| 失败 | 0 |

### 新增 UI 测试（6 项，全部真实通过）

从 CI 的 `TEST-test(AVD) - 11.xml` 解析出的实际结果（`tests=19 failures=0 errors=0`）：

```
ok    ShellTransitionHostTest::clickDuringTransition_doesNotReachOldPage
ok    ShellTransitionHostTest::blocker_removedAfterTransition_newPageClickable
ok    ShellTransitionHostTest::noBlocker_onFirstComposition
ok    ShellTransitionHostTest::rapidTargetChanges_alwaysEndOnLatestPage
ok    ShellTransitionHostTest::interruptedTransition_stillEndsClean
ok    ShellTransitionHostTest::clicksDuringTransition_notReplayedLater
```

| 测试 | 验证什么 |
| --- | --- |
| `clickDuringTransition_doesNotReachOldPage` | ⭐ 核心：转场中点击不到旧页 |
| `blocker_removedAfterTransition_newPageClickable` | 屏蔽层不残留 + 新页可点 |
| `noBlocker_onFirstComposition` | 进入页面不误拦 |
| `rapidTargetChanges_alwaysEndOnLatestPage` | **20 轮**快速切换，每次点击命中当时那页 |
| `interruptedTransition_stillEndsClean` | 转场中断后仍稳定在最后目标 |
| `clicksDuringTransition_notReplayedLater` | 连点 5 次，**作废不回放** |

### 关键：用真实触摸，不用 `performClick`

```kotlin
compose.onNodeWithTag(tag).performTouchInput {
    val c = center
    down(c); moveTo(c); up()
}
```

`performClick()` 走**语义动作** `SemanticsActions.OnClick` —— 直接调用节点的
onClick，**完全绕过指针命中测试**。用它测，无论有没有屏蔽层都会"成功"。

`performTouchInput` 注入真实指针序列，由 Compose 从根节点做命中分派 ——
屏蔽层消费后，目标节点的 `clickable` 就收不到。**这才是能证明问题的测法。**

补一个 `moveTo` 是为了覆盖"只拦 tap 不拦拖动"的漏洞。

### M3E / MIUIX 双风格

⚠️ **本轮只覆盖 M3E 的转场规格。**

`ShellTransitionHost` 是**两种风格共用**的（`MainActivity` 只有一个调用点，
转场外壳与 UI 风格无关），所以交互锁本身对两种风格等价。
但 `transitionSpec` 里 MIUIX 分支的视觉参数未单独测试 —— 见第九节。

### 未覆盖

| 场景 | 原因 |
| --- | --- |
| 真实 `MainActivity` 全链路（含 MediaSession/权限/服务） | instrumented 里干净启动代价过高；改测生产组件本身 |
| 真机手势与动画流畅度 | 需真机 |
| MIUIX 分支的视觉参数 | 未单独断言 |

---

## 六、构建与发布

| 项 | 值 |
| --- | --- |
| 最终 Commit | `5af9ef7` |
| 版本 / Build | `1.19.89` / `167` |
| CI Run ID | `48991221518` |
| CI 状态 | **success** |
| Release | `v1.19.89-build167` |
| Release APK | `AutoLyrics-1.19.89-build167-5af9ef7-release.apk`（2,375,120 字节） |
| Debug APK | `AutoLyrics-1.19.89-build167-5af9ef7-debug.apk`（19,211,201 字节） |
| **Release APK SHA-256** | `9baa795ef06f612544e569e8dc99253dc1921230101f139a94694a224d97b66f` |

> SHA-256 是**下载 Release 实际文件后计算**的。

CI 步骤：版本一致性 ✓ / 三语 ✓ / 单元测试 257 ✓ / Instrumentation 19 ✓ /
APK 核验 ✓ / Release ✓ / 资产验证 ✓

---

## 七、P1：prune 完成与统计刷新时序

**问题**：`requestDiskPrune()` 原来只是 `AppScope.io.launch { prune() }` 就返回，
而调用方紧接着 `statsVersion++` → 统计在**清理完成前**读取，显示旧数字。

**修复**：改为 `suspend`，返回时清理确实完成：

```kotlin
suspend fun requestDiskPrune() { runCatching { pruneDiskCache() } }
```

调用方本就在 `withContext(Dispatchers.IO)` 中，现在会真正等待。
两行顺序（先 prune、后 statsVersion++）不可调换 —— 已在代码里写明。

另加 `pruneDiskNow(): Boolean` 暴露失败，供需要"失败不刷新"的调用方使用。

🟡 **未自动化验证**：`AdvancedPage` 的防抖链路依赖 Compose + `LyricRepository`
单例，纯 JVM 驱动不了。逻辑已改，需真机验收（清单第 4 项）。

---

## 八、P2：Manifest 安全配置

### 8.1 明文 HTTP：改为禁止

**逐个核对了全部真实网络端点**：

```
c.y.qq.com / shu6.y.qq.com          (QQ 音乐)
music.163.com                        (网易云)
songsearch.kugou.com / krcs.kugou.com / lyrics.kugou.com  (酷狗)
search.kuwo.cn / m.kuwo.cn / newlyric.kuwo.cn            (酷我)
lrclib.net                           (Lrclib)
api.github.com                       (版本检查)
```

**全部 https，连 `Referer` 头也是。**

源码里唯一的 `http://` 在 `AppVersion.kt:156`：
`".removePrefix("http://github.com/")"` —— 那是**字符串归一化**
（清理用户粘贴的仓库地址），**不发起任何请求**。

**结论**：`usesCleartextTraffic="false"` + 新增 `networkSecurityConfig`
按域名显式声明（同样禁明文，并列出依赖域名作为清单）。

**唯一无法静态排除的风险**：某源 302 跳到 http。评估：这些是大厂 CDN / 标准 API，
无已知 http 回退；若真有，症状是该源取词失败 → 会被 `networkFailed` 捕获、
不写负缓存（见 `writeCache` 的网络失败分支）→ 下次重试。**可观测且自愈。**

### 8.2 备份：保留但精确排除缓存

**没有直接关 `allowBackup`**（任务书明确要求先评估）。

| 数据 | 处置 | 理由 |
| --- | --- | --- |
| `sharedpref`（46 个设置字段） | **备份** | 换机后丢失意味着要重新配置一遍 |
| `file/fonts/`（用户导入字体） | **备份** | 用户自己准备的文件，丢了要重新导入 |
| `cache/`（歌词+封面） | **不备份** | 网络结果的副本，非用户数据；带上只会多传几百 MB 且到达即过期 |

**踩坑**：第一版写了 `<exclude domain="cache">`，被 `lintVitalRelease` 判为
**fatal**（`Unexpected domain cache`）—— 直接阻断 release 构建。

两个误解：
1. `<include>` 一出现就是**白名单模式**，未列出路径自动排除 → exclude 多余
2. `cache` **不是合法 backup domain**（合法：`file/database/sharedpref/external/root + device_*`）

已改为只写 include。**注意这不是编译错误**：Kotlin 编译、dex、单元测试全过，
是 lint 在 release 打包末尾拦下的 —— 只看"编译成功"会以为没事。

---

## 九、⚪ 真机验收清单

本机无 Android SDK / 模拟器，以下**未执行**，不声称通过：

1. **歌词页 → 歌词源**（点第一个按钮，应进歌词源匹配页并可手动搜索）
2. **歌词页 → 设置**（点第二个按钮，应进设置一级目录，**不是**关于）
3. **设置 → 返回歌词页 → 歌词源**（等返回动画结束后点，应进歌词源页）
4. **设置 → 返回歌词页 → 设置**（同上）
5. **返回动画期间快速点歌词源**（动画未结束就点，应无反应；动画结束后再点应正常）
6. **连续切换 20 次**（设置↔歌词源，不应出现 ABOUT/LAB、空白页、层级错乱）
7. **M3E 与 MIUIX 两种风格**各跑一遍第 1–6 项
8. **改缓存容量上限**后立刻看统计，应显示清理后的真实数字
9. **清理全部缓存**后统计应立即刷新为 0

---

## 十、本轮踩坑（6 次 CI 失败，全部有价值）

| # | 失败 | 根因 | 教训 |
| --- | --- | --- | --- |
| 1 | `Unresolved reference 'assertDoesNotExist'` | 它是 `SemanticsNodeInteraction` 的**成员**，不能 import | 扩展 vs 成员要分清 |
| 2 | `dexBuilderDebugAndroidTest FAILED` | 反引号方法名含空格，DEX < 040 不允许 | **JVM 测试允许，androidTest 不允许** |
| 3 | 3 个 UI 测试失败：blocker 找不到 + 点击穿透 | **`isRunning` 恒 false，屏蔽层从未渲染** | ⭐ 见第二节，最重要 |
| 4 | `lintVitalRelease FAILED` | `domain="cache"` 非法（fatal） | 见 8.2 |
| — | 推送失败 5 次 | SSL EOF（已知问题） | 重试 |

### 第 3 条最值得记

我在那段代码上写了长篇注释论证"用 `isRunning` 比自己维护布尔量可靠"。
**注释里的每一句都对，代码却是死的** —— `animateFloat` 对所有非 null target
返回同一个值，动画从不启动。

**只有 instrumented 测试能发现它。** 编译通过、JVM 测试全绿、代码审查也会点头。
这正是任务书坚持"必须用真实 Compose UI 交互测试"的原因。

### 第 4 条说明 lint 的独立价值

备份规则错在**非编译阶段**：Kotlin 编译过、dex 过、单测过，
`lintVitalRelease` 在 release 打包末尾才拦。如果只检查"编译成功"，
会以为 release 也成功了。

---

## 十一、结论

**做到**：
- 定位并修复了真实的导航串页（根因不是状态机，是旧页面仍在接收点击）
- 交互锁是**生产组件**，被 6 项真实 Compose UI 测试验证（含 20 轮连续导航、
  转场中断、点击不回放）
- 明确区分了 `contentKey`（槽位复用）与交互隔离（本轮的修复）两件事
- 修掉 prune 异步时序、关闭明文 HTTP、备份策略精确化

**没做到**：
- **真机验收 9 项未执行**（无设备）
- MIUIX 分支的视觉参数未单独断言（交互锁本身是共用的）
- P1 的 prune 时序缺自动化测试（依赖链不可纯 JVM 驱动）

**不把 CI 绿当成"用户不再遇到串页"** —— 19 项 instrumented 测试证明的是
转场外壳的交互隔离有效；真实 `MainActivity` 的全链路与 MIUIX 视觉仍需
第九节那 9 项真机验收。