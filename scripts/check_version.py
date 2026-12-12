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
for rel in ('README.md', 'README_ZH.md', 'BUILD.md'):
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
    else:
        print(f'README 体积数字: {en_sizes[0]}/{en_sizes[1]} MB ✓')
else:
    notes.append('README 体积数字提取失败（EN 或 ZH 格式变化？）')

# ---------- 7. 技术栈一致性（v1.19.68 工程整改 P1-2）----------
#
# 【为什么需要这一段】
# README 的技术栈表曾经落后实际配置整整一个大版本（AGP 8.6.1 vs 9.4.1、
# Gradle 8.7 vs 9.6.0、compileSdk 34 vs 37.1），新开发者按文档配环境会直接失败。
# 人工核对在多次升级后必然失效，所以把这件事交给脚本。
#
# 【必须从配置读，不能硬编码第二套版本号】
# 若脚本里写死 "9.4.1"，那么升级 AGP 时脚本仍会用旧值通过校验——
# 等于把过时信息固化进校验器。这里一律从 build 文件解析真实值。

def _first(pattern, text):
    m = re.search(pattern, text or '')
    return m.group(1) if m else None

# --- 真实值（唯一权威来源）---
root_gradle = read('build.gradle.kts')
app_gradle = read('app/build.gradle.kts')
wrapper_props = read('gradle/wrapper/gradle-wrapper.properties')

actual_agp = _first(r'id\(\s*"com\.android\.application"\s*\)\s*version\s*"([^"]+)"', root_gradle)
actual_kotlin = _first(r'id\(\s*"org\.jetbrains\.kotlin\.plugin\.compose"\s*\)\s*version\s*"([^"]+)"', root_gradle)
actual_gradle = _first(r'gradle-([\d.]+)-bin\.zip', wrapper_props)
# compileSdk 有两种写法：新式 release(37){minorApiLevel=1} 与旧式 37
_compile_major = _first(r'compileSdk\s*\{\s*version\s*=\s*release\((\d+)\)', app_gradle)
_compile_minor = _first(r'compileSdk\s*\{\s*version\s*=\s*release\(\d+\)\s*\{\s*minorApiLevel\s*=\s*(\d+)\s*\}', app_gradle)
if _compile_major:
    actual_compile = f'{_compile_major}.{_compile_minor}' if _compile_minor else _compile_major
else:
    actual_compile = _first(r'compileSdk\s*=\s*(\d+)', app_gradle)
actual_target = _first(r'targetSdk\s*=\s*(\d+)', app_gradle)
actual_jdk = _first(r'JavaVersion\.VERSION_(\d+)', app_gradle)
actual_bom = _first(r'compose-bom:([\d.]+)', app_gradle)

actual = {
    'AGP': actual_agp,
    'Kotlin': actual_kotlin,
    'Gradle': actual_gradle,
    'compileSdk': actual_compile,
    'targetSdk': actual_target,
    'JDK': actual_jdk,
    'Compose BOM': actual_bom,
}
print('实际技术栈: ' + ', '.join(f'{k}={v}' for k, v in actual.items() if v))

if any(v is None for v in actual.values()):
    notes.append('部分技术栈版本未能从构建配置解析（配置写法可能变了）')

# --- 文档声明值 ---
readme = read('README.md')
readme_zh = read('README_ZH.md')


def check_declared(doc_name, text, label, actual_value, patterns):
    """在文档里找某个技术栈名对应的版本，与实际值比对。"""
    if not actual_value or not text:
        return
    for pat in patterns:
        for m in re.finditer(pat, text):
            declared = m.group(1)
            if declared != actual_value:
                errors.append(
                    f'{doc_name} 的 {label} 写的是 {declared}，实际 {actual_value}'
                )
            else:
                print(f'{doc_name} {label}: {declared} ✓')
            return  # 只看第一处匹配


# README.md（英文）
check_declared('README.md', readme, 'AGP', actual_agp,
               [r'Android Gradle Plugin\s*\|\s*([\d.]+)'])
check_declared('README.md', readme, 'Kotlin', actual_kotlin,
               [r'Language\s*\|\s*Kotlin\s*([\d.]+)'])
check_declared('README.md', readme, 'Gradle', actual_gradle,
               [r'Gradle\s*\|\s*([\d.]+)'])
check_declared('README.md', readme, 'Compose BOM', actual_bom,
               [r'Compose \(BOM ([\d.]+)\)'])
check_declared('README.md', readme, 'JDK', actual_jdk,
               [r'\|\s*JDK\s*\|\s*(\d+)'])

# README_ZH.md（中文）
check_declared('README_ZH.md', readme_zh, 'AGP', actual_agp,
               [r'Android Gradle Plugin\s*\|\s*([\d.]+)'])
check_declared('README_ZH.md', readme_zh, 'Kotlin', actual_kotlin,
               [r'语言\s*\|\s*Kotlin\s*([\d.]+)'])
check_declared('README_ZH.md', readme_zh, 'Gradle', actual_gradle,
               [r'Gradle\s*\|\s*([\d.]+)'])
check_declared('README_ZH.md', readme_zh, 'Compose BOM', actual_bom,
               [r'Compose（BOM ([\d.]+)）'])
check_declared('README_ZH.md', readme_zh, 'JDK', actual_jdk,
               [r'\|\s*JDK\s*\|\s*(\d+)'])

# compileSdk / targetSdk 是成对出现的 "37.1 / 35" 形式
for doc, text in (('README.md', readme), ('README_ZH.md', readme_zh)):
    if not text or not actual_compile or not actual_target:
        continue
    m = re.search(r'compileSdk / targetSdk\s*\|\s*([\d.]+)\s*/\s*(\d+)', text)
    if m:
        dc, dt = m.group(1), m.group(2)
        if dc != actual_compile or dt != actual_target:
            errors.append(
                f'{doc} 的 compileSdk/targetSdk 写的是 {dc}/{dt}，'
                f'实际 {actual_compile}/{actual_target}'
            )
        else:
            print(f'{doc} compileSdk/targetSdk: {dc}/{dt} ✓')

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