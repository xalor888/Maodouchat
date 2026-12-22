#!/usr/bin/env bash
# Phase 4 统一事件流 /api/v2/sync 与 /api/v2/sync/ack 真实 HTTP 端到端验证脚本。
#
# 流程：
#   1) 复用或构建 server/build/install/maodouchat-server，挑空闲端口并确认未被占用；
#   2) 以 APP_ENV=development + H2 内存库 + SEED_DEMO_USERS=true 启动真服务端；
#   3) 轮询 /health/ready 至 200；
#   4) 跑真实 HTTP 断言（401、登录、409 DEVICE_NOT_READY、libsignal 首设备注册自确认、
#      建会话与事件生产、全量拉取与 pts 严格递增、ack 推进、ack 单调防回退、
#      无 since 续拉与增量验证、conversationId 过滤、跨用户/非群成员隔离、400 非法参数、
#      真实 WebSocket 建连/断开与 PRESENCE 事件及 30s 节流/隔离验证、
#      真实 Bot 创建/入群/发消息 -> GROUP_MESSAGE/MESSAGE 事件与隔离验证）；
#   5) 无论成败清理本次服务端进程、临时目录，失败时输出服务端日志尾部与最后响应体。
#
# 依赖：bash、curl、python3（含 websockets）、java（使用服务端自带 libsignal-client，无新增依赖）。
#
# 用法：
#   bash scripts/sync-http-e2e.sh
#   E2E_PORT=18234 E2E_REBUILD=1 bash scripts/sync-http-e2e.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if [[ -n "${E2E_PORT:-}" ]]; then
  PORT="$E2E_PORT"
else
  PORT="$(python3 - <<'PYPORT'
import socket
s = socket.socket()
s.bind(("127.0.0.1", 0))
print(s.getsockname()[1])
s.close()
PYPORT
)"
fi

BASE_URL="http://127.0.0.1:${PORT}"
SERVER_LOG="${E2E_SERVER_LOG:-$ROOT/build/e2e-sync-server.log}"
INSTALL_DIR="$ROOT/server/build/install/maodouchat-server"
SERVER_BIN="$INSTALL_DIR/bin/maodouchat-server"
SERVER_LIB="$INSTALL_DIR/lib/*"
HEALTH_TIMEOUT_POLLS="${E2E_HEALTH_POLLS:-60}"

mkdir -p "$(dirname "$SERVER_LOG")"
TMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/maodou-sync-e2e.XXXXXX")"

SERVER_PID=""
WS_PID=""
LAST_METHOD=""
LAST_URL=""
LAST_STATUS=""
LAST_BODY=""
PASSED=0
FAILED=0
SERVER_STARTED=0

cleanup() {
  local exit_code=$?
  set +e
  if [[ "$exit_code" -ne 0 || "$FAILED" -ne 0 ]]; then
    if [[ -n "$LAST_URL" ]]; then
      echo "---- 最后一次 HTTP 响应（诊断） ----" >&2
      echo "${LAST_METHOD} ${LAST_URL} -> HTTP ${LAST_STATUS}" >&2
      echo "${LAST_BODY}" >&2
    fi
    if [[ -f "$SERVER_LOG" ]]; then
      echo "---- 服务端日志尾部（诊断） ----" >&2
      tail -40 "$SERVER_LOG" >&2 || true
    fi
  fi
  if [[ -n "$WS_PID" ]]; then
    kill "$WS_PID" 2>/dev/null || true
  fi
  if [[ -n "$SERVER_PID" ]]; then
    kill "$SERVER_PID" 2>/dev/null || true
    pkill -P "$SERVER_PID" 2>/dev/null || true
  fi
  local holders
  holders="$(lsof -nP -t -iTCP:"$PORT" -sTCP:LISTEN 2>/dev/null || true)"
  if [[ -n "$holders" ]]; then
    # shellcheck disable=SC2086
    kill $holders 2>/dev/null || true
  fi
  if [[ "$SERVER_STARTED" -eq 1 ]]; then
    sleep 1
    local left
    left="$(lsof -nP -t -iTCP:"$PORT" -sTCP:LISTEN 2>/dev/null || true)"
    if [[ -n "$left" ]]; then
      # shellcheck disable=SC2086
      kill -9 $left 2>/dev/null || true
    fi
  fi
  rm -rf "$TMP_DIR"
  echo "[sync-e2e] cleanup 完成（port=${PORT}, temp已清理）"
}
trap cleanup EXIT INT TERM

fail() {
  local msg="$1"
  FAILED=$((FAILED + 1))
  echo "FAIL: ${msg}" >&2
  exit 1
}

pass() {
  local msg="$1"
  PASSED=$((PASSED + 1))
  echo "PASS: ${msg}"
}

http_req() {
  local method="$1"
  local path="$2"
  local token="${3:-}"
  local body="${4:-}"
  local out_file="$TMP_DIR/resp.body"
  local args=(-sS -o "$out_file" -w '%{http_code}' -X "$method")
  if [[ -n "$token" ]]; then
    args+=(-H "Authorization: Bearer ${token}")
  fi
  if [[ -n "$body" ]]; then
    args+=(-H "Content-Type: application/json" --data "$body")
  fi
  LAST_METHOD="$method"
  LAST_URL="${BASE_URL}${path}"
  LAST_STATUS="$(curl "${args[@]}" "$LAST_URL")"
  LAST_BODY="$(cat "$out_file")"
}

json_py() {
  local code="$1"
  shift
  python3 -c "$code" "$LAST_BODY" "$@"
}

assert_status() {
  local expected="$1"
  local label="$2"
  if [[ "$LAST_STATUS" != "$expected" ]]; then
    fail "${label}: 期望 HTTP ${expected}，实际 HTTP ${LAST_STATUS}，body=${LAST_BODY}"
  fi
}

