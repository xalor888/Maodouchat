#!/usr/bin/env bash
# 渲染性能回归基线：一条命令跑完 JVM 重组计数 + 设备首帧/滚动帧统计，输出一张表。
#
# 用法：
#   ./scripts/measure-render.sh                 # 只跑 JVM（无设备也能跑）
#   ./scripts/measure-render.sh --device emulator-5556
#   ./scripts/measure-render.sh --device emulator-5556 --device-tests
#
# --device-tests 会安装 debug/androidTest APK 并跑 RenderFirstFrameDeviceTest /
# RenderScrollJankDeviceTest / StreamingCursorDeviceTest（约 2–3 分钟）。
# 默认拒绝 68d27120（真机）与 emulator-5558（共享实例），必须显式 --device 指定。
set -euo pipefail
cd "$(dirname "$0")/.."

device=""
run_device_tests=0
cold_start_runs=5
while [[ $# -gt 0 ]]; do
  case "$1" in
    --device) device="${2:?--device 需要 serial}"; shift 2 ;;
    --device-tests) run_device_tests=1; shift ;;
    --cold-start-runs) cold_start_runs="${2:?}"; shift 2 ;;
    -h|--help) sed -n '2,14p' "$0"; exit 0 ;;
    *) echo "未知参数：$1" >&2; exit 1 ;;
  esac
done

jdk=""
for c in \
  "${JAVA_HOME_21:-}" \
  "/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home" \
  "/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
  "/Library/Java/JavaVirtualMachines/temurin-21.jdk/Contents/Home"; do
  if [[ -n "$c" && -x "$c/bin/java" ]]; then jdk="$c"; break; fi
done
[[ -n "$jdk" ]] || { echo "错误：找不到 JDK 21" >&2; exit 1; }
export JAVA_HOME="$jdk"

report_dir="build/reports/render"
mkdir -p "$report_dir"
jvm_tsv="$report_dir/jvm-baseline.tsv"
device_tsv="$report_dir/device-baseline.tsv"
rm -f "$jvm_tsv" "$device_tsv"

# 宿主机负载：设备毫秒（尤其 FrameMetrics 的 P90/P99）在共享宿主上会被调度延迟支配，
# 高负载时的读数没有分辨力（见 docs/render-performance.md §9.1 的 UNKNOWN_DELAY 拆解）。
# 这里把测量窗口开始/结束的 1 分钟 load 记下来，按「每核 load」判定可信度并写进报告。
host_cpu_count() {
  if command -v nproc >/dev/null 2>&1; then nproc
  elif command -v sysctl >/dev/null 2>&1; then sysctl -n hw.ncpu
  else getconf _NPROCESSORS_ONLN 2>/dev/null || echo 1
  fi
}
host_load_1m() {
  if command -v sysctl >/dev/null 2>&1; then
    sysctl -n vm.loadavg 2>/dev/null | awk '{print $2}'
  else
    awk '{print $1}' /proc/loadavg 2>/dev/null || echo ""
  fi
}
cpus="$(host_cpu_count)"
load_start="$(host_load_1m)"
echo "宿主负载（测量开始）：load1=${load_start:-?} / ${cpus} 核"

echo "== JVM 重组基线（Robolectric，GPU 无关） =="
MAODOU_RENDER_REPORT="$PWD/$jvm_tsv" ./gradlew :app:testDebugUnitTest \
  --tests 'com.maodouchat.perf.RenderBaselineReportTest' \
  --tests 'com.maodouchat.perf.BottomNavSwitchRecompositionTest' \
  --tests 'com.maodouchat.perf.TabPagerPrecomposeTest' \
  --tests 'com.maodouchat.perf.ChatDetailRowCompositionBudgetTest' \
  --tests 'com.maodouchat.perf.ChatDetailRowSelectionRecompositionTest' \
  --tests 'com.maodouchat.perf.SwipeReplyRecompositionTest' \
  --tests 'com.maodouchat.perf.RailAndCapsuleTabSwitchTest' \
  --tests 'com.maodouchat.perf.ContactsBaselineTest' \
  --tests 'com.maodouchat.perf.PageBaselinesTest' \
  --rerun --max-workers=2 --console=plain >/dev/null

