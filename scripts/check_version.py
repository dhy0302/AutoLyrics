#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""发版前一致性校验：版本号 / CHANGELOG / README / BUILD.md 必须完全对齐。

为什么需要它
------------
v1.19.51 那次真正的教训不是编译错误，而是**发布信息不一致**：
CHANGELOG 写了 v1.19.51 段落、但版本号跳到了 v1.19.52，
Release 正文抽错段落后又要手工修。这类错误 CI 不会报，
人工检查在半夜第三轮改文档时必漏。

检查项
------
1. app/build.gradle.kts 里的 versionName / versionCode 能读出来
2. CHANGELOG.md 顶部第一个 `## vX.Y.Z · buildN` 与 gradle 完全一致
3. README.md / BUILD.md 里出现的版本串（vX.Y.Z-buildN）与当前版本一致
   （允许历史段落出现旧版本，只检查「当前版本引用」这一处）
4. CHANGELOG 段落非空（防止只有标题没有内容就发版）

退出码：0 = 全部通过；1 = 有不一致（CI 里应阻断发布）。

两种模式：

1. **默认**（本地/CI 的"提交前"检查）：只校验文档之间是否自洽。
   此时产物还没构建，无法知道真实体积，第 6 项只能比对"两份文档写的同一个数"。

2. **`--verify-sizes <release_bytes> <debug_bytes>`**（CI 构建完成后调用）：
   把文档里的体积数字**与实际 APK 字节数**比对。
   这一步才是"文档是否等于现实"，默认模式做不到。

   CI 里这样调：
   ```
   python scripts/check_version.py \
       --verify-sizes "$(stat -c%s dist/*release.apk)" "$(stat -c%s dist/*debug.apk)"
   ```
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
# 脚本位于 <repo>/scripts/，仓库根（含 app/ 与 CHANGELOG.md）就是它的上一级。
# 注意这里**不能**再拼一层 'AutoLyrics'：脚本已随仓库一起分发，
# CI 检出后工作目录就是仓库根，多拼一层会指向不存在的路径
# （v1.19.56 首次接入时踩过，报「无法读取 versionName」）。
APP = ROOT

errors = []
notes = []

# v1.20.4：--verify-sizes <release_bytes> <debug_bytes>
# 有值时，第 6 项从"两份文档互相一致"升级为"与实际产物一致"。
_VERIFY_SIZES = None
if '--verify-sizes' in sys.argv:
    _i = sys.argv.index('--verify-sizes')
    try:
        _VERIFY_SIZES = (int(sys.argv[_i + 1]), int(sys.argv[_i + 2]))
    except (IndexError, ValueError):
        print('用法：check_version.py --verify-sizes <release_bytes> <debug_bytes>')
        sys.exit(2)


def read(rel):
    p = os.path.join(APP, rel)
    if not os.path.exists(p):
        errors.append(f'文件不存在：{rel}')
        return ''
    with open(p, encoding='utf-8') as f:
        return f.read()


# ---------- 1. gradle 版本 ----------
gradle = read('app/build.gradle.kts')
m_name = re.search(r'versionName\s*=\s*"([^"]+)"', gradle)
m_code = re.search(r'versionCode\s*=\s*(\d+)', gradle)
if not m_name or not m_code:
    print('FATAL: 无法从 app/build.gradle.kts 读取 versionName/versionCode')
    sys.exit(1)
version = m_name.group(1)
code = int(m_code.group(1))
print(f'gradle: versionName={version} versionCode={code}')

# 用户铁律：只允许改最后一位 c（1.19.100 合法）；这里只做格式提示，不阻断
if not re.fullmatch(r'\d+\.\d+\.\d+', version):
    notes.append(f'versionName "{version}" 不是 x.y.z 三段式')

