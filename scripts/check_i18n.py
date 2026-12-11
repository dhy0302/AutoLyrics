#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""审计「界面可见文案是否三语齐全」（简体 / English / 繁体中文）。

用途：切成英文或繁体后必须没有任何简体残留。人工肉眼检查 20 多个文件不可靠，
所以用脚本把「含中文的字符串字面量」全部找出来，逐条判断：

  - 已包在 tr("中文", "English") 里 → OK
  - 是注释 / KDoc → 跳过
  - 其余 → **报告为遗漏**（这些就是英文模式下会漏出中文的地方）

局限：脚本按行做文本分析，不做完整语法解析。所以它对
「跨行的 tr( 调用」采用「向上找 3 行内是否有 tr(」的启发式，
偶尔会有假阴性，但不会有假阳性（不会把已翻译的报成遗漏）。

用法：python3 scripts/check_i18n.py
退出码：0 = 无遗漏；1 = 有遗漏（列出来）
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, 'app', 'src', 'main', 'java')

# 这些文件里的中文是**数据**而不是界面文案，允许存在：
ALLOW_FILES = {
    'i18n/I18n.kt',            # tr() 本身的实现与示例
    'data/AppLanguage.kt',     # 语言名字面量（"简体中文" 就是要在英文界面显示的名字）
    'data/Model.kt',           # "通知兜底" 是内部来源标记，不是界面文案
    'data/PlayerTheme.kt',     # 构造参数是 labelZh/labelEn，getter 里才走 tr()
    'data/UiStyle.kt',         # 同上
    'lyric/parser/LyricParser.kt',   # 「纯音乐」是识别标记，不是界面文案
    'lyric/ArtistAliases.kt',  # 内置歌手别名表是数据，不是界面文案
    'util/TextMatch.kt',       # 正则里的中文是匹配用
    'util/ChineseConverter.kt',
    'ui/screen/OssLicenses.kt',      # OSS_LIBS 的 usage 是数据字段，usageEn 才是译文
    'App.kt',                  # @Deprecated 注解里的系统 API 名
}

CJK = re.compile(r'[\u4e00-\u9fff]')
# 只关心真正的字符串字面量（忽略注释）
LINE_COMMENT = re.compile(r'^\s*//')
BLOCK_DOC = re.compile(r'^\s*\*')          # KDoc 续行
STR_LIT = re.compile(r'"((?:[^"\\]|\\.)*)"')


def is_comment_line(line: str) -> bool:
    s = line.strip()
    return s.startswith('//') or s.startswith('*') or s.startswith('/*')


def main() -> int:
    missing = []
    checked = 0

    for dirpath, _, names in os.walk(SRC):
        for name in names:
            if not name.endswith('.kt'):
                continue
            path = os.path.join(dirpath, name)
            rel = os.path.relpath(path, SRC).replace('\\', '/')
            # 允许清单按「文件名结尾」匹配，避免写死包路径
            if any(rel.endswith(a) for a in ALLOW_FILES):
                continue

            lines = open(path, encoding='utf-8').read().split('\n')
            for i, line in enumerate(lines):
                if is_comment_line(line):
                    continue
                # 行内豁免：// I18N_DATA 表示这行的中文是数据/识别标记，
                # 不是界面文案（比整文件豁免精确，不会放过后来新增的漏译）
                if 'I18N_DATA' in line:
                    continue
                for m in STR_LIT.finditer(line):
                    lit = m.group(1)
                    if not CJK.search(lit):
                        continue
                    checked += 1
                    # 是否已被 tr( 包住：同一行往前找 tr(
                    prefix = line[:m.start()]
                    if 'tr(' in prefix:
                        continue
                    # 跨行 tr(：往上看 3 行
                    window = '\n'.join(lines[max(0, i - 3):i + 1])
                    win_prefix = window[:len(window) - len(line) + m.start()]
                    if 'tr(' in win_prefix:
                        continue
                    # 数据字段成对模式：同一 OssLib 条目里既有 usage= 也有 usageEn=，
                    # 渲染时由 displayUsage（内部调 tr）按语言选择，属于已翻译。
                    if 'usage =' in line:
                        ahead = '\n'.join(lines[i:i + 6])
                        if 'usageEn =' in ahead:
                            continue
                    # 枚举多语参数模式：titleZh=/summaryZh=/labelZh=/descZh=
                    # 以及 v1.19.63 新增的 titleZhTw=/summaryZhTw=。
                    # 只要附近 7 行内能同时找到对应的 *En=（英文）或本身就是
                    # *ZhTw（繁体数据），就说明这一条走 getter 按语言取，属已翻译。
                    enum_keys = ('titleZh', 'summaryZh', 'labelZh', 'descZh')
                    # 繁体参数本身就是译文，直接豁免
                    if any(f'{k}Tw =' in line or f'{k}_TW =' in line for k in enum_keys):
                        continue
                    handled = False
                    for k in enum_keys:
                        if f'{k} =' in line:
                            ahead = '\n'.join(lines[i:i + 7])
                            # 有英文（*En=）或繁体（*ZhTw=）任一即算已翻译
                            if f'{k[:-2]}En =' in ahead or f'{k}Tw =' in ahead:
                                handled = True
                            break
                    if handled:
                        continue
                    missing.append((rel, i + 1, lit[:70]))

    # ---------- 三语完整性（v1.19.62）----------
    # 每个 tr("简", "En") 都必须有第三参数 "繁体"。
    # 没有第三参数 ⇒ 繁体模式下会显示简体，属于发版缺陷。
    #
    # 例外：tr(zh, null) 表示「不翻译」（纯技术标识/URL），
    # 以及 ALLOW_FILES 里的实现文件（tr() 自身签名）。
    no_tw = []
    STR = r'"((?:[^"\\]|\\.)*)"'
    for dirpath, _, names in os.walk(SRC):
        for name in names:
            if not name.endswith('.kt'):
                continue
            path = os.path.join(dirpath, name)
            rel = os.path.relpath(path, SRC).replace('\\', '/')
            if any(rel.endswith(a) for a in ALLOW_FILES):
                continue
            src = open(path, encoding='utf-8').read()
            for m in re.finditer(r'tr\(\s*' + STR + r'\s*,\s*(' + STR + r'|null)', src):
                zh = m.group(1)
                if not CJK.search(zh):
                    continue
                # 第二个参数之后必须紧跟 , "繁体"
                tail = src[m.end():m.end()+200]
                # 跳过空白后应该是 , "..." 或 ,null(允许)
                if not re.match(r'\s*,\s*"', tail):
                    # tr(zh, en).format(...) 也算缺失（第三参数应在 format 前）
                    no_tw.append((rel, src[:m.start()].count('\n') + 1, zh[:40]))
                    continue
                # 注意：很多词繁简同形（背景/文字/逐字/容量不限），
                # 第三参数与简体相同是合法的，不算遗漏。
                # 真正要拦的是「根本没有第三参数」（上面已处理）。

    print(f'含中文的字符串字面量：{checked} 处')
    if no_tw:
        print(f'\n缺少繁体译文（三语不齐）：{len(no_tw)} 处')
        for rel, ln, zh in no_tw[:40]:
            print(f'  {rel}:{ln}  "{zh}"')
        if len(no_tw) > 40:
            print(f'  ... 还有 {len(no_tw)-40} 处')
        missing.extend([(rel, ln, '缺繁体: ' + zh) for rel, ln, zh in no_tw])
    if missing:
        print(f'\n未接入 tr() 的（英文模式下会漏出中文）：{len(missing)} 处')
        for rel, ln, lit in missing:
            print(f'  {rel}:{ln}  "{lit}"')
        return 1

    print('✓ 全部已接入 tr()')
    return 0


if __name__ == '__main__':
    sys.exit(main())