if [[ -z "$device" ]]; then
  echo "（未指定 --device，跳过设备侧）"
else
  case "$device" in
    68d27120|emulator-5558)
      echo "错误：$device 是保留设备（真机 / 共享实例），请换一台" >&2; exit 1 ;;
  esac
  if ! adb -s "$device" get-state >/dev/null 2>&1; then
    echo "错误：设备 $device 不在线" >&2; exit 1
  fi

  echo "== 冷启动（$cold_start_runs 次，force-stop 后 am start -W） =="
  times=()
  for ((i = 1; i <= cold_start_runs; i++)); do
    adb -s "$device" shell am force-stop com.maodouchat
    ms=$(adb -s "$device" shell am start -W -n com.maodouchat/.MainActivity 2>/dev/null \
      | awk '/TotalTime/{print $2}')
    times+=("$ms")
    echo "  run$i: ${ms}ms"
    sleep 1
  done
  sorted=($(printf '%s\n' "${times[@]}" | sort -n))
  median="${sorted[$(( ${#sorted[@]} / 2 ))]}"
  printf 'metric\tvalue\tunit\tmethod\tnote\n' > "$device_tsv"
  printf 'cold_start_median\t%s\tms\tdevice-am-start\tmedian of %s\n' "$median" "$cold_start_runs" >> "$device_tsv"

  if [[ "$run_device_tests" = 1 ]]; then
    echo "== 设备测试（安装 APK + am instrument） =="
    ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest --max-workers=2 --console=plain >/dev/null
    adb -s "$device" install -r -d app/build/outputs/apk/debug/app-debug.apk >/dev/null
    adb -s "$device" install -r -d app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk >/dev/null
    adb -s "$device" shell rm -f /sdcard/Android/data/com.maodouchat/files/device-baseline.tsv
    for cls in \
      com.maodouchat.perf.RenderFirstFrameDeviceTest \
      com.maodouchat.perf.RenderScrollJankDeviceTest \
      com.maodouchat.perf.RenderRowLayersDeviceTest \
      com.maodouchat.perf.StreamingCursorDeviceTest; do
      adb -s "$device" shell am instrument -w -e class "$cls" \
        com.maodouchat.test/androidx.test.runner.AndroidJUnitRunner >/dev/null
    done
    adb -s "$device" pull /sdcard/Android/data/com.maodouchat/files/device-baseline.tsv "$device_tsv.tmp" >/dev/null
    tail -n +2 "$device_tsv.tmp" >> "$device_tsv"
    rm -f "$device_tsv.tmp"
    mkdir -p docs/screenshots/render-r7
    adb -s "$device" pull /sdcard/Android/data/com.maodouchat/files/render-r7/. docs/screenshots/render-r7/ >/dev/null 2>&1 || true
  fi
fi

load_end="$(host_load_1m)"
printf '%s\n%s\n%s\n' "${load_start:-}" "${load_end:-}" "$cpus" > "$report_dir/load.txt"
echo "宿主负载（测量结束）：load1=${load_end:-?} / ${cpus} 核"

python3 - "$jvm_tsv" "$device_tsv" "$report_dir/load.txt" <<'PY'
import sys, os

