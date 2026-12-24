#!/usr/bin/env python3
"""`scripts/` 下所有 shell / python 工具的**语法闸门**。

## 为什么需要
本会话里我两次写出过"语法/引用层面就坏掉"的辅助脚本：
① `smoke-app-image.sh` 加了 `$NEWEST_SRC，`（全角逗号）→ `set -u` 下 `unbound variable`，
   而这只是**提示分支**，正常路径永远看不到它；
② 变异探针里 `$name（…）` 同类问题。
另外还有一次把 `git checkout -- .` 误用导致刚写的改动被回滚。

这些都是"跑一下就知道"的问题，但**没人跑**。这条闸门就是替人跑：
- 每个 `scripts/*.sh` 过 `bash -n`（只做语法解析，不执行）；
- 每个 `scripts/*.py` 过 `python3 -m py_compile`（不导入、不执行）。

用法：python3 scripts/check-script-syntax.py
"""
from __future__ import annotations

import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPTS = ROOT / "scripts"


def main() -> int:
    failures: list[tuple[str, str]] = []

    for sh in sorted(SCRIPTS.glob("*.sh")):
        proc = subprocess.run(["bash", "-n", str(sh)], capture_output=True, text=True)
        if proc.returncode != 0:
            failures.append((sh.name, (proc.stderr or "").strip().splitlines()[-1] if proc.stderr else "bash -n 失败"))

    for py in sorted(SCRIPTS.glob("*.py")):
        proc = subprocess.run(
            [sys.executable, "-c", "import py_compile,sys; py_compile.compile(sys.argv[1], doraise=True)", str(py)],
            capture_output=True, text=True,
        )
        if proc.returncode != 0:
            tail = (proc.stderr or "").strip().splitlines()
            failures.append((py.name, tail[-1] if tail else "py_compile 失败"))

    for name, reason in failures:
        print(f"[script-syntax] {name}: {reason}")
    if failures:
        print(f"[script-syntax] FAIL：{len(failures)} 个脚本有语法/编译错误")
        return 1
    total = len(list(SCRIPTS.glob("*.sh"))) + len(list(SCRIPTS.glob("*.py")))
    print(f"[script-syntax] 通过：scripts/ 下 {total} 个 sh/py 全部语法正确")
    return 0


if __name__ == "__main__":
    sys.exit(main())