assert_status_2xx() {
  local label="$1"
  if [[ ! "$LAST_STATUS" =~ ^2[0-9][0-9]$ ]]; then
    fail "${label}: 期望 HTTP 2xx，实际 HTTP ${LAST_STATUS}，body=${LAST_BODY}"
  fi
}

# 生成合法 Signal 密钥包 JSON（使用服务端自带 libsignal-client，零额外依赖）
write_keygen_java() {
  cat >"$TMP_DIR/GenKeys.java" <<'JAVA'
import java.util.Base64;
import java.util.concurrent.ThreadLocalRandom;
import org.signal.libsignal.protocol.ecc.Curve;
import org.signal.libsignal.protocol.ecc.ECKeyPair;

public class GenKeys {
    public static void main(String[] args) throws Exception {
        int deviceId = Integer.parseInt(args[0]);
        String deviceName = args[1];
        int registrationId = ThreadLocalRandom.current().nextInt(1, 16381);
        ECKeyPair ik = Curve.generateKeyPair();
        ECKeyPair spk = Curve.generateKeyPair();
        byte[] sig = Curve.calculateSignature(ik.getPrivateKey(), spk.getPublicKey().serialize());
        Base64.Encoder enc = Base64.getEncoder();
        StringBuilder sb = new StringBuilder();
        sb.append("{");
        sb.append("\"registrationId\":").append(registrationId).append(",");
        sb.append("\"deviceId\":").append(deviceId).append(",");
        sb.append("\"deviceName\":\"").append(deviceName).append("\",");
        sb.append("\"identityKey\":\"").append(enc.encodeToString(ik.getPublicKey().serialize())).append("\",");
        sb.append("\"signedPreKeyId\":1,");
        sb.append("\"signedPreKey\":\"").append(enc.encodeToString(spk.getPublicKey().serialize())).append("\",");
        sb.append("\"signedPreKeySignature\":\"").append(enc.encodeToString(sig)).append("\",");
        sb.append("\"preKeys\":[");
        for (int i = 1; i <= 12; i++) {
            if (i > 1) sb.append(",");
            ECKeyPair pk = Curve.generateKeyPair();
            sb.append("{\"keyId\":").append(i).append(",\"publicKey\":\"")
              .append(enc.encodeToString(pk.getPublicKey().serialize())).append("\"}");
        }
        sb.append("]}");
        System.out.println(sb.toString());
    }
}
JAVA
}

if [[ "${E2E_REBUILD:-0}" == "1" || ! -x "$SERVER_BIN" ]]; then
  echo "[sync-e2e] 构建 installDist..."
  (cd "$ROOT/server" && ../gradlew installDist --no-daemon --console=plain)
fi

if lsof -nP -iTCP:"$PORT" -sTCP:LISTEN >/dev/null 2>&1; then
  echo "[sync-e2e] FAIL: 端口 $PORT 已被占用，拒绝在旧进程上跑" >&2
  exit 3
fi

echo "[sync-e2e] 启动真服务端 port=${PORT} db=h2:mem log=${SERVER_LOG}"
APP_ENV=development \
HOST=127.0.0.1 \
PORT="$PORT" \
JWT_SECRET=e2e-sync-secret-12345678901234567890 \
DATABASE_URL="jdbc:h2:mem:sync-http-e2e-${PORT};DB_CLOSE_DELAY=-1" \
DATABASE_DRIVER=org.h2.Driver \
DATABASE_USER="" \
DATABASE_PASSWORD="" \
SEED_DEMO_USERS=true \
AUTH_RATE_LIMIT_PER_MINUTE=100 \
MASTER_ADMINS=u1 \
SMTP_HOST="" \
  "$SERVER_BIN" >"$SERVER_LOG" 2>&1 &
SERVER_PID=$!
SERVER_STARTED=1

ready=0
for i in $(seq 1 "$HEALTH_TIMEOUT_POLLS"); do
  code="$(curl -s -o /dev/null -w '%{http_code}' "${BASE_URL}/health/ready" 2>/dev/null || true)"
  if [[ "$code" == "200" ]]; then
    pass "1. /health/ready -> 200 (poll #${i}, port=${PORT})"
    ready=1
    break
  fi
  if ! kill -0 "$SERVER_PID" 2>/dev/null; then
    echo "[sync-e2e] 服务端进程已退出，放弃等待" >&2
    break
  fi
  sleep 1
done

if [[ "$ready" != "1" ]]; then
  fail "1. 服务端未在 ${HEALTH_TIMEOUT_POLLS}s 内就绪"
fi

# 2. 未鉴权防护 -> 401
http_req GET "/api/v2/sync"
assert_status 401 "2a. 未鉴权 GET /api/v2/sync"
http_req POST "/api/v2/sync/ack" "" '{"pts":1}'
assert_status 401 "2b. 未鉴权 POST /api/v2/sync/ack"
pass "2. 未鉴权 GET /api/v2/sync 与 POST /api/v2/sync/ack 均返回 401"

# 3. 种子用户登录（u1 / u2 / u3）
login_user() {
  local email="$1"
  local label="$2"
  http_req POST "/api/auth/login" "" "{\"email\":\"${email}\",\"password\":\"password123\"}"
  assert_status 200 "登录 ${label} (${email})"
  json_py '
import json, sys
d = json.loads(sys.argv[1])
tok = d.get("token", "")
uid = d.get("userId", "")
assert tok, f"missing token: {d}"
print(tok)
'
}

U1_TOKEN="$(login_user "alex@example.com" "u1")"
U2_TOKEN="$(login_user "alice@example.com" "u2")"
U3_TOKEN="$(login_user "bob@example.com" "u3")"
pass "3. u1/u2/u3 登录 POST /api/auth/login -> 200 并取得非空 token"

