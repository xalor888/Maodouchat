#!/usr/bin/env bash
# 缺陷回归套件：一条命令跑完审计发现的 4 条缺陷，逐条打印 RED / GREEN。
#
# 对应文档：docs/defects-audit.md
#   D2  发送失败泄漏内部错误码      SendFailureMessageMapperTest
#   D3  PNG 图片被拒                PngAttachmentPolicyTest
#   D4  「+」菜单全部只切 Tab       ChatListFabRoutingTest
#   D7  草稿前缀与正文粘连          DraftPrefixFormatTest
#
# RED   = 缺陷仍在（测试按预期失败）——这是修复前应有的状态
# GREEN = 缺陷已修（测试通过）
# 用 @Ignore 标记的测试不算 GREEN，单独报 IGNORED，避免「跳过 = 修好」的假绿。
#
# 用法：
#   scripts/regression-audit.sh            # 只跑这四个类
#   scripts/regression-audit.sh --offline  # 离线（默认就带 --offline）
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root"

# Gradle 8.14 不支持 JDK 27（会在配置阶段直接 BUILD FAILED: 27.0.1.1）。
# 仓库要求 JDK 21；有就自动切过去。
if [ -z "${JAVA_HOME:-}" ] || ! "${JAVA_HOME}/bin/java" -version 2>&1 | grep -q 'version "21'; then
  if java21="$(/usr/libexec/java_home -v 21 2>/dev/null)"; then
    export JAVA_HOME="$java21"
  fi
fi

REPORT="app/build/reports/tests/testDebugUnitTest"
RESULTS="app/build/test-results/testDebugUnitTest"
CLASSES=(
  "com.maodouchat.regression.SendFailureMessageMapperTest"
  "com.maodouchat.regression.PngAttachmentPolicyTest"
  "com.maodouchat.regression.ChatListFabRoutingTest"
  "com.maodouchat.regression.DraftPrefixFormatTest"
)
DEFECTS=(
  "D2  发送失败泄漏内部错误码 signal_local_crypto_not_ready"
  "D3  PNG 图片被拒（只认 JPEG 魔数）"
  "D4  「+」菜单 Start group chat / New channel 只切通讯录 Tab"
  "D7  草稿前缀与正文粘连 Draftaudit test 001"
)

echo "==> 运行缺陷回归套件（离线）…"
./gradlew :app:testDebugUnitTest --offline --console=plain \
  $(printf -- '--tests %s ' "${CLASSES[@]}") > /tmp/regression-audit-gradle.log 2>&1
gradle_status=$?

if [ $gradle_status -ne 0 ] && ! ls "$RESULTS" >/dev/null 2>&1; then
  echo
  echo "✋ 编译/配置失败，无法得到测试结果。看日志：/tmp/regression-audit-gradle.log"
  grep -E 'error:|Error:|What went wrong' -A3 /tmp/regression-audit-gradle.log | head -30
  exit 1
fi

# 从 JUnit XML 里读每个类的 tests / failures / errors / skipped。
python3 - "$RESULTS" "${CLASSES[@]}" <<'PY'
import sys, os, glob
import xml.etree.ElementTree as ET

results_dir, classes = sys.argv[1], sys.argv[2:]

def summarize(fqcn):
    path = os.path.join(results_dir, f"TEST-{fqcn}.xml")
    if not os.path.exists(path):
        return None
    root = ET.parse(path).getroot()
    tests = int(root.get("tests", 0))
    failures = int(root.get("failures", 0))
    errors = int(root.get("errors", 0))
    skipped = int(root.get("skipped", 0))
    messages = []
    for case in root.iter("testcase"):
        for bad in list(case.findall("failure")) + list(case.findall("error")):
            msg = (bad.get("message") or "").strip().splitlines()
            if msg:
                messages.append((case.get("name"), msg[0][:160]))
    return tests, failures, errors, skipped, messages

statuses = {}
for fqcn in classes:
    s = summarize(fqcn)
    if s is None:
        statuses[fqcn] = ("NO-RESULT", 0, [])
        continue
    tests, failures, errors, skipped, messages = s
    if failures or errors:
        verdict = "RED"
    elif tests and skipped == tests:
        verdict = "IGNORED"
    elif tests == 0:
        verdict = "NO-RESULT"
    else:
        verdict = "GREEN"
    statuses[fqcn] = (verdict, failures + errors, messages)

order = ["SendFailureMessageMapperTest", "PngAttachmentPolicyTest",
         "ChatListFabRoutingTest", "DraftPrefixFormatTest"]
labels = {"SendFailureMessageMapperTest": "D2  内部错误码泄漏",
          "PngAttachmentPolicyTest": "D3  PNG 图片被拒",
          "ChatListFabRoutingTest": "D4  「+」菜单只切 Tab",
          "DraftPrefixFormatTest": "D7  草稿前缀粘连"}

print()
print(f"{'缺陷':<28}{'测试类':<36}{'状态':<10}失败数")
print("-" * 84)
for fqcn in classes:
    short = fqcn.rsplit(".", 1)[-1]
    verdict, bad, _ = statuses[fqcn]
    print(f"{labels.get(short, short):<28}{short:<36}{verdict:<10}{bad}")

print()
reds = [f.rsplit('.',1)[-1] for f in classes if statuses[f][0] == "RED"]
greens = [f.rsplit('.',1)[-1] for f in classes if statuses[f][0] == "GREEN"]
ignored = [f.rsplit('.',1)[-1] for f in classes if statuses[f][0] == "IGNORED"]

if reds:
    print("仍存在缺陷（RED）：")
    for fqcn in classes:
        short = fqcn.rsplit(".", 1)[-1]
        if short not in reds:
            continue
        print(f"  · {labels.get(short, short)}")
        for name, msg in statuses[fqcn][2][:2]:
            print(f"      {name}: {msg}")
if greens:
    print("已修复（GREEN）：" + "、".join(labels.get(g, g) for g in greens))
if ignored:
    print("被跳过（IGNORED，不算修复）：" + "、".join(labels.get(i, i) for i in ignored))

if reds:
    print()
    print(f"结论：{len(reds)} 条缺陷仍存在，{len(greens)} 条已修复。")
    sys.exit(1)
print()
print(f"结论：全部 {len(greens)} 条已修复。")
PY
exit $?
