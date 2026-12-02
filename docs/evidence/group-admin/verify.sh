#!/bin/bash
# 群管理实测：解散群 + 每群独立成员上限。
# 只连接隔离服务端（默认 127.0.0.1:18087），不触碰共享 8080。
set -uo pipefail

BASE_URL="${BASE_URL:-http://127.0.0.1:18087}"
HERE="$(cd "$(dirname "$0")" && pwd)"
TRANSCRIPT="${TRANSCRIPT:-$HERE/api-transcript.txt}"
TMP_BODY="$(mktemp)"
trap 'rm -f "$TMP_BODY"' EXIT

LAST_CODE=""
LAST_BODY=""
FAILURES=0
CHECKS=0

log() { printf '%s\n' "$*" | tee -a "$TRANSCRIPT"; }

redact_body() {
  printf '%s' "$1" | sed -E \
    -e 's/("(token|refreshToken)":")[^"]*"/\1<redacted>"/g' \
    -e 's/("payload":")maodouchat:chat-invite:v1:[^"]*"/\1<redacted>"/g'
}

call() {
  local method="$1" path="$2" token="$3" body="${4-__NOBODY__}"
  local args=(-sS -o "$TMP_BODY" -w '%{http_code}' -X "$method" "$BASE_URL$path")
  if [ "$token" != "__ANON__" ]; then
    args+=(-H "Authorization: Bearer $token")
  fi
  if [ "$body" != "__NOBODY__" ]; then
    args+=(-H 'Content-Type: application/json' -d "$body")
  fi
  LAST_CODE="$(curl "${args[@]}")"
  LAST_BODY="$(cat "$TMP_BODY")"
}

record() {
  local label="$1" method="$2" path="$3" token="$4" body="${5-__NOBODY__}"
  call "$method" "$path" "$token" "$body"
  local shown
  shown="$(redact_body "$LAST_BODY")"
  {
    printf -- '--- %s\n' "$label"
    printf '%s %s\n' "$method" "$path"
    printf 'HTTP %s\n' "$LAST_CODE"
    printf '%s\n\n' "$shown"
  } >> "$TRANSCRIPT"
  printf '%-48s %-6s %s  %.170s\n' "$label" "$method" "$LAST_CODE" "$shown" >&2
}

fail() {
  FAILURES=$((FAILURES + 1))
  log "ASSERT FAIL: $*"
}

assert_status() {
  CHECKS=$((CHECKS + 1))
  [ "$LAST_CODE" = "$1" ] || fail "status expected $1 got $LAST_CODE"
}

json_value() {
  local field="$1"
  python3 -c '
import json, sys
raw = sys.stdin.read()
try:
    value = json.loads(raw)
except Exception:
    print("__INVALID_JSON__")
    raise SystemExit(0)
if not isinstance(value, dict) or sys.argv[1] not in value:
    print("__MISSING__")
else:
    current = value[sys.argv[1]]
    print("null" if current is None else str(current))
' "$field" <<< "$LAST_BODY"
}

assert_field() {
  CHECKS=$((CHECKS + 1))
  local actual
  actual="$(json_value "$1")"
  [ "$actual" = "$2" ] || fail "field $1 expected $2 got $actual"
}

assert_code() {
  CHECKS=$((CHECKS + 1))
  local actual
  actual="$(json_value code)"
  [ "$actual" = "$1" ] || fail "code expected $1 got $actual"
}

register() {
  local label="$1" name="$2" email="$3"
  record "$label" POST /api/auth/register __ANON__ \
    "{\"name\":\"$name\",\"email\":\"$email\",\"password\":\"Password123!\"}"
  assert_status 200
}

token_of_last() { json_value token; }
id_of_last() { json_value userId; }
chat_id_of_last() { json_value id; }

find_invite() {
  local chat_id="$1"
  python3 -c '
import json, sys
items = json.loads(sys.stdin.read())
print(next((item["id"] for item in items if item.get("chatId") == sys.argv[1]), ""))
' "$chat_id" <<< "$LAST_BODY"
}

create_group() {
  local name="$1"
  record "create group: $name" POST /api/chats "$TOKEN_OWNER" \
    "{\"participantIds\":[],\"isGroup\":true,\"groupName\":\"$name\"}"
  assert_status 201
  chat_id_of_last
}

