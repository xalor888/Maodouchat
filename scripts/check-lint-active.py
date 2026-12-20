#!/usr/bin/env python3
"""Fail if the lint report has active (unbaselined) issues outside an allowlist.

LintBaselineRatchetTest 只监控基线文件条数，无法发现未进基线的新增活跃 issue；
本脚本直接检查 lint 报告中的活跃告警。

- 白名单（依赖更新类与信息性提示）之外存在活跃 issue 时返回退出码 1；
- 报告不存在时返回退出码 2，避免未运行 lintDebug 时静默通过。

用法：check-lint-active.py [report.xml]
默认读取 app/build/reports/lint-results-debug.xml。
"""
from __future__ import annotations

import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_REPORT = ROOT / "app/build/reports/lint-results-debug.xml"

# 白名单：依赖更新是 dependabot 的决策域；LintBaseline* 是信息性提示（不算问题）。
# 2026-10-08：AndroidGradlePluginVersion（"有新版 Gradle 可用"，如 8.14.6）与
# GradleDependency/NewerVersionAvailable 同类，升级已由用户搁置，不由重构循环决策。
ALLOW = {
    "AndroidGradlePluginVersion",
    "GradleDependency",
    "NewerVersionAvailable",
    "LintBaseline",
    "LintBaselineFixed",
}


def main() -> int:
    report = Path(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT_REPORT
    if not report.is_file():
        print(f"✋ lint 报告不存在：{report}——先跑 `./gradlew :app:lintDebug` 再执行本守卫。")
        return 2

    bad = []
    for iss in ET.parse(report).getroot().iter("issue"):
        i = iss.get("id")
        if i in ALLOW:
            continue
        loc = iss.find("location")
        bad.append((
            i,
            iss.get("severity") or "?",
            loc.get("file") if loc is not None else "?",
            loc.get("line") if loc is not None else "?",
            (iss.get("message") or "")[:110],
        ))

    if bad:
        print(f"✋ 发现 {len(bad)} 条活跃（未进基线）lint issue——要么修掉，要么显式进基线"
              f"（进基线=接受为债务，棘轮只许缩）：")
        for i, sev, f, ln, msg in bad[:60]:
            print(f"  [{sev}] {i}  {f}:{ln}  {msg}")
        if len(bad) > 60:
            print(f"  …… 另有 {len(bad) - 60} 条")
        return 1

    print("active lint guard OK：白名单之外零活跃 issue。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
