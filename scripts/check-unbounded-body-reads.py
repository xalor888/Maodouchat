#!/usr/bin/env python3
"""禁止路由用**无界**方式读请求体（棘轮）。

## 背景
全局那道体积拦截（`Routing.kt`）只读 `Content-Length` 头 —— `Transfer-Encoding: chunked` 的请求
根本没有这个头，**直接绕过**。所以真正的防线必须是"**读的时候就限量**"：

- 有界：`receiveBoundedText` / `receiveJson` / `receiveJsonOr400`（内部都走 `receiveBoundedText`，
  按 maxChars×4 字节预算流式读，超限返回 null）；
- 有界（自带循环内判断）：附件上传/分块的 `receiveChannel()` + `total > maxBytes` 检查；
- **无界**：`call.receive<T>()`、`call.receiveText()`、`receiveMultipart()` 不带限量的用法。

本会话真实踩到过 `AiMcpRoutes` 的 `receiveText()` 后再比长度——**超大 body 在拒绝前已整段进内存**。
这条检查就是防它再长出来。

用法：python3 scripts/check-unbounded-body-reads.py
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "server/src/main/kotlin"

# 允许出现无界读取的文件（含原因）
ALLOWED_FILES = {
    # 有界读取器自身的实现
    "plugins/RouteParsing.kt": "receiveBoundedText 的实现本体（自己就是限量的那一层）",
}

UNBOUNDED = [
    re.compile(r"\bcall\.receive\s*<"),
    re.compile(r"\bcall\.receiveText\s*\("),
    re.compile(r"\breceiveMultipart\s*\("),
]


def main() -> int:
    hits: list[tuple[str, int, str]] = []
    for p in sorted(SRC.rglob("*.kt")):
        rel = str(p.relative_to(SRC))
        if rel in ALLOWED_FILES:
            continue
        for i, line in enumerate(p.read_text(encoding="utf-8").splitlines(), 1):
            if line.lstrip().startswith("//"):
                continue
            for pat in UNBOUNDED:
                if pat.search(line):
                    hits.append((rel, i, line.strip()))
                    break
    for rel, no, text in hits:
        print(f"[body-reads] {rel}:{no}: {text[:110]}")
    if hits:
        print(f"[body-reads] FAIL：{len(hits)} 处无界请求体读取")
        print("           用 receiveBoundedText / receiveJson(maxChars=…) 代替；")
        print("           注意全局体积拦截只看 Content-Length，chunked 请求可以绕过它。")
        return 1
    print("[body-reads] 通过：路由层没有无界请求体读取（全部走限量读取器）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
