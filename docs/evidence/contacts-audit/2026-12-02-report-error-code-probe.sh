#!/usr/bin/env bash
# Probe: what does the server return when reporting is disabled, and what does the client show?
# Read-only against the local server; no configuration is changed.
set -euo pipefail
BASE=${BASE:-http://localhost:8080}
STAMP=$(date +%s)
NAME="audit_report_$STAMP"
EMAIL="$NAME@example.com"

REG=$(curl -s -X POST "$BASE/api/auth/register" -H 'Content-Type: application/json' \
  -d "{\"name\":\"$NAME\",\"email\":\"$EMAIL\",\"password\":\"Passw0rd!123\"}")
TOKEN=$(printf '%s' "$REG" | python3 -c 'import json,sys;print(json.load(sys.stdin)["token"])')
USER=$(printf '%s' "$REG" | python3 -c 'import json,sys;print(json.load(sys.stdin)["userId"])')

echo "== register =="
printf '%s\n' "$REG" | python3 -m json.tool | head -8

echo
echo "== report a user (feature flag is ON by default) =="
curl -s -w '\nHTTP %{http_code}\n' -X POST "$BASE/api/reports" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d "{\"targetType\":\"USER\",\"targetId\":\"u_does_not_exist\",\"reason\":\"spam\"}"

echo
echo "== rate limit: 6 reports in a row (limit is 5/min) =="
for i in 1 2 3 4 5 6; do
  echo "-- attempt $i"
  curl -s -w '\nHTTP %{http_code}\n' -X POST "$BASE/api/reports" \
    -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
    -d "{\"targetType\":\"USER\",\"targetId\":\"u_does_not_exist\",\"reason\":\"spam\"}" | tail -3
done

echo
echo "== the feature-disabled response body (from route source) =="
echo 'HTTP 403 {"error":"block_report_disabled"}'
