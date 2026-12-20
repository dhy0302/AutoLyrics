#!/usr/bin/env python3
"""校验 docs/README.md 索引与实际文件、状态计数是否一致。

## 这个脚本存在的理由

`docs/` 下 44 份报告，索引是手写的。手写的目录必然会出现两类偏差：

  1. 新增了报告但忘了加索引行（读者根本不知道它存在）
  2. 改了某行的状态但忘了同步末尾的「状态分布」小计

这两类偏差都不会报错，只会让索引慢慢变得不可信 —— 而一份不可信的索引
比没有索引更糟：读者会以为自己看到了全部。

## 它**不能**做什么

它判断不了「某份报告的状态标得对不对」——那是人读过代码后的判断。
所以它只查**机械一致性**，不查内容正确性。这个边界必须清楚：
通过本脚本 ≠ 索引是准确的，只等于「没有明显遗漏」。

用法：
    python scripts/check_docs_index.py
退出码 0 = 一致，1 = 有偏差（并列出具体项）。
"""

from __future__ import annotations

import os
import re
import sys

INDEX = os.path.join("docs", "README.md")
DOCS_DIR = "docs"

# 索引里合法的状态值。与 docs/README.md 的「状态标记约定」一节一致。
VALID = [
    "ACTIVE",
    "PARTIALLY_FIXED",
    "FIXED",
    "SUPERSEDED",
    "HISTORICAL",
    "NEEDS_DEVICE_TEST",
    "NEEDS_REVIEW",
]

# 表格行形如：
#   | `ROUND7_REPORT.md` | v1.19.99 | `PARTIALLY_FIXED` | 说明 |
ROW = re.compile(r"^\|\s*`([^`]+\.md)`\s*\|[^|]*\|\s*`([A-Z_]+)`\s*\|", re.M)


def main() -> int:
    if not os.path.isfile(INDEX):
        print(f"✗ 找不到 {INDEX}")
        return 1

    text = open(INDEX, encoding="utf-8").read()
    rows = ROW.findall(text)

    problems: list[str] = []

    # ---- 1. 索引行 vs 实际文件 ----
    indexed = {name for name, _ in rows}
    actual = {
        f for f in os.listdir(DOCS_DIR) if f.endswith(".md") and f != "README.md"
    }

    for name in sorted(actual - indexed):
        problems.append(f"报告存在但索引里没有：{name}")
    for name in sorted(indexed - actual):
        problems.append(f"索引里列了但文件不存在：{name}")

    # ---- 2. 状态值合法性 ----
    for name, status in rows:
        if status not in VALID:
            problems.append(f"{name} 的状态 `{status}` 不在约定的七档之内")

    # ---- 3. 每条报告只能出现一次 ----
    seen: dict[str, int] = {}
    for name, _ in rows:
        seen[name] = seen.get(name, 0) + 1
    for name, n in seen.items():
        if n > 1:
            problems.append(f"{name} 在索引里出现了 {n} 次")

    # ---- 4. 状态分布小计 ----
    counts: dict[str, int] = {k: 0 for k in VALID}
    for _, status in rows:
        if status in counts:
            counts[status] += 1

    # 小计区形如：  | `ACTIVE` | 9 |
    for status in VALID:
        m = re.search(rf"^\|\s*`{status}`\s*\|\s*(\d+)\s*\|", text, re.M)
        if not m:
            # 0 的那档可以整行省略，但若表里有这一行就必须对
            if counts[status] != 0:
                problems.append(f"状态分布里缺少 `{status}` 行（实际 {counts[status]} 条）")
            continue
        declared = int(m.group(1))
        if declared != counts[status]:
            problems.append(
                f"状态分布 `{status}` 写的是 {declared}，实际数出来 {counts[status]}"
            )

    # 合计
    m = re.search(r"^\|\s*\*\*合计\*\*\s*\|\s*\*\*(\d+)\*\*\s*\|", text, re.M)
    if m:
        declared_total = int(m.group(1))
        if declared_total != len(rows):
            problems.append(
                f"合计写的是 {declared_total}，实际列出 {len(rows)} 份"
            )
    else:
        problems.append("状态分布里缺少「合计」行")

    # ---- 输出 ----
    if problems:
        print(f"✗ docs 索引有 {len(problems)} 处偏差：")
        for p in problems:
            print(f"  · {p}")
        return 1

    print(
        f"✓ docs 索引一致：{len(rows)} 份报告，"
        + " / ".join(f"{k}={v}" for k, v in counts.items() if v)
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())