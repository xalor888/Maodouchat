#!/usr/bin/env bash
# 汇总 Compose 编译器指标（skippable / restartable / 各模块重启率）。
#
# 用法：
#   ./scripts/compose-metrics.sh
#
# 首次运行会带 -Pmaodou.composeMetrics=true 重新编译 :app（约 2 分钟），
# 产物在 app/build/compose-metrics/debug/Maodouchat:app_debug-module.json。
set -euo pipefail
cd "$(dirname "$0")/.."

jdk=""
for c in \
  "${JAVA_HOME_21:-}" \
  "/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home" \
  "/usr/local/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home" \
  "/Applications/Android Studio.app/Contents/jbr/Contents/Home"; do
  if [ -n "$c" ] && [ -x "$c/bin/java" ]; then jdk="$c"; break; fi
done
[ -n "$jdk" ] || { echo "错误：找不到 JDK 21" >&2; exit 1; }
export JAVA_HOME="$jdk"

if [ ! -f "app/build/compose-metrics/debug/Maodouchat:app_debug-module.json" ]; then
  echo "生成指标（-Pmaodou.composeMetrics=true）…"
  ./gradlew :app:compileDebugKotlin -Pmaodou.composeMetrics=true \
    --rerun-tasks --no-build-cache --max-workers=2 --console=plain >/dev/null
fi

python3 - <<'PY'
import glob, json, os
files = sorted(glob.glob("app/build/compose-metrics/*/*-module.json"))
if not files:
    raise SystemExit("没有找到 *-module.json，先跑一次带 -Pmaodou.composeMetrics=true 的编译")
print(f"{'module':<28}{'composables':>12}{'skippable':>11}{'skip%':>8}{'restartable':>13}{'restart%':>10}")
tot = {"t": 0, "s": 0, "r": 0}
for f in files:
    d = json.load(open(f))
    t, s, r = d["totalComposables"], d["skippableComposables"], d["restartableComposables"]
    tot["t"] += t; tot["s"] += s; tot["r"] += r
    name = os.path.basename(f).replace("-module.json", "")
    print(f"{name:<28}{t:>12}{s:>11}{s/t*100:>7.1f}%{r:>13}{r/t*100:>9.1f}%")
print("-" * 82)
t, s, r = tot["t"], tot["s"], tot["r"]
print(f"{'合计':<26}{t:>12}{s:>11}{s/t*100:>7.1f}%{r:>13}{r/t*100:>9.1f}%")
print()
print(f"不可跳过 composable：{t - s} / {t}（{(t-s)/t*100:.1f}%）")
d = json.load(open(files[0]))
print(f"参数：稳定 {d['knownStableArguments']} / 不稳定 {d['knownUnstableArguments']} / 未知 {d['unknownStableArguments']}")
print(f"类：显式 @Immutable/@Stable {d['markedStableClasses']}，推断稳定 {d['inferredStableClasses']}，"
      f"推断不稳定 {d['inferredUnstableClasses']}，不确定 {d['inferredUncertainClasses']}")
PY
