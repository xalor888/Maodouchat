#!/usr/bin/env bash
# OIDC「浏览器 → App 回跳」在真实 Android 运行时上的端到端验证。
#
# 复核意见曾指出：「OIDC 也未做**真机浏览器到 App** 的端到端验证」，而单测（Robolectric）
# 证明不了这一段——它验的是**系统级的 Intent 分发**。本脚本把它变成可复跑的一条命令：
#
#   起一个本地假 IdP（/authorize 直接 302 到 maodouchat://oidc?oidc_code=…）
#     → 在模拟器里用 Chrome 打开 authorize URL
#     → Chrome 收到 302 后**跨应用**拉起 com.maodouchat/.MainActivity（BROWSABLE）
#     → 断言 logcat 里出现该 Intent，且全程无 FATAL
#
# 前置：一台已启动的模拟器（`emulator -avd kd2 -no-window …`）与已安装的 app-debug.apk。
# 用法：bash scripts/oidc-browser-handoff-e2e.sh
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

PKG="com.maodouchat"
FAIL=0
ok()   { printf '  ok   %s\n' "$1"; }
bad()  { printf '  FAIL %s\n' "$1"; FAIL=$((FAIL+1)); }

command -v adb >/dev/null || { echo "[oidc-e2e] 找不到 adb"; exit 2; }
# 同上：无设备时 `adb wait-for-device` 会永久阻塞，必须限时
timeout 15 adb wait-for-device >/dev/null 2>&1 || { echo "[oidc-e2e] SKIP 没有可用模拟器（环境不具备）"; exit 3; }
BOOT=$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')
[[ "$BOOT" == "1" ]] || { echo "[oidc-e2e] SKIP 模拟器未就绪（sys.boot_completed=${BOOT}）"; exit 3; }
ok "模拟器就绪（$(adb shell getprop ro.build.version.sdk | tr -d '\r') / $(adb shell getprop ro.product.cpu.abi | tr -d '\r')）"

# **浏览器前置**：这条用例验的是"真浏览器收到 302 后跨应用拉起 App"，没有浏览器就无从验起。
# 返回 **3 = 环境不具备**（与 verify-all 的 SKIP 约定一致），而不是让它在 60 秒后假失败——
# CI 的模拟器镜像不一定带 Chrome，这里必须区分"没验"和"验失败"。
if ! adb shell pm list packages 2>/dev/null | grep -q "^package:com.android.chrome$"; then
  echo "[oidc-e2e] SKIP 该镜像未安装 Chrome，无法验证浏览器跨应用回跳"
  exit 3
fi

# **总是重装**，不只是"没装才装"：模拟器是复用的，老 APK 会一直待在上面，
# 于是"浏览器→App 回跳 PASS"可能验的是几周前的客户端（Round 329 在 app-image 上刚踩过同一个坑）。
# `adb install -r` 是幂等的，多花几秒。
if [[ ! -f app/build/outputs/apk/debug/app-debug.apk ]]; then
  echo "[oidc-e2e] 缺少 app-debug.apk，先跑 ./gradlew :app:assembleDebug"; exit 2
fi
adb install -r app/build/outputs/apk/debug/app-debug.apk >/dev/null 2>&1 \
  || { echo "[oidc-e2e] 安装失败"; exit 2; }
ok "${PKG} 已安装当前构建（强制重装，避免拿旧 APK 验证新代码）"

# Chrome 首次运行会卡在 FirstRunActivity，导致根本走不到 302。写命令行开关跳过 FRE。
adb root >/dev/null 2>&1; sleep 2
adb shell 'echo "chrome --disable-fre --no-default-browser-check --no-first-run" > /data/local/tmp/chrome-command-line' >/dev/null 2>&1
adb shell am force-stop com.android.chrome >/dev/null 2>&1
ok "Chrome 首次运行已跳过"

PORT="$(python3 - <<'PYPORT'
import socket
s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()
PYPORT
)"
IDP_LOG="$ROOT/build/oidc-e2e-idp.log"; mkdir -p "$(dirname "$IDP_LOG")"
python3 - "$PORT" > "$IDP_LOG" 2>&1 <<'PYIDP' &
import http.server, socketserver, sys, urllib.parse
PORT = int(sys.argv[1])
class H(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        u = urllib.parse.urlparse(self.path)
        if u.path == "/authorize":
            q = urllib.parse.parse_qs(u.query)
            state = q.get("state", [""])[0]
            target = "maodouchat://oidc?oidc_code=HANDOFF123"
            if state: target += f"&state={state}"
            self.send_response(302); self.send_header("Location", target); self.end_headers()
        else:
            self.send_response(200); self.send_header("Content-Type","text/plain"); self.end_headers()
            self.wfile.write(b"fake idp")
    def log_message(self, *a): pass
socketserver.TCPServer.allow_reuse_address = True
with socketserver.TCPServer(("0.0.0.0", PORT), H) as s: s.serve_forever()
PYIDP
IDP_PID=$!
cleanup() { kill "$IDP_PID" 2>/dev/null || true; }
trap cleanup EXIT
sleep 2
ok "假 IdP 已在 10.0.2.2:$PORT 就绪"

adb logcat -c >/dev/null 2>&1
adb shell am start -a android.intent.action.VIEW -d "http://10.0.2.2:$PORT/authorize?state=e2e" >/dev/null 2>&1
ok "已在 Chrome 中打开 authorize URL，等待跨应用回跳"

HANDOFF=""
for _ in $(seq 1 30); do
  HANDOFF=$(adb logcat -d 2>/dev/null | grep -E "ActivityTaskManager: START.*BROWSABLE.*maodouchat://oidc.*cmp=$PKG/" | tail -1)
  [[ -n "$HANDOFF" ]] && break
  sleep 2
done

if [[ -n "$HANDOFF" ]]; then
  ok "logcat 出现浏览器 → App 的 BROWSABLE 回跳：cmp=$PKG/.MainActivity"
else
  bad "未观察到浏览器 → App 的回跳（Chrome 可能仍停在首次运行或未加载 302）"
fi

FATAL=$(adb logcat -d 2>/dev/null | grep -c "FATAL EXCEPTION" || true)
if [[ "$FATAL" == "0" ]]; then ok "全程无 FATAL EXCEPTION"; else bad "出现 $FATAL 条 FATAL EXCEPTION"; fi

echo
if [[ "$FAIL" -eq 0 ]]; then echo "[oidc-e2e] PASS"; else echo "[oidc-e2e] FAIL ($FAIL)"; fi
[[ "$FAIL" -eq 0 ]]
