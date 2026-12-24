#!/usr/bin/env bash
# 闸门"活性"自检：对每个静态检查**制造一次真实违规**，断言它确实会红。
#
# 为什么需要：本会话已经三次遇到"判据在自己没测的那条路径上不生效"——
#   ① 错误码提取漏了位置参数写法；② 写端点扫描漏了嵌套 route 前缀；③ 新鲜度判据用绝对路径调用时死分支。
# 三次的共同症状都是**输出"通过"**。一个永远通过的闸门比没有闸门更危险：它会让人以为有保护。
#
# 做法：每个用例
#   1) 写入一处**必然违规**的临时内容（优先用新增临时文件，避免改动既有文件）；
#   2) 跑对应检查器，**要求它以非 0 退出**；
#   3) 用 trap 保证无论如何都清干净。
# 用例之间互不影响；全部通过才返回 0。
#
# 用法：bash scripts/verify-gate-liveness.sh
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"; cd "$ROOT"

PASS=0; FAIL=0
CLEANUP=()
cleanup() { for f in "${CLEANUP[@]:-}"; do [[ -n "$f" ]] && rm -f "$f"; done; }
trap cleanup EXIT

ok()   { printf '  PASS  %s\n' "$1"; PASS=$((PASS+1)); }
bad()  { printf '  FAIL  %s\n' "$1"; FAIL=$((FAIL+1)); }

# expect_red <名称> <检查器命令> —— 要求这条命令现在必须失败
expect_red() {
  local name="$1"; shift
  if "$@" >/tmp/gate-liveness.out 2>&1; then
    bad "${name}（检查器仍然通过 → 这个闸门对违规无感）"
    sed -n '1,3p' /tmp/gate-liveness.out | sed 's/^/        /'
  else
    ok "${name}（如实失败）"
  fi
}

echo "[liveness] 写端点限流棘轮"
TMP_ROUTE="server/src/main/kotlin/com/maodouchat/server/plugins/__LivenessProbeRoutes.kt"
cat > "$TMP_ROUTE" <<'KT'
package com.maodouchat.server.plugins
// 活性探针：一个**会写库但没有任何限流**的写端点，棘轮必须报它未登记。
internal fun Route.livenessProbeRoutes() {
    post("/api/__liveness_probe") {
        repository.insert()
    }
}
KT
CLEANUP+=("$TMP_ROUTE")
expect_red "写端点棘轮" python3 scripts/check-write-endpoint-limits.py
rm -f "$TMP_ROUTE"

echo "[liveness] 错误码覆盖棘轮"
TMP_CODE="server/src/main/kotlin/com/maodouchat/server/plugins/__LivenessProbeCode.kt"
cat > "$TMP_CODE" <<'KT'
package com.maodouchat.server.plugins
// 活性探针：一个没人测过、也没登记基线的新错误码。
internal fun livenessProbeCode() = ErrorResponse("probe", "LIVENESS_PROBE_UNREGISTERED")
KT
CLEANUP+=("$TMP_CODE")
expect_red "错误码棘轮" python3 scripts/check-error-code-coverage.py
rm -f "$TMP_CODE"

echo "[liveness] 请求体限量检查"
TMP_BODY="server/src/main/kotlin/com/maodouchat/server/plugins/__LivenessProbeBody.kt"
cat > "$TMP_BODY" <<'KT'
package com.maodouchat.server.plugins
// 活性探针：用无界方式读请求体，检查器必须报它。
internal suspend fun livenessProbeBody(call: io.ktor.server.application.ApplicationCall) =
    call.receiveText()
KT
CLEANUP+=("$TMP_BODY")
expect_red "请求体限量检查" python3 scripts/check-unbounded-body-reads.py
rm -f "$TMP_BODY"

echo "[liveness] 辅助脚本语法检查"
TMP_BROKEN="scripts/__liveness_broken.sh"
printf '#!/usr/bin/env bash\nif true; then\n  echo x\n' > "$TMP_BROKEN"   # 故意少一个 fi
CLEANUP+=("$TMP_BROKEN")
expect_red "脚本语法检查" python3 scripts/check-script-syntax.py
rm -f "$TMP_BROKEN"

echo "[liveness] 报告快照新鲜度"
cp docs/rescue-final-report.md /tmp/liveness-report.bak
python3 - <<'PYX'
import pathlib, re
p = pathlib.Path('docs/rescue-final-report.md'); s = p.read_text(encoding='utf-8')
p.write_text(re.sub(r'HEAD\s*`[0-9a-f]{7,40}`', 'HEAD `0000000`', s, count=1), encoding='utf-8')
PYX
expect_red "报告快照新鲜度" python3 scripts/check-doc-snapshot-freshness.py
cp /tmp/liveness-report.bak docs/rescue-final-report.md

echo "[liveness] 忽略测试的理由检查"
TMP_IGN="server/src/test/kotlin/__LivenessBareIgnoreTest.kt"
printf 'package com.maodouchat.liveness\nimport org.junit.Ignore\nclass L {\n    @Ignore\n    fun x() {}\n}\n' > "$TMP_IGN"
CLEANUP+=("$TMP_IGN")
expect_red "忽略测试理由检查" python3 scripts/check-ignored-tests-have-reasons.py
rm -f "$TMP_IGN"

echo "[liveness] 文档路径引用检查"
cp docs/rescue-acceptance-matrix.md /tmp/liveness-matrix2.bak
printf '\n- 见 `scripts/__liveness_missing_path.sh`\n' >> docs/rescue-acceptance-matrix.md
expect_red "文档路径引用检查" python3 scripts/check-doc-path-refs.py
cp /tmp/liveness-matrix2.bak docs/rescue-acceptance-matrix.md

echo "[liveness] shell 变量花括号检查"
TMP_SH="scripts/__liveness_probe.sh"
# 探针内容用 printf 拼出来：如果在**本文件里**直接写出那个隐患，检查器会先在本文件上报错
# （而检查器本身是对的——它扫的就是 scripts/*.sh）。用 `$%s` 拆开即可。
printf '#!/usr/bin/env bash\nX=1\necho "值为 $%s，后面跟全角逗号"\n' 'X' > "$TMP_SH"
CLEANUP+=("$TMP_SH")
expect_red "shell 花括号检查" python3 scripts/check-shell-var-braces.py
rm -f "$TMP_SH"

echo "[liveness] 文档一致性（已退役陈述黑名单）"
cp docs/rescue-acceptance-matrix.md /tmp/liveness-matrix.bak
printf '\n- 12 个模块（活性探针注入的过期陈述）\n' >> docs/rescue-acceptance-matrix.md
expect_red "文档一致性黑名单" python3 scripts/check-doc-consistency.py
cp /tmp/liveness-matrix.bak docs/rescue-acceptance-matrix.md

echo
printf '[liveness] 通过 %d 项，失败 %d 项\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ]
