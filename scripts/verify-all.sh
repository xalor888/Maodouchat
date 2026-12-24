#!/usr/bin/env bash
# 全量验收一键跑：把"声称的每一条"变成一次可复跑的执行，最后打一张 PASS/FAIL 表。
#
# 为什么需要它：此前的证据分散在十几个脚本与命令里（快检、四套单测、真 PG/Redis、
# 实网 e2e、模拟器 instrumented、真 homeserver、lite 真部署），复核者要拼起来才能判断。
# 本脚本按阶段顺序跑，任一阶段失败**不中断**（继续跑完，最后统一汇报），
# 需要外部环境的阶段（模拟器 / docker）在缺失时显式 SKIP 而不是假装通过。
#
# 用法：
#   bash scripts/verify-all.sh                 # 默认：核心阶段 + 有环境就带设备/容器阶段
#   SKIP_DEVICE=1 bash scripts/verify-all.sh   # 只跑核心阶段（无模拟器/无 docker 时）
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"; cd "$ROOT"
export JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 21 2>/dev/null || echo "")}"
# FORCE=1：给所有 Gradle 阶段加 --rerun-tasks，强制真跑（默认吃增量缓存，脚本会打印实际用例数）
GRADLE_EXTRA=""
[[ "${FORCE:-0}" == "1" ]] && GRADLE_EXTRA="--rerun-tasks"

RESULTS=(); FAILED=0; DETAIL=""
record() { RESULTS+=("$1|$2|$3|$DETAIL"); [[ "$2" == "FAIL" ]] && FAILED=$((FAILED+1)); }  # SKIP 不计失败

stage() {
  local name="$1"; shift
  DETAIL=""
  printf '\n=== %s\n' "$name"
  local start=$(date +%s) rc=0
  "$@" > "/tmp/verify-all.$(echo "$name" | tr ' /' '__').log" 2>&1 || rc=$?
  local took=$(( $(date +%s) - start ))s
  case "$rc" in
    0)  record "$name" "PASS" "$took"
        printf '  PASS (%s)\n' "$took" ;;
    # 约定：阶段函数返回 3 = 环境不具备（无模拟器 / 无 docker）。这是 SKIP，**不是通过也不是失败**。
    3)  record "$name" "SKIP" "$took"
        printf '  SKIP 环境不具备（无模拟器或无 docker）\n' ;;
    *)  record "$name" "FAIL" "$took"
        printf '  FAIL —— 见 /tmp/verify-all.%s.log\n' "$(echo "$name" | tr ' /' '__')" ;;
  esac
}

s_fast()        { bash scripts/verify-fast.sh; }
s_docs()        { python3 scripts/check-doc-consistency.py; }
s_parity()      { python3 scripts/check-string-parity.py; }
s_events()      { python3 scripts/check-event-kind-alignment.py; }
# 只跑命令是不够的：Gradle 命中 UP-TO-DATE 时会以 0 退出，看起来"通过"其实一行测试都没跑。
# 所以每个测试阶段都要**回读 XML 计数**，并且把计数打进汇总表。
xml_tests() {  # $1 = 目录, 输出 "suites tests fails"
  python3 - "$1" <<'PYX'
import glob, sys, xml.etree.ElementTree as ET
d = sys.argv[1]
ps = glob.glob(f'{d}/**/TEST-*.xml', recursive=True)
t = f = 0
for p in ps:
    r = ET.parse(p).getroot()
    t += int(r.get('tests', 0)); f += int(r.get('failures', 0)) + int(r.get('errors', 0))
print(len(ps), t, f)
PYX
}
require_xml() {  # $1 = 目录, $2 = 最少用例数, $3 = 说明
  read -r suites tests fails <<< "$(xml_tests "$1")"
  printf '  %s: %s suites / %s tests / %s fails\n' "$3" "$suites" "$tests" "$fails"
  DETAIL="${DETAIL}${DETAIL:+ · }$3 $tests/$fails fail"
  [[ "$tests" -ge "$2" && "$fails" -eq 0 ]]
}

