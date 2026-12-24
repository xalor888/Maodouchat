#!/usr/bin/env python3
"""写端点限流棘轮：**新出现的"会写数据但没有限流"的写端点必须显式登记理由**。

背景：Round 317 用同样的扫描发现 `plugins/poll` 的 legacy 投票三个写端点（含**创建投票**
——一条投票会生成消息并扇出广播给全群）**零配额**，而同模块 chain/pk/checkin 都有限流。
这类"漏一个"的缺陷靠人工 review 很难守住，所以做成棘轮：

- 扫 `server/src/main` 里所有 `post/put/delete` 路由段；
- 只要段内出现限流（`rateLimiter` / `acquire(` / `RateLimiter`）就算"有配额"；
- 只关心**会改状态**的段（出现 insert/update/recordEvent/create*/enqueue/deliver…）；
- 没有配额的必须在 `scripts/write-endpoint-limits-allowlist.txt` 里**带理由**登记；
- 出现未登记的新条目 → 失败（默认 fail-closed，逼作者做一次显式决定：
  要么补限流，要么在 allowlist 里写清楚"为什么这里不需要"）。

用法：python3 scripts/check-write-endpoint-limits.py
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "server/src/main/kotlin"
ALLOWLIST = ROOT / "scripts/write-endpoint-limits-allowlist.txt"

# 路由声明有两种形态，第一版只认第一种，于是**漏掉了所有嵌套声明**
# （`route("/api/v2") { post("/messages") }` 里的 `post` 路径不带 /api，正则直接跳过；
#   仓库里有 11 处 `route("/api...")` 前缀）。这里改成按行扫描 + 维护 route 前缀栈。
METHOD_RE = re.compile(r'\b(post|put|delete|patch)\s*\(\s*"([^"]*)"')
ROUTE_PREFIX_RE = re.compile(r'\broute\s*\(\s*"([^"]*)"\s*\)\s*\{')
NEXT_ROUTE_RE = re.compile(r'\n\s*(post|put|delete|patch|get)\s*\(\s*"')
LIMITER_RE = re.compile(r"rateLimit|acquire\(|RateLimiter")
WRITES_RE = re.compile(
    r"insert|update|recordEvent|sendMail|sendCode|deliver|enqueue|create\w*\(|deleteWhere|upsert"
)


def scan() -> list[tuple[str, str]]:
    found: list[tuple[str, str]] = []
    for path in sorted(SRC.rglob("*.kt")):
        src = path.read_text(encoding="utf-8")
        depth = 0
        prefix_stack: list[tuple[int, str]] = []  # (进入该 route 块时的 depth, 前缀)
        pos = 0
        for line in src.split("\n"):
            pm = ROUTE_PREFIX_RE.search(line)
            if pm:
                prefix_stack.append((depth, pm.group(1)))
            merged = "".join(p for _, p in prefix_stack)
            for m in METHOD_RE.finditer(line):
                verb, sub = m.group(1), m.group(2)
                full = (merged + sub) if sub.startswith("/") else sub
                if not full.startswith("/api"):
                    continue
                start = pos + m.end()
                nxt = NEXT_ROUTE_RE.search(src, start)
                seg = src[start: nxt.start() if nxt else start + 4000]
                if LIMITER_RE.search(seg) or not WRITES_RE.search(seg):
                    continue
                rel = str(path.relative_to(ROOT / "server/src/main/kotlin/com/maodouchat/server"))
                found.append((rel, full))
            depth += line.count("{") - line.count("}")
            while prefix_stack and depth < prefix_stack[-1][0]:
                prefix_stack.pop()
            pos += len(line) + 1
    return found


def load_allowlist() -> dict[tuple[str, str], str]:
    """每行： <file>|<route>|<理由>"""
    entries: dict[tuple[str, str], str] = {}
    if not ALLOWLIST.exists():
        return entries
    for line in ALLOWLIST.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        parts = line.split("|")
        if len(parts) < 3 or not parts[2].strip():
            continue
        entries[(parts[0].strip(), parts[1].strip())] = parts[2].strip()
    return entries


def main() -> int:
    found = set(scan())
    allowed = load_allowlist()

    new = sorted(found - set(allowed))
    stale = sorted(set(allowed) - found)

    for f, r in new:
        print(f"[write-limits] 未登记的无限流写端点：{f} -> {r}")
        print("  要么补限流，要么在 scripts/write-endpoint-limits-allowlist.txt 里写清楚理由")
    for f, r in stale:
        print(f"[write-limits] 白名单已过期（该端点现在要么有限流、要么已不存在）：{f} -> {r}")

    if new or stale:
        print(f"[write-limits] FAIL：新增 {len(new)} 条未登记，{len(stale)} 条过期")
        return 1
    print(f"[write-limits] 通过：{len(found)} 个无限流写端点均已登记理由（棘轮未松动）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