# 4. 未绑定已确认设备 -> 409 DEVICE_NOT_READY
http_req GET "/api/v2/sync?since=0&limit=50" "$U1_TOKEN"
assert_status 409 "4a. 未绑定设备 GET /api/v2/sync"
CODE_GET="$(json_py 'import json,sys; print(json.loads(sys.argv[1]).get("code",""))')"
[[ "$CODE_GET" == "DEVICE_NOT_READY" ]] || fail "4a. 期望 code=DEVICE_NOT_READY，实际 ${LAST_BODY}"
UNBOUND_GET_BODY="$LAST_BODY"

http_req POST "/api/v2/sync/ack" "$U1_TOKEN" '{"pts":1}'
assert_status 409 "4b. 未绑定设备 POST /api/v2/sync/ack"
CODE_ACK="$(json_py 'import json,sys; print(json.loads(sys.argv[1]).get("code",""))')"
[[ "$CODE_ACK" == "DEVICE_NOT_READY" ]] || fail "4b. 期望 code=DEVICE_NOT_READY，实际 ${LAST_BODY}"
pass "4. 未绑定设备门控 -> 409 DEVICE_NOT_READY (${UNBOUND_GET_BODY})"

# 5. 注册并自确认首设备（POST /api/keys/upload）
write_keygen_java
upload_device_keys() {
  local token="$1"
  local label="$2"
  local payload
  payload="$(java --enable-native-access=ALL-UNNAMED -cp "$SERVER_LIB" "$TMP_DIR/GenKeys.java" 1 "sync-e2e-${label}")"
  http_req POST "/api/keys/upload" "$token" "$payload"
  assert_status 200 "5. 上传密钥包并自确认首设备 (${label})"
}

upload_device_keys "$U1_TOKEN" "u1"
upload_device_keys "$U2_TOKEN" "u2"
upload_device_keys "$U3_TOKEN" "u3"
pass "5. u1/u2/u3 通过 POST /api/keys/upload 注册首设备并自确认 -> 200"

# 6. 创建会话并制造跨会话的真实 CONVERSATION 事件
http_req POST "/api/chats" "$U1_TOKEN" '{"participantIds":["u2"]}'
assert_status 201 "6a. 创建私聊 chat1 (u1 <-> u2)"
CHAT1_ID="$(json_py 'import json,sys; print(json.loads(sys.argv[1])["id"])')"

http_req POST "/api/chats" "$U1_TOKEN" '{"participantIds":["u3"]}'
assert_status 201 "6b. 创建私聊 chat2 (u1 <-> u3)"
CHAT2_ID="$(json_py 'import json,sys; print(json.loads(sys.argv[1])["id"])')"

http_req POST "/api/chats" "$U1_TOKEN" '{"participantIds":["u1"],"isGroup":true,"groupName":"sync-e2e-group"}'
assert_status 201 "6c. 创建群聊 grp1 (owner=u1)"
GRP1_ID="$(json_py 'import json,sys; print(json.loads(sys.argv[1])["id"])')"

# 6d. 新会话本身必须进统一事件流（payloadRef=created），否则离线对方永远学不到这个会话
http_req GET "/api/v2/sync?since=0&limit=50" "$U1_TOKEN"
assert_status 200 "6d. 建会话后立即查询 GET /api/v2/sync"
AFTER_CREATE_BODY="$LAST_BODY"
AFTER_CREATE_COUNT="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
chat1, chat2, grp1 = sys.argv[2], sys.argv[3], sys.argv[4]
events = d["events"]
assert len(events) == 3, f"expected 3 created events (chat1/chat2/grp1), got {d}"
assert all(e.get("payloadRef") == "created" for e in events), f"expected payloadRef=created, got {d}"
cids = {e.get("conversationId") for e in events}
for target in (chat1, chat2, grp1):
    assert target in cids, f"missing created event for {target}: {cids}"
print(len(events))
' "$CHAT1_ID" "$CHAT2_ID" "$GRP1_ID")"
echo "INFO: 建会话后 created 事件 body=${AFTER_CREATE_BODY}"
pass "6d. 新会话进统一事件流：3 条 payloadRef=created 事件（chat1/chat2/grp1）"

# 通过真实会话变更接口制造事件：
# E1: chat1 u1 专属置顶（仅 u1 可见）
http_req PUT "/api/chats/${CHAT1_ID}/settings" "$U1_TOKEN" '{"pinned":true}'
assert_status 200 "6e. chat1 settings pinned=true"

# E2: chat1 阅后即焚（u1 & u2 均可见）
http_req PUT "/api/chats/${CHAT1_ID}/disappearing-messages" "$U1_TOKEN" '{"seconds":60}'
assert_status 200 "6f. chat1 disappearing-messages seconds=60"

# E3: chat2 u1 专属免打扰（仅 u1 可见）
http_req PUT "/api/chats/${CHAT2_ID}/settings" "$U1_TOKEN" '{"notificationsMuted":true}'
assert_status 200 "6g. chat2 settings notificationsMuted=true"

# E4: grp1 群改名（群哨兵 user_id="*"，仅群成员可见）
http_req PUT "/api/chats/${GRP1_ID}/name" "$U1_TOKEN" '{"groupName":"sync-e2e-group-renamed"}'
assert_status 200 "6h. grp1 rename"
pass "6. 创建会话并触发 4 次会话变更产生 CONVERSATION 事件 (chat1=${CHAT1_ID}, chat2=${CHAT2_ID}, grp1=${GRP1_ID})"