# ---------- 2. CHANGELOG 顶部段落 ----------
changelog = read('CHANGELOG.md')
# 只取第一个 '## v' 标题
m_top = re.search(r'^##\s+v([\d.]+)\s*·\s*build(\d+)\s*$', changelog, re.M)
if not m_top:
    errors.append('CHANGELOG.md 找不到形如 `## v1.2.3 · build45` 的段落标题')
    top_version = top_build = None
else:
    top_version, top_build = m_top.group(1), int(m_top.group(2))
    print(f'CHANGELOG 顶部: v{top_version} · build{top_build}')
    if top_version != version:
        errors.append(
            f'CHANGELOG 顶部版本 v{top_version} ≠ gradle versionName {version}'
        )
    if top_build != code:
        errors.append(
            f'CHANGELOG 顶部构建号 build{top_build} ≠ gradle versionCode {code}'
        )

    # 段落内容不能为空（防止只有标题就发版）
    rest = changelog[m_top.end():]
    nxt = re.search(r'^##\s+v', rest, re.M)
    body = rest[:nxt.start()] if nxt else rest
    body_clean = body.replace('---', '').strip()
    if len(body_clean) < 40:
        errors.append('CHANGELOG 当前版本段落内容过短（疑似只有标题）')

    # v1.19.57：当前版本段落必须含英文。
    #
    # 用户要求「CHANGELOG 的更新内容也要有英文，英文在上中文在下，
    # 每次发版前都要检查」。人工检查必然会漏，所以做成硬性闸门：
    # 段落里必须出现 `**English**` 标记（本文件统一用它分隔双语块）。
    #
    # 历史段落不校验（v1.19.56 之前的是纯中文归档，回译没有价值），
    # 只校验**当前版本**——新版本一律双语，闸门随时间自然收紧。
    if '**English**' not in body_clean:
        errors.append(
            'CHANGELOG 当前版本段落缺少英文块：'
            '必须包含 `**English**` 标记（英文在上、中文在下，见文件头部说明）'
        )

# ---------- 3. README / BUILD 的当前版本引用 ----------
CUR = f'v{version}-build{code}'
# v1.19.56：README_ZH.md 是中文版（README.md 为英文主文件），
# 两份都带版本串，必须都校验——只查一份会让另一份悄悄过期。
# v1.20.5（第九轮 P2-2）：`docs/README.md` 也要跟版本。
#
# 它是报告索引，头部写着"最后更新：vX-buildN"。这个字段不跟版本走就会
# 长期停在旧值（上一版就停在 v1.19.106 而实际已是 107），
# 而读者正是靠它判断"索引里的状态是否可信"。
#
# ⚠️ 只校验版本串存在，不校验它描述的内容 —— 那需要读人类语义，
# 不是脚本能做的事。任务书也要求"不要让文档索引承担历史报告正文的重复维护"。
_DOCS_INDEX = 'docs/README.md'
for rel in ('README.md', 'README_ZH.md', 'BUILD.md', _DOCS_INDEX):
    text = read(rel)
    if not text:
        continue
    found = set(re.findall(r'v\d+\.\d+\.\d+-build\d+', text))
    if not found:
        notes.append(f'{rel} 里没有出现任何 vX.Y.Z-buildN 版本串（可能未同步）')
        continue
    # 当前版本必须出现（产物命名/版本行都要引用它）
    if CUR not in found:
        errors.append(
            f'{rel} 缺少当前版本串 {CUR}（现有：{", ".join(sorted(found))}）'
        )
    else:
        print(f'{rel}: 含当前版本 {CUR} ✓')

    # 不能残留「上一版」作为当前版本引用（只在明确的历史说明里出现是允许的）
    others = sorted(found - {CUR})
    if others:
        notes.append(f'{rel} 还引用了其他版本：{", ".join(others)}（确认是历史说明即可）')

# ---------- 4. 产物命名模板与实际版本一致 ----------
for rel in ('README.md', 'README_ZH.md', 'BUILD.md'):
    text = read(rel)
    for pat in re.findall(r'AutoLyrics-([\d.]+-build\d+)-\{[^}]+\}-(?:release|debug)\.apk', text):
        if f'v{pat}' != CUR:
            errors.append(f'{rel} 的产物命名模板写的是 {pat}，应为 v{version}-build{code}')

