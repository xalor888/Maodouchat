#!/usr/bin/env bash
# **单文件自解压分发**的端到端冒烟：打包 → 展开 → 启动 → 健康检查 → 清理。
#
# 前置：先构建 app-image（约 3–5 分钟）：
#   ( cd server && ../gradlew jpackageImage )
# 用法：
#   bash scripts/smoke-single-file.sh
#
# 退出码：0 通过 / 2 缺前置产物（用户该修）/ 3 环境不具备 / 1 失败。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PORT="${SMOKE_PORT:-18097}"
WORK_HOME="$(mktemp -d)"
RUN_FILE=""
SERVER_PID=""

cleanup() {
  [[ -n "$SERVER_PID" ]] && kill "$SERVER_PID" 2>/dev/null || true
  rm -rf "$WORK_HOME"
  # **把本次生成的 .run 也删掉**：它 100MB+，冒烟跑几次就会把 dist/ 撑到几个 G
  # （实测三次 341MB）。产物是"验证用的中间物"，不是交付物——要交付请手动跑
  # `bash scripts/package-single-file.sh`。
  [[ -n "$RUN_FILE" && -f "$RUN_FILE" ]] && rm -f "$RUN_FILE"
}
trap cleanup EXIT

if [[ ! -d "$ROOT/server/build/jpackage/maodouchat-server.app" && ! -d "$ROOT/server/build/jpackage/maodouchat-server" ]]; then
  echo "[single-file-smoke] 缺少 app-image，请先跑： ( cd server && ../gradlew jpackageImage )" >&2
  exit 2
fi

echo "[single-file-smoke] 1/4 打包"
APP_VERSION="smoke$$" bash "$ROOT/scripts/package-single-file.sh" >/dev/null
RUN_FILE="$(ls -t "$ROOT"/dist/maodouchat-server-smoke*-*.run | head -1)"
[[ -x "$RUN_FILE" ]] || { echo "[single-file-smoke] FAIL 打包产物不可执行" >&2; exit 1; }

echo "[single-file-smoke] 2/4 展开到临时 HOME（验证首次运行自解压）"
MAODOUCHAT_HOME="$WORK_HOME" "$RUN_FILE" --extract-only >/dev/null
INSTALL_DIR="$(MAODOUCHAT_HOME="$WORK_HOME" "$RUN_FILE" --where)"
[[ -d "$INSTALL_DIR" ]] || { echo "[single-file-smoke] FAIL 展开目录不存在：$INSTALL_DIR" >&2; exit 1; }
echo "[single-file-smoke]    展开后 $(du -sm "$INSTALL_DIR" | cut -f1)MB"

echo "[single-file-smoke] 3/4 从展开目录启动"
APP_ENV=development PORT="$PORT" \
  DATABASE_URL="jdbc:h2:mem:single-file-smoke;DB_CLOSE_DELAY=-1" DATABASE_DRIVER=org.h2.Driver \
  JWT_SECRET="single-file-smoke-secret-1234567890ab" SEED_DEMO_USERS=true \
  MAODOUCHAT_HOME="$WORK_HOME" \
  "$RUN_FILE" >"$WORK_HOME/server.log" 2>&1 &
SERVER_PID=$!

ready=0
for _ in $(seq 1 40); do
  if curl -fsS -o /dev/null "http://127.0.0.1:$PORT/health/ready" 2>/dev/null; then ready=1; break; fi
  if ! kill -0 "$SERVER_PID" 2>/dev/null; then break; fi
  sleep 2
done
if [[ "$ready" != "1" ]]; then
  echo "[single-file-smoke] FAIL 单文件产物未能在 80s 内就绪；日志尾部：" >&2
  tail -20 "$WORK_HOME/server.log" >&2
  exit 1
fi
echo "[single-file-smoke]    /health/ready -> 200"

echo "[single-file-smoke] 4/4 校验它确实是**当前构建**（能力位由本仓库代码下发）"
info="$(curl -fsS "http://127.0.0.1:$PORT/api/server/info")"
if ! printf '%s' "$info" | grep -q '"features"'; then
  echo "[single-file-smoke] FAIL /api/server/info 没有 features —— 产物可能是旧构建" >&2
  echo "                   实际：$info" >&2
  exit 1
fi
echo "[single-file-smoke]    features 存在（说明跑的是含能力位的当前代码）"

echo "[single-file-smoke] PASS 单文件分发可用（$(du -m "$RUN_FILE" | cut -f1)MB，含内置 JRE，目标机无需装 JDK）"
