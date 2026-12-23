#!/usr/bin/env python3
"""Fail if values/ and values-en/ string resource names diverge (W5-03)."""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ZH = ROOT / "app/src/main/res/values/strings.xml"
EN = ROOT / "app/src/main/res/values-en/strings.xml"
# 同时匹配 `<string>` 与 `<plurals>`：后者也是可本地化资源，若只在单侧存在同样是缺翻译。
# （历史上这里只匹配 `<string>`，一旦引入 plurals 就会「看着通过、其实漏检」。）
NAME = re.compile(r'<(?:string|plurals)\s+name="([^"]+)"')

# 每侧 string 条数下限，防止扫描配置错误导致空集合误通过。
MIN_STRING_COUNT = 1000


def names(path: Path) -> set[str]:
    text = path.read_text(encoding="utf-8")
    return set(NAME.findall(text))


def main() -> int:
    if not ZH.is_file() or not EN.is_file():
        print(f"missing strings file: {ZH} or {EN}", file=sys.stderr)
        return 2
    zh, en = names(ZH), names(EN)

    # 防止因 XML 结构变化或文件拆分导致未解析到任何条目而误判通过
    if len(zh) < MIN_STRING_COUNT or len(en) < MIN_STRING_COUNT:
        print(
            f"string name parity check is vacuous: zh={len(zh)} en={len(en)}, "
            f"expected >= {MIN_STRING_COUNT} each. Refusing to pass.",
            file=sys.stderr,
        )
        return 1

    only_zh = sorted(zh - en)
    only_en = sorted(en - zh)
    print(f"zh={len(zh)} en={len(en)} only_zh={len(only_zh)} only_en={len(only_en)}")
    if only_zh:
        print("only in values:", ", ".join(only_zh[:40]), file=sys.stderr)
    if only_en:
        print("only in values-en:", ", ".join(only_en[:40]), file=sys.stderr)
    if only_zh or only_en:
        return 1
    print("string name parity OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
