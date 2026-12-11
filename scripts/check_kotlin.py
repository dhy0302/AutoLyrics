"""Kotlin 静态自查：括号配平 + 局部函数前置引用 + import 使用核对。

用途：改完 Kotlin 后、构建前跑一遍，拦截「看起来完全合理但编译不过」的错误。
对应 skill: kotlin-compose-local-func-order
"""
import re
import sys
from pathlib import Path

SRC = Path(r"D:/WorkBuddy/Auto Lyrics/AutoLyrics/app/src/main/java")

# strip_comments_and_strings 在一次剥离中发现的「结构性」问题。
# 之所以要单独收集：块注释未闭合时，剥离结果会短得离谱，
# 后续所有基于 code 的检查（未使用 import、括号配平）都会给出
# 完全无关的假结论 —— 必须先把这个真因说出来，否则会被当成脚本 bug。
STRIP_WARNINGS: list[str] = []


def strip_comments_and_strings(src: str) -> str:
    """去掉注释与字符串字面量，避免它们干扰括号计数与符号提取。

    顺带把 CRLF 归一成 LF：Windows 上 `read_text` 不做换行转换，
    残留的 \r 会让「行首缩进」类正则（`^[ \t]{8}fun`）匹配失败。
    """
    src = src.replace("\r\n", "\n")
    STRIP_WARNINGS.clear()
    out = []
    i, n = 0, len(src)
    while i < n:
        c = src[i]
        nxt = src[i + 1] if i + 1 < n else ""
        if c == "/" and nxt == "/":
            while i < n and src[i] != "\n":
                i += 1
        elif c == "/" and nxt == "*":
            start = i
            i += 2
            depth = 1
            nested_at = []
            while i < n and depth:
                if src[i] == "/" and i + 1 < n and src[i + 1] == "*":
                    depth += 1
                    nested_at.append(i)
                    i += 2
                elif src[i] == "*" and i + 1 < n and src[i + 1] == "/":
                    depth -= 1
                    i += 2
                else:
                    i += 1
            if depth:
                # Kotlin 的块注释可嵌套，所以注释正文里出现「/」+「*」
                # 会被词法器当成下一层注释的开始。真实踩过：KDoc 里写
                # 目录树时让 `/lib/` 紧跟星号通配，嵌套层数从此收不回来，
                # 整份文件后半段都成了未闭合注释 —— 编译器会直接报错，
                # 而本脚本此前只表现为「所有 import 都未被使用」。
                bad = nested_at[-1] if nested_at else start
                line_no = src.count("\n", 0, bad) + 1
                STRIP_WARNINGS.append(
                    f"块注释未闭合（第 {line_no} 行有一处「斜杠+星号」被当成嵌套注释开始，"
                    f"其后的代码全被当注释吃掉）"
                )
        elif c == '"':
            # 可能是 """ 多行字符串
            if src[i:i + 3] == '"""':
                i += 3
                while i < n and src[i:i + 3] != '"""':
                    # 多行字符串里的 ${...} 同样是可执行代码
                    if src[i] == "$" and src[i + 1:i + 2] == "{":
                        i = _skip_template_expr(src, i, out)
                        continue
                    i += 1
                i += 3
            else:
                i += 1
                while i < n and src[i] != '"':
                    if src[i] == "\\":
                        i += 1
                        i += 1
                        continue
                    # v1.14.1：字符串模板的 ${...} 内是**真实代码**，
                    # 必须保留 —— 否则 "x ${Foo.bar}" 里的 Foo 会被一起剥掉，
                    # 紧接着 check_imports 就把它误报成「未使用的 import」。
                    # （OverlayContent.kt第 236 行的
                    #   "$kind · ${LyricRepository.sourceName(id)}"
                    #  就是这么被误报的。）
                    if src[i] == "$" and src[i + 1:i + 2] == "{":
                        i = _skip_template_expr(src, i, out)
                        continue
                    i += 1
                i += 1
        elif c == "'":
            i += 1
            while i < n and src[i] != "'":
                if src[i] == "\\":
                    i += 1
                i += 1
            i += 1
        else:
            out.append(c)
            i += 1
    return "".join(out)