invite_and_accept() {
  local chat_id="$1" invitee_token="$2" target_id="$3" label="$4"
  record "$label invite" POST "/api/chats/$chat_id/members" "$TOKEN_OWNER" \
    "{\"participantIds\":[\"$target_id\"]}"
  assert_status 200
  record "$label inbox" GET /api/group-invitations "$invitee_token" __NOBODY__
  assert_status 200
  local invite_id
  invite_id="$(find_invite "$chat_id")"
  if [ -z "$invite_id" ]; then
    fail "$label invitation id not found"
    return 1
  fi
  record "$label accept" POST "/api/group-invitations/$invite_id/accept" "$invitee_token" __NOBODY__
  assert_status 200
}

: > "$TRANSCRIPT"
log "== Maodouchat group admin live verification =="
log "base_url=$BASE_URL"
log "started_at=$(date -Iseconds)"
log "head=$(git -C "$HERE/../../.." rev-parse HEAD 2>/dev/null || echo unknown)"
log "tokens redacted: yes (ephemeral local test JWTs)"
log ""

TS="$(date +%s)"
register "register owner" "GA Owner" "ga-owner-$TS@example.test"
TOKEN_OWNER="$(token_of_last)"
ID_OWNER="$(id_of_last)"
register "register member" "GA Member" "ga-member-$TS@example.test"
TOKEN_MEMBER="$(token_of_last)"
ID_MEMBER="$(id_of_last)"
register "register outsider" "GA Outsider" "ga-outsider-$TS@example.test"
TOKEN_OUTSIDER="$(token_of_last)"
ID_OUTSIDER="$(id_of_last)"
register "register third" "GA Third" "ga-third-$TS@example.test"
TOKEN_THIRD="$(token_of_last)"
ID_THIRD="$(id_of_last)"
register "register fourth" "GA Fourth" "ga-fourth-$TS@example.test"
TOKEN_FOURTH="$(token_of_last)"
ID_FOURTH="$(id_of_last)"
register "register fifth" "GA Fifth" "ga-fifth-$TS@example.test"
TOKEN_FIFTH="$(token_of_last)"
ID_FIFTH="$(id_of_last)"

log ""
log "-- dissolve: owner-only + confirmation + cascade --"
GROUP_DISSOLVE="$(create_group "Dissolve Live")"
invite_and_accept "$GROUP_DISSOLVE" "$TOKEN_MEMBER" "$ID_MEMBER" "dissolve group member"

record "dissolve missing confirmation" POST "/api/chats/$GROUP_DISSOLVE/dissolve" "$TOKEN_OWNER" __NOBODY__
assert_status 400
assert_code GROUP_DISSOLVE_CONFIRMATION_REQUIRED

record "dissolve confirm=false" POST "/api/chats/$GROUP_DISSOLVE/dissolve" "$TOKEN_OWNER" '{"confirm":false}'
assert_status 400
assert_code GROUP_DISSOLVE_CONFIRMATION_REQUIRED

record "dissolve by member" POST "/api/chats/$GROUP_DISSOLVE/dissolve" "$TOKEN_MEMBER" '{"confirm":true}'
assert_status 403
assert_code GROUP_PERMISSION_DENIED

record "dissolve by outsider" POST "/api/chats/$GROUP_DISSOLVE/dissolve" "$TOKEN_OUTSIDER" '{"confirm":true}'
assert_status 403
assert_code GROUP_ACTOR_NOT_MEMBER

record "dissolve by owner" POST "/api/chats/$GROUP_DISSOLVE/dissolve" "$TOKEN_OWNER" '{"confirm":true}'
assert_status 200
assert_field status dissolved

record "owner GET dissolved group" GET "/api/chats/$GROUP_DISSOLVE" "$TOKEN_OWNER" __NOBODY__
assert_status 404
record "member GET dissolved group" GET "/api/chats/$GROUP_DISSOLVE" "$TOKEN_MEMBER" __NOBODY__
assert_status 404
record "owner list after dissolve" GET /api/chats "$TOKEN_OWNER" __NOBODY__
assert_status 200
CHECKS=$((CHECKS + 1))
if printf '%s' "$LAST_BODY" | grep -q "$GROUP_DISSOLVE"; then
  fail "dissolved group still present in owner chat list"
fi
record "member list after dissolve" GET /api/chats "$TOKEN_MEMBER" __NOBODY__
assert_status 200
CHECKS=$((CHECKS + 1))
if printf '%s' "$LAST_BODY" | grep -q "$GROUP_DISSOLVE"; then
  fail "dissolved group still present in member chat list"
fi
record "second dissolve" POST "/api/chats/$GROUP_DISSOLVE/dissolve" "$TOKEN_OWNER" '{"confirm":true}'
assert_status 404
assert_code GROUP_NOT_FOUND

log ""
log "-- member limit: read, permissions, range --"
GROUP_LIMIT="$(create_group "Limit Live")"
invite_and_accept "$GROUP_LIMIT" "$TOKEN_MEMBER" "$ID_MEMBER" "limit group member"

