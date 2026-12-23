#!/bin/sh
# One database per service, owned by the application role (Compose's Postgres runs this once, on first start).
set -eu
for svc in identity catalog ordering realtime notification; do
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
    -c "CREATE DATABASE \"tabletap_${svc}\" OWNER \"${POSTGRES_USER}\""
done
