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