#!/usr/bin/env bash
# Creates a demo restaurant, "Café Aroma", with a sample menu (scripts/demo/cafe-aroma-menu.csv) and tables,
# through the public API: the same steps an owner would take. For LOCAL DEMOS ONLY.
#
#   scripts/demo-data.sh                    # against http://localhost:8080 (combined app or the gateway)
#   TABLETAP_URL=http://localhost:8080 scripts/demo-data.sh
#
# Safety: the script refuses any URL whose host is not localhost, 127.0.0.1 or ::1, so it cannot touch a
# hosted (production) deployment. Nothing of it is part of the application or its Docker image.
#
# Safe to run again: it signs in instead of signing up, the menu import matches dishes by section and name
# (no duplicates), and tables that already exist are kept.
#
# The owner's password is generated on the first run and kept in logs/demo-owner-password (gitignored;
# created with mode 600, which only takes effect on a Linux filesystem, not under /mnt/c), or set
# DEMO_OWNER_PASSWORD. Needs curl and python3.
set -euo pipefail

cd "$(dirname "$0")/.."

URL="${TABLETAP_URL:-http://localhost:8080}"
URL="${URL%/}"
EMAIL="${DEMO_OWNER_EMAIL:-owner@cafe-aroma.test}"
MENU_CSV="scripts/demo/cafe-aroma-menu.csv"
TABLES=(T1 T2 T3 T4 T5 T6 Patio-1 Patio-2)
PASSWORD_FILE="logs/demo-owner-password"

host="$(python3 -I -c 'import sys, urllib.parse; print(urllib.parse.urlsplit(sys.argv[1]).hostname or "")' "$URL")"
case "$host" in
  localhost|127.0.0.1|::1) ;;
  *) echo "Refusing to load demo data into $URL: only localhost is allowed (local demos only)." >&2; exit 1 ;;
esac
command -v curl >/dev/null || { echo "curl is required" >&2; exit 1; }

# JSON field from stdin: json_field accessToken
json_field() { python3 -I -c 'import json, sys; v = json.load(sys.stdin); print(v.get(sys.argv[1], "") if isinstance(v, dict) else "")' "$1"; }
# JSON body from key=value pairs, safely quoted: json_body email=a@b.c password=...
json_body() { python3 -I -c 'import json, sys; print(json.dumps(dict(a.split("=", 1) for a in sys.argv[1:])))' "$@"; }

# request METHOD PATH [curl args...]: prints the body, sets STATUS
request() {
  local method="$1" path="$2"; shift 2
  local out
  out="$(curl -sS -X "$method" -w '\n%{http_code}' "$URL$path" "$@")" || { echo "Cannot reach $URL; start the app first" >&2; exit 1; }
  STATUS="${out##*$'\n'}"
  BODY="${out%$'\n'*}"
}

if ! curl -fsS "$URL/actuator/health/readiness" >/dev/null 2>&1; then
  echo "$URL is not ready. Start the combined app (README: Run locally) or scripts/start-microservices.sh first." >&2
  exit 1
fi

# ---- the owner's password (never printed) ----
mkdir -p logs
if [[ -n "${DEMO_OWNER_PASSWORD:-}" ]]; then
  PASSWORD="$DEMO_OWNER_PASSWORD"
elif [[ -s "$PASSWORD_FILE" ]]; then
  PASSWORD="$(cat "$PASSWORD_FILE")"
else
  PASSWORD="demo-$(python3 -I -c 'import secrets; print(secrets.token_urlsafe(18))')"
  (umask 077 && printf '%s' "$PASSWORD" > "$PASSWORD_FILE")
fi

# ---- sign in, or sign up the first time ----
request POST /api/v1/auth/login -H 'Content-Type: application/json' \
  --data "$(json_body email="$EMAIL" password="$PASSWORD")"
if [[ "$STATUS" == 200 ]]; then
  echo "Signed in as $EMAIL"
else
  request POST /api/v1/auth/signup -H 'Content-Type: application/json' \
    --data "$(json_body email="$EMAIL" password="$PASSWORD" displayName="Café Aroma Owner" restaurantName="Café Aroma")"
  if [[ "$STATUS" != 201 ]]; then
    echo "Could not sign in or sign up $EMAIL (HTTP $STATUS): $BODY" >&2
    echo "If the account exists with another password, set DEMO_OWNER_PASSWORD." >&2
    exit 1
  fi
  echo "Signed up $EMAIL and created Café Aroma"
fi
TOKEN="$(printf '%s' "$BODY" | json_field accessToken)"
AUTH=(-H "Authorization: Bearer $TOKEN")

# The restaurant appears in catalog once the sign-up event is processed (usually under a second).
for _ in $(seq 1 30); do
  request GET /api/v1/restaurant "${AUTH[@]}"
  [[ "$STATUS" == 200 ]] && break
  sleep 1
done
[[ "$STATUS" == 200 ]] || { echo "The restaurant is not ready (HTTP $STATUS): $BODY" >&2; exit 1; }

# ---- the menu: preview, then import ----
request POST /api/v1/menu/import/preview "${AUTH[@]}" -H 'Content-Type: text/csv' --data-binary "@$MENU_CSV"
if [[ "$STATUS" != 200 || "$(printf '%s' "$BODY" | json_field valid)" != "True" ]]; then
  echo "The sample menu does not validate (HTTP $STATUS): $BODY" >&2
  exit 1
fi
request POST /api/v1/menu/import "${AUTH[@]}" -H 'Content-Type: text/csv' --data-binary "@$MENU_CSV"
[[ "$STATUS" == 200 ]] || { echo "Menu import failed (HTTP $STATUS): $BODY" >&2; exit 1; }
printf '%s' "$BODY" | python3 -I -c 'import json, sys; print("Menu: {dishes} dishes ({dishesToCreate} created, "
    "{dishesToUpdate} updated, {dishesUnchanged} unchanged)".format(**json.load(sys.stdin)))'

# ---- tables ----
for label in "${TABLES[@]}"; do
  request POST /api/v1/tables "${AUTH[@]}" -H 'Content-Type: application/json' --data "$(json_body label="$label")"
  case "$STATUS" in
    201) ;;
    409) ;;  # already there
    *) echo "Could not create table $label (HTTP $STATUS): $BODY" >&2; exit 1 ;;
  esac
done
request GET "/api/v1/tables?size=50" "${AUTH[@]}"
echo "Tables (open a link to sign in as a diner):"
printf '%s' "$BODY" | python3 -I -c 'import json, sys
for t in json.load(sys.stdin)["items"]:
    print("  {:<8} {}".format(t["label"], t.get("qrUrl") or "/t/" + t["qrToken"]))'

echo "Owner: $EMAIL (password in $PASSWORD_FILE)"