def _skip_template_expr(src: str, i: int, out: list) -> int:
    """跳过字符串模板里的 ${...}，但把其中的**代码原样写进 out**。

    i 指向那个 `$`。返回 `${` 之后第一个未配对 `}` 的下一位。

    为什么要保留：模板插值里可以出现任意表达式，
    `LyricRepository.sourceName(id)` 这种调用是真实的数据依赖。
    若连它一起剥掉，未使用 import 检查就会误报 ——
    这个 bug 真实发生过：误报 `LyricRepository 未使用的 import`，
    而它在同一行的字符串模板里被调用了 1 次。
    """
    n = len(src)
    depth = 0
    # 先吃掉 `${`
    i += 2
    expr_start = i
    while i < n:
        ch = src[i]
        if ch == "\\":
            # 转义：原样搬两个字符（模板内不能有裸反斜杠，但要保持长度一致）
            out.append(src[i:i + 2])
            i += 2
            continue
        if ch == "{":
            depth += 1
        elif ch == "}":
            if depth == 0:
                out.append(src[expr_start:i])
                return i + 1
            depth -= 1
        elif ch == '"':
            # 模板内可以再嵌字符串（"${foo("x")}"），递归借用同一条规则：
            # 嵌的字符串内容不算代码，但它内部的 ${} 仍然算。
            out.append(ch)
            i += 1
            while i < n and src[i] != '"':
                if src[i] == "\\":
                    out.append(src[i:i + 2])
                    i += 2
                    continue
                if src[i] == "$" and src[i + 1:i + 2] == "{":
                    i = _skip_template_expr(src, i, out)
                    continue
                i += 1
            out.append('"')
            i += 1
            continue
        out.append(ch)
        i += 1
    # 没找到配对的 }（源码本身有问题），把剩下的都吃掉
    return i


def check_braces(path: Path, code: str) -> list[str]:
    errs = []
    stack = []
    pairs = {")": "(", "]": "[", "}": "{"}
    line = 1
    for ch in code:
        if ch == "\n":
            line += 1
        elif ch in "([{":
            stack.append((ch, line))
        elif ch in ")]}":
            if not stack:
                errs.append(f"{path.name}:{line} 多余的 {ch}")
            else:
                top, tl = stack.pop()
                if top != pairs[ch]:
                    errs.append(f"{path.name}:{line} {ch} 与第 {tl} 行的 {top} 不匹配")
    for top, tl in stack:
        errs.append(f"{path.name}:{tl} {top} 未闭合")
    return errs


