#!/bin/zsh
set -u
B=http://127.0.0.1:18086
OUT=/tmp/md/gm-audit/live-fix-verify4.txt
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
    code=$(curl -s -o /tmp/md/gm-audit/.live4 -w '%{http_code}' -X "$m" "$B$p" -H "Authorization: Bearer $t")
  else
    code=$(curl -s -o /tmp/md/gm-audit/.live4 -w '%{http_code}' -X "$m" "$B$p" -H "Authorization: Bearer $t" -H 'Content-Type: application/json' -d "$body")
  fi
  printf '%s | %s %s -> HTTP %s | %.600s\n' "$label" "$m" "$p" "$code" "$(tr '\n' ' ' < /tmp/md/gm-audit/.live4)" | tee -a "$OUT"
}
TA=$(TOK "$(LOGIN alex@example.com)")
TC=$(TOK "$(LOGIN bob@example.com)")
CH=$(curl -s -X POST $B/api/chats -H "Authorization: Bearer $TA" -H 'Content-Type: application/json' \
  -d '{"participantIds":["u2"],"isGroup":true,"groupName":"Blocked owner verify"}' \
  | python3 -c 'import sys,json;print(json.load(sys.stdin).get("id",""))')
echo "CH=$CH" | tee -a "$OUT"
REC "1.7b invitee C blocks owner A" POST /api/users/block/u1 "$TC"
REC "1.7b owner A invites C after C blocked A" POST "/api/chats/$CH/members" "$TA" '{"participantIds":["u3"],"isGroup":true}'
REC "1.7b C unblocks owner A" DELETE /api/users/block/u1 "$TC"
echo "DONE" | tee -a "$OUT"
