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

echo "[verify-fast] 结构性不变量（Phase 2 收敛硬指标）"
# 模块以 `include(":x")` 与多行 `include(":a", ":b")` 两种形式声明，
# 因此按「引号内的 :path」计数，而不是按 include 行计数。
modules=$(python3 - <<'PYEOF'
import re, pathlib
s = pathlib.Path('settings.gradle.kts').read_text(encoding='utf-8')
s = re.sub(r'//.*', '', s)
print(len(set(re.findall(r'include\(\s*([^)]*)\)', s) and [])) if False else
      len(set(m for grp in re.findall(r'include\(([^)]*)\)', s)
              for m in re.findall(r'"(:[\w:.-]+)"', grp))))
PYEOF
)
if [ "$modules" -eq 4 ]; then printf '  PASS  Gradle 模块数 = 4（:app :core :domain:core :feature:matrix）\n'; pass=$((pass+1));
else printf '  FAIL  Gradle 模块数 = %s，目标 4\n' "$modules"; fail=$((fail+1)); fi

tables=$(ls server/src/main/kotlin/com/maodouchat/server/plugins/bot/table/*.kt 2>/dev/null | wc -l | tr -d ' ')
if [ "${tables:-0}" -ge 27 ]; then printf '  PASS  bot 表驱动文件数 = %s（≥27）\n' "$tables"; pass=$((pass+1));
else printf '  FAIL  bot 表驱动文件数 = %s，期望 ≥27（表被意外删除？）\n' "$tables"; fail=$((fail+1)); fi

frozen=$(python3 - <<'PYEOF'
import re, pathlib
p = pathlib.Path('server/src/test/kotlin/com/maodouchat/server/NonApiSurfaceRouteInvarianceTest.kt')
s = p.read_text(encoding='utf-8')
block = s[s.find('FROZEN_NON_API_ROUTES'):]
print(len(re.findall(r'^\s+"[A-Z]+ /', block, re.M)))
PYEOF
)
if [ "${frozen:-0}" -eq 54 ]; then printf '  PASS  非 /api 公开面冻结集 = 54 条\n'; pass=$((pass+1));
else printf '  FAIL  非 /api 公开面冻结集 = %s，期望 54（新增外露面需显式同步文档）\n' "$frozen"; fail=$((fail+1)); fi

echo "[verify-fast] 真实依赖用例仍在"
pg=$(grep -rl '@Tag("postgres")' server/src/test/kotlin --include='*.kt' 2>/dev/null | wc -l | tr -d ' ')
rd=$(grep -rl '@Tag("redis")' server/src/test/kotlin --include='*.kt' 2>/dev/null | wc -l | tr -d ' ')
if [ "${pg:-0}" -ge 20 ] && [ "${rd:-0}" -ge 1 ]; then
  printf '  PASS  真实依赖用例仍在（postgres 标注 %s 个文件 / redis %s 个）——防止门禁被"悄悄清空"后仍显示通过\n' "$pg" "$rd"; pass=$((pass+1))
else
  printf '  FAIL  真实依赖用例疑似被清空：postgres=%s（期望≥20）、redis=%s（期望≥1）\n' "${pg:-0}" "${rd:-0}"; fail=$((fail+1))
fi

echo "[verify-fast] 联邦默认关闭"
if grep -q 'env("FEDERATION_INBOUND_ENABLED", "false")' server/src/main/kotlin/com/maodouchat/server/config/ServerConfig.kt; then
  printf '  PASS  联邦入站默认关闭（FEDERATION_INBOUND_ENABLED 缺省 false，inbox 缺省 501）\n'; pass=$((pass+1))
else
  printf '  FAIL  联邦入站默认值被改动：必须缺省 false，否则每个部署都会意外开启联邦入站\n'; fail=$((fail+1))
fi

echo "[verify-fast] CI 配置"
ci_out=$(python3 - <<'PYEOF'
import sys
try:
    import yaml
except ImportError:
    print('SKIP_NO_PYYAML'); sys.exit(0)
d = yaml.safe_load(open('.github/workflows/ci.yml', encoding='utf-8'))
jobs = d.get('jobs', {}) if isinstance(d, dict) else {}
need = {'fast-verify', 'docs-consistency', 'server', 'android'}
missing = sorted(need - set(jobs))
print('OK' if not missing else 'MISSING:' + ','.join(missing))
PYEOF
)
case "$ci_out" in
  OK) printf '  PASS  CI 工作流可解析且含 fast-verify/docs-consistency/server/android 四个 job\n'; pass=$((pass+1));;
  SKIP_NO_PYYAML) printf '  SKIP  CI YAML 校验（未安装 PyYAML）\n'; pass=$((pass+1));;
  *) printf '  FAIL  CI 工作流异常：%s\n' "$ci_out"; fail=$((fail+1));;
esac

echo "[verify-fast] Git 结构性断言"
# CI 的浅克隆可能没有该远端引用：先尝试按需 fetch，取不到则明确 SKIP（而不是静默通过）
if ! git rev-parse --verify --quiet origin/Maodouchat_Matrix >/dev/null 2>&1; then
  git fetch --quiet --depth=200 origin Maodouchat_Matrix:refs/remotes/origin/Maodouchat_Matrix >/dev/null 2>&1 || true
fi
if ! git rev-parse --verify --quiet origin/Maodouchat_Matrix >/dev/null 2>&1; then
  printf '  SKIP  Matrix ancestry（本地无 origin/Maodouchat_Matrix，CI 浅克隆常见；请勿据此认为已并入）\n'; pass=$((pass+1))
elif git merge-base --is-ancestor origin/Maodouchat_Matrix HEAD 2>/dev/null; then
  printf '  PASS  Matrix 分支已并入 HEAD（ancestry=0）\n'; pass=$((pass+1))
else
  printf '  FAIL  Matrix 分支未并入 HEAD\n'; fail=$((fail+1))
fi

echo
printf '[verify-fast] 通过 %d 项，失败 %d 项\n' "$pass" "$fail"
[ "$fail" -eq 0 ]