def check_local_funcs(path: Path, raw: str) -> list[str]:
    """检查 @Composable 函数体内的局部 fun 是否前置引用了彼此。

    关键：Kotlin 的**成员函数可以**前置引用彼此，只有**局部函数**（函数体内
    定义的 fun）不行。所以必须先剔除 @Composable / 普通函数的成员定义，
    否则会把 SettingsStore.updateNow() 调用 flush() 这类合法写法误报。
    """
    errs = []
    code = strip_comments_and_strings(raw)

    # 找出所有 @Composable 函数体范围 —— 只有这些函数体内部才可能有局部函数
    comp_ranges = []
    for m in re.finditer(r"@Composable\b", code):
        fn = re.compile(r"\bfun\s+(\w+)\s*\(").search(code, m.end())
        if not fn:
            continue
        brace = code.find("{", fn.end())
        if brace == -1:
            continue
        depth, cut = 0, len(code)
        for i in range(brace, len(code)):
            if code[i] == "{":
                depth += 1
            elif code[i] == "}":
                depth -= 1
                if depth == 0:
                    cut = i
                    break
        comp_ranges.append((brace, cut))

    # 只在 @Composable 体内找缩进更深的局部 fun。
    # 局部 fun 的缩进是**相对函数体**的：函数体首行缩进 4，局部 fun 再缩进 4 = 8；
    # 但形如 `fun used() = x + 1` 的单行表达式体常常直接写在 4 空格处，
    # 所以下限取 4（顶层成员函数在 4 以内，用 comp_ranges 过滤已能排除）。
    local_defs = []
    for m in re.finditer(r"^[ \t]{4,}fun\s+(\w+)\s*\(", code, re.M):
        for cs, ce in comp_ranges:
            if cs < m.start() < ce:
                local_defs.append((m.start(), m.group(1), cs, ce))
                break
    if len(local_defs) < 2:
        return errs

    for idx in range(len(local_defs) - 1):
        start, name_a = local_defs[idx][0], local_defs[idx][1]
        end, name_b = local_defs[idx + 1][0], local_defs[idx + 1][1]
        body = code[start:end]
        # 局部函数有两种写法：
        #   1. `fun f() = expr`      单行表达式体，**没有花括号**（Kotlin 常见简写）
        #   2. `fun f() { ... }`     常规块体
        # 早期版本只认第2 种，导致 `fun caller() = used() + helper()`
        # 这种前置引用完全检不出来 —— 而它恰恰是最容易写错、编译必报错的那种。
        m_a = re.search(rf"fun\s+{re.escape(name_a)}\s*\([^)]*\)\s*(=|\{{)", body)
        if not m_a:
            continue
        if m_a.group(1) == "{":
            brace_start = m_a.end() - 1
            depth, cut = 0, len(body)
            for i in range(brace_start, len(body)):
                if body[i] == "{":
                    depth += 1
                elif body[i] == "}":
                    depth -= 1
                    if depth == 0:
                        cut = i
                        break
            fn_body = body[brace_start:cut]
        else:
            # 单行表达式体：取到本行结束
            nl = body.find("\n", m_a.end())
            fn_body = body[m_a.end(): nl if nl != -1 else len(body)]
        if re.search(rf"\b{re.escape(name_b)}\s*\(", fn_body):
            ln = raw[:start].count("\n") + 1
            errs.append(f"{path.name}:{ln} 局部函数 {name_a}() 调用了声明在后面的 {name_b}()")
    return errs


def check_imports(path: Path, raw: str) -> list[str]:
    errs = []
    code = strip_comments_and_strings(raw)
    # 正文起点：最后一个 import 之后（没有 import 时从文件开头）
    # 不能用 "package 之后" —— 测试样例可能没有 package 声明，
    # 那样 body 会把 import 行本身算进去，导致「未使用 import」永远检不出来。
    last_import_end = 0
    for m in re.finditer(r"^import\s+[\w.]+(?:\s+as\s+\w+)?\s*$", code, re.M):
        last_import_end = m.end()
    body = code[last_import_end:]
    # 运算符/委托的隐式依赖：正文里不会出现符号本身，但缺了会编译不过。
    # getValue/setValue 用于 `by` 委托，invoke 用于 `by remember {}`。
    IMPLICIT = {"getValue", "setValue", "provideDelegate"}
    for m in re.finditer(r"^import\s+([\w.]+)(?:\s+as\s+(\w+))?\s*$", code, re.M):
        full, alias = m.group(1), m.group(2)
        sym = alias or full.rsplit(".", 1)[-1]
        if sym == "*" or sym in IMPLICIT:
            continue
        if not re.search(rf"\b{re.escape(sym)}\b", body):
            errs.append(f"{path.name} 未使用的 import: {full}")
    return errs


def check_bad_literals(path: Path, raw: str) -> list[str]:
    """扫几类「看起来没问题但编译必炸」的字面量错误。

    第一版自查脚本漏了空字符字面量，CI 报
    `Empty character literal` 才 discovers —— 因为
    `append(' ')` 里的空格在 Edit 往返中丢失，变成了 `append('')`
    （两个引号紧挨着）。这类错误肉眼极难发现，所以要机器兜。
    """
    errs = []
    code = strip_comments_and_strings_keep_literals(raw)
    for i, line in enumerate(code.split("\n"), 1):
        # 排除 '\'' 与 '\\' 这类**带转义反斜杠**的合法字面量
        if "''" in line and "\\" not in line:
            errs.append(f"{path.name}:{i} 空字符字面量 ''（编译报 Empty character literal）：{line.strip()[:80]}")
    return errs


