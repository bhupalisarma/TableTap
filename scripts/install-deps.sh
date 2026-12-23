#!/usr/bin/env bash
# One-time setup of microservices mode's dependencies in WSL (Ubuntu): PostgreSQL 18 (PGDG repository, the
# same major version the tests use), RabbitMQ and Redis (Ubuntu packages), then a database role, one
# database per service, and a RabbitMQ user and virtual host.
#
# Needs root. Run from the repository root, after creating .env.microservices from the example:
#   sudo bash scripts/install-deps.sh
# Safe to run again: every step checks before it changes anything. Jaeger is added in Phase 8 (tracing).
set -euo pipefail

if [[ $EUID -ne 0 ]]; then
  echo "Run with sudo: sudo bash scripts/install-deps.sh" >&2
  exit 1
fi
cd "$(dirname "$0")/.."
ENV_FILE=.env.microservices
if [[ ! -f $ENV_FILE ]]; then
  echo "Missing $ENV_FILE: cp .env.microservices.example $ENV_FILE and fill it in" >&2
  exit 1
fi
set -a; . "./$ENV_FILE"; set +a
for var in DB_USERNAME DB_PASSWORD RABBITMQ_USERNAME RABBITMQ_PASSWORD RABBITMQ_VHOST; do
  if [[ -z ${!var:-} || ${!var} == change-me ]]; then
    echo "Set $var in $ENV_FILE first" >&2
    exit 1
  fi
done
for name in DB_USERNAME RABBITMQ_USERNAME RABBITMQ_VHOST; do
  [[ ${!name} =~ ^[A-Za-z0-9_-]+$ ]] || { echo "$name may contain only letters, digits, '_' and '-'" >&2; exit 1; }
done

step() { printf '\n==> %s\n' "$*"; }

step "Packages"
export DEBIAN_FRONTEND=noninteractive
apt-get update -q
apt-get install -y -q postgresql-common ca-certificates curl
if [[ ! -f /etc/apt/sources.list.d/pgdg.list && ! -f /etc/apt/sources.list.d/pgdg.sources ]]; then
  /usr/share/postgresql-common/pgdg/apt.postgresql.org.sh -y   # official PostgreSQL repository
fi
apt-get install -y -q postgresql-18 rabbitmq-server redis-server

step "Start services"
service postgresql start
service rabbitmq-server start
service redis-server start

step "PostgreSQL: role $DB_USERNAME and one database per service"
# Values are passed as psql variables (:'x' quotes a literal, :"x" an identifier), never pasted into SQL.
sudo -u postgres psql -v ON_ERROR_STOP=1 -q -v user="$DB_USERNAME" -v pass="$DB_PASSWORD" <<'SQL'
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'user', :'pass')
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = :'user') \gexec
SELECT format('ALTER ROLE %I LOGIN PASSWORD %L', :'user', :'pass') \gexec
SQL
for svc in identity catalog ordering realtime notification; do
  sudo -u postgres psql -v ON_ERROR_STOP=1 -q -v db="tabletap_$svc" -v user="$DB_USERNAME" <<'SQL'
SELECT format('CREATE DATABASE %I OWNER %I', :'db', :'user')
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = :'db') \gexec
SQL
  echo "  tabletap_$svc"
done

step "RabbitMQ: virtual host $RABBITMQ_VHOST and user $RABBITMQ_USERNAME"
rabbitmqctl -q add_vhost "$RABBITMQ_VHOST" 2>/dev/null || true
if rabbitmqctl -q list_users | awk '{print $1}' | grep -qx "$RABBITMQ_USERNAME"; then
  rabbitmqctl -q change_password "$RABBITMQ_USERNAME" "$RABBITMQ_PASSWORD"
else
  rabbitmqctl -q add_user "$RABBITMQ_USERNAME" "$RABBITMQ_PASSWORD"
fi
rabbitmqctl -q set_permissions -p "$RABBITMQ_VHOST" "$RABBITMQ_USERNAME" ".*" ".*" ".*"
rabbitmq-plugins -q enable rabbitmq_management >/dev/null   # UI at http://localhost:15672; the app user is not given UI access (least privilege)

step "Done"
echo "PostgreSQL $(sudo -u postgres psql -tAc 'show server_version'), RabbitMQ and Redis are installed and running."
echo "If they are not running after WSL restarts (no systemd), start them with:"
echo "  sudo service postgresql start && sudo service rabbitmq-server start && sudo service redis-server start"
echo "Then: scripts/start-microservices.sh"