# ---------- 5. BUILD.md 的 versionCode/versionName 明示行 ----------
# v1.19.60：截图审计指出 BUILD.md 头部写 v1.19.59-build137，
# 但下面「Package ... current versionCode 135 / versionName 1.19.57」
# 却停在两版之前——普通版本串校验抓不到，因为那行不带 vX-buildN 格式。
build_text = read('BUILD.md')
declared = re.search(
    r'current versionCode\s+(\d+)\s+/\s+versionName\s+([\d.]+)', build_text, re.I,
)
if declared:
    if declared.group(1) != str(code) or declared.group(2) != version:
        errors.append(
            f'BUILD.md 的 versionCode/versionName 行写的是 '
            f'{declared.group(1)}/{declared.group(2)}，应为 {code}/{version}'
        )
    else:
        print(f'BUILD.md 版本明示行: {code}/{version} ✓')
else:
    notes.append('BUILD.md 找不到 current versionCode/versionName 明示行（可考虑补上）')

# ---------- 6. README 中英两版的体积数字一致 ----------
# 同一份产物，中英文档却写 2.8/13.9 与 2.2/18.1——这类数字错误
# 用户会直接拿来对比，必须一致。
def sizes_of(path):
    t = read(path)
    # 英文：| Size | ~2.2 MB release / ~18.1 MB debug |
    m = re.search(r'([\d.]+)\s*MB\s+release\s*/\s*~?([\d.]+)\s*MB\s+debug', t, re.I)
    if m:
        return (m.group(1), m.group(2))
    # 中文：| 体积 | release 约 2.2 MB / debug 约 18.1 MB |
    m = re.search(r'release\s*约\s*([\d.]+)\s*MB\s*/\s*debug\s*约\s*([\d.]+)\s*MB', t)
    return (m.group(1), m.group(2)) if m else None

en_sizes = sizes_of('README.md')
zh_sizes = sizes_of('README_ZH.md')
if en_sizes and zh_sizes:
    if en_sizes != zh_sizes:
        errors.append(
            f'README 体积数字中英不一致：EN={en_sizes[0]}/{en_sizes[1]} MB，'
            f'ZH={zh_sizes[0]}/{zh_sizes[1]} MB'
        )
    elif _VERIFY_SIZES is None:
        # 没有真实产物时只能做到这一步 —— 但**必须把话说清楚**，
        # 否则读到 "✓" 的人会以为数字已经核实过。
        print(f'README 体积数字: {en_sizes[0]}/{en_sizes[1]} MB ✓（仅中英一致，未核对实际产物）')
    else:
        # ⭐ v1.20.4：与**真实 APK 字节数**比对。
        #
        # ## 为什么这一步必须存在
        #
        # 修复前只校验「两份手写文档写的同一个数」。两份都写错的概率很高
        #（同一次手改同步到两处），而校验器给绿灯 —— 那是"验证两个错误是否一致"。
        #
        # 实证：v1.19.106 之前 README 写 2.2/18.1 MB，实际 2.28/18.34，
        # 偏差约 10%，`check_version.py` 一直是绿的。
        #
        # ## 容差 0.15 MB
        #
        # 文档写的是"约 x.x MB"（一位小数），而字节数换算会有小数。
        # 0.15 足够吸收"四舍五入到一位小数"的误差（最大 0.05）
        # 加上 APK 每次构建的极小波动，又能抓住 10% 这种量级错误。
        real_release, real_debug = _VERIFY_SIZES
        tol_mb = 0.15
        for label, (doc_r, doc_d), real_r, real_d in (
            ('README', en_sizes, real_release, real_debug),
            ('README_ZH', zh_sizes, real_release, real_debug),
        ):
            doc_release = float(doc_r)
            doc_debug = float(doc_d)
            real_release_mb = real_r / (1024 * 1024)
            real_debug_mb = real_d / (1024 * 1024)

            if abs(doc_release - real_release_mb) > tol_mb:
                errors.append(
                    f'{label} 的 release 体积写的是 {doc_release} MB，'
                    f'实际 {real_release_mb:.2f} MB（差 {abs(doc_release - real_release_mb):.2f} MB）'
                )
            if abs(doc_debug - real_debug_mb) > tol_mb:
                errors.append(
                    f'{label} 的 debug 体积写的是 {doc_debug} MB，'
                    f'实际 {real_debug_mb:.2f} MB（差 {abs(doc_debug - real_debug_mb):.2f} MB）'
                )
        if not any('体积写的是' in e for e in errors):
            print(
                f'README 体积与实际产物一致: '
                f'{real_release_mb:.2f}/{real_debug_mb:.2f} MB ✓'
            )
