#!/usr/bin/env bash
# 快速验收自检（约 5 秒）：不跑任何测试，只跑「能在几秒内复跑」的门禁。
# 完整验收（含全量测试/真实 PG/Redis/e2e/产物冒烟）见 docs/rescue-index.md。
set -uo pipefail
cd "$(dirname "$0")/.."

pass=0; fail=0
check() { # name, command
  local name="$1"; shift
  if "$@" >/tmp/verify-fast.out 2>&1; then
    printf '  PASS  %s\n' "$name"; pass=$((pass+1))
  else
    printf '  FAIL  %s\n' "$name"; sed 's/^/        /' /tmp/verify-fast.out | tail -5; fail=$((fail+1))
  fi
}

echo "[verify-fast] 工作区状态"
if [ -z "$(git status --porcelain)" ]; then printf '  PASS  工作区干净\n'; pass=$((pass+1));
else printf '  FAIL  工作区有未提交改动\n'; git status --short | head -5; fail=$((fail+1)); fi

echo "[verify-fast] 文档与契约门禁"
check "文档一致性（九类指标 + 已退役陈述黑名单）" python3 scripts/check-doc-consistency.py
check "zh/en string + plurals parity" python3 scripts/check-string-parity.py
check "事件契约对齐（kind + payloadRef 两组）" python3 scripts/check-event-kind-alignment.py

echo "[verify-fast] Git 结构性断言"
if git merge-base --is-ancestor origin/Maodouchat_Matrix HEAD 2>/dev/null; then
  printf '  PASS  Matrix 分支已并入 HEAD（ancestry=0）\n'; pass=$((pass+1))
else
  printf '  FAIL  Matrix 分支未并入 HEAD\n'; fail=$((fail+1))
fi

echo
printf '[verify-fast] 通过 %d 项，失败 %d 项\n' "$pass" "$fail"
[ "$fail" -eq 0 ]