# 7. GET /api/v2/sync?since=0&limit=50 -> 200，非空，pts 严格递增
http_req GET "/api/v2/sync?since=0&limit=50" "$U1_TOKEN"
assert_status 200 "7. u1 GET /api/v2/sync?since=0&limit=50"
SYNC_ALL_BODY="$LAST_BODY"
SYNC_STATS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
chat1, chat2, grp1 = sys.argv[2], sys.argv[3], sys.argv[4]
events = d["events"]
assert len(events) >= 4, f"expected >=4 events, got {len(events)}: {d}"
pts_list = [e["pts"] for e in events]
assert all(pts_list[i] < pts_list[i+1] for i in range(len(pts_list)-1)), f"pts not strictly ascending: {pts_list}"
cids = {e.get("conversationId") for e in events}
for target in (chat1, chat2, grp1):
    assert target in cids, f"missing conversationId {target} in {cids}"
next_pts = d["nextPts"]
has_more = str(d["hasMore"]).lower()
print(f"{len(events)} {pts_list[0]} {pts_list[-1]} {next_pts} {has_more}")
' "$CHAT1_ID" "$CHAT2_ID" "$GRP1_ID")"
read -r EV_COUNT MIN_PTS MAX_PTS NEXT_PTS HAS_MORE <<<"$SYNC_STATS"
echo "INFO: sync_all=${SYNC_ALL_BODY}"
pass "7. GET /api/v2/sync?since=0&limit=50 -> 200, count=${EV_COUNT}, pts=[${MIN_PTS}..${MAX_PTS}] 严格递增, nextPts=${NEXT_PTS}, hasMore=${HAS_MORE}"

# 7b. 分页验证（limit=2 -> hasMore=true，按 nextPts 续拉不重不漏）
http_req GET "/api/v2/sync?since=0&limit=2" "$U1_TOKEN"
assert_status 200 "7b. u1 GET /api/v2/sync?since=0&limit=2"
PAGE1_BODY="$LAST_BODY"
PAGE1_NEXT="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
assert len(d["events"]) == 2, f"expected 2 events in page1, got {d}"
assert d["hasMore"] is True, f"expected hasMore=true in page1, got {d}"
assert d["nextPts"] == d["events"][-1]["pts"], f"expected nextPts == last event pts, got {d}"
print(d["nextPts"])
')"
http_req GET "/api/v2/sync?since=${PAGE1_NEXT}&limit=2" "$U1_TOKEN"
assert_status 200 "7b. u1 GET /api/v2/sync?since=${PAGE1_NEXT}&limit=2"
PAGE2_BODY="$LAST_BODY"
python3 - "$SYNC_ALL_BODY" "$PAGE1_BODY" "$PAGE2_BODY" <<'PY'
import json, sys
all_pts = [e["pts"] for e in json.loads(sys.argv[1])["events"]]
p1 = json.loads(sys.argv[2])
p2 = json.loads(sys.argv[3])
joined = [e["pts"] for e in p1["events"]] + [e["pts"] for e in p2["events"]]
assert joined == all_pts[:len(joined)], f"pagination mismatch: joined={joined} all={all_pts}"
PY
echo "INFO: page1=${PAGE1_BODY}"
echo "INFO: page2=${PAGE2_BODY}"
pass "7b. 分页校验通过 (limit=2): page1 hasMore=true nextPts=${PAGE1_NEXT}，两页拼接无重无漏"

# 8. POST /api/v2/sync/ack {pts: <max>} -> 200，游标等于 <max>
http_req POST "/api/v2/sync/ack" "$U1_TOKEN" "{\"pts\":${MAX_PTS}}"
assert_status 200 "8. u1 POST /api/v2/sync/ack {pts:${MAX_PTS}}"
ACK_MAX_BODY="$LAST_BODY"
ACK_MAX_VAL="$(json_py 'import json,sys; print(json.loads(sys.argv[1])["pts"])')"
[[ "$ACK_MAX_VAL" == "$MAX_PTS" ]] || fail "8. 期望 ack 返回 pts=${MAX_PTS}，实际 ${ACK_MAX_BODY}"
pass "8. POST /api/v2/sync/ack {pts:${MAX_PTS}} -> 200, response=${ACK_MAX_BODY}"

# 9. 再 ack 一个更小的 pts -> 单调不回退
http_req POST "/api/v2/sync/ack" "$U1_TOKEN" "{\"pts\":${MIN_PTS}}"
assert_status 200 "9. u1 POST /api/v2/sync/ack 更小 pts=${MIN_PTS}"
ACK_SMALL_BODY="$LAST_BODY"
ACK_SMALL_VAL="$(json_py 'import json,sys; print(json.loads(sys.argv[1])["pts"])')"
[[ "$ACK_SMALL_VAL" == "$MAX_PTS" ]] || fail "9. 期望游标保持 ${MAX_PTS} 不回退，实际 ${ACK_SMALL_BODY}"
pass "9. 更小 pts=${MIN_PTS} ack 不回退 -> 200, response=${ACK_SMALL_BODY}"

# 10. 不传 since 续拉：先空，再新增 1 条后仅返回新增事件
http_req GET "/api/v2/sync" "$U1_TOKEN"
assert_status 200 "10a. u1 无 since 续拉（已全部 ack）"
RESUME_EMPTY_BODY="$LAST_BODY"
json_py '
import json, sys
d = json.loads(sys.argv[1])
max_pts = int(sys.argv[2])
assert d["events"] == [], f"expected empty events after ack, got {d}"
assert d["nextPts"] == max_pts, f"expected nextPts={max_pts}, got {d}"
assert d["hasMore"] is False, f"expected hasMore=false, got {d}"
' "$MAX_PTS"
echo "INFO: resume_empty=${RESUME_EMPTY_BODY}"

http_req PUT "/api/chats/${CHAT1_ID}/settings" "$U1_TOKEN" '{"archived":true}'
assert_status 200 "10b. 触发新增事件 chat1 archived=true"

