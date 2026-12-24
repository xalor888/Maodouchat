#!/usr/bin/env bash
# 自包含单产物（jpackage app-image，自带 JRE）冒烟脚本。
#
# 做三件事：
#   1) 构建 app-image（`server/build/jpackage/`，若已存在则跳过，可用 E2E_REBUILD=1 强制重建）；
#   2) 用 lite 档（`SERVER_PROFILE=lite` + `LITE_EMBEDDED_H2=true`）+ 临时目录 H2 文件库启动该产物；
#   3) 轮询 `/health/ready` 断言 200，并断言 lite 档下 `/admin/stats`、`/api/bot/health` 均 404，
#      最后清理进程与临时目录。
#
# 用法：bash scripts/smoke-app-image.sh
#   APP_IMAGE_PORT=18491  指定端口（默认随机空闲端口）
#   E2E_REBUILD=1         强制重建 app-image
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 21 2>/dev/null || true)}"
if [[ -z "${JAVA_HOME}" || ! -x "${JAVA_HOME}/bin/jpackage" ]]; then
  echo "[app-image] FAIL: 需要带 jpackage 的 JDK 21（JAVA_HOME=${JAVA_HOME}）" >&2
  exit 3
fi
export JAVA_HOME

APP_DIR="$ROOT/server/build/jpackage"
if [[ -d "$APP_DIR/maodouchat-server.app" ]]; then
  LAUNCHER="$APP_DIR/maodouchat-server.app/Contents/MacOS/maodouchat-server"
elif [[ -x "$APP_DIR/maodouchat-server/bin/maodouchat-server" ]]; then
  LAUNCHER="$APP_DIR/maodouchat-server/bin/maodouchat-server"
else
  LAUNCHER=""
fi

if [[ -n "${E2E_REBUILD:-}" || -z "$LAUNCHER" ]]; then
  echo "[app-image] 构建 jpackage app-image（server/build/jpackage）…"
  ( cd server && ../gradlew -q jpackageImage ) || { echo "[app-image] FAIL: jpackageImage 构建失败" >&2; exit 4; }
  if [[ -d "$APP_DIR/maodouchat-server.app" ]]; then
    LAUNCHER="$APP_DIR/maodouchat-server.app/Contents/MacOS/maodouchat-server"
  else
    LAUNCHER="$APP_DIR/maodouchat-server/bin/maodouchat-server"
  fi
fi
[[ -x "$LAUNCHER" ]] || { echo "[app-image] FAIL: 未找到可执行 launcher（${LAUNCHER}）" >&2; exit 4; }

# **陈旧产物警告**：脚本默认复用已有 app-image，很容易"拿一个上周的产物证明本周的代码可用"
# （本会话真实踩到：产物是 12-23 的，HEAD 已走了十几轮改动，默认跑法却照样输出 DONE）。
# 判据见 scripts/lib-artifact-freshness.sh（不比较裸 mtime，避免 touch 造成的误报）。
# shellcheck source=scripts/lib-artifact-freshness.sh
source "$ROOT/scripts/lib-artifact-freshness.sh"
if [[ -z "${E2E_REBUILD:-}" ]]; then
  if reason=$(artifact_is_stale "$LAUNCHER" "$ROOT/server/src/main" "$ROOT/server/build.gradle.kts"); then
    echo "[app-image] WARN 产物陈旧（${reason}），本次冒烟**不能**代表当前代码；" >&2
    echo "[app-image] WARN 要验证当前 HEAD 请用：E2E_REBUILD=1 bash scripts/smoke-app-image.sh" >&2
  fi
fi
fi

if [[ -n "${APP_IMAGE_PORT:-}" ]]; then
  PORT="$APP_IMAGE_PORT"
else
  PORT="$(python3 - <<'PYPORT'
import socket
s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()
PYPORT
)"
fi

TMP_DIR="$(mktemp -d)"
LOG="$ROOT/build/app-image-smoke.log"
mkdir -p "$(dirname "$LOG")"
PID=""

cleanup() {
  if [[ -n "$PID" ]]; then
    kill "$PID" 2>/dev/null || true
    pkill -P "$PID" 2>/dev/null || true
  fi
  local holders
  holders="$(lsof -nP -t -iTCP:"$PORT" -sTCP:LISTEN 2>/dev/null || true)"
  if [[ -n "$holders" ]]; then
    # shellcheck disable=SC2086
    kill $holders 2>/dev/null || true
  fi
  rm -rf "$TMP_DIR"
  sleep 1
}
trap cleanup EXIT INT TERM

SIZE="$(du -sh "$(dirname "$(dirname "$(dirname "$LAUNCHER")")")" 2>/dev/null | awk '{print $1}')"
echo "[app-image] launcher=$LAUNCHER size=${SIZE:-unknown} port=$PORT"

SERVER_PROFILE=lite \
LITE_EMBEDDED_H2=true \
DATABASE_URL="jdbc:h2:file:$TMP_DIR/maodou" \
DATABASE_DRIVER=org.h2.Driver \
HOST=127.0.0.1 \
PORT="$PORT" \
JWT_SECRET=test-secret-12345678901234567890 \
APP_ENV=development \
SEED_DEMO_USERS=true \
"$LAUNCHER" > "$LOG" 2>&1 &
PID=$!

READY=0
for i in $(seq 1 60); do
  code="$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$PORT/health/ready" 2>/dev/null || true)"
  if [[ "$code" == "200" ]]; then
    READY=1
    echo "PASS: /health/ready -> 200 (poll #$i)"
    break
  fi
  sleep 1
done
if [[ "$READY" != "1" ]]; then
  echo "[app-image] FAIL: /health/ready 未就绪；服务端日志尾部：" >&2
  tail -30 "$LOG" >&2
  exit 5
fi

ADMIN_CODE="$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$PORT/admin/stats")"
BOT_CODE="$(curl -s -o /dev/null -w '%{http_code}' "http://127.0.0.1:$PORT/api/bot/health")"
[[ "$ADMIN_CODE" == "404" ]] && echo "PASS: lite 档 /admin/stats -> 404" || { echo "[app-image] FAIL: /admin/stats=$ADMIN_CODE" >&2; exit 6; }
[[ "$BOT_CODE" == "404" ]] && echo "PASS: lite 档 /api/bot/health -> 404" || { echo "[app-image] FAIL: /api/bot/health=$BOT_CODE" >&2; exit 6; }

DB_FILE="$TMP_DIR/maodou.mv.db"
if [[ -f "$DB_FILE" ]]; then
  echo "PASS: 嵌入式 H2 文件库已创建 ($(du -h "$DB_FILE" | awk '{print $1}'))"
else
  echo "[app-image] FAIL: 未生成 $DB_FILE" >&2
  exit 7
fi

echo "[app-image] DONE: 自包含产物可用（自带 JRE，无需目标机安装 JDK）"
