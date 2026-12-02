#!/bin/bash
# 服务端会话/群组授权矩阵实测：只连接隔离服务端（默认 127.0.0.1:18088）。
set -uo pipefail

BASE_URL="${BASE_URL:-http://127.0.0.1:18088}"
HERE="$(cd "$(dirname "$0")" && pwd)"
TRANSCRIPT="${TRANSCRIPT:-$HERE/api-transcript.txt}"
TMP_BODY="$(mktemp)"
TMP_BIN="$(mktemp)"
trap 'rm -f "$TMP_BODY" "$TMP_BIN"' EXIT

LAST_CODE=""
LAST_BODY=""
FAILURES=0
CHECKS=0
CALLS=0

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
  CALLS=$((CALLS + 1))
}

write_record() {
  local label="$1" method="$2" path="$3" shown="$4"
  {
    printf -- '--- %s\n' "$label"
    printf '%s %s\n' "$method" "$path"
    printf 'HTTP %s\n' "$LAST_CODE"
    printf '%s\n\n' "$shown"
  } >> "$TRANSCRIPT"
  printf '%-52s %-6s %s  %.150s\n' "$label" "$method" "$LAST_CODE" "$shown" >&2
}

record() {
  local label="$1" method="$2" path="$3" token="$4" body="${5-__NOBODY__}"
  call "$method" "$path" "$token" "$body"
  write_record "$label" "$method" "$path" "$(redact_body "$LAST_BODY")"
}