else:
    notes.append('README 体积数字提取失败（EN 或 ZH 格式变化？）')

# ---------- 7. 技术栈一致性（v1.19.68 加入，v1.19.69 加固）----------
#
# 【为什么需要这一段】
# README 的技术栈表曾经落后实际配置整整一个大版本（AGP 8.6.1 vs 9.4.1），
# 新开发者按文档配环境会直接失败。人工核对在多次升级后必然失效。
#
# 【v1.19.69 修了什么】
# 上一版存在**静默通过**漏洞，实测确认：
#   - 删掉 README 的 AGP 表格行 → 脚本 EXIT=0（因为「找到才比对」）
#   - 改坏 root gradle 让 AGP 解析不到 → 脚本只打提示，EXIT=0
#   - JDK 取的是 JavaVersion.VERSION_21（编译目标），不是 CI 实际跑的 JDK
#   - BUILD.md 根本没纳入校验
# 校验器给出绿色但没真正校验，比没有校验器更危险——它制造虚假信心。
# 现在：解析失败、字段缺失、未匹配到，**全部失败**。

def _first(pattern, text):
    m = re.search(pattern, text or '')
    return m.group(1) if m else None

# --- 真实值（唯一权威来源：构建配置，不硬编码第二套）---
root_gradle = read('build.gradle.kts')
app_gradle = read('app/build.gradle.kts')
wrapper_props = read('gradle/wrapper/gradle-wrapper.properties')
workflow = read('.github/workflows/build.yml')

actual_agp = _first(r'id\(\s*"com\.android\.application"\s*\)\s*version\s*"([^"]+)"', root_gradle)
actual_kotlin = _first(r'id\(\s*"org\.jetbrains\.kotlin\.plugin\.compose"\s*\)\s*version\s*"([^"]+)"', root_gradle)
actual_gradle = _first(r'gradle-([\d.]+)-bin\.zip', wrapper_props)

_compile_major = _first(r'compileSdk\s*\{\s*version\s*=\s*release\((\d+)\)', app_gradle)
_compile_minor = _first(r'compileSdk\s*\{\s*version\s*=\s*release\(\d+\)\s*\{\s*minorApiLevel\s*=\s*(\d+)\s*\}', app_gradle)
if _compile_major:
    actual_compile = f'{_compile_major}.{_compile_minor}' if _compile_minor else _compile_major
else:
    actual_compile = _first(r'compileSdk\s*=\s*(\d+)', app_gradle)

actual_target = _first(r'targetSdk\s*=\s*(\d+)', app_gradle)
actual_bom = _first(r'compose-bom:([\d.]+)', app_gradle)

# JDK：任务书 F1 明确要求「必须核对 GitHub Actions 的 setup-java 配置，
# 不能仅用 Java 编译目标代替」。这两者语义不同：
#   - java-version: CI 实际安装的 JDK（开发者需要装的那个）
#   - JavaVersion.VERSION_21: 编译目标字节码版本
# README 里的 "JDK 21" 指的是前者。
actual_jdk = _first(r"java-version:[^0-9]*([0-9]+)", workflow)
actual_java_target = _first(r'JavaVersion\.VERSION_(\d+)', app_gradle)

