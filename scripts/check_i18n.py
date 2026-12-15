#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""审计「界面可见文案是否三语齐全」（简体 / English / 繁体中文）。

用途：切成英文或繁体后必须没有任何简体残留。人工肉眼检查 20 多个文件不可靠，
所以用脚本把「含中文的字符串字面量」全部找出来，逐条判断：

  - 已包在 tr("中文", "English") 里 → OK
  - 是注释 / KDoc → 跳过
  - 其余 → **报告为遗漏**（这些就是英文模式下会漏出中文的地方）

三语完整性有两道检查（v1.21.0 加固）：
  1. 字面量参数：正则检查 tr("简", "En", "繁") 是否有第三参数。
  2. 变量参数：字符级扫描数 tr() 的实参个数，检查 tr(zh, en, zhTw)。
     这是第 1 道的盲区 —— 正则要求参数是 "..." 字面量，
     而项目里大量 getter 用的是 tr(labelZh, labelEn) 这种变量调用。
     v1.19.146 之前有 7 处这类缺口，繁体模式静默回退简体，
     旧脚本一路报"全部已接入 tr()"。

局限：脚本按行做文本分析（第一道），不做完整语法解析。第二道用字符级
扫描处理括号/字符串/注释，但不支持字符串模板里嵌套 tr() 这种极端形态
（项目里没有）。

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


# ============================================================================
# v1.21.0：变量参数的 tr() 三语检查
# ============================================================================
#
# ## 为什么需要这一节（真实发版缺陷）
#
# 上面的正则检查只匹配**字面量**：
#     tr("中文", "English")            ← 能匹配
# 但项目里还有大量**变量**调用：
#     tr(labelZh, labelEn)             ← 匹配不到
#     tr(usage, usageEn)               ← 匹配不到
#
# 于是 v1.19.146 之前，7 个 getter 只给了两个参数，
# 繁体模式下静默回退简体，而检查脚本一路报"全部已接入 tr()"。
#
# 这一节专门补上这个盲区：**数 tr() 的实参个数**，而不看参数是字面量还是变量。
#
# ## 为什么不直接用正则数逗号
#
# 实参里可能有：字符串内的逗号、嵌套括号、raw string、注释、字符字面量。
# 例如 tr("a,b", format(x, y), "繁") —— 简单 `split(',')` 会数错。
# 所以这里做一个字符级扫描器，只把**顶层**逗号当参数分隔。
#
# ## 已知边界（诚实标注）
#
# - 扫描器处理 Kotlin 的行注释、可嵌套块注释、普通字符串、raw string、字符字面量。
# - 不处理：
#   · 字符串模板 `${...}` 里的 tr() 调用 —— 会当成字符串内容跳过。
#     真要写 `tr("${tr(...)}")` 是目前项目里没有的形态。
#   · 被反引号包裹的标识符（Kotlin 允许 `` `tr`() ``）—— 项目里没有。


def _skip_block_comment(src: str, i: int) -> int:
    """跳过从 `/*` 开始的块注释；Kotlin 块注释可嵌套。"""
    depth = 1
    i += 2
    n = len(src)
    while i < n and depth > 0:
        if src.startswith('/*', i):
            depth += 1
            i += 2
        elif src.startswith('*/', i):
            depth -= 1
            i += 2
        else:
            i += 1
    return i


def _skip_string(src: str, i: int) -> int:
    """跳过从 `"` 开始的普通字符串（含转义）。"""
    i += 1
    n = len(src)
    while i < n:
        c = src[i]
        if c == '\\':
            i += 2          # 跳过转义字符（含 \" \\ \n 等）
        elif c == '"':
            return i + 1
        else:
            i += 1
    return n


def _skip_raw_string(src: str, i: int) -> int:
    """跳过从 `\"\"\"` 开始的 raw string。"""
    j = src.find('"""', i + 3)
    return len(src) if j < 0 else j + 3


