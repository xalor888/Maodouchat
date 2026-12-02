#!/bin/bash
# 启动隔离 H2 服务端（18088）→ 跑完整授权矩阵 HTTP transcript → 清理自身进程。
# 绝不连接、killed 或修改共享 localhost:8080。
set -uo pipefail

PORT="${PORT:-18088}"
if [ "$PORT" = "8080" ]; then
  echo "refusing to use shared port 8080" >&2
  exit 1
fi
HERE="$(cd "$(dirname "$0")" && pwd)"
SERVER_LOG="$HERE/isolated-server.log"

if lsof -nP -iTCP:"$PORT" -sTCP:LISTEN >/dev/null 2>&1; then
  echo "port $PORT already in use; refusing to touch it" >&2
  exit 1
fi

cleanup() {
  local pids
  pids="$(lsof -nP -tiTCP:"$PORT" -sTCP:LISTEN 2>/dev/null || true)"
  if [ -n "$pids" ]; then
    kill $pids 2>/dev/null || true
    sleep 2
    pids="$(lsof -nP -tiTCP:"$PORT" -sTCP:LISTEN 2>/dev/null || true)"
    [ -z "$pids" ] || kill -9 $pids 2>/dev/null || true
  fi
}
trap cleanup EXIT

PORT="$PORT" "$HERE/run-isolated-server.sh" > /dev/null 2>&1 &
SERVER_PID=$!

ready=0
for _ in $(seq 1 120); do
  if curl -fsS "http://127.0.0.1:$PORT/api/health" >/dev/null 2>&1; then
    ready=1
    break
  fi
  if ! kill -0 "$SERVER_PID" 2>/dev/null; then
    echo "isolated server exited before becoming ready; see $SERVER_LOG" >&2
    exit 1
  fi
  sleep 1
done
if [ "$ready" != "1" ]; then
  echo "isolated server did not become ready; see $SERVER_LOG" >&2
  exit 1
fi

BASE_URL="http://127.0.0.1:$PORT" "$HERE/verify-authz.sh"
status=$?
exit $status