http_req GET "/api/v2/sync" "$U1_TOKEN"
assert_status 200 "10c. u1 无 since 续拉（仅返回新增事件）"
RESUME_INC_BODY="$LAST_BODY"
NEW_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
max_pts = int(sys.argv[2])
chat1 = sys.argv[3]
events = d["events"]
assert len(events) == 1, f"expected 1 incremental event, got {d}"
assert events[0]["pts"] > max_pts, f"expected pts > {max_pts}, got {events[0]}"
assert events[0]["conversationId"] == chat1, f"unexpected conversationId: {events[0]}"
assert d["nextPts"] == events[0]["pts"], f"expected nextPts == new pts, got {d}"
print(events[0]["pts"])
' "$MAX_PTS" "$CHAT1_ID")"
echo "INFO: resume_incremental=${RESUME_INC_BODY}"
pass "10. 无 since 续拉正确：先返回 []（nextPts=${MAX_PTS}），新增事件后仅返回 1 条 (pts=${NEW_PTS} > ${MAX_PTS})"

# 11. conversationId 过滤
http_req GET "/api/v2/sync?since=0&limit=50&conversationId=${CHAT1_ID}" "$U1_TOKEN"
assert_status 200 "11. u1 按 conversationId=${CHAT1_ID} 过滤"
FILTER_BODY="$LAST_BODY"
FILTER_COUNT="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
chat1 = sys.argv[2]
events = d["events"]
assert len(events) >= 3, f"expected >=3 chat1 events (created, pinned, disappearing, archived), got {d}"
assert all(e.get("conversationId") == chat1 for e in events), f"filter leaked other conversations: {d}"
print(len(events))
' "$CHAT1_ID")"
echo "INFO: filter_chat1=${FILTER_BODY}"
pass "11. conversationId=${CHAT1_ID} 过滤 -> 200, count=${FILTER_COUNT}，全部归属 chat1"

# 12. 跨用户 & 群哨兵成员可见性隔离
http_req GET "/api/v2/sync?since=0&limit=50" "$U2_TOKEN"
assert_status 200 "12a. u2 拉取自身可见事件"
U2_BODY="$LAST_BODY"
U2_COUNT="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
chat1 = sys.argv[2]
events = d["events"]
assert len(events) >= 1, f"expected u2 to see >=1 shared chat1 event, got {d}"
assert events[0]["conversationId"] == chat1, f"unexpected u2 event: {events[0]}"
print(len(events))
' "$CHAT1_ID")"
echo "INFO: u2_sync=${U2_BODY}"

http_req GET "/api/v2/sync?since=0&limit=50&conversationId=${GRP1_ID}" "$U3_TOKEN"
assert_status 200 "12b. 非群成员 u3 按 grp1 过滤"
U3_BODY="$LAST_BODY"
json_py '
import json, sys
d = json.loads(sys.argv[1])
assert d["events"] == [], f"non-member u3 leaked group events: {d}"
'
echo "INFO: u3_group_filter=${U3_BODY}"
pass "12. 隔离性通过：u2 仅见 chat1 共享事件 (count=${U2_COUNT})，非群成员 u3 对 grp1 可见数为 0"

# 13. 非法参数 -> 400
http_req GET "/api/v2/sync?since=-1" "$U1_TOKEN"
assert_status 400 "13a. since=-1"
http_req GET "/api/v2/sync?since=notanumber" "$U1_TOKEN"
assert_status 400 "13b. since=notanumber"
http_req GET "/api/v2/sync?conversationId=bad/id" "$U1_TOKEN"
assert_status 400 "13c. conversationId=bad/id"
http_req POST "/api/v2/sync/ack" "$U1_TOKEN" '{"pts":-5}'
assert_status 400 "13d. ack pts=-5"
http_req POST "/api/v2/sync/ack" "$U1_TOKEN" '{}'
assert_status 400 "13e. ack {}"
pass "13. 非法参数 (since=-1 / since=notanumber / bad conversationId / pts=-5 / {}) 均返回 400"

# 14. 真实 WebSocket -> PRESENCE 事件端到端验证（含 30s 节流与跨用户隔离）
WS_URL="ws://127.0.0.1:${PORT}/ws"
WS_READY_FILE="$TMP_DIR/ws_ready"
WS_CLOSE_FILE="$TMP_DIR/ws_close"
WS_ERR_FILE="$TMP_DIR/ws_err"

# 14a. 使用 u1 token（Authorization: Bearer）连接 /ws 并确认握手成功
WS_TOKEN="$U1_TOKEN" python3 - "$WS_URL" "$WS_READY_FILE" "$WS_CLOSE_FILE" "$WS_ERR_FILE" <<'PYWS' &
import asyncio
import os
import sys
import time
from websockets.asyncio.client import connect

ws_url, ready_file, close_file, err_file = sys.argv[1:5]
token = os.environ["WS_TOKEN"]

async def main() -> None:
    try:
        async with connect(
            ws_url,
            additional_headers={"Authorization": f"Bearer {token}"},
            open_timeout=10,
            close_timeout=5,
        ) as ws:
            # 短暂停留，确保服务端鉴权/注册未立刻以 1008 VIOLATED_POLICY 关闭连接
            await asyncio.sleep(0.3)
            if ws.state.name != "OPEN":
                raise RuntimeError(
                    f"ws closed right after handshake: state={ws.state.name} "
                    f"code={ws.close_code} reason={ws.close_reason}"
                )
            with open(ready_file, "w", encoding="utf-8") as f:
                f.write(f"{ws.state.name}\n")
            deadline = time.monotonic() + 60.0
            while time.monotonic() < deadline:
                if os.path.exists(close_file):
                    break
                if ws.state.name != "OPEN":
                    raise RuntimeError(
                        f"ws disconnected unexpectedly: state={ws.state.name} "
                        f"code={ws.close_code} reason={ws.close_reason}"
                    )
                await asyncio.sleep(0.1)
    except Exception as exc:
        with open(err_file, "w", encoding="utf-8") as f:
            f.write(f"{type(exc).__name__}: {exc}\n")
        sys.exit(1)

