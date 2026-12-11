#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 JUnit XML 里的失败用例打印成 GitHub Actions 的 ::error:: 注解。

单独成一个脚本而不是内嵌在 workflow 的 run 块里：
Python heredoc 的正文必须顶格，而 YAML 的 run 块要求整体缩进，
两者天然冲突（v1.19.55 踩过：顶格正文直接把 YAML 缩进搞坏，
工作流文件变成无效 YAML，连解析都过不去）。

用法：python3 scripts/test_failures.py app/build/test-results
"""
import sys
import os
import glob
import xml.etree.ElementTree as ET

if len(sys.argv) < 2:
    print('用法: test_failures.py <test-results 目录>')
    sys.exit(0)

root_dir = sys.argv[1]
files = glob.glob(os.path.join(root_dir, '**', '*.xml'), recursive=True)
if not files:
    print('::warning::找不到测试结果 XML，无法提取失败摘要')
    sys.exit(0)

total = failed = 0
for path in sorted(files):
    try:
        tree = ET.parse(path).getroot()
    except Exception as e:  # 报告损坏不应让 CI 步骤再炸一次
        print(f'::warning::无法解析 {path}: {e}')
        continue
    for case in tree.iter('testcase'):
        total += 1
        problems = list(case.iter('failure')) + list(case.iter('error'))
        for p in problems:
            failed += 1
            msg = (p.get('message') or p.text or '').strip().split('\n')
            first = msg[0][:220] if msg else '（无消息）'
            cls = case.get('classname') or '?'
            # 去掉包名前缀，只留类名，注解里更短更好读
            short = cls.rsplit('.', 1)[-1]
            print(f"::error::FAILED {short}#{case.get('name')}: {first}")
            # 再打印前几行堆栈，便于直接看出断言位置
            for line in msg[1:6]:
                if line.strip():
                    print(f'    {line.strip()[:200]}')

print(f'--- 共 {total} 个测试，失败 {failed} 个 ---')