#!/usr/bin/env python3
r"""验收报告的**快照新鲜度**闸门：报告头部声称的 HEAD 不能太旧。

## 为什么需要
最终报告开头写着"快照时间 … HEAD `xxxxxxx`"。本会话发现它还停在 **`bf42b5b2c`（Round 254）**，
而实际 HEAD 已经往前走了三百多个提交 —— 也就是说，**复核者打开的第一屏就在说谎**。
这类腐化不会让任何测试变红，却直接影响"这份报告可不可信"。

## 判据
- 从 `docs/rescue-final-report.md` 里取形如 `HEAD <sha>` 的标注（正则见代码）；
- 该提交必须存在（`git cat-file -e`）；
- 它到当前 HEAD 的距离（`git rev-list --count <sha>..HEAD`）不得超过 `MAX_BEHIND`。

不做"必须等于 HEAD"：快照天然会落后几次提交，那是正常的；
约束的是"落后到失去意义"。

用法：python3 scripts/check-doc-snapshot-freshness.py
"""
from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REPORT = ROOT / "docs/rescue-final-report.md"
MAX_BEHIND = 80


def git(*args: str) -> tuple[int, str]:
    proc = subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True)
    return proc.returncode, (proc.stdout or proc.stderr).strip()


def main() -> int:
    if not REPORT.exists():
        print("[snapshot] 找不到最终报告")
        return 1
    text = REPORT.read_text(encoding="utf-8")[:4000]
    m = re.search(r"HEAD\s*`([0-9a-f]{7,40})`", text)
    if not m:
        print("[snapshot] FAIL：报告头部没有标注 HEAD 快照（格式：HEAD `xxxxxxxxx`）")
        return 1
    claimed = m.group(1)
    code, _ = git("cat-file", "-e", f"{claimed}^{{commit}}")
    if code != 0:
        print(f"[snapshot] FAIL：报告声称的 HEAD `{claimed}` 在仓库里不存在")
        return 1
    code, out = git("rev-list", "--count", f"{claimed}..HEAD")
    if code != 0:
        print(f"[snapshot] FAIL：无法计算 `{claimed}..HEAD` 的距离（{out}）")
        return 1
    behind = int(out)
    if behind > MAX_BEHIND:
        print(
            f"[snapshot] FAIL：报告快照落后 {behind} 个提交（阈值 {MAX_BEHIND}）——"
            "头部那句\"快照时间/HEAD\"已经不能代表现状，请刷新"
        )
        return 1
    print(f"[snapshot] 通过：报告快照 HEAD `{claimed}` 距当前 HEAD {behind} 个提交（阈值 {MAX_BEHIND}）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