actual = {
    'AGP': actual_agp,
    'Kotlin': actual_kotlin,
    'Gradle': actual_gradle,
    'compileSdk': actual_compile,
    'targetSdk': actual_target,
    'Compose BOM': actual_bom,
    'JDK': actual_jdk,
    'Java target': actual_java_target,
}
print('实际技术栈: ' + ', '.join(f'{k}={v}' for k, v in actual.items() if v))

# --- 关键修正：解析不到就是错误，不是提示 ---
_missing_parse = [k for k, v in actual.items() if v is None]
if _missing_parse:
    errors.append(
        '无法从构建配置解析这些技术栈字段：' + ', '.join(_missing_parse) +
        '（可能是配置写法变了，或字段被删除——无论哪种都必须修）'
    )

# --- Java target 与 CI 实际 JDK 应当一致（同为 21 时无需比较，不一致时提示风险）---
if actual_jdk and actual_java_target and actual_jdk != actual_java_target:
    notes.append(
        f'CI JDK ({actual_jdk}) 与编译目标 ({actual_java_target}) 不同，'
        f'这是允许的，但请确认这是有意为之'
    )


def _doc_text(name):
    t = read(name)
    if not t:
        errors.append(f'{name} 读不到（文件被删除或改名？）')
    return t


docs = {n: _doc_text(n) for n in ('README.md', 'README_ZH.md', 'BUILD.md')}


def check_tech(doc, label, actual_value, patterns):
    """在文档里找技术栈声明并与实际值比对。

    ⚠️ 关键：**未匹配到也算失败**。
    上一版这里是「找到才比对，找不到就 return」，正是静默通过的根源。
    """
    text = docs.get(doc) or ''
    if not text:
        return
    for pat in patterns:
        for m in re.finditer(pat, text):
            declared = m.group(1)
            if declared != actual_value:
                errors.append(f'{doc} 的 {label} 写的是 {declared}，实际 {actual_value}')
            else:
                print(f'{doc} {label}: {declared} ✓')
            return
    # 走完所有 pattern 都没匹配到
    errors.append(f'{doc} 里找不到 {label} 的声明（正则未命中）')


# README.md（英文表格）
check_tech('README.md', 'AGP', actual_agp, [r'Android Gradle Plugin\s*\|\s*([\d.]+)'])
check_tech('README.md', 'Kotlin', actual_kotlin, [r'Language\s*\|\s*Kotlin\s*([\d.]+)'])
check_tech('README.md', 'Gradle', actual_gradle, [r'\|\s*Gradle\s*\|\s*([\d.]+)'])
check_tech('README.md', 'Compose BOM', actual_bom, [r'Compose \(BOM ([\d.]+)\)'])
check_tech('README.md', 'JDK', actual_jdk, [r'\|\s*JDK\s*\|\s*(\d+)'])

# README_ZH.md（中文表格）
check_tech('README_ZH.md', 'AGP', actual_agp, [r'Android Gradle Plugin\s*\|\s*([\d.]+)'])
check_tech('README_ZH.md', 'Kotlin', actual_kotlin, [r'语言\s*\|\s*Kotlin\s*([\d.]+)'])
check_tech('README_ZH.md', 'Gradle', actual_gradle, [r'\|\s*Gradle\s*\|\s*([\d.]+)'])
check_tech('README_ZH.md', 'Compose BOM', actual_bom, [r'Compose（BOM ([\d.]+)）'])
check_tech('README_ZH.md', 'JDK', actual_jdk, [r'\|\s*JDK\s*\|\s*(\d+)'])

# BUILD.md（自然语言行，v1.19.69 新增纳入）
check_tech('BUILD.md', 'AGP', actual_agp, [r'AGP ([\d.]+)'])
check_tech('BUILD.md', 'Kotlin', actual_kotlin, [r'Kotlin ([\d.]+)'])
check_tech('BUILD.md', 'Gradle', actual_gradle, [r'Gradle ([\d.]+)'])
check_tech('BUILD.md', 'Compose BOM', actual_bom, [r'Compose BOM (\d+\.\d+\.\d+)'])