labels = {
    "cold_start_median": ("冷启动（5 次中位）", "ms"),
    "chatlist_first_frame": ("会话列表首帧（墙钟）", "ms"),
    "chatlist_first_frame_gpu": ("会话列表首帧（GPU TOTAL_DURATION）", "ms"),
    "chatlist_scroll_jank": ("会话列表滚动 20 行：>33ms 帧占比", "%"),
    "chatlist_scroll_jank_p50": ("会话列表滚动 20 行 P50", "ms"),
    "chatlist_scroll_jank_p90": ("会话列表滚动 20 行 P90", "ms"),
    "chatlist_scroll_jank_p99": ("会话列表滚动 20 行 P99", "ms"),
    "chatlist_scroll_20_rows": ("会话列表滚动 20 行重组", "scope"),
    "chatdetail_first_frame": ("聊天详情打开 50 条首帧（墙钟）", "ms"),
    "chatdetail_first_frame_gpu": ("聊天详情打开 50 条首帧（GPU）", "ms"),
    "chatdetail_scroll_jank": ("聊天详情滚动：>33ms 帧占比", "%"),
    "chatdetail_scroll_jank_p50": ("聊天详情滚动 P50", "ms"),
    "chatdetail_scroll_jank_p90": ("聊天详情滚动 P90", "ms"),
    "chatdetail_scroll_jank_p99": ("聊天详情滚动 P99", "ms"),
    "chatdetail_scroll_20_rows": ("聊天详情滚动 20 行重组", "scope"),
    "composer_per_char": ("输入框每字符重组", "scope"),
    "composer_bare_textfield": ("对照：裸 BasicTextField 5 字符", "scope"),
    "composer_compositions_5chars": ("输入 5 字符的组合次数", "次"),
    "tab_switch": ("切换底部 tab 重组（底栏+整页）", "scope"),
    "tab_switch_nav_only": ("切换底部 tab：仅底栏", "scope"),
    "settings_first_frame": ("打开设置页首帧（墙钟）", "ms"),
    "settings_first_frame_gpu": ("打开设置页首帧（GPU）", "ms"),
    "pager_initial_beyond3": ("首帧 pager 组合（预组合 3 页窗口）", "scope"),
    "pager_initial_beyond1": ("首帧 pager 组合（预组合 1 页窗口）", "scope"),
    "pager_initial_beyond0": ("首帧 pager 组合（只当前页，相邻页延后一帧）", "scope"),
    "pager_deferred_first_frame_neighbours": ("首帧已组合的相邻页数", "页"),
    "row_layer_bare_text": ("行层：裸 Text 冷组合", "scope"),
    "row_layer_bubble": ("行层：MessageBubble 冷组合", "scope"),
    "row_layer_message_row": ("行层：ChatMessageRow 冷组合", "scope"),
    "row_layer_timeline_item": ("行层：整行冷组合（含 LazyColumn）", "scope"),
    "swipe_reply_springback_30_frames": ("滑动回复回弹 30 帧重组", "scope"),
    "rail_tab_switch": ("宽屏导航切 tab 重组", "scope"),
    "capsule_tab_switch": ("胶囊 tab 切换重组", "scope"),
    "row_select_toggle": ("切一行选中态重组（装饰层）", "scope"),
    "row_search_highlight_toggle": ("切一行搜索高亮重组（装饰层）", "scope"),
    "row_content_change_control": ("对照：行正文变化重组（应该很高）", "scope"),
    "timeline_select_toggle": ("时间线（3 行）切一行选中态重组", "scope"),
    "timeline_first_selection": ("时间线（3 行）空选 -> 选中一行", "scope"),
    "timeline_select_row8": ("时间线（8 行）切一行选中态重组", "scope"),
    "contacts_row_cold": ("联系人：单行冷组合（含 LazyColumn）", "scope"),
    "contacts_scroll_20_rows": ("联系人列表滚动 20 行重组", "scope"),
    "settings_row_cold": ("设置页：单行冷组合（含 LazyColumn）", "scope"),
    "settings_scroll_20_rows": ("设置页列表滚动 20 行重组", "scope"),
    "explore_row_cold": ("发现页：单行冷组合（PostCard，含 LazyColumn）", "scope"),
    "explore_scroll_20_rows": ("发现页列表滚动 20 行重组", "scope"),
    "groupdetail_row_cold": ("群详情：单行冷组合（MemberRow，含 LazyColumn）", "scope"),
    "groupdetail_scroll_20_rows": ("群详情列表滚动 20 行重组", "scope"),
    "calllog_row_cold": ("通话记录：单行冷组合（CallHistoryRow，含 LazyColumn）", "scope"),
    "calllog_scroll_20_rows": ("通话记录列表滚动 20 行重组", "scope"),
    "rowlayer_bare_text_p90": ("设备：纯 Text 行滚动 P90", "ms"),
    "rowlayer_bubble_p90": ("设备：MessageBubble 行滚动 P90", "ms"),
    "rowlayer_timeline_p90": ("设备：整行滚动 P90", "ms"),
    "streaming_cursor_diff_px": ("流式光标两帧像素差", "px"),
    "streaming_cursor_diff_width": ("流式光标像素差宽度", "px"),
}

