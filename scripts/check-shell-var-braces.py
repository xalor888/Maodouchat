#!/usr/bin/env python3
"""shell 脚本里 `$VAR` 紧跟**全角标点**的静态检查。

## 为什么需要
在 `set -u` 下，`"未安装 $PKG，先装…"` 里的 `$PKG，` 会被 bash 解析成变量名 `PKG，`
（全角逗号被当成标识符的一部分），于是脚本在**这条错误路径上**崩溃为 `unbound variable`。

这个坑我在本会话**踩了两次**：
1. `oidc-browser-handoff-e2e.sh` 的"app 未安装"分支（正常路径永远不触发，只有第一次在干净设备上跑才炸）；
2. `smoke-app-image.sh` 的"陈旧产物警告"分支（我加完守卫当场就又犯了一遍）。
两次的共同点是**只在提示/错误分支上**，而提示分支恰恰是最需要它正常工作的地方——
它本来是为了告诉人出了什么事，结果自己先崩了。

修法很简单（写成 `${VAR}`），但"记得写花括号"靠不住。所以做一条静态检查。

用法：python3 scripts/check-shell-var-braces.py
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
# $VAR 后面紧跟 CJK 标点（全角逗号/句号/括号等）即判定为隐患
HAZARD = re.compile(r'\$[A-Za-z_][A-Za-z0-9_]*[\u3000-\u303f\uff00-\uffef]')


def main() -> int:
    hits: list[tuple[str, int, str]] = []
    # **递归扫描 scripts/ 下所有 .sh**：第一版只 glob 顶层，于是
    # `scripts/templates/single-file-stub.sh` 里的同一类隐患逃过了检查——
    # 我随后真的在运行打包产物时踩到 `INSTALL_DIR（` 的 unbound variable。
    for p in sorted(ROOT.rglob("scripts/**/*.sh")):
        for i, line in enumerate(p.read_text(encoding="utf-8").splitlines(), 1):
            # 纯注释行跳过：注释里的示例（如"`$PORT（` 会被当成变量名"）本身不执行，
            # 报它只会逼人写错注释。只检查**可能被执行**的行。
            if line.lstrip().startswith("#"):
                continue
            if HAZARD.search(line):
                hits.append((p.name, i, line.strip()))
    for name, line_no, text in hits:
        print(f"[shell-braces] {name}:{line_no}: {text[:110]}")
    if hits:
        print(f"[shell-braces] FAIL：{len(hits)} 处 `$VAR` 紧跟全角标点（set -u 下会 unbound variable）")
        print("           改成 ${VAR} 即可；这类问题只在提示/错误分支触发，正常路径永远看不到")
        return 1
    print(f"[shell-braces] 通过：scripts/*.sh 无 `$VAR`+全角标点隐患")
    return 0


if __name__ == "__main__":
    sys.exit(main())