# compileSdk / targetSdk 成对：必须存在且一致
for doc in ('README.md', 'README_ZH.md'):
    text = docs.get(doc) or ''
    if not text or not actual_compile or not actual_target:
        continue
    m = re.search(r'compileSdk / targetSdk\s*\|\s*([\d.]+)\s*/\s*(\d+)', text)
    if not m:
        errors.append(f'{doc} 里找不到 compileSdk / targetSdk 声明')
        continue
    dc, dt = m.group(1), m.group(2)
    if dc != actual_compile or dt != actual_target:
        errors.append(
            f'{doc} 的 compileSdk/targetSdk 写的是 {dc}/{dt}，'
            f'实际 {actual_compile}/{actual_target}'
        )
    else:
        print(f'{doc} compileSdk/targetSdk: {dc}/{dt} ✓')

# ---------- 8. 版本号单调递增（v1.20.4 加入）----------
#
# 【为什么需要这一段】
# 版本号是**手改一行**：`versionCode = 184`。而 check_version.py 此前
# 只校验"三处一致"，**不校验是否比上次大**。
#
# 后果：重复 184 时脚本照样给绿灯，直到 GitHub 上出现
# "同 tag 挂多个不同 SHA 的 APK"——那时用户无法判断该装哪个。
#
# 历史实证：v1.19.69 / v1.19.68 / v1.19.67 / v1.19.57 都曾一版多个包。
#
# 【怎么比】
# 优先用 git：若 HEAD 与 HEAD~1 的 versionCode 都在，要求严格递增。
# 没有 git（如源码压缩包）时跳过并**明确提示**，不静默放行。

def _git_version_codes():
    """返回 (当前, 上一提交) 的 versionCode；拿不到返回 (None, None)。"""
    import subprocess
    try:
        cur = subprocess.run(
            ['git', 'show', 'HEAD:app/build.gradle.kts'],
            capture_output=True, text=True, timeout=10,
        )
        prev = subprocess.run(
            ['git', 'show', 'HEAD~1:app/build.gradle.kts'],
            capture_output=True, text=True, timeout=10,
        )
        if cur.returncode != 0 or prev.returncode != 0:
            return None, None
        c = _first(r'versionCode\s*=\s*(\d+)', cur.stdout)
        p = _first(r'versionCode\s*=\s*(\d+)', prev.stdout)
        return (int(c) if c else None, int(p) if p else None)
    except Exception:
        return None, None

_cur_vc, _prev_vc = _git_version_codes()
if _cur_vc is None or _prev_vc is None:
    notes.append('无法用 git 比较 versionCode（非 git 环境或首次提交），跳过单调性检查')
elif _cur_vc < _prev_vc:
    errors.append(
        f'versionCode 回退：{_prev_vc} → {_cur_vc}。'
        f'已发布的构建号不能重复使用（同 tag 会挂多个不同 SHA 的 APK）'
    )
elif _cur_vc == _prev_vc:
    # 允许「只改文档」的提交保持同号，但**必须**在 CHANGE 里说明；
    # 这里只提示不失败，真正的硬闸门在 Release 步骤（检查 tag 是否已存在）。
    notes.append(
        f'versionCode 未变（{_cur_vc}）。若本次提交含生产代码改动，'
        f'请确认 Release 步骤不会复用已有 tag'
    )
else:
    print(f'versionCode 单调递增: {_prev_vc} → {_cur_vc} ✓')

# ---------- 输出 ----------
print()
if notes:
    print('提示：')
    for n in notes:
        print(f'  - {n}')
if errors:
    print('校验失败：')
    for e in errors:
        print(f'  ✗ {e}')
    sys.exit(1)

print(f'✓ 版本一致性校验通过：v{version} · build{code}')