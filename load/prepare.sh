#!/usr/bin/env bash
# Prepares a load test (load/tabletap.js) against a LOCAL TableTap: signs up a new restaurant for this run, adds
# two dishes (one with limited stock) and tables, and signs one diner in at each table with an email code read
# from the app's console log (the local profile prints emails). Writes logs/k6-fixture.json (gitignored):
# short-lived access tokens and IDs, nothing else.
#
#   load/prepare.sh                      # combined app on :8080, log in logs/combined.log
#   TABLETAP_URL=http://localhost:8080 TABLETAP_APP_LOG=logs/notification-service.log load/prepare.sh
#
# Refuses any host but localhost. Each run creates a new restaurant ("Load test <time>") and leaves it in place
# (no data is deleted). Uses 1 sign-up and DINERS email codes of the per-IP hourly limits (5 and 20 by default).
set -euo pipefail
cd "$(dirname "$0")/.."

URL="${TABLETAP_URL:-http://localhost:8080}"; URL="${URL%/}"
APP_LOG="${TABLETAP_APP_LOG:-logs/combined.log}"
DINERS="${DINERS:-8}"
STOCK="${LIMITED_STOCK:-300}"
OUT=logs/k6-fixture.json

host="$(python3 -I -c 'import sys, urllib.parse; print(urllib.parse.urlsplit(sys.argv[1]).hostname or "")' "$URL")"
case "$host" in
  localhost|127.0.0.1|::1) ;;
  *) echo "Refusing to load-test $URL: only localhost is allowed." >&2; exit 1 ;;
esac
[[ -r $APP_LOG ]] || { echo "Cannot read the app log $APP_LOG (set TABLETAP_APP_LOG)" >&2; exit 1; }

field() { python3 -I -c 'import json, sys; print(json.load(sys.stdin)[sys.argv[1]])' "$1"; }
call() {   # call METHOD PATH TOKEN [JSON]: prints the body; fails on a non-2xx status
  local method=$1 path=$2 token=$3 body=${4:-} out status args=()
  [[ -n $token ]] && args+=(-H "Authorization: Bearer $token")
  [[ -n $body ]] && args+=(--data-binary "$body")
  out=$(mktemp)
  status=$(curl -s -o "$out" -w '%{http_code}' -X "$method" "$URL$path" -H 'Content-Type: application/json' \
    "${args[@]}")
  if [[ $status != 2* ]]; then echo "$method $path: HTTP $status $(cat "$out")" >&2; rm -f "$out"; return 1; fi
  cat "$out"; rm -f "$out"
}

run=$(date +%Y%m%d%H%M%S)
email="owner-$run@loadtest.tabletap.test"
password=$(python3 -I -c 'import secrets; print(secrets.token_urlsafe(24))')   # used once, never stored
owner=$(call POST /api/v1/auth/signup "" "$(python3 -I -c 'import json, sys; print(json.dumps({"email": sys.argv[1], "password": sys.argv[2], "displayName": "Load test", "restaurantName": "Load test " + sys.argv[3]}))' "$email" "$password" "$run")" | field accessToken)
unset password

echo "Waiting for the restaurant to be ready..."
for _ in $(seq 1 30); do call GET /api/v1/restaurant "$owner" >/dev/null 2>&1 && break; sleep 1; done
category=$(call POST /api/v1/menu/categories "$owner" '{"name":"Snacks"}' | field id)
chai=$(call POST /api/v1/menu/items "$owner" "{\"categoryId\":\"$category\",\"name\":\"Masala chai\",\"pricePaise\":4000}" | field id)
samosa=$(call POST /api/v1/menu/items "$owner" "{\"categoryId\":\"$category\",\"name\":\"Samosa (limited)\",\"pricePaise\":3000,\"stock\":$STOCK}" | field id)

diners=()
for i in $(seq 1 "$DINERS"); do
  table=$(call POST /api/v1/tables "$owner" "{\"label\":\"L$i\"}" | field qrToken)
  diner_email="diner-$run-$i@loadtest.tabletap.test"
  call POST /api/v1/diner/otp "" "{\"tableToken\":\"$table\",\"email\":\"$diner_email\"}" >/dev/null
  code=""
  for _ in $(seq 1 40); do
    code=$(python3 -I - "$APP_LOG" "$diner_email" <<'PY'
import re, sys
log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
at = log.rfind("To: " + sys.argv[2])
m = re.search(r"code is (\d{6})", log[at:at + 4000]) if at >= 0 else None
print(m.group(1) if m else "")
PY
)
    [[ -n $code ]] && break
    sleep 0.5
  done
  [[ -n $code ]] || { echo "No sign-in code for diner $i in $APP_LOG" >&2; exit 1; }
  diner=$(call POST /api/v1/diner/otp/verify "" "{\"tableToken\":\"$table\",\"email\":\"$diner_email\",\"code\":\"$code\"}" | field accessToken)
  call POST /api/v1/diner/session "$diner" >/dev/null   # join the table's session, as the diner screen does
  diners+=("$diner")
done

umask 077
python3 -I - "$OUT" "$owner" "$chai" "$samosa" "$STOCK" "${diners[@]}" <<'PY'
import json, sys
out, owner, chai, samosa, stock, *diners = sys.argv[1:]
json.dump({"ownerToken": owner, "chaiId": chai, "samosaId": samosa, "limitedStock": int(stock),
           "dinerTokens": diners}, open(out, "w"))
PY
echo "Ready: $DINERS diners, limited stock $STOCK. Fixture: $OUT (tokens expire; run k6 within 15 minutes)"