s_server()      {
  ( cd server && ../gradlew test testSharedJvm --console=plain -q $GRADLE_EXTRA ) || return 1
  require_xml server/build/test-results/test 1400 "server test" &&
  require_xml server/build/test-results/testSharedJvm 100 "server testSharedJvm"
}
s_client()      {
  ./gradlew :core:test :domain:core:test :feature:matrix:test :app:testDebugUnitTest --console=plain -q $GRADLE_EXTRA || return 1
  require_xml core/model/build/test-results/test 1000 "core" &&
  require_xml app/build/test-results/testDebugUnitTest 6000 "app"
}
s_pg()          {
  ( cd server && POSTGRES_TEST_DATABASE_URL="jdbc:postgresql://127.0.0.1:5432/maodouchat_test?user=$(whoami)" \
      ../gradlew postgresIntegrationTest --console=plain -q $GRADLE_EXTRA ) || return 1
  require_xml server/build/test-results/postgresIntegrationTest 60 "真 PG"
}
s_redis()       {
  # 依赖本机 redis；未启动时先临时起一个，跑完再关（避免"没起 Redis 就判成代码回归"）
  local started=0
  if ! redis-cli ping >/dev/null 2>&1; then
    redis-server --port 6379 --daemonize yes --save '' --appendonly no >/dev/null 2>&1 && started=1 && sleep 2
  fi
  local rc=0
  ( cd server && REDIS_TEST_URL="redis://127.0.0.1:6379/1" ../gradlew redisIntegrationTest --console=plain -q $GRADLE_EXTRA ) || rc=$?
  if [[ "$rc" -eq 0 ]]; then
    require_xml server/build/test-results/redisIntegrationTest 1 "真 Redis" || rc=1
  fi
  [[ "$started" == "1" ]] && redis-cli shutdown nosave >/dev/null 2>&1
  return $rc
}
s_sync_e2e()    { bash scripts/sync-http-e2e.sh; }
# 注意：**不要用 `adb wait-for-device`**——没有设备时它会**永久阻塞**，让整个脚本挂死
# （本脚本第一版就踩了：设备阶段永远不返回，看起来像"还在跑"）。用非阻塞的 `adb get-state` 判活。
device_ready() {
  command -v adb >/dev/null 2>&1 || return 1
  timeout 10 adb get-state 2>/dev/null | grep -q '^device$'
}
# 设备阶段的结果目录会被**下一个设备阶段覆盖**（都写 app/build/outputs/androidTest-results/connected），
# 于是"前一个阶段失败了但看不到是哪条用例"——本轮真实踩到。所以每个阶段跑完先**快照 + 摘要**。
snapshot_device_results() {  # $1 = 标签
  local dst="/tmp/verify-all.device-$1"
  rm -rf "$dst"; mkdir -p "$dst"
  cp -R app/build/outputs/androidTest-results/connected/* "$dst"/ 2>/dev/null || true
  require_xml "$dst" 1 "$1" || return 1
}
s_device_ui()   {
  device_ready || return 3
  ./gradlew :app:connectedDebugAndroidTest --console=plain -q $GRADLE_EXTRA || { snapshot_device_results instrumented-ui && return 1; }
  snapshot_device_results instrumented-ui
}
s_device_e2e()  {
  device_ready || return 3
  bash scripts/two-device-http-e2e.sh
}
s_oidc_handoff(){ device_ready || return 3; bash scripts/oidc-browser-handoff-e2e.sh; }
s_matrix_hs()   { docker info >/dev/null 2>&1 || return 3; bash scripts/matrix-homeserver-e2e.sh; }
s_lite_compose(){ docker info >/dev/null 2>&1 || return 3; bash scripts/lite-compose-e2e.sh; }
# 单文件自解压分发：需要 app-image（( cd server && ../gradlew jpackageImage )，约 3–5 分钟）。
# 没构建就 SKIP（返回 3），不把"没条件验"记成失败。
s_single_file(){
  [[ -d server/build/jpackage/maodouchat-server.app || -d server/build/jpackage/maodouchat-server ]] || return 3
  bash scripts/smoke-single-file.sh
}

FAILED=0
stage "快检 20 项不变量"      s_fast
stage "文档一致性"            s_docs
stage "字符串 parity"         s_parity
stage "事件契约对齐"          s_events
stage "服务端全量（两桶）"    s_server
stage "客户端四模块全量"      s_client
stage "真 PostgreSQL"         s_pg
stage "真 Redis"              s_redis
stage "Phase 4 实网 e2e"      s_sync_e2e

if [[ "${SKIP_DEVICE:-0}" != "1" ]]; then
  stage "模拟器 instrumented UI" s_device_ui
  stage "真客户端↔真服务端 e2e"  s_device_e2e
  stage "OIDC 浏览器→App 回跳"   s_oidc_handoff
  stage "Matrix 真 homeserver"   s_matrix_hs
  stage "lite 单容器真部署"      s_lite_compose
fi

# 单文件分发**不需要设备也不需要 docker**（只要 app-image）；放在设备块之外，
# 否则 SKIP_DEVICE=1 会把一条本可以跑的阶段一起跳掉。
stage "单文件自解压分发"        s_single_file

printf '\n================ 汇总 ================\n'
printf '%-28s %-6s %-6s %s\n' "阶段" "结果" "耗时" "用例/失败"
for row in "${RESULTS[@]}"; do
  IFS='|' read -r n r t d <<< "$row"
  printf '%-28s %-6s %-6s %s\n' "$n" "$r" "$t" "${d:--}"
done
printf '======================================\n'
if [[ "$FAILED" -eq 0 ]]; then echo "[verify-all] 全部通过"; else echo "[verify-all] 失败 $FAILED 个阶段"; fi
[[ "$FAILED" -eq 0 ]]
