#!/bin/zsh
set -u
B=http://127.0.0.1:18086
OUT=/tmp/md/gm-audit/live-fix-verify3.txt
: > "$OUT"
LOGIN() {
  curl -s -X POST $B/api/auth/login -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"password123\"}"
}
TOK() { printf '%s' "$1" | python3 -c 'import sys,json;print(json.load(sys.stdin)["token"])'; }
REC() {
  local label="$1" m="$2" p="$3" t="$4" body="${5:-__none__}"
  local code
  if [ "$body" = "__none__" ]; then
    code=$(curl -s -o /tmp/md/gm-audit/.live3 -w '%{http_code}' -X "$m" "$B$p" -H "Authorization: Bearer $t")
  else
    code=$(curl -s -o /tmp/md/gm-audit/.live3 -w '%{http_code}' -X "$m" "$B$p" -H "Authorization: Bearer $t" -H 'Content-Type: application/json' -d "$body")
  fi
  printf '%s | %s %s -> HTTP %s | %.600s\n' "$label" "$m" "$p" "$code" "$(tr '\n' ' ' < /tmp/md/gm-audit/.live3)" | tee -a "$OUT"
}
TA=$(TOK "$(LOGIN alex@example.com)")
TB=$(TOK "$(LOGIN alice@example.com)")
CH=$(curl -s -X POST $B/api/chats -H "Authorization: Bearer $TA" -H 'Content-Type: application/json' \
  -d '{"participantIds":["u2"],"isGroup":true,"groupName":"D6 avatar verify"}' \
  | python3 -c 'import sys,json;print(json.load(sys.stdin).get("id",""))')
echo "CH=$CH" | tee -a "$OUT"
VALID=$(cat /tmp/md/gm-audit/avatar-valid.b64)
TRUNC=$(cat /tmp/md/gm-audit/avatar-truncated.b64)
REC "5.6 avatar valid PNG" POST "/api/chats/$CH/avatar" "$TA" "$(python3 -c 'import json,sys;print(json.dumps({"base64Data":sys.argv[1]}))' "$VALID")"
REC "5.5 avatar truncated PNG" POST "/api/chats/$CH/avatar" "$TA" "$(python3 -c 'import json,sys;print(json.dumps({"base64Data":sys.argv[1]}))' "$TRUNC")"
INV=$(curl -s $B/api/group-invitations -H "Authorization: Bearer $TB" | python3 -c 'import json,sys;d=json.load(sys.stdin);print(next((x["id"] for x in d if x["chatId"]==sys.argv[1]),""))' "$CH")
REC "D7 member B accepts invite" POST "/api/group-invitations/$INV/accept" "$TB"
REC "D7 member B GET members before leave" GET "/api/chats/$CH/members" "$TB"
REC "D7 member B leaves" DELETE "/api/chats/$CH" "$TB"
REC "D7 member B GET members after leave" GET "/api/chats/$CH/members" "$TB"
REC "D7 member B GET chat after leave" GET "/api/chats/$CH" "$TB"
echo "DONE" | tee -a "$OUT"
