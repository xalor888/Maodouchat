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
    # **把被测脚本自己的结论行也打出来**：`check-doc-consistency.py` 会在结论行里报
    # "现实对账跳过了 N 项"（CI 无测试产物时就是这种），如果包装层只打一句固定文案，
    # 这个覆盖面差异在 CI 日志里就完全看不见——这正是上一轮我"修了可见性"却没真正生效的原因。
    local detail
    detail="$(tail -1 /tmp/verify-fast.out 2>/dev/null || true)"
    if [ -n "$detail" ] && [ "${detail#"$name"}" = "$detail" ]; then
      printf '        %s\n' "$detail"
    fi
  else
    printf '  FAIL  %s\n' "$name"; sed 's/^/        /' /tmp/verify-fast.out | tail -5; fail=$((fail+1))
  fi
}

echo "[verify-fast] 工作区状态"
if [ -z "$(git status --porcelain)" ]; then printf '  PASS  工作区干净\n'; pass=$((pass+1));
else printf '  FAIL  工作区有未提交改动\n'; git status --short | head -5; fail=$((fail+1)); fi

echo "[verify-fast] 文档与契约门禁"
check "文档一致性（跨文档同值 + 与现实对账 + 章节齐备）" python3 scripts/check-doc-consistency.py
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

echo "[verify-fast] 维护模式全局写拦截"
# MaintenanceGate 只接在**一处**（Routing.kt 的全局 intercept）。它决定"维护模式下能不能写"，
# 一旦被重构掉，145 条写路由里只有十几条还留着逐路由守卫——表现为"开了维护模式照样能发动态"。
# 全量测试要 25 分钟才发现，这里用 grep 在 CI 秒级兜住。
# 注意：**不能只 grep 字符串**。第一版写成 `grep -q 'MaintenanceGate.shouldBlock'`，
# 结果把它改成 `if (false && MaintenanceGate.shouldBlock(...))` 之后仍然 PASS ——
# 那是一条**永远抓不到禁用**的检查（本会话第 9 次注入式实测把它抓出来了）。
# 现在要求：存在一行**真正生效**的调用——不整行被注释、也没有被 `false &&` 短路。
gate_out=$(python3 - <<'PYEOF'
import re, sys
path = 'server/src/main/kotlin/com/maodouchat/server/plugins/Routing.kt'
try:
    lines = open(path, encoding='utf-8').read().splitlines()
except OSError:
    print('MISSING_FILE'); sys.exit(0)
for line in lines:
    if 'MaintenanceGate.shouldBlock' not in line:
        continue
    stripped = line.strip()
    if stripped.startswith('//') or stripped.startswith('*'):
        continue
    if re.search(r'false\s*&&\s*MaintenanceGate', stripped):
        continue
    print('OK'); sys.exit(0)
print('NOT_WIRED')
PYEOF
)
case "$gate_out" in
  OK) printf '  PASS  维护模式全局写拦截生效（Routing.kt 有未被注释/未短路的 MaintenanceGate.shouldBlock 调用）\n'; pass=$((pass+1));;
  *) printf '  FAIL  维护模式全局写拦截被摘除/注释/短路（%s）；这会让"维护中"仍能写\n' "$gate_out"; fail=$((fail+1));;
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

echo "[verify-fast] 写端点限流棘轮"
# 新出现的"会写数据但没有限流"的写端点必须显式登记理由（见 scripts/write-endpoint-limits-allowlist.txt）。
# 背景：Round 317 用同样的扫描发现 legacy 投票三个写端点（含会扇出广播给全群的"创建投票"）零配额。
if lim_out=$(python3 scripts/check-write-endpoint-limits.py 2>&1); then
  printf '  PASS  写端点限流棘轮未松动（%s）\n' "$(printf '%s' "$lim_out" | tail -1)"; pass=$((pass+1))
else
  printf '  FAIL  出现未登记的无限流写端点：\n%s\n' "$lim_out"; fail=$((fail+1))
fi