asyncio.run(main())
PYWS
WS_PID=$!

ws_handshake_ok=0
for _ in $(seq 1 120); do
  if [[ -f "$WS_READY_FILE" ]]; then
    WS_READY_INFO="$(cat "$WS_READY_FILE")"
    ws_handshake_ok=1
    break
  fi
  if [[ -f "$WS_ERR_FILE" ]]; then
    fail "14a. WS 连接 ${WS_URL} 失败: $(cat "$WS_ERR_FILE")"
  fi
  if ! kill -0 "$WS_PID" 2>/dev/null; then
    fail "14a. WS 客户端进程提前退出（无 ready 文件，err=$(cat "$WS_ERR_FILE" 2>/dev/null || echo none)）"
  fi
  sleep 0.1
done
if [[ "$ws_handshake_ok" != "1" ]]; then
  fail "14a. WS 连接 ${WS_URL} 握手超时（12s）"
fi
pass "14a. u1 WS 连接 ${WS_URL} 握手成功（Authorization: Bearer，state=${WS_READY_INFO}）"

# 14b. 轮询 GET /api/v2/sync?since=0&limit=50，断言出现 PRESENCE 事件（总等待上限 <= 45s）
PRESENCE_MAX_WAIT_SEC=40
PRESENCE_START_TS="$(date +%s)"
PRESENCE_FOUND=0
PRESENCE_MATCH_INFO=""
while true; do
  http_req GET "/api/v2/sync?since=0&limit=50" "$U1_TOKEN"
  assert_status 200 "14b. 轮询 u1 GET /api/v2/sync?since=0&limit=50"
  PRESENCE_MATCH_INFO="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
matches = [
    e for e in d.get("events", [])
    if e.get("kind") == "PRESENCE"
    and e.get("conversationId") is None
    and e.get("payloadRef") == "presence"
]
if matches:
    print(json.dumps({"count": len(matches), "pts": [m["pts"] for m in matches], "first": matches[0]}, ensure_ascii=False))
')"
  if [[ -n "$PRESENCE_MATCH_INFO" ]]; then
    PRESENCE_FOUND=1
    break
  fi
  NOW_TS="$(date +%s)"
  if (( NOW_TS - PRESENCE_START_TS >= PRESENCE_MAX_WAIT_SEC )); then
    break
  fi
  sleep 0.5
done
if [[ "$PRESENCE_FOUND" != "1" ]]; then
  fail "14b. 在 ${PRESENCE_MAX_WAIT_SEC}s 内未观察到 u1 PRESENCE 事件 (kind=PRESENCE, conversationId=null, payloadRef=presence)，last_body=${LAST_BODY}"
fi
U1_PRESENCE_BODY_14B="$LAST_BODY"
U1_PRESENCE_PTS="$(python3 -c 'import json,sys; print(json.loads(sys.argv[1])["pts"][0])' "$PRESENCE_MATCH_INFO")"
U1_PRESENCE_COUNT_14B="$(python3 -c 'import json,sys; print(json.loads(sys.argv[1])["count"])' "$PRESENCE_MATCH_INFO")"
echo "INFO: u1_presence_14b=${U1_PRESENCE_BODY_14B}"
pass "14b. u1 sync 出现 PRESENCE 事件 (count=${U1_PRESENCE_COUNT_14B}, match=${PRESENCE_MATCH_INFO})"

# 14c. 断开 WS（触发末连接断开 -> markOffline），立即再拉 sync，断言 30s 节流生效（不出现第二条 PRESENCE）
touch "$WS_CLOSE_FILE"
if ! wait "$WS_PID"; then
  WS_ERR_TEXT="$(cat "$WS_ERR_FILE" 2>/dev/null || echo unknown)"
  WS_PID=""
  fail "14c. WS 断开阶段客户端异常退出: ${WS_ERR_TEXT}"
fi
WS_PID=""
# 短暂等待服务端 finally -> PresenceService.markOffline 完成（相对 30s 节流窗仍属立即）
sleep 0.5
http_req GET "/api/v2/sync?since=0&limit=50" "$U1_TOKEN"
assert_status 200 "14c. 断开 WS 后 u1 GET /api/v2/sync?since=0&limit=50"
U1_PRESENCE_BODY_14C="$LAST_BODY"
echo "INFO: u1_presence_after_close=${U1_PRESENCE_BODY_14C}"
PRESENCE_14C_CHECK="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
expected_pts = int(sys.argv[2])
presence = [e for e in d.get("events", []) if e.get("kind") == "PRESENCE"]
pts_list = [e["pts"] for e in presence]
if len(presence) != 1 or pts_list != [expected_pts]:
    print(f"MISMATCH count={len(presence)} pts={pts_list}")
else:
    print(f"OK count=1 pts={pts_list}")
' "$U1_PRESENCE_PTS")"
if [[ "$PRESENCE_14C_CHECK" != OK* ]]; then
  fail "14c. 断开 WS 后立即拉取出现非预期 PRESENCE 事件（30s 节流未生效）: ${PRESENCE_14C_CHECK}, body=${U1_PRESENCE_BODY_14C}"
fi
pass "14c. 断开 WS 后立即再拉 sync，未出现第二条 PRESENCE 事件（30s 节流生效，${PRESENCE_14C_CHECK}）"