record "initial GET member limit" GET "/api/chats/$GROUP_LIMIT" "$TOKEN_OWNER" __NOBODY__
assert_status 200
assert_field memberLimit null
assert_field memberLimitDefault 200

record "member sets limit" PUT "/api/chats/$GROUP_LIMIT/member-limit" "$TOKEN_MEMBER" '{"memberLimit":3}'
assert_status 403
assert_code GROUP_PERMISSION_DENIED

record "owner sets limit too low" PUT "/api/chats/$GROUP_LIMIT/member-limit" "$TOKEN_OWNER" '{"memberLimit":1}'
assert_status 400
assert_code GROUP_MEMBER_LIMIT_INVALID

record "owner sets limit too high" PUT "/api/chats/$GROUP_LIMIT/member-limit" "$TOKEN_OWNER" '{"memberLimit":201}'
assert_status 400
assert_code GROUP_MEMBER_LIMIT_INVALID

record "owner sets limit=3" PUT "/api/chats/$GROUP_LIMIT/member-limit" "$TOKEN_OWNER" '{"memberLimit":3}'
assert_status 200
assert_field memberLimit 3
record "GET reflects member limit" GET "/api/chats/$GROUP_LIMIT" "$TOKEN_OWNER" __NOBODY__
assert_status 200
assert_field memberLimit 3

invite_and_accept "$GROUP_LIMIT" "$TOKEN_THIRD" "$ID_THIRD" "third member"
record "invite fourth at limit=3" POST "/api/chats/$GROUP_LIMIT/members" "$TOKEN_OWNER" \
  "{\"participantIds\":[\"$ID_FOURTH\"]}"
assert_status 409
assert_code GROUP_MEMBER_LIMIT_EXCEEDED

record "owner promotes member to admin" PUT "/api/chats/$GROUP_LIMIT/members/$ID_MEMBER/role" "$TOKEN_OWNER" \
  '{"role":"ADMIN"}'
assert_status 200
record "admin raises limit=4" PUT "/api/chats/$GROUP_LIMIT/member-limit" "$TOKEN_MEMBER" '{"memberLimit":4}'
assert_status 200
assert_field memberLimit 4

record "admin invites fourth" POST "/api/chats/$GROUP_LIMIT/members" "$TOKEN_MEMBER" \
  "{\"participantIds\":[\"$ID_FOURTH\"]}"
assert_status 200
record "fourth inbox" GET /api/group-invitations "$TOKEN_FOURTH" __NOBODY__
assert_status 200
INVITE_FOURTH="$(find_invite "$GROUP_LIMIT")"
record "fourth accepts" POST "/api/group-invitations/$INVITE_FOURTH/accept" "$TOKEN_FOURTH" __NOBODY__
assert_status 200

record "invite fifth at limit=4" POST "/api/chats/$GROUP_LIMIT/members" "$TOKEN_MEMBER" \
  "{\"participantIds\":[\"$ID_FIFTH\"]}"
assert_status 409
assert_code GROUP_MEMBER_LIMIT_EXCEEDED

record "create invite token at limit" POST "/api/chats/$GROUP_LIMIT/invite-token" "$TOKEN_OWNER" \
  '{"rotate":true,"expiresInSeconds":3600,"maxUses":10}'
assert_status 200
INVITE_TOKEN="$(json_value token)"
record "fifth joins by token at limit" POST /api/chats/join-by-invite "$TOKEN_FIFTH" \
  "{\"token\":\"$INVITE_TOKEN\"}"
assert_status 409
assert_code GROUP_MEMBER_LIMIT_EXCEEDED

log ""
log "-- non-group chats are rejected --"
record "create direct chat" POST /api/chats "$TOKEN_OWNER" \
  "{\"participantIds\":[\"$ID_MEMBER\"],\"isGroup\":false}"
assert_status 201
DIRECT_ID="$(chat_id_of_last)"
record "dissolve direct chat" POST "/api/chats/$DIRECT_ID/dissolve" "$TOKEN_OWNER" '{"confirm":true}'
assert_status 404
assert_code GROUP_NOT_FOUND
record "member limit on direct chat" PUT "/api/chats/$DIRECT_ID/member-limit" "$TOKEN_OWNER" '{"memberLimit":3}'
assert_status 404
assert_code GROUP_NOT_FOUND

log ""
log "checks=$CHECKS failures=$FAILURES"
log "finished_at=$(date -Iseconds)"
if [ "$FAILURES" -ne 0 ]; then
  exit 1
fi