rows = []
for path in sys.argv[1:]:
    if not os.path.exists(path):
        continue
    with open(path, encoding="utf-8") as fh:
        header = fh.readline().strip().split("\t")
        for line in fh:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 4:
                continue
            metric, value, unit, method = parts[:4]
            note = parts[4] if len(parts) > 4 else ""
            rows.append((metric, value, unit, method, note))

order = list(labels.keys())
rows.sort(key=lambda r: (order.index(r[0]) if r[0] in order else 999, r[0]))

out = ["# 渲染基线（measure-render.sh）", "", "| 指标 | 值 | 单位 | 方式 | 备注 |", "|---|---|---|---|---|"]
for metric, value, unit, method, note in rows:
    label = labels.get(metric, (metric, unit))[0]
    out.append(f"| {label} | {value} | {unit} | {method} | {note} |")

# ── 测量可信度 ──
# 设备毫秒在共享宿主上会被调度延迟支配：本机实测长帧里 85–90% 是
# FrameMetrics.UNKNOWN_DELAY（主线程没被调度到），layout/draw 全是 0。
# 每核 load ≥ 1 时设备数字只作参考，回归门禁用 JVM 的 scope 计数。
trust_lines = []
try:
    with open(sys.argv[3], encoding="utf-8") as fh:
        load_start, load_end, cpus = (fh.read().splitlines() + ["", "", ""])[:3]
    cpus_n = max(int(cpus or 1), 1)
    def per_core(v):
        try:
            return float(v) / cpus_n
        except (TypeError, ValueError):
            return None
    start_pc = per_core(load_start)
    end_pc = per_core(load_end)
    worst = max([v for v in (start_pc, end_pc) if v is not None], default=None)
    if worst is None:
        verdict = "未知（拿不到 load average）"
    elif worst < 0.7:
        verdict = "可信"
    elif worst < 1.0:
        verdict = "边缘（设备毫秒只作参考）"
    else:
        verdict = "不可信（设备毫秒只作参考，不看 P90/P99）"
    trust_lines = [
        "## 测量可信度",
        "",
        f"- 宿主：{cpus_n} 核；测量开始 load1={load_start or '?'}（{start_pc if start_pc is not None else '?'} /核），"
        f"结束 load1={load_end or '?'}（{end_pc if end_pc is not None else '?'} /核）",
        f"- 判定：**{verdict}**",
        "- 判定口径：每核 1 分钟 load < 0.7 才算可信；≥ 1.0 时设备毫秒被宿主调度支配，"
        "长帧的 85–90% 会是 FrameMetrics.UNKNOWN_DELAY，回归只看 JVM scope 计数。",
        "",
    ]
except OSError:
    trust_lines = ["## 测量可信度", "", "- 未知（没有 load.txt）", ""]

text = "\n".join(out) + "\n"
os.makedirs("build/reports/render", exist_ok=True)
with open("build/reports/render/report.md", "w", encoding="utf-8") as fh:
    fh.write("\n".join(trust_lines) + "\n" + text)
print("\n".join(trust_lines) + text)
PY