# 14d. 断言 u1 的 PRESENCE 事件不会出现在 u2 的流里
http_req GET "/api/v2/sync?since=0&limit=50" "$U2_TOKEN"
assert_status 200 "14d. u2 GET /api/v2/sync?since=0&limit=50"
U2_PRESENCE_BODY_14D="$LAST_BODY"
echo "INFO: u2_presence_check=${U2_PRESENCE_BODY_14D}"
U2_PRESENCE_COUNT="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
presence = [e for e in d.get("events", []) if e.get("kind") == "PRESENCE"]
print(len(presence))
')"
if [[ "$U2_PRESENCE_COUNT" != "0" ]]; then
  fail "14d. u2 流中意外出现 PRESENCE 事件 (count=${U2_PRESENCE_COUNT}), body=${U2_PRESENCE_BODY_14D}"
fi
pass "14d. u2 流中 PRESENCE 事件计数为 0（用户级隔离通过）"

# 15. 真实 Bot -> GROUP_MESSAGE / MESSAGE 事件端到端验证
# 15a. u1 POST /api/bots 创建机器人并获取 botId 与一次性 token（tokenOnce）
BOT_USERNAME="sync_e2e_bot_${PORT}"
http_req POST "/api/bots" "$U1_TOKEN" "{\"name\":\"Sync E2E Bot\",\"username\":\"${BOT_USERNAME}\",\"description\":\"phase4 sync e2e bot\"}"
assert_status_2xx "15a. u1 POST /api/bots 创建机器人"
BOT_CREATE_INFO="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
bot_id = d.get("id", "")
token = d.get("tokenOnce", "")
prefix = d.get("tokenPrefix", "")
username = d.get("username", "")
assert bot_id, f"missing id: {d}"
assert token, f"missing tokenOnce: {d}"
redacted = {k: (f"<redacted len={len(v)}>" if k == "tokenOnce" and isinstance(v, str) else v) for k, v in d.items()}
print(bot_id)
print(token)
print(prefix)
print(username)
print(json.dumps(redacted, ensure_ascii=False))
')"
BOT_ID="$(printf '%s\n' "$BOT_CREATE_INFO" | sed -n '1p')"
BOT_TOKEN="$(printf '%s\n' "$BOT_CREATE_INFO" | sed -n '2p')"
BOT_TOKEN_PREFIX="$(printf '%s\n' "$BOT_CREATE_INFO" | sed -n '3p')"
BOT_ACTUAL_USERNAME="$(printf '%s\n' "$BOT_CREATE_INFO" | sed -n '4p')"
BOT_CREATE_REDACTED="$(printf '%s\n' "$BOT_CREATE_INFO" | sed -n '5p')"
echo "INFO: bot_created=${BOT_CREATE_REDACTED}"
pass "15a. u1 POST /api/bots -> HTTP ${LAST_STATUS}, botId=${BOT_ID}, username=${BOT_ACTUAL_USERNAME}, tokenPrefix=${BOT_TOKEN_PREFIX}, tokenOnceLen=${#BOT_TOKEN}"

# 15b. u1 POST /api/chats/${GRP1_ID}/bots 把 bot 拉进 grp1
http_req POST "/api/chats/${GRP1_ID}/bots" "$U1_TOKEN" "{\"botId\":\"${BOT_ID}\"}"
assert_status_2xx "15b. u1 POST /api/chats/${GRP1_ID}/bots 邀请机器人进群"
BOT_ADD_BODY="$LAST_BODY"
echo "INFO: bot_added_to_grp1=${BOT_ADD_BODY}"
pass "15b. u1 POST /api/chats/${GRP1_ID}/bots -> HTTP ${LAST_STATUS}, body=${BOT_ADD_BODY}"

# 记录发消息前 grp1 已有事件最大 pts（含此前 created/metadata_changed 及入群事件）
http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$U1_TOKEN"
assert_status 200 "15c前置. u1 读取发消息前 grp1 事件水位"
GRP1_BEFORE_BOT_BODY="$LAST_BODY"
PREV_GRP1_MAX_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
pts_list = [e["pts"] for e in d.get("events", [])]
print(max(pts_list) if pts_list else 0)
')"
echo "INFO: grp1_sync_before_bot_msg=${GRP1_BEFORE_BOT_BODY}"

# 15c. 用 bot token（Authorization: Bearer <tokenOnce>）POST /api/bot/sendMessage 向 grp1 发文本
http_req POST "/api/bot/sendMessage" "$BOT_TOKEN" "{\"chatId\":\"${GRP1_ID}\",\"text\":\"sync-e2e-group-msg-${PORT}\"}"
assert_status_2xx "15c. bot POST /api/bot/sendMessage 向 grp1 发消息"
BOT_GRP_SEND_BODY="$LAST_BODY"
GRP_MSG_ID="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
mid = d.get("messageId", "")
assert d.get("ok") is True and mid, f"unexpected sendMessage response: {d}"
print(mid)
')"
echo "INFO: bot_grp_send=${BOT_GRP_SEND_BODY}"
pass "15c. bot POST /api/bot/sendMessage (grp1) -> HTTP ${LAST_STATUS}, body=${BOT_GRP_SEND_BODY}"

# 15d. u1 GET /api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID} 断言出现 GROUP_MESSAGE 且 pts 严格单调增加
http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$U1_TOKEN"
assert_status 200 "15d. u1 GET /api/v2/sync (grp1)"
GRP1_AFTER_BOT_BODY="$LAST_BODY"
echo "INFO: grp1_sync_after_bot_msg=${GRP1_AFTER_BOT_BODY}"
GRP_MSG_MATCH="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
grp1, msg_id, prev_max = sys.argv[2], sys.argv[3], int(sys.argv[4])
events = d.get("events", [])
pts_list = [e["pts"] for e in events]
assert all(pts_list[i] < pts_list[i+1] for i in range(len(pts_list)-1)), f"pts not strictly ascending: {pts_list}"
matches = [
    e for e in events
    if e.get("kind") == "GROUP_MESSAGE"
    and e.get("conversationId") == grp1
    and e.get("payloadRef") == msg_id
]
assert len(matches) == 1, f"expected 1 GROUP_MESSAGE for msg_id={msg_id}, got matches={matches}, events={events}"
m = matches[0]
m_pts = m["pts"]
assert m_pts > prev_max, f"expected GROUP_MESSAGE pts ({m_pts}) > prev_grp1_max_pts ({prev_max})"
print(m_pts)
' "$GRP1_ID" "$GRP_MSG_ID" "$PREV_GRP1_MAX_PTS")"
pass "15d. u1 sync(grp1) 出现 GROUP_MESSAGE (pts=${GRP_MSG_MATCH} > prev_max=${PREV_GRP1_MAX_PTS}, payloadRef=${GRP_MSG_ID})"

