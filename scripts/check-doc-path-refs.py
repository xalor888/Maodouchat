#!/usr/bin/env python3
"""验收文档里引用的**仓库文件路径**必须在仓库里真的存在（棘轮）。

## 为什么需要
文档里写 `bot/routes/BotChatActionSendRoutes.kt`、`scripts/postgres-integration.sh` 这类路径，
读的人（尤其复核者）会去打开它。**文件被重构改名/删除后路径就烂在文档里**，
而"文档说有这么个文件"与"文件不在"之间的矛盾会直接变成对整份文档的不信任。

实测：本会话扫出 10 处真正不存在的引用 —— 例如
- `bot/routes/BotChatActionSendRoutes.kt` / `BotMediaBehaviorRoutes.kt`（表格驱动重构后已并入 `bot/table/BotActionTable.kt`）；
- `scripts/postgres-integration.sh`（**从未存在过**，正确做法是设 `POSTGRES_TEST_DATABASE_URL` 直接跑 gradle）。

## 判据
只检查**反引号里、形如 `a/b/c.ext`** 的引用（裸文件名不查：文档里大量出现 `NavGraph.kt` 这类简写）。
- 字面路径存在 → 通过；
- 否则若**同 basename 的文件在仓库任意位置存在** → 视为简写，通过；
- 否则必须在 `scripts/doc-path-refs-allowlist.txt` 里登记（用于 `.cursor/` 这类未入库的开发工具配置，
  或 `Xxx` 这种占位符）。

用法：python3 scripts/check-doc-path-refs.py
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
# **跳过 `rescue-progress.md`**：它是历史日志，里面本来就会保留"当时指向某个文件"的记录，
# 以及"某个路径并不存在"这类教训说明。把历史日志也纳入检查会导致
# "记录了一次烂链修复，反而因为记录里提到那条烂链而失败"的自指。
DOCS = sorted(p for p in (ROOT / "docs").glob("*.md") if p.name != "rescue-progress.md")
ALLOWLIST = ROOT / "scripts/doc-path-refs-allowlist.txt"
REF = re.compile(r"`([A-Za-z0-9_./-]+\.(?:md|kt|sh|py|kts|yml|yaml|mjs|json|xml))`")
SKIP_DIRS = {".git", "build", "node_modules", ".gradle"}


def repo_basenames() -> set[str]:
    names: set[str] = set()
    for p in ROOT.rglob("*"):
        if not p.is_file():
            continue
        if any(part in SKIP_DIRS for part in p.parts):
            continue
        names.add(p.name)
    return names


def main() -> int:
    basenames = repo_basenames()
    missing: dict[str, set[str]] = {}
    for doc in DOCS:
        for m in REF.finditer(doc.read_text(encoding="utf-8")):
            ref = m.group(1)
            if ref.startswith(("http", "/")) or "/" not in ref:
                continue
            if (ROOT / ref).exists():
                continue
            if ref.split("/")[-1] in basenames:
                continue
            missing.setdefault(ref, set()).add(doc.name)

    allowed: set[str] = set()
    if ALLOWLIST.exists():
        for line in ALLOWLIST.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#"):
                allowed.add(line.split("|")[0].strip())

    new = sorted(set(missing) - allowed)
    stale = sorted(allowed - set(missing))
    for ref in new:
        print(f"[doc-paths] 文档引用了仓库中不存在的路径：{ref}  ← {', '.join(sorted(missing[ref]))}")
    for ref in stale:
        print(f"[doc-paths] 白名单已过期（该路径现在存在或已不再被引用）：{ref}")
    if new or stale:
        print(f"[doc-paths] FAIL：新增 {len(new)}，过期 {len(stale)}")
        return 1
    print(f"[doc-paths] 通过：{len(DOCS)} 份文档引用的仓库路径均存在（{len(missing)} 条在白名单）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
