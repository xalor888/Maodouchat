#!/usr/bin/env python3
"""校验「统一事件类型常量」在服务端与 core 之间逐字对齐。

背景：`UserEventKind`（服务端 `com.maodouchat.server.repository`）与 `SyncEventKind`
（core `com.maodouchat.core.realtime`）是**同一份线上契约**的两处声明。任何一侧改名/改值
都会让事件静默失效（客户端把它当未知 kind 丢弃），而单测覆盖不到跨模块的这层一致性。

用法：python3 scripts/check-event-kind-alignment.py
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SERVER = ROOT / "server/src/main/kotlin/com/maodouchat/server/repository/UserSyncRepository.kt"
CORE = ROOT / "core/model/src/main/kotlin/com/maodouchat/core/realtime/SyncEventModels.kt"

PAIR = re.compile(r'const val ([A-Z][A-Z0-9_]*)\s*=\s*"([^"]*)"')


def collect(path: Path, object_name: str) -> dict[str, str]:
    text = path.read_text(encoding="utf-8")
    start = text.find(f"object {object_name}")
    if start < 0:
        raise SystemExit(f"FAIL: 找不到 `object {object_name}` 于 {path}")
    depth = 0
    body_start = text.find("{", start)
    i = body_start
    while i < len(text):
        if text[i] == "{":
            depth += 1
        elif text[i] == "}":
            depth -= 1
            if depth == 0:
                break
        i += 1
    body = text[body_start : i + 1]
    return dict(PAIR.findall(body))


def main() -> int:
    failed = False
    for path in (SERVER, CORE):
        if not path.exists():
            print(f"FAIL: 缺少文件 {path.relative_to(ROOT)}", file=sys.stderr)
            return 1

    server = collect(SERVER, "UserEventKind")
    core = collect(CORE, "SyncEventKind")

    if not server or not core:
        print("FAIL: 常量集合为空（正则未匹配？）", file=sys.stderr)
        return 1

    only_server = sorted(set(server) - set(core))
    only_core = sorted(set(core) - set(server))
    mismatched = sorted(k for k in set(server) & set(core) if server[k] != core[k])

    for k in only_server:
        print(f"FAIL: `{k}` 只在服务端 `UserEventKind` 中声明", file=sys.stderr)
        failed = True
    for k in only_core:
        print(f"FAIL: `{k}` 只在 core `SyncEventKind` 中声明", file=sys.stderr)
        failed = True
    for k in mismatched:
        print(f"FAIL: `{k}` 取值不一致 server={server[k]!r} core={core[k]!r}", file=sys.stderr)
        failed = True

    if failed:
        print("[event-kind] 有未通过项", file=sys.stderr)
        return 1

    print(f"PASS: 事件类型常量对齐（{len(server)} 个：{', '.join(sorted(server))}）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