def _skip_char(src: str, i: int) -> int:
    """跳过从 `'` 开始的字符字面量（含转义）。"""
    i += 1
    n = len(src)
    while i < n:
        c = src[i]
        if c == '\\':
            i += 2
        elif c == "'":
            return i + 1
        else:
            i += 1
    return n


def _parse_call_args(src: str, i: int) -> tuple[list[str], int]:
    """
    从 `(` 之后开始解析实参，返回 (顶层实参列表, 右括号之后的位置)。

    只把 depth==1 的逗号当分隔符 —— 嵌套调用、字符串内逗号都不算。
    """
    args: list[str] = []
    buf: list[str] = []
    depth = 1
    n = len(src)
    while i < n and depth > 0:
        # 行注释：整段并入 buf（但不影响 depth）
        if src.startswith('//', i):
            j = src.find('\n', i)
            j = n if j < 0 else j
            buf.append(src[i:j])
            i = j
            continue
        # 块注释：可嵌套
        if src.startswith('/*', i):
            j = _skip_block_comment(src, i)
            buf.append(src[i:j])
            i = j
            continue
        # 三种字符串 / 字符字面量：整段并入 buf，内部字符不参与括号计数
        if src.startswith('"""', i):
            j = _skip_raw_string(src, i)
            buf.append(src[i:j])
            i = j
            continue
        if src[i] == '"':
            j = _skip_string(src, i)
            buf.append(src[i:j])
            i = j
            continue
        if src[i] == "'":
            j = _skip_char(src, i)
            buf.append(src[i:j])
            i = j
            continue

        c = src[i]
        if c in '([{':
            depth += 1
            buf.append(c)
        elif c in ')]}':
            depth -= 1
            if depth == 0:
                args.append(''.join(buf).strip())
                return args, i + 1
            buf.append(c)
        elif c == ',' and depth == 1:
            args.append(''.join(buf).strip())
            buf = []
        else:
            buf.append(c)
        i += 1
    return args, i


def _is_ident_char(c: str) -> bool:
    return c.isalnum() or c == '_'


def _find_tr_calls(src: str):
    """
    找出源码里所有 `tr(` 调用，返回 (实参列表, 调用起始偏移) 列表。

    扫描时跳过注释与各类字符串字面量 —— 注释里的 `tr(` 不算调用，
    字符串里的 `tr(` 也不算（除非是模板，见上面的"已知边界"）。
    """
    out = []
    i = 0
    n = len(src)
    while i < n:
        if src.startswith('//', i):
            j = src.find('\n', i)
            i = n if j < 0 else j + 1
            continue
        if src.startswith('/*', i):
            i = _skip_block_comment(src, i)
            continue
        if src.startswith('"""', i):
            i = _skip_raw_string(src, i)
            continue
        if src[i] == '"':
            i = _skip_string(src, i)
            continue
        if src[i] == "'":
            i = _skip_char(src, i)
            continue
        if src.startswith('tr(', i) and (i == 0 or not _is_ident_char(src[i - 1])):
            args, end = _parse_call_args(src, i + 3)
            out.append((args, i))
            i = max(end, i + 3)
            continue
        i += 1
    return out