def strip_comments_and_strings_keep_literals(src: str) -> str:
    """只去注释，保留字符串与字符字面量。"""
    src = src.replace("\r\n", "\n")
    out = []
    i, n = 0, len(src)
    while i < n:
        c = src[i]
        nxt = src[i + 1] if i + 1 < n else ""
        if c == "/" and nxt == "/":
            while i < n and src[i] != "\n":
                i += 1
        elif c == "/" and nxt == "*":
            i += 2
            depth = 1
            while i < n and depth:
                if src[i] == "/" and i + 1 < n and src[i + 1] == "*":
                    depth += 1
                    i += 2
                elif src[i] == "*" and i + 1 < n and src[i + 1] == "/":
                    depth -= 1
                    i += 2
                else:
                    i += 1
        else:
            out.append(c)
            i += 1
    return "".join(out)


def check_map_destructuring(path: Path, raw: str) -> list[str]:
    """只拦 `forEachIndexed { i, (k, v) -> }` 这类对 Map.Entry 的解构。

    v1.15.0 踩过：`SettingCard { builtIn.forEachIndexed { i, (name, aliases) -> } }`
    编译报了一串看起来毫不相关的错：
      - Unresolved reference 'forEachIndexed'
      - Cannot infer type for this parameter
      - Function 'component1()' is ambiguous for this expression
      - '@Composable invocations can only happen from the context of a @Composable function'

    之所以报得莫名其妙：Map.Entry 的 `component1()/component2()` 是**扩展**，
    对 `Map.Entry<K,V>` 有多个候选（Map.Entry、Map.Entry<*, *>、
    以及 Comparable 链上的 compareTo），Kotlin 在这个 lambda 里推不出来，
    于是一路报到了调用点自身。**真正的原因只是一处解构写法。**

    ## 为什么只限forEachIndexed / mapIndexed（第一版误报 11 处）

    `map.forEach { (k, v) -> }` 和 `map.forEach { k, v -> }` 是**完全合法**的 ——
    Kotlin 为 Map 专门提供了 `forEach(action: (K, V) -> Unit)` 重载，
    参数直接按位置传，**根本走不到解构**。

    只有 `forEachIndexed` / `mapIndexed` 会出事：Map 没有对应的
    `(index, element)` 重载，Kotlin 只能退回 `Iterable<T>.forEachIndexed`，
    于是 element 被当成 `Map.Entry` 送进解构 → 撞上上面那堆候选。

    限定这两个函数名后，全项目 0 误报（第一版不限时报了 11 处假警）。
    """
    errs = []
    code = strip_comments_and_strings(raw)
    # 只匹配「第二个参数位是解构」的形式：Map 没有带 index 的重载，才会走 Iterable。
    pat = re.compile(
        r"\.(?:forEachIndexed|mapIndexed|mapIndexedNotNull)\s*\{\s*\w+\s*,\s*\(([^)]*)\)\s*->"
    )
    for m in re.finditer(pat, code):
        names = [x.strip() for x in m.group(1).split(",") if x.strip()]
        if len(names) < 2:
            continue
        ln = code[: m.start()].count("\n") + 1
        src_line = raw.split("\n")[ln - 1].strip()
        errs.append(
            f"{path.name}:{ln} forEachIndexed/mapIndexed 里用了 Map.Entry 解构"
            f"（{'、'.join(names)}）。请改用 entry.key / entry.value —— "
            f"扩展 component1/component2 有多个候选，会报一堆看似无关的错：{src_line[:60]}"
        )
    return errs