# 15e. u3（非群成员）用同一 conversationId 拉取，断言看不到该 GROUP_MESSAGE（返回空且不含该 pts）
http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${GRP1_ID}" "$U3_TOKEN"
assert_status 200 "15e. u3 (非群成员) GET /api/v2/sync (grp1)"
U3_GRP1_AFTER_BOT_BODY="$LAST_BODY"
echo "INFO: u3_grp1_sync_after_bot_msg=${U3_GRP1_AFTER_BOT_BODY}"
json_py '
import json, sys
d = json.loads(sys.argv[1])
msg_id, msg_pts = sys.argv[2], int(sys.argv[3])
events = d.get("events", [])
leaked = [
    e for e in events
    if e.get("pts") == msg_pts or e.get("kind") == "GROUP_MESSAGE" or e.get("payloadRef") == msg_id
]
assert not leaked, f"non-member u3 saw GROUP_MESSAGE: leaked={leaked}, body={d}"
assert events == [], f"non-member u3 leaked grp1 events: {d}"
' "$GRP_MSG_ID" "$GRP_MSG_MATCH"
pass "15e. 非群成员 u3 sync(grp1) 返回空，未泄露 GROUP_MESSAGE (pts=${GRP_MSG_MATCH}, payloadRef=${GRP_MSG_ID})"

# 15f. 私聊路径：u1 通过 POST /api/bots/${BOT_ID}/dm 建立与 bot 的 1:1 会话，bot 发消息 -> u1 sync 出现 MESSAGE
http_req POST "/api/bots/${BOT_ID}/dm" "$U1_TOKEN"
assert_status_2xx "15f. u1 POST /api/bots/${BOT_ID}/dm 创建与 bot 的私聊"
BOT_DM_CREATE_BODY="$LAST_BODY"
BOT_DM_ID="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
cid = d.get("id", "")
assert cid, f"missing dm chat id: {d}"
print(cid)
')"
echo "INFO: bot_dm_created=${BOT_DM_CREATE_BODY}"

http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${BOT_DM_ID}" "$U1_TOKEN"
assert_status 200 "15f前置. u1 读取发消息前 bot DM 事件水位"
DM_BEFORE_BOT_BODY="$LAST_BODY"
PREV_DM_MAX_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
pts_list = [e["pts"] for e in d.get("events", [])]
print(max(pts_list) if pts_list else 0)
')"
echo "INFO: dm_sync_before_bot_msg=${DM_BEFORE_BOT_BODY}"

http_req POST "/api/bot/sendMessage" "$BOT_TOKEN" "{\"chatId\":\"${BOT_DM_ID}\",\"text\":\"sync-e2e-dm-msg-${PORT}\"}"
assert_status_2xx "15f. bot POST /api/bot/sendMessage 向 DM 发消息"
BOT_DM_SEND_BODY="$LAST_BODY"
DM_MSG_ID="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
mid = d.get("messageId", "")
assert d.get("ok") is True and mid, f"unexpected dm sendMessage response: {d}"
print(mid)
')"
echo "INFO: bot_dm_send=${BOT_DM_SEND_BODY}"

http_req GET "/api/v2/sync?since=0&limit=100&conversationId=${BOT_DM_ID}" "$U1_TOKEN"
assert_status 200 "15f. u1 GET /api/v2/sync (bot DM)"
DM_AFTER_BOT_BODY="$LAST_BODY"
echo "INFO: dm_sync_after_bot_msg=${DM_AFTER_BOT_BODY}"
DM_MSG_PTS="$(json_py '
import json, sys
d = json.loads(sys.argv[1])
dm_id, msg_id, prev_dm_max, grp_msg_pts = sys.argv[2], sys.argv[3], int(sys.argv[4]), int(sys.argv[5])
events = d.get("events", [])
pts_list = [e["pts"] for e in events]
assert all(pts_list[i] < pts_list[i+1] for i in range(len(pts_list)-1)), f"pts not strictly ascending: {pts_list}"
matches = [
    e for e in events
    if e.get("kind") == "MESSAGE"
    and e.get("conversationId") == dm_id
    and e.get("payloadRef") == msg_id
]
assert len(matches) == 1, f"expected 1 MESSAGE for msg_id={msg_id}, got matches={matches}, events={events}"
m = matches[0]
m_pts = m["pts"]
assert m_pts > prev_dm_max, f"expected MESSAGE pts ({m_pts}) > prev_dm_max ({prev_dm_max})"
assert m_pts > grp_msg_pts, f"expected MESSAGE pts ({m_pts}) > grp_msg_pts ({grp_msg_pts})"
print(m_pts)
' "$BOT_DM_ID" "$DM_MSG_ID" "$PREV_DM_MAX_PTS" "$GRP_MSG_MATCH")"
pass "15f. u1 sync(bot_dm=${BOT_DM_ID}) 出现 MESSAGE (pts=${DM_MSG_PTS} > prev_dm_max=${PREV_DM_MAX_PTS} / grp_msg_pts=${GRP_MSG_MATCH}, payloadRef=${DM_MSG_ID})"

echo "[sync-e2e] DONE: passed=${PASSED} failed=${FAILED}"
