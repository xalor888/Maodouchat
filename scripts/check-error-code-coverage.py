#!/usr/bin/env python3
"""错误码测试覆盖棘轮：**新出现的错误码必须有测试引用，除非显式登记为"暂不覆盖"**。

背景：错误码是**对外契约**——客户端按 `code` 做分支（例如把 `RATE_LIMITED` 映射成"稍后再试"、
把维护态的 503 映射成维护页）。一个没人测过的 code 意味着：服务端改了它的拼写或语义，不会有任何东西变红，
而客户端的分支会悄悄失效（Round 296 就真实发生过：`rate_limited` 与 `RATE_LIMITED` 两种拼写并存，
大写那种全匹配不上）。

做法：
- 从 `server/src/main` 提取所有 `code = "X"` 形式的错误码；
- 在 `server/src/test`、`app/src/test`、`app/src/androidTest`、`core`、`domain` 里找是否出现过该字面量；
- **未被任何测试引用的 code** 必须在 `scripts/error-code-coverage-baseline.txt` 里登记；
- 出现未登记的新 code → 失败（要么补测试，要么登记理由）；
- 基线里已不再出现的 code → 也失败（防止基线腐烂）。

## 边界（**这个检查覆盖什么、不覆盖什么**）
- 覆盖：**字符串**错误码，出现在 `code = "X"` 与 `Rejected(...)/ErrorResponse(...)/sendError(...)`
  等构造器的实参里（HTTP 与 WebSocket 的 `sendError` 都算）。
- 不覆盖：**JSON-RPC 的数字码**（如 `AiMcpJsonRpc.INTERNAL_ERROR = -32603`）——它们是另一套
  namespace，value 是 `Int` 且由调用方按协议语义传；把它们混进这张表会让"错误码"失去定义。
- 不覆盖：纯客户端本地状态串（`CANCELLED`、`SOURCE_MISSING` 之类），它们从不经由服务端下发。
核对过：本仓库不存在"用常量传字符串 code"的写法（唯一一处 `code = AiMcpJsonRpc.INVALID_REQUEST`
是数字码），所以字符串码清单是完整的。

用法：python3 scripts/check-error-code-coverage.py
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SERVER = ROOT / "server/src/main/kotlin"
BASELINE = ROOT / "scripts/error-code-coverage-baseline.txt"
TEST_ROOTS = [
    ROOT / "server/src/test",
    ROOT / "app/src/test",
    ROOT / "app/src/androidTest",
    ROOT / "core",
    ROOT / "domain",
]

# 命名参数形式：code = "X"
CODE_RE = re.compile(r'code\s*=\s*"([A-Z][A-Z0-9_]{2,})"')

# **位置参数形式**也必须算进来：`Rejected(status, message, "CALL_SIGNAL_STALE")` 这类写法
# 在仓库里很常见。第一版只抓 `code = "X"`，于是把 `CALL_SIGNAL_STALE` / `CALL_INVITE_RATE_LIMITED`
# 误判成"客户端在比较一个服务端从不发出的码"——**统计口径漏了一整个构造方式**。
POSITIONAL_CTORS = ("Rejected(", "ErrorResponse(", "sendError(", "Problem(", "ApiError(")
UPPER_LITERAL_RE = re.compile(r'"([A-Z][A-Z0-9_]{2,})"')


def main() -> int:
    codes: set[str] = set()
    for p in SERVER.rglob("*.kt"):
        src = p.read_text(encoding="utf-8")
        codes |= set(CODE_RE.findall(src))
        for ctor in POSITIONAL_CTORS:
            for m in re.finditer(re.escape(ctor), src):
                depth, i = 0, m.end() - 1
                while i < len(src):
                    if src[i] == "(":
                        depth += 1
                    elif src[i] == ")":
                        depth -= 1
                        if depth == 0:
                            break
                    i += 1
                codes |= set(UPPER_LITERAL_RE.findall(src[m.end():i]))

    test_text = ""
    for root in TEST_ROOTS:
        if not root.exists():
            continue
        for p in root.rglob("*.kt"):
            test_text += p.read_text(encoding="utf-8")

    uncovered = sorted(c for c in codes if c not in test_text)

    baseline: set[str] = set()
    if BASELINE.exists():
        for line in BASELINE.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#"):
                baseline.add(line.split("|")[0].strip())

    new = sorted(set(uncovered) - baseline)
    stale = sorted(baseline - set(uncovered))

    for c in new:
        print(f"[error-codes] 新错误码没有任何测试引用：{c}")
        print("  要么在测试里钉住它（推荐），要么在 scripts/error-code-coverage-baseline.txt 里登记理由")
    for c in stale:
        print(f"[error-codes] 基线已过期：{c}（该 code 现在有测试引用或已不存在）")

    if new or stale:
        print(f"[error-codes] FAIL：新增未覆盖 {len(new)}，过期 {len(stale)}")
        return 1
    print(
        f"[error-codes] 通过：{len(codes)} 个错误码中 {len(codes) - len(uncovered)} 个被测试引用，"
        f"其余 {len(uncovered)} 个已在基线登记"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