def check_cross_file_imports(path: Path, code: str, project_types: dict) -> list[str]:
    """拦「用了项目自定义类型但没 import」——同一包也要显式 import。

    v1.18.0 踩过：给三个歌词源新增 `FetchOutcome` 后，
    我给 KugouSource / LrclibSource 都补了 import，**唯独漏了 NeteaseSource**。
    结果 CI 报 10 处 `Unresolved reference 'FetchOutcome'`。

    为什么难发现：
    - 三个文件长得几乎一样，视觉扫过去觉得「都加了」
    - 报错落在调用点（`FetchOutcome.none()`），看不出是import 缺失
    - 本机没有 JDK，只能等 CI（3~4 分钟一轮）

    ## 判据

    收集项目内所有 `data class` / `class` / `interface` / `object` / `enum class`
    定义的**公开类型名**（含其 companion 之外的顶层定义），然后对每个文件：
      - 正文里以该类型名作为**标识符前缀**出现（`TypeName.` / `TypeName(` / `: TypeName` / `TypeName {`）
      - 且该文件既没有 `import ...TypeName`，也没有在同包内定义它

    同包定义（文件顶部 `package X` 相同）要放过 —— 那种情况不需 import。
    """
    errs = []
    pkg = ""
    m = re.search(r"^package\s+([\w.]+)", code, re.M)
    if m:
        pkg = m.group(1)

    imported = set(re.findall(r"^import\s+[\w.]*?(\w+)\s*$", code, re.M))
    imported |= set(re.findall(r"^import\s+[\w.]*\.(\w+)\s+as\s+\w+", code, re.M))
    # 本文件自己定义的类型（object/class 体内的嵌套也算，同文件可见）
    own = set(re.findall(
        r"\b(?:data\s+class|class|interface|object|enum\s+class)\s+(\w+)", code))
    own |= set(re.findall(r"\btypealias\s+(\w+)", code))

    for name, home_pkg in project_types.items():
        if name in imported or name in own:
            continue
        # 同包：Kotlin 不需要 import 也能引用
        if home_pkg == pkg:
            continue
        # 只在「作为标识符使用」时才算，避开注释与字符串（code 已剥离）
        if not re.search(r"(?<![\w.])" + re.escape(name) + r"\s*[.(\{:,)\]]", code):
            continue
        errs.append(f"{path.name} 用到了 {name} 但没有 import（定义在 {home_pkg}）")
    return errs


def collect_project_types(files: list) -> dict:
    """扫描全项目，收集顶层公开类型名 → 所在包。

    供 [check_cross_file_imports] 判断「某类型是否需要 import」。
    """
    types = {}
    decl = re.compile(
        r"^(?:@\w+\s+)*"
        r"(?:public\s+|internal\s+)?"
        r"(?:data\s+|sealed\s+|enum\s+|value\s+|annotation\s+)*"
        r"(?:class|interface|object)\s+(\w+)")
    for f in files:
        raw = f.read_text(encoding="utf-8")
        code = strip_comments_and_strings(raw)
        m = re.search(r"^package\s+([\w.]+)", code, re.M)
        if not m:
            continue
        pkg = m.group(1)
        for line in code.splitlines():
            # 只认顶层（无缩进）的声明，避免把嵌套类也算成需要 import
            if line and not line[0].isspace():
                d = decl.match(line)
                if d:
                    types.setdefault(d.group(1), pkg)
    return types


def check_nonlocal_return(path: Path, code: str) -> list[str]:
    """扫「在 inline/crossinline lambda 里做非局部返回」这类编译错误。

    v1.18.5 的教训：CI 报LyricEngine.kt:212 "'return' is prohibited here"，
    根因是在 `collect { ... }` 里写了 `return@launch`。

    两个叠加的坑：
      1. `Flow.collect` 的接收者是 `crossinline` 的，在它的 lambda 里
         `return@外层` 属于非局部返回，编译期直接拒绝。
      2. `launch(Dispatchers.Default) { }` 的隐式 label 会变成 `Default`
         而不是 `launch`，`return@launch` 连匹配都匹配不上。

    判据：找到 `return@X`（X 不是 collect/map/foreach 这类内层lambda 名），
    且它所在的嵌套层里出现了 crossinline 函数（collect / map / forEach / flatMapLatest）。
    这里用保守策略：只要文件里出现 `launch(...)` 且带参数，
    又在同一函数体里有 `return@launch`，就提示显式 label。
    """
    errs = []
    for i, line in enumerate(code.split("\n"), 1):
        if "return@launch" not in line:
            continue
        # 收集上文到最近的 launch 定义
        start = max(0, i - 40)
        window = "\n".join(code.split("\n")[start:i])
        if re.search(r"launch\s*\(\s*Dispatchers", window):
            errs.append(
                f"{path.name}:{i}: 在 launch(<dispatcher>) 的协程体内用了 return@launch；"
                f"其隐式 label 已变成 dispatcher 名，请改用显式 label 或 return@collect"
            )
    return errs