def check_variable_tr_args(src: str, rel: str):
    """
    用字符级扫描检查**所有** tr() 调用是否给足三语（数实参个数）。

    ## 为什么不能只查"变量首参"（v1.21.0 自测抓到的坑）
    最初设想"正则管字面量、本函数只管变量首参"，分工不重复。
    但自测用例 `tr("a,b", f(x))` 暴露了第三种形态：
      - 首参是字面量 → 本函数跳过
      - 第二参是**变量调用** → 正则的 `("..."|null)` 匹配不到
      - 结果两边都不管，一处真缺口静默溜过。

    结论：**按"参数形态"分工不可靠**，只有"数实参个数"是完备的。
    所以本函数检查所有 tr()；与正则结果去重后合并报告。

    ## 判据
    - `tr(zh, null)`：显式"不翻译"，允许 2 参（技术标识/URL）
    - `len(args) >= 3`：三语齐全（含 vararg 重载）
    - 其余（1 参 / 2 参且非 null）：缺第三语 → 报告

    返回 [(文件, 行号, 第一参数文本), ...]
    """
    bad = []
    for args, pos in _find_tr_calls(src):
        if not args or not args[0]:
            continue
        first = args[0]
        # tr(zh, null) 表示"不翻译"（纯技术标识），允许两个参数
        if len(args) == 2 and args[1] == 'null':
            continue
        # tr(zh, en, zhTw) 或带 vararg 的 tr(zh, en, zhTw, args...) → 三语齐全
        if len(args) >= 3:
            continue
        line = src[:pos].count('\n') + 1
        bad.append((rel, line, first[:50]))
    return bad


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

    # ---------- 变量参数的 tr() 三语完整性（v1.21.0）----------
    #
    # 上面的正则只匹配字面量参数，漏掉了 `tr(labelZh, labelEn)` 这种
    # 变量调用 —— v1.19.146 之前那 7 处缺口就是这么溜过去的。
    # 这里补齐：扫描所有 tr() 调用，数实参个数。
    #
    # ⚠️ 这里**不看 ALLOW_FILES**（与第一道检查的关键区别）。
    #
    # ALLOW_FILES 的本意是"这些文件里的中文是**数据字段**"（如 labelZh="标准"），
    # 所以第一道"中文字面量"检查跳过它们。但同一批文件里的 **getter 也调用 tr()**：
    #     val label get() = tr(labelZh, labelEn)     ← 缺第三语就是这里
    #
    # 7 处历史缺口恰好全在 Model.kt / PlayerTheme.kt / UiStyle.kt / OssLicenses.kt
    # 这几个豁免文件里 —— 一并跳过等于检查了个寂寞。
    #
    # 所以第二道只豁免 tr() 的**实现文件**本身（I18n.kt），
    # 其余文件一律检查 tr() 的实参个数，不管它有没有数据字段。
    var_bad = []
    for dirpath, _, names in os.walk(SRC):
        for name in names:
            if not name.endswith('.kt'):
                continue
            path = os.path.join(dirpath, name)
            rel = os.path.relpath(path, SRC).replace('\\', '/')
            # 只跳过 tr() 的实现文件 —— 它自己定义了 tr(zh, en=null, zhTw=null) 签名
            if rel.endswith('i18n/I18n.kt'):
                continue
            src = open(path, encoding='utf-8').read()
            var_bad.extend(check_variable_tr_args(src, rel))

    # 两道检查可能报同一处（字面量缺参：正则+扫描器都命中）。
    # 按 (文件, 行号) 去重，避免同一处报告两次。
    seen_tw = set()
    all_no_tw = []
    for rel, ln, first in var_bad:
        key = (rel, ln)
        if key not in seen_tw:
            seen_tw.add(key)
            all_no_tw.append((rel, ln, first, '参数:' + first[:30]))
    for rel, ln, zh in no_tw:
        key = (rel, ln)
        if key not in seen_tw:
            seen_tw.add(key)
            all_no_tw.append((rel, ln, zh, zh[:30]))

    print(f'含中文的字符串字面量：{checked} 处')
    if all_no_tw:
        print(f'\ntr() 缺第三语（繁体回退简体）：{len(all_no_tw)} 处')
        for rel, ln, _first, label in all_no_tw[:40]:
            print(f'  {rel}:{ln}  {label}')
        if len(all_no_tw) > 40:
            print(f'  ... 还有 {len(all_no_tw)-40} 处')
        missing.extend([(rel, ln, '缺繁体: ' + label) for rel, ln, _f, label in all_no_tw])
    if missing:
        print(f'\n未接入 tr() 的（英文模式下会漏出中文）：{len(missing)} 处')
        for rel, ln, lit in missing:
            print(f'  {rel}:{ln}  "{lit}"')
        return 1

    print('✓ 全部已接入 tr()')
    return 0


if __name__ == '__main__':
    sys.exit(main())