echo "[verify-fast] 错误码测试覆盖棘轮"
# 错误码是对外契约（客户端按 code 分支）。新 code 没有测试引用即失败，除非在基线里显式登记。
if ec_out=$(python3 scripts/check-error-code-coverage.py 2>&1); then
  printf '  PASS  错误码覆盖棘轮未松动（%s）\n' "$(printf '%s' "$ec_out" | tail -1)"; pass=$((pass+1))
else
  printf '  FAIL  出现无测试引用的新错误码：\n%s\n' "$ec_out"; fail=$((fail+1))
fi

echo "[verify-fast] shell 脚本变量花括号"
# `$VAR` 紧跟全角标点会被 bash 当成变量名的一部分，在 set -u 下崩成 unbound variable——
# 本会话踩过两次，且都只在"提示/错误分支"上触发（正常路径永远看不到）。
if sh_out=$(python3 scripts/check-shell-var-braces.py 2>&1); then
  printf '  PASS  %s\n' "$(printf '%s' "$sh_out" | tail -1)"; pass=$((pass+1))
else
  printf '  FAIL  shell 脚本存在 $VAR+全角标点隐患：\n%s\n' "$sh_out"; fail=$((fail+1))
fi

echo "[verify-fast] 请求体读取限量"
# 全局体积拦截只看 Content-Length，chunked 请求可绕过；真正的防线是"读的时候限量"。
if br_out=$(python3 scripts/check-unbounded-body-reads.py 2>&1); then
  printf '  PASS  %s\n' "$(printf '%s' "$br_out" | tail -1)"; pass=$((pass+1))
else
  printf '  FAIL  出现无界请求体读取：\n%s\n' "$br_out"; fail=$((fail+1))
fi

echo "[verify-fast] 辅助脚本语法"
# scripts/ 下的 sh/py 至少得能通过 bash -n / py_compile —— 本会话里"提示分支写坏"的脚本
# 曾静默存在约十轮没人发现（smoke-app-image.sh 多了一个 fi）。
if ss_out=$(python3 scripts/check-script-syntax.py 2>&1); then
  printf '  PASS  %s\n' "$(printf '%s' "$ss_out" | tail -1)"; pass=$((pass+1))
else
  printf '  FAIL  辅助脚本语法错误：\n%s\n' "$ss_out"; fail=$((fail+1))
fi

echo "[verify-fast] 文档引用的仓库路径"
# 文档里写 `bot/routes/Xxx.kt` / `scripts/foo.sh` 这类路径，读的人会去打开它；
# 文件被改名/删除后路径烂在文档里，会直接变成"文档不可信"。
if dp_out=$(python3 scripts/check-doc-path-refs.py 2>&1); then
  printf '  PASS  %s\n' "$(printf '%s' "$dp_out" | tail -1)"; pass=$((pass+1))
else
  printf '  FAIL  文档引用了不存在的仓库路径：\n%s\n' "$dp_out"; fail=$((fail+1))
fi

echo "[verify-fast] 报告快照新鲜度"
# 最终报告头部写着"快照 HEAD xxxxx"，本会话发现它还停在 300+ 提交之前——打开第一屏就在说谎。
if sf_out=$(python3 scripts/check-doc-snapshot-freshness.py 2>&1); then
  printf '  PASS  %s\n' "$(printf '%s' "$sf_out" | tail -1)"; pass=$((pass+1))
else
  printf '  FAIL  %s\n' "$sf_out"; fail=$((fail+1))
fi

echo "[verify-fast] 被忽略的测试必须写明理由"
if ig_out=$(python3 scripts/check-ignored-tests-have-reasons.py 2>&1); then
  printf '  PASS  %s\n' "$(printf '%s' "$ig_out" | tail -1)"; pass=$((pass+1))
else
  printf '  FAIL  %s\n' "$ig_out"; fail=$((fail+1))
fi

echo
printf '[verify-fast] 通过 %d 项，失败 %d 项\n' "$pass" "$fail"
[ "$fail" -eq 0 ]
