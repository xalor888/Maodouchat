#!/usr/bin/env bash
# Probe: does a direct chat always list the peer first for both participants?
# Uses only public APIs (register + create chat + list chats) against the local server.
set -euo pipefail
BASE=${BASE:-http://localhost:8080}
STAMP=$(date +%s)

register() {
  local name="$1"
  curl -s -X POST "$BASE/api/auth/register" -H 'Content-Type: application/json' \
    -d "{\"name\":\"$name\",\"email\":\"$name@example.com\",\"password\":\"Passw0rd!123\"}"
}

json_get() {
  python3 -c "import json,sys;d=json.load(sys.stdin);print(d$1)"
}

REG_A=$(register "audit_pair_a_$STAMP")
TOKEN_A=$(printf '%s' "$REG_A" | json_get '["token"]')
USER_A=$(printf '%s' "$REG_A" | json_get '["userId"]')

REG_B=$(register "audit_pair_b_$STAMP")
TOKEN_B=$(printf '%s' "$REG_B" | json_get '["token"]')
USER_B=$(printf '%s' "$REG_B" | json_get '["userId"]')

echo "A=$USER_A"
echo "B=$USER_B"
echo

echo "== A creates a DIRECT chat with B (POST /api/chats) =="
CREATE=$(curl -s -X POST "$BASE/api/chats" \
  -H "Authorization: Bearer $TOKEN_A" -H 'Content-Type: application/json' \
  -d "{\"participantIds\":[\"$USER_B\"],\"isGroup\":false,\"chatType\":\"DIRECT\"}")
CHAT_ID=$(printf '%s' "$CREATE" | json_get '["id"]')
echo "chatId=$CHAT_ID"
echo "A's create response participants:"
printf '%s' "$CREATE" | python3 -c 'import json,sys;print([p["id"] for p in json.load(sys.stdin)["participants"]])'
echo

echo "== GET /api/chats as A =="
LIST_A=$(curl -s "$BASE/api/chats" -H "Authorization: Bearer $TOKEN_A")
printf '%s' "$LIST_A" | python3 -c "
import json,sys
chat = next(c for c in json.load(sys.stdin) if c['id'] == '$CHAT_ID')
print([p['id'] for p in chat['participants']])
"

echo "== GET /api/chats as B (non-creator) =="
LIST_B=$(curl -s "$BASE/api/chats" -H "Authorization: Bearer $TOKEN_B")
printf '%s' "$LIST_B" | python3 -c "
import json,sys
chat = next(c for c in json.load(sys.stdin) if c['id'] == '$CHAT_ID')
print([p['id'] for p in chat['participants']])
"

echo
echo "== B opens the same chat from its side (POST /api/chats) =="
CREATE_B=$(curl -s -X POST "$BASE/api/chats" \
  -H "Authorization: Bearer $TOKEN_B" -H 'Content-Type: application/json' \
  -d "{\"participantIds\":[\"$USER_A\"],\"isGroup\":false,\"chatType\":\"DIRECT\"}")
printf '%s' "$CREATE_B" | python3 -c 'import json,sys;d=json.load(sys.stdin);print("same chat:", d["id"]);print("participants:", [p["id"] for p in d["participants"]])'

echo
echo "== what the app would resolve with ChatListDisplayNamePolicy (firstOrNull) =="
printf '%s' "$LIST_A" | python3 -c "
import json,sys
chat = next(c for c in json.load(sys.stdin) if c['id'] == '$CHAT_ID')
print('A sees title from:', chat['participants'][0]['id'], '(expected B = $USER_B)')
"
printf '%s' "$LIST_B" | python3 -c "
import json,sys
chat = next(c for c in json.load(sys.stdin) if c['id'] == '$CHAT_ID')
print('B sees title from:', chat['participants'][0]['id'], '(expected A = $USER_A)')
"