def check_collect_destructuring(path: Path, code: str) -> list[str]:
    """检查 `collect { (a, b, c) -> }` 的解构个数是否与上游 combine 产出一致。

    v1.18.7 踩过：`combine(A, B) { a, b -> ... }` 产出 Pair（2个），
    下游却写 `collect { (state, playing, settings) -> }` 解构 3 个。
    编译期直接报「destructuring declaration initializer expected...」。

    为什么已有的 check_map_destructuring 没抓到：它只处理 `map`/`let`，
    不管 `collect`，也不比对元数。
    """
    errs = []
    lines = code.split("\n")
    for i, line in enumerate(lines):
        if ".collect" not in line:
            continue
        # collect 后面紧跟的 lambda 参数（含跨行）
        window = "\n".join(lines[i : i + 4])
        m = re.search(r"\.collect\s*(?:\n\s*)?\{\s*\(([^)]*)\)\s*->", window)
        if not m:
            continue
        params = [p.strip() for p in m.group(1).split(",") if p.strip()]
        n = len(params)
        if n < 2:
            continue
        # 往回找最近的 combine，看它的 transform lambda 有几个形参
        back = "\n".join(lines[max(0, i - 12) : i + 1])
        cm = None
        for cand in re.finditer(r"\bcombine\s*\(", back):
            cm = cand
        if not cm:
            continue
        seg = back[cm.start() :]
        # combine(...) { p1, p2 -> } 里的形参个数 = 产出元数
        tm = re.search(r"\)\s*(?:\n\s*)?\{\s*([^}]*?)\s*->", seg, re.S)
        if not tm:
            continue
        tparams = [p.strip() for p in tm.group(1).split(",") if p.strip()]
        if not tparams:
            continue
        if len(tparams) != n:
            errs.append(
                f"{path.name}:{i+1} collect 解构 {n} 个但 combine 只产出 "
                f"{len(tparams)} 个：{m.group(1)}"
            )
    return errs


def main():
    files = sorted(SRC.rglob("*.kt"))
    if len(sys.argv) > 1:
        files = [f for f in files if any(a in str(f) for a in sys.argv[1:])]
    all_errs = []
    project_types = collect_project_types(files)
    for f in files:
        raw = f.read_text(encoding="utf-8")
        code = strip_comments_and_strings(raw)
        # 剥离阶段的结构性问题必须单独出：一旦注释未闭合，
        # 后面的 import / 括号检查结论都是它的下游假象。
        for w in STRIP_WARNINGS:
            all_errs.append(f"{f.name} {w}")
        if STRIP_WARNINGS:
            continue
        all_errs += check_braces(f, code)
        all_errs += check_local_funcs(f, raw)
        all_errs += check_imports(f, raw)
        all_errs += check_bad_literals(f, raw)
        all_errs += check_map_destructuring(f, raw)
        all_errs += check_cross_file_imports(f, code, project_types)
        all_errs += check_nonlocal_return(f, code)
        all_errs += check_collect_destructuring(f, code)
    print(f"扫描 {len(files)} 个文件")
    if all_errs:
        print(f"\n发现 {len(all_errs)} 个问题：")
        for e in all_errs:
            print("  " + e)
        sys.exit(1)
    print("全部通过")


if __name__ == "__main__":
    main()