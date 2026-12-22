#!/usr/bin/env bash
# 真实 Redis 集成验证（`server:redisIntegrationTest`，@Tag("redis")）。
#
# 复核意见「server test 排除 redis 标签、无真实 Redis 验证」的可复核闭环：
#   - 若已设置 REDIS_TEST_URL → 直接用它（CI 即为该路径：redis service + 该变量）；
#   - 否则在本机起一个**临时 redis-server**（随机端口、--save "" --appendonly no、临时 dir），
#     跑完强制关停并清理目录。
#
# 用法：bash scripts/redis-integration.sh
#   REDIS_TEST_URL=redis://127.0.0.1:6379/0   使用已有实例
#   REDIS_BIN=/opt/homebrew/opt/redis/bin/redis-server  指定 redis-server 路径
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 21 2>/dev/null || true)}"
export JAVA_HOME

TMP_DIR=""
REDIS_PID=""
cleanup() {
  if [[ -n "$REDIS_PID" ]]; then
    kill "$REDIS_PID" 2>/dev/null || true
    wait "$REDIS_PID" 2>/dev/null || true
  fi
  [[ -n "$TMP_DIR" ]] && rm -rf "$TMP_DIR"
}
trap cleanup EXIT INT TERM

if [[ -n "${REDIS_TEST_URL:-}" ]]; then
  URL="$REDIS_TEST_URL"
  echo "[redis-it] 复用已配置实例：${URL}"
else
  REDIS_BIN="${REDIS_BIN:-}"
  if [[ -z "$REDIS_BIN" ]]; then
    REDIS_BIN="$(command -v redis-server || true)"
  fi
  if [[ -z "$REDIS_BIN" ]]; then
    for candidate in /opt/homebrew/opt/redis/bin/redis-server /usr/local/opt/redis/bin/redis-server /usr/bin/redis-server; do
      [[ -x "$candidate" ]] && REDIS_BIN="$candidate" && break
    done
  fi
  if [[ -z "$REDIS_BIN" || ! -x "$REDIS_BIN" ]]; then
    echo "[redis-it] SKIP: 未找到 redis-server（可 brew install redis，或设置 REDIS_TEST_URL 指向已有实例）" >&2
    exit 3
  fi

  PORT="$(python3 - <<'PYPORT'
import socket
s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()
PYPORT
)"
  TMP_DIR="$(mktemp -d)"
  "$REDIS_BIN" --port "$PORT" --bind 127.0.0.1 --dir "$TMP_DIR" --save "" --appendonly no \
    --daemonize no > "$TMP_DIR/redis.log" 2>&1 &
  REDIS_PID=$!

  READY=0
  for _ in $(seq 1 40); do
    if python3 - "$PORT" <<'PY' 2>/dev/null
import socket, sys
port = int(sys.argv[1])
s = socket.create_connection(("127.0.0.1", port), timeout=0.5)
s.sendall(b"PING\r\n")
assert s.recv(64).startswith(b"+PONG")
PY
    then
      READY=1
      break
    fi
    sleep 0.25
  done
  if [[ "$READY" != "1" ]]; then
    echo "[redis-it] FAIL: 临时 redis 未就绪（端口 ${PORT}）" >&2
    tail -20 "$TMP_DIR/redis.log" >&2 || true
    exit 4
  fi
  URL="redis://127.0.0.1:$PORT/0"
  echo "[redis-it] 临时 redis 已启动：${URL}（bin=${REDIS_BIN}）"
fi

cd server
REDIS_TEST_URL="$URL" ../gradlew redisIntegrationTest --rerun-tasks --console=plain || exit 5

python3 - <<'PY'
import glob, xml.etree.ElementTree as ET
ps = glob.glob('build/test-results/redisIntegrationTest/TEST-*.xml')
tests = failures = errors = skipped = 0
for p in ps:
    r = ET.parse(p).getroot()
    tests += int(r.get('tests', 0)); failures += int(r.get('failures', 0))
    errors += int(r.get('errors', 0)); skipped += int(r.get('skipped', 0))
print(f"[redis-it] suites={len(ps)} tests={tests} failures={failures} errors={errors} skipped={skipped}")
raise SystemExit(0 if failures == 0 and errors == 0 and tests > 0 else 1)
PY