record_octet() {
  local label="$1" path="$2" token="$3" bytes="$4"
  printf '%s' "$bytes" > "$TMP_BIN"
  local sha
  sha="$(shasum -a 256 "$TMP_BIN" | awk '{print $1}')"
  local args=(-sS -o "$TMP_BODY" -w '%{http_code}' -X POST "$BASE_URL$path"
    -H "X-Content-SHA256: $sha" -H 'Content-Type: application/octet-stream'
    --data-binary "@$TMP_BIN")
  if [ "$token" != "__ANON__" ]; then
    args+=(-H "Authorization: Bearer $token")
  fi
  LAST_CODE="$(curl "${args[@]}")"
  LAST_BODY="$(cat "$TMP_BODY")"
  CALLS=$((CALLS + 1))
  write_record "$label" POST "$path" "$(redact_body "$LAST_BODY")"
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
  local name="$1" chat_type="${2:-GROUP}"
  record "create group: $name" POST /api/chats "$TOKEN_OWNER" \
    "{\"participantIds\":[],\"isGroup\":true,\"groupName\":\"$name\",\"chatType\":\"$chat_type\"}"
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
log "== Maodouchat server-authz role x resource live verification =="
log "base_url=$BASE_URL"
log "started_at=$(date -Iseconds)"
log "head=$(git -C "$HERE/../../.." rev-parse HEAD 2>/dev/null || echo unknown)"
log "tokens redacted: yes (ephemeral local test JWTs)"
log "shared instance localhost:8080 untouched: yes (isolated port only)"
log ""

TS="$(date +%s)"
register "register owner" "AZ Owner" "az-owner-$TS@example.test"
TOKEN_OWNER="$(token_of_last)"; ID_OWNER="$(id_of_last)"
register "register member" "AZ Member" "az-member-$TS@example.test"
TOKEN_MEMBER="$(token_of_last)"; ID_MEMBER="$(id_of_last)"
register "register outsider" "AZ Outsider" "az-outsider-$TS@example.test"
TOKEN_OUTSIDER="$(token_of_last)"; ID_OUTSIDER="$(id_of_last)"
register "register admin" "AZ Admin" "az-admin-$TS@example.test"
TOKEN_ADMIN="$(token_of_last)"; ID_ADMIN="$(id_of_last)"
register "register spare" "AZ Spare" "az-spare-$TS@example.test"
TOKEN_SPARE="$(token_of_last)"; ID_SPARE="$(id_of_last)"
register "register blocked" "AZ Blocked" "az-blocked-$TS@example.test"
TOKEN_BLOCKED="$(token_of_last)"; ID_BLOCKED="$(id_of_last)"

log ""
log "-- conversation read / settings / leave --"
G1="$(create_group "AZ Conversation")"
invite_and_accept "$G1" "$TOKEN_MEMBER" "$ID_MEMBER" "conversation member"
record "member GET conversation" GET "/api/chats/$G1" "$TOKEN_MEMBER" __NOBODY__
assert_status 200
record "outsider GET conversation" GET "/api/chats/$G1" "$TOKEN_OUTSIDER" __NOBODY__
assert_status 404
record "anonymous GET conversation" GET "/api/chats/$G1" __ANON__ __NOBODY__
assert_status 401
record "member PUT own settings" PUT "/api/chats/$G1/settings" "$TOKEN_MEMBER" \
  '{"pinned":true,"notificationsMuted":true}'
assert_status 200
record "outsider PUT settings" PUT "/api/chats/$G1/settings" "$TOKEN_OUTSIDER" '{"pinned":true}'
assert_status 404
record "member chat list" GET /api/chats "$TOKEN_MEMBER" __NOBODY__
assert_status 200
record "outsider DELETE conversation" DELETE "/api/chats/$G1" "$TOKEN_OUTSIDER" __NOBODY__
assert_status 403
record "owner DELETE non-solo group" DELETE "/api/chats/$G1" "$TOKEN_OWNER" __NOBODY__
assert_status 409
assert_code GROUP_OWNER_TRANSFER_REQUIRED
record "member leave group" DELETE "/api/chats/$G1" "$TOKEN_MEMBER" __NOBODY__
assert_status 200
record "member GET after leave" GET "/api/chats/$G1" "$TOKEN_MEMBER" __NOBODY__
assert_status 404

log ""
log "-- group profile / avatar / member list --"
G2="$(create_group "AZ Profile")"
invite_and_accept "$G2" "$TOKEN_MEMBER" "$ID_MEMBER" "profile member"
invite_and_accept "$G2" "$TOKEN_ADMIN" "$ID_ADMIN" "profile admin"
record "owner promotes admin" PUT "/api/chats/$G2/members/$ID_ADMIN/role" "$TOKEN_OWNER" '{"role":"ADMIN"}'
assert_status 200
record "member rename" PUT "/api/chats/$G2/name" "$TOKEN_MEMBER" '{"groupName":"Member Rename"}'
assert_status 403
assert_code GROUP_PERMISSION_DENIED
record "outsider rename" PUT "/api/chats/$G2/name" "$TOKEN_OUTSIDER" '{"groupName":"Outsider Rename"}'
assert_status 403
record "admin rename" PUT "/api/chats/$G2/name" "$TOKEN_ADMIN" '{"groupName":"Admin Rename"}'
assert_status 200
record "member announcement" PUT "/api/chats/$G2/announcement" "$TOKEN_MEMBER" '{"announcement":"x"}'
assert_status 403
record "owner announcement" PUT "/api/chats/$G2/announcement" "$TOKEN_OWNER" '{"announcement":"owner"}'
assert_status 200
record "member avatar" POST "/api/chats/$G2/avatar" "$TOKEN_MEMBER" '{"base64Data":"AAAA"}'
assert_status 403
record "outsider avatar" POST "/api/chats/$G2/avatar" "$TOKEN_OUTSIDER" '{"base64Data":"AAAA"}'
assert_status 403
record "member member-list" GET "/api/chats/$G2/members" "$TOKEN_MEMBER" __NOBODY__
assert_status 200
record "outsider member-list" GET "/api/chats/$G2/members" "$TOKEN_OUTSIDER" __NOBODY__
assert_status 403
record "anonymous member-list" GET "/api/chats/$G2/members" __ANON__ __NOBODY__
assert_status 401

log ""
log "-- member management --"
G3="$(create_group "AZ Members")"
invite_and_accept "$G3" "$TOKEN_MEMBER" "$ID_MEMBER" "mgmt member"
invite_and_accept "$G3" "$TOKEN_ADMIN" "$ID_ADMIN" "mgmt admin"
invite_and_accept "$G3" "$TOKEN_SPARE" "$ID_SPARE" "mgmt spare"
record "owner promotes admin" PUT "/api/chats/$G3/members/$ID_ADMIN/role" "$TOKEN_OWNER" '{"role":"ADMIN"}'
assert_status 200
record "member add user" POST "/api/chats/$G3/members" "$TOKEN_MEMBER" "{\"participantIds\":[\"$ID_BLOCKED\"]}"
assert_status 403
record "outsider add user" POST "/api/chats/$G3/members" "$TOKEN_OUTSIDER" "{\"participantIds\":[\"$ID_BLOCKED\"]}"
assert_status 403
record "owner blocks candidate" POST "/api/users/block/$ID_BLOCKED" "$TOKEN_OWNER" '{}'
assert_status 200
record "admin add blocked user" POST "/api/chats/$G3/members" "$TOKEN_ADMIN" "{\"participantIds\":[\"$ID_BLOCKED\"]}"
assert_status 403
assert_code GROUP_MEMBER_BLOCKED
record "member kick spare" DELETE "/api/chats/$G3/members/$ID_SPARE" "$TOKEN_MEMBER" __NOBODY__
assert_status 403
record "outsider kick spare" DELETE "/api/chats/$G3/members/$ID_SPARE" "$TOKEN_OUTSIDER" __NOBODY__
assert_status 403
record "admin kick owner" DELETE "/api/chats/$G3/members/$ID_OWNER" "$TOKEN_ADMIN" __NOBODY__
assert_status 403
record "admin kick self" DELETE "/api/chats/$G3/members/$ID_ADMIN" "$TOKEN_ADMIN" __NOBODY__
assert_status 400
record "member change role" PUT "/api/chats/$G3/members/$ID_SPARE/role" "$TOKEN_MEMBER" '{"role":"ADMIN"}'
assert_status 403
record "admin change peer role" PUT "/api/chats/$G3/members/$ID_SPARE/role" "$TOKEN_ADMIN" '{"role":"ADMIN"}'
assert_status 403
record "owner promote spare" PUT "/api/chats/$G3/members/$ID_SPARE/role" "$TOKEN_OWNER" '{"role":"ADMIN"}'
assert_status 200
record "admin transfer ownership" PUT "/api/chats/$G3/members/$ID_SPARE/ownership" "$TOKEN_ADMIN" '{}'
assert_status 403
record "member mute peer" PUT "/api/chats/$G3/members/$ID_SPARE/mute" "$TOKEN_MEMBER" \
  "{\"mutedUntil\":$(( $(date +%s) * 1000 + 600000 ))}"
assert_status 403
record "admin mute owner" PUT "/api/chats/$G3/members/$ID_OWNER/mute" "$TOKEN_ADMIN" \
  "{\"mutedUntil\":$(( $(date +%s) * 1000 + 600000 ))}"
assert_status 403
record "member mute-all" POST "/api/chats/$G3/mute-all" "$TOKEN_MEMBER" \
  "{\"mutedUntil\":$(( $(date +%s) * 1000 + 600000 ))}"
assert_status 403
record "admin mute-all" POST "/api/chats/$G3/mute-all" "$TOKEN_ADMIN" \
  "{\"mutedUntil\":$(( $(date +%s) * 1000 + 600000 ))}"
assert_status 200

log ""
log "-- invite token: issue / consume / replay / blocked / channel --"
G4="$(create_group "AZ Invite")"
invite_and_accept "$G4" "$TOKEN_MEMBER" "$ID_MEMBER" "invite member"
record "member issue invite" POST "/api/chats/$G4/invite-token" "$TOKEN_MEMBER" \
  '{"expiresInSeconds":300,"maxUses":1}'
assert_status 403
record "outsider issue invite" POST "/api/chats/$G4/invite-token" "$TOKEN_OUTSIDER" \
  '{"expiresInSeconds":300,"maxUses":1}'
assert_status 403
record "owner issue invite maxUses=1" POST "/api/chats/$G4/invite-token" "$TOKEN_OWNER" \
  '{"expiresInSeconds":300,"maxUses":1}'
assert_status 200
INVITE_1="$(json_value token)"
record "outsider joins by invite" POST /api/chats/join-by-invite "$TOKEN_OUTSIDER" "{\"token\":\"$INVITE_1\"}"
assert_status 200
record "outsider replays invite" POST /api/chats/join-by-invite "$TOKEN_OUTSIDER" "{\"token\":\"$INVITE_1\"}"
assert_status 404
record "second user after maxUses" POST /api/chats/join-by-invite "$TOKEN_SPARE" "{\"token\":\"$INVITE_1\"}"
assert_status 404
record "owner issues invite 2" POST "/api/chats/$G4/invite-token" "$TOKEN_OWNER" \
  '{"expiresInSeconds":600,"maxUses":10}'
assert_status 200
INVITE_2="$(json_value token)"
record "spare joins by invite 2" POST /api/chats/join-by-invite "$TOKEN_SPARE" "{\"token\":\"$INVITE_2\"}"
assert_status 200
record "blocked user joins by invite 2" POST /api/chats/join-by-invite "$TOKEN_BLOCKED" "{\"token\":\"$INVITE_2\"}"
assert_status 403
record "member reads invite queue" GET "/api/chats/$G4/invitations" "$TOKEN_MEMBER" __NOBODY__
assert_status 403
record "owner reads invite queue" GET "/api/chats/$G4/invitations" "$TOKEN_OWNER" __NOBODY__
assert_status 200
record "nonmember reads invite queue" GET "/api/chats/$G4/invitations" "$TOKEN_BLOCKED" __NOBODY__
assert_status 404
G_CHANNEL="$(create_group "AZ Channel" "CHANNEL")"
record "channel owner issue invite" POST "/api/chats/$G_CHANNEL/invite-token" "$TOKEN_OWNER" \
  '{"expiresInSeconds":300,"maxUses":1}'
assert_status 403

log ""
log "-- group play: poll / chain / checkin / pk --"
G5="$(create_group "AZ Play")"
invite_and_accept "$G5" "$TOKEN_MEMBER" "$ID_MEMBER" "play member"
invite_and_accept "$G5" "$TOKEN_ADMIN" "$ID_ADMIN" "play admin"
record "owner promotes play admin" PUT "/api/chats/$G5/members/$ID_ADMIN/role" "$TOKEN_OWNER" '{"role":"ADMIN"}'
assert_status 200
record "outsider creates poll" POST "/api/chats/$G5/polls" "$TOKEN_OUTSIDER" \
  '{"question":"Q","options":["A","B"],"multi":false,"anonymous":false}'
assert_status 403
record "member creates poll" POST "/api/chats/$G5/polls" "$TOKEN_MEMBER" \
  '{"question":"Q","options":["A","B"],"multi":false,"anonymous":false}'
assert_status 200
POLL_MEMBER="$(json_value id)"
record "outsider votes poll" POST "/api/polls/$POLL_MEMBER/vote" "$TOKEN_OUTSIDER" '{"optionIndexes":[0]}'
assert_status 400
record "member votes own poll" POST "/api/polls/$POLL_MEMBER/vote" "$TOKEN_MEMBER" '{"optionIndexes":[0]}'
assert_status 200
record "admin creates poll" POST "/api/chats/$G5/polls" "$TOKEN_ADMIN" \
  '{"question":"Q2","options":["A","B"],"multi":false,"anonymous":false}'
assert_status 200
POLL_ADMIN="$(json_value id)"
record "member closes admin poll" POST "/api/polls/$POLL_ADMIN/close" "$TOKEN_MEMBER" '{}'
assert_status 403
record "admin closes own poll" POST "/api/polls/$POLL_ADMIN/close" "$TOKEN_ADMIN" '{}'
assert_status 200
record "outsider reads poll list" GET "/api/chats/$G5/polls" "$TOKEN_OUTSIDER" __NOBODY__
assert_status 403
record "member reads poll detail" GET "/api/polls/$POLL_MEMBER" "$TOKEN_MEMBER" __NOBODY__
assert_status 200
record "outsider reads poll detail" GET "/api/polls/$POLL_MEMBER" "$TOKEN_OUTSIDER" __NOBODY__
assert_status 404
record "member reads poll sync" GET "/api/chats/$G5/polls/sync" "$TOKEN_MEMBER" __NOBODY__
assert_status 200
record "outsider reads poll sync" GET "/api/chats/$G5/polls/sync" "$TOKEN_OUTSIDER" __NOBODY__
assert_status 403
record "outsider creates chain" POST "/api/chats/$G5/chains" "$TOKEN_OUTSIDER" \
  '{"title":"T","topic":"x","maxEntries":10}'
assert_status 403
record "member creates chain" POST "/api/chats/$G5/chains" "$TOKEN_MEMBER" \
  '{"title":"T","topic":"x","maxEntries":10}'
assert_status 200
CHAIN_ID="$(json_value id)"
record "outsider reads chain detail" GET "/api/chains/$CHAIN_ID" "$TOKEN_OUTSIDER" __NOBODY__
assert_status 404
record "member reads chain detail" GET "/api/chains/$CHAIN_ID" "$TOKEN_MEMBER" __NOBODY__
assert_status 200
record "outsider joins chain" POST "/api/chains/$CHAIN_ID/entries" "$TOKEN_OUTSIDER" '{"content":"x"}'
assert_status 403
record "member joins chain" POST "/api/chains/$CHAIN_ID/entries" "$TOKEN_MEMBER" '{"content":"x"}'
assert_status 200
record "outsider checkin" POST "/api/chats/$G5/checkins" "$TOKEN_OUTSIDER" '{}'
assert_status 403
record "member checkin" POST "/api/chats/$G5/checkins" "$TOKEN_MEMBER" '{}'
assert_status 200
record "member reads checkin rank" GET "/api/chats/$G5/checkins/rank" "$TOKEN_MEMBER" __NOBODY__
assert_status 200
record "outsider reads checkin rank" GET "/api/chats/$G5/checkins/rank" "$TOKEN_OUTSIDER" __NOBODY__
assert_status 403
record "outsider creates pk" POST "/api/chats/$G5/pk" "$TOKEN_OUTSIDER" \
  '{"leftTitle":"L","rightTitle":"R"}'
assert_status 403
record "admin creates pk" POST "/api/chats/$G5/pk" "$TOKEN_ADMIN" '{"leftTitle":"L","rightTitle":"R"}'
assert_status 200
PK_ID="$(json_value id)"
record "member reads pk" GET "/api/pk/$PK_ID" "$TOKEN_MEMBER" __NOBODY__
assert_status 200
record "outsider reads pk" GET "/api/pk/$PK_ID" "$TOKEN_OUTSIDER" __NOBODY__
assert_status 404
record "outsider votes pk" POST "/api/pk/$PK_ID/vote" "$TOKEN_OUTSIDER" '{"choice":"left"}'
assert_status 403
record "member votes pk" POST "/api/pk/$PK_ID/vote" "$TOKEN_MEMBER" '{"choice":"left"}'
assert_status 200
record "member closes admin pk" POST "/api/pk/$PK_ID/close" "$TOKEN_MEMBER" '{}'
assert_status 403
record "admin closes own pk" POST "/api/pk/$PK_ID/close" "$TOKEN_ADMIN" '{}'
assert_status 200

log ""
log "-- attachments: upload session / ownership / direct upload --"
G6="$(create_group "AZ Attachments")"
invite_and_accept "$G6" "$TOKEN_MEMBER" "$ID_MEMBER" "attachment member"
MSG_ID="m_az_$TS"
ATT_BODY="{\"chatId\":\"$G6\",\"messageId\":\"$MSG_ID\",\"cipherSha256\":\"$(printf 'a%.0s' {1..64})\",\"cipherSize\":32}"
record "outsider creates upload session" POST /api/attachment-uploads "$TOKEN_OUTSIDER" "$ATT_BODY"
assert_status 403
record "member creates upload session" POST /api/attachment-uploads "$TOKEN_MEMBER" "$ATT_BODY"
assert_status 201
ATT_ID="$(json_value id)"
record "member reads upload status" GET "/api/attachment-uploads/$ATT_ID" "$TOKEN_MEMBER" __NOBODY__
assert_status 200
record "outsider reads upload status" GET "/api/attachment-uploads/$ATT_ID" "$TOKEN_OUTSIDER" __NOBODY__
assert_status 404
record "owner reads other upload status" GET "/api/attachment-uploads/$ATT_ID" "$TOKEN_OWNER" __NOBODY__
assert_status 404
record "outsider deletes attachment" DELETE "/api/attachments/$ATT_ID" "$TOKEN_OUTSIDER" __NOBODY__
assert_status 404
record "owner deletes other attachment" DELETE "/api/attachments/$ATT_ID" "$TOKEN_OWNER" __NOBODY__
assert_status 404
record "outsider downloads pending attachment" GET "/api/attachments/$ATT_ID" "$TOKEN_OUTSIDER" __NOBODY__
assert_status 404
record_octet "outsider direct upload" "/api/attachments?chatId=$G6&messageId=m_az_direct_out" "$TOKEN_OUTSIDER" \
  "opaque-ciphertext-32-bytes-000000"
assert_status 403
record_octet "anonymous direct upload" "/api/attachments?chatId=$G6&messageId=m_az_direct_anon" "__ANON__" \
  "opaque-ciphertext-32-bytes-000000"
assert_status 401
record_octet "member direct upload" "/api/attachments?chatId=$G6&messageId=m_az_direct_member" "$TOKEN_MEMBER" \
  "opaque-ciphertext-32-bytes-000000"
assert_status 201
DIRECT_ATT_ID="$(json_value id)"
record "outsider downloads member attachment" GET "/api/attachments/$DIRECT_ATT_ID" "$TOKEN_OUTSIDER" __NOBODY__
assert_status 404
record "member deletes own upload" DELETE "/api/attachments/$ATT_ID" "$TOKEN_MEMBER" __NOBODY__
assert_status 200
record "verifyEncryptedAttachmentReady-style endpoint absent" GET "/api/attachments/$DIRECT_ATT_ID/verify" \
  "$TOKEN_MEMBER" __NOBODY__
assert_status 404

log ""
log "-- pins / audit / sender-key distributions --"
G7="$(create_group "AZ Audit")"
invite_and_accept "$G7" "$TOKEN_MEMBER" "$ID_MEMBER" "audit member"
invite_and_accept "$G7" "$TOKEN_ADMIN" "$ID_ADMIN" "audit admin"
record "owner promotes audit admin" PUT "/api/chats/$G7/members/$ID_ADMIN/role" "$TOKEN_OWNER" '{"role":"ADMIN"}'
assert_status 200
record "member pins message" POST "/api/chats/$G7/messages/m_missing/pin" "$TOKEN_MEMBER" '{}'
assert_status 403
record "outsider pins message" POST "/api/chats/$G7/messages/m_missing/pin" "$TOKEN_OUTSIDER" '{}'
assert_status 403
record "admin pins missing message" POST "/api/chats/$G7/messages/m_missing/pin" "$TOKEN_ADMIN" '{}'
assert_status 404
record "member reads pins" GET "/api/chats/$G7/pins" "$TOKEN_MEMBER" __NOBODY__
assert_status 200
record "outsider reads pins" GET "/api/chats/$G7/pins" "$TOKEN_OUTSIDER" __NOBODY__
assert_status 403
record "member reads audit" GET "/api/chats/$G7/audit" "$TOKEN_MEMBER" __NOBODY__
assert_status 403
record "outsider reads audit" GET "/api/chats/$G7/audit" "$TOKEN_OUTSIDER" __NOBODY__
assert_status 403
record "admin reads audit" GET "/api/chats/$G7/audit" "$TOKEN_ADMIN" __NOBODY__
assert_status 200
record "owner reads audit" GET "/api/chats/$G7/audit" "$TOKEN_OWNER" __NOBODY__
assert_status 200
record "outsider reads sender-key state" GET "/api/chats/$G7/sender-key-distributions" "$TOKEN_OUTSIDER" __NOBODY__
assert_status 403
record "member reads sender-key state" GET "/api/chats/$G7/sender-key-distributions" "$TOKEN_MEMBER" __NOBODY__
assert_status 200
record "channel subscriber reads audit" GET "/api/chats/$G_CHANNEL/audit" "$TOKEN_MEMBER" __NOBODY__
assert_status 403
record "channel owner reads audit" GET "/api/chats/$G_CHANNEL/audit" "$TOKEN_OWNER" __NOBODY__
assert_status 200

log ""
log "-- dissolve: owner-only / confirmation / cascade --"
G8="$(create_group "AZ Dissolve")"
invite_and_accept "$G8" "$TOKEN_MEMBER" "$ID_MEMBER" "dissolve member"
invite_and_accept "$G8" "$TOKEN_ADMIN" "$ID_ADMIN" "dissolve admin"
record "owner promotes dissolve admin" PUT "/api/chats/$G8/members/$ID_ADMIN/role" "$TOKEN_OWNER" '{"role":"ADMIN"}'
assert_status 200
record "dissolve missing confirmation" POST "/api/chats/$G8/dissolve" "$TOKEN_OWNER" __NOBODY__
assert_status 400
assert_code GROUP_DISSOLVE_CONFIRMATION_REQUIRED
record "dissolve confirm=false" POST "/api/chats/$G8/dissolve" "$TOKEN_OWNER" '{"confirm":false}'
assert_status 400
assert_code GROUP_DISSOLVE_CONFIRMATION_REQUIRED
record "member dissolve" POST "/api/chats/$G8/dissolve" "$TOKEN_MEMBER" '{"confirm":true}'
assert_status 403
assert_code GROUP_PERMISSION_DENIED
record "admin dissolve" POST "/api/chats/$G8/dissolve" "$TOKEN_ADMIN" '{"confirm":true}'
assert_status 403
assert_code GROUP_PERMISSION_DENIED
record "outsider dissolve" POST "/api/chats/$G8/dissolve" "$TOKEN_OUTSIDER" '{"confirm":true}'
assert_status 403
assert_code GROUP_ACTOR_NOT_MEMBER
record "owner dissolves" POST "/api/chats/$G8/dissolve" "$TOKEN_OWNER" '{"confirm":true}'
assert_status 200
assert_field status dissolved
record "owner GET dissolved" GET "/api/chats/$G8" "$TOKEN_OWNER" __NOBODY__
assert_status 404
record "member GET dissolved" GET "/api/chats/$G8" "$TOKEN_MEMBER" __NOBODY__
assert_status 404
record "owner list after dissolve" GET /api/chats "$TOKEN_OWNER" __NOBODY__
assert_status 200
CHECKS=$((CHECKS + 1))
if printf '%s' "$LAST_BODY" | grep -q "$G8"; then
  fail "dissolved group still present in owner chat list"
fi
record "second dissolve" POST "/api/chats/$G8/dissolve" "$TOKEN_OWNER" '{"confirm":true}'
assert_status 404
assert_code GROUP_NOT_FOUND

log ""
log "-- member limit: owner/admin / range / enforcement --"
G9="$(create_group "AZ Limit")"
invite_and_accept "$G9" "$TOKEN_MEMBER" "$ID_MEMBER" "limit member"
invite_and_accept "$G9" "$TOKEN_ADMIN" "$ID_ADMIN" "limit admin"
record "owner promotes limit admin" PUT "/api/chats/$G9/members/$ID_ADMIN/role" "$TOKEN_OWNER" '{"role":"ADMIN"}'
assert_status 200
record "initial member-limit read" GET "/api/chats/$G9" "$TOKEN_OWNER" __NOBODY__
assert_status 200
assert_field memberLimit null
assert_field memberLimitDefault 200
record "member sets limit" PUT "/api/chats/$G9/member-limit" "$TOKEN_MEMBER" '{"memberLimit":3}'
assert_status 403
assert_code GROUP_PERMISSION_DENIED
record "outsider sets limit" PUT "/api/chats/$G9/member-limit" "$TOKEN_OUTSIDER" '{"memberLimit":3}'
assert_status 403
assert_code GROUP_ACTOR_NOT_MEMBER
record "owner sets limit 0" PUT "/api/chats/$G9/member-limit" "$TOKEN_OWNER" '{"memberLimit":0}'
assert_status 400
assert_code GROUP_MEMBER_LIMIT_INVALID
record "owner sets limit -1" PUT "/api/chats/$G9/member-limit" "$TOKEN_OWNER" '{"memberLimit":-1}'
assert_status 400
assert_code GROUP_MEMBER_LIMIT_INVALID
record "owner sets limit 1" PUT "/api/chats/$G9/member-limit" "$TOKEN_OWNER" '{"memberLimit":1}'
assert_status 400
assert_code GROUP_MEMBER_LIMIT_INVALID
record "owner sets limit 201" PUT "/api/chats/$G9/member-limit" "$TOKEN_OWNER" '{"memberLimit":201}'
assert_status 400
assert_code GROUP_MEMBER_LIMIT_INVALID
record "admin sets limit 3" PUT "/api/chats/$G9/member-limit" "$TOKEN_ADMIN" '{"memberLimit":3}'
assert_status 200
assert_field memberLimit 3
record "owner sets limit 200" PUT "/api/chats/$G9/member-limit" "$TOKEN_OWNER" '{"memberLimit":200}'
assert_status 200
assert_field memberLimit 200

log ""
log "-- direct chat is not a group --"
record "create direct chat" POST /api/chats "$TOKEN_OWNER" \
  "{\"participantIds\":[\"$ID_MEMBER\"],\"isGroup\":false}"
assert_status 201
DIRECT_ID="$(chat_id_of_last)"
record "dissolve direct chat" POST "/api/chats/$DIRECT_ID/dissolve" "$TOKEN_OWNER" '{"confirm":true}'
assert_status 404
assert_code GROUP_NOT_FOUND
record "member-limit on direct chat" PUT "/api/chats/$DIRECT_ID/member-limit" "$TOKEN_OWNER" '{"memberLimit":3}'
assert_status 404
assert_code GROUP_NOT_FOUND

log ""
log "-- absent endpoints (explicit evidence, not a pass) --"
record "GET /api/chats/{id}/messages absent" GET "/api/chats/$G9/messages" "$TOKEN_OWNER" __NOBODY__
assert_status 404
record "PUT /api/chats/{id}/messages absent" PUT "/api/chats/$G9/messages" "$TOKEN_OWNER" '{}'
assert_status 404
record "DELETE /api/chats/{id}/messages absent" DELETE "/api/chats/$G9/messages" "$TOKEN_OWNER" __NOBODY__
assert_status 404
record "server verifyEncryptedAttachmentReady absent" POST "/api/attachments/att_missing/verify-encrypted" \
  "$TOKEN_OWNER" '{}'
assert_status 404
record "server draft endpoint absent" GET "/api/chats/$G9/draft" "$TOKEN_OWNER" __NOBODY__
assert_status 404

log ""
RECORDED_REQUESTS="$(grep -c '^HTTP ' "$TRANSCRIPT" || true)"
log "requests=$RECORDED_REQUESTS checks=$CHECKS failures=$FAILURES"
log "finished_at=$(date -Iseconds)"
if [ "$FAILURES" -ne 0 ]; then
  exit 1
fi
