#!/usr/bin/env python3
"""被忽略的测试**必须写明理由**（棘轮）。

## 为什么
`@Ignore` / `@Disabled` 是测试套件腐化最常见的入口：今天加一个"先跳过"，
半年后没人知道为什么跳过、能不能删，于是它永远绿——而且**没人跑**。
本仓库目前只有 2 处（都在 `feature/matrix` 的 androidTest，理由写到 FFI 版本与文档链接级），
这条闸门保证**以后新增的每一处**都必须带上同等质量的说明。

判据：
- 允许 `@Ignore("…")` / `@Disabled("…")`，但括号里的理由至少 20 个字符；
- 裸 `@Ignore` / `@Disabled`（无参数）一律失败——那等于什么都没说。

用法：python3 scripts/check-ignored-tests-have-reasons.py
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCAN_DIRS = ["server/src/test", "app/src/test", "app/src/androidTest", "core", "domain", "feature"]
SKIP = {".git", "build", ".gradle", "node_modules"}
PATTERN = re.compile(r"@(?:Ignore|Disabled)\b(\s*\(([^)]*)\))?")
MIN_REASON = 20


def main() -> int:
    problems: list[str] = []
    total = 0
    for rel in SCAN_DIRS:
        base = ROOT / rel
        if not base.exists():
            continue
        for path in base.rglob("*.kt"):
            if any(part in SKIP for part in path.parts):
                continue
            text = path.read_text(encoding="utf-8", errors="ignore")
            for lineno, line in enumerate(text.splitlines(), 1):
                m = PATTERN.search(line)
                if not m:
                    continue
                total += 1
                args = (m.group(2) or "").strip()
                quoted = re.findall(r'"([^"]*)"', args)
                reason = max(quoted, key=len) if quoted else ""
                if len(reason.strip()) < MIN_REASON:
                    problems.append(
                        f"{path.relative_to(ROOT)}:{lineno} 忽略测试未说明理由"
                        f"（需要至少 {MIN_REASON} 字符的字符串参数）：{line.strip()[:90]}"
                    )
    for p in problems:
        print(f"[ignored-tests] {p}")
    if problems:
        print(f"[ignored-tests] FAIL：{len(problems)}/{total} 处忽略缺少理由")
        return 1
    print(f"[ignored-tests] 通过：{total} 处 @Ignore/@Disabled 均写明理由")
    return 0


if __name__ == "__main__":
    sys.exit(main())
