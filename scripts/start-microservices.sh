#!/usr/bin/env bash
# Starts every TableTap service of microservices mode in the background with the Maven wrapper, after one
# build. Logs: logs/<service>.log. Stop with scripts/stop-microservices.sh.
#   scripts/start-microservices.sh            build, then start
#   scripts/start-microservices.sh --no-build start the last build
# Needs PostgreSQL, RabbitMQ and Redis running (scripts/install-deps.sh) and .env.microservices.
# Tracing: Jaeger (scripts/install-observability-tools.sh, no root needed) is started too if it is installed and
# not already running (on 127.0.0.1 only, scripts/observability/jaeger-local.yaml), and the services send their
# traces to it: UI at http://localhost:16686. Every service listens on 127.0.0.1 (SERVER_ADDRESS). Set
# TRACING_EXPORT_ENABLED=false in .env.microservices to run without it.
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT=$(pwd)
ENV_FILE=.env.microservices
SERVICES=(identity-service catalog-service ordering-service realtime-service notification-service gateway)
declare -A PORTS=([identity-service]=8081 [catalog-service]=8082 [ordering-service]=8083 [realtime-service]=8084
                  [notification-service]=8085 [gateway]=8080)

if [[ ! -f $ENV_FILE ]]; then
  echo "Missing $ENV_FILE: cp .env.microservices.example $ENV_FILE and fill it in" >&2
  exit 1
fi
set -a; . "./$ENV_FILE"; set +a
for var in DB_USERNAME DB_PASSWORD RABBITMQ_USERNAME RABBITMQ_PASSWORD INTERNAL_API_TOKEN; do
  if [[ -z ${!var:-} || ${!var} == change-me ]]; then
    echo "Set $var in $ENV_FILE first" >&2
    exit 1
  fi
done
if (( ${#INTERNAL_API_TOKEN} < 32 )); then
  echo "INTERNAL_API_TOKEN must be at least 32 characters" >&2
  exit 1
fi

listening() { (exec 3<>"/dev/tcp/$1/$2") 2>/dev/null; }
missing=()
listening "${DB_HOST:-localhost}" "${DB_PORT:-5432}" || missing+=("sudo service postgresql start")
listening "${RABBITMQ_HOST:-localhost}" "${RABBITMQ_PORT:-5672}" || missing+=("sudo service rabbitmq-server start")
listening "${REDIS_HOST:-localhost}" "${REDIS_PORT:-6379}" || missing+=("sudo service redis-server start")
if (( ${#missing[@]} )); then
  echo "Not running. Start them, then run this script again:" >&2
  printf '  %s\n' "${missing[@]}" >&2
  exit 1
fi

mkdir -p logs

# Jaeger, for traces (DR-046): in memory, so traces last until it stops
export TRACING_EXPORT_ENABLED="${TRACING_EXPORT_ENABLED:-true}"
if [[ $TRACING_EXPORT_ENABLED == true ]]; then
  JAEGER_BIN=$(command -v jaeger || echo "$HOME/.local/bin/jaeger")
  if listening localhost 4318; then
    echo "Jaeger (or another OTLP receiver) is already listening on 4318; traces go there"
  elif [[ -x $JAEGER_BIN ]]; then
    setsid "$JAEGER_BIN" --config "$ROOT/scripts/observability/jaeger-local.yaml" > logs/jaeger.log 2>&1 < /dev/null &
    echo $! > logs/jaeger.pid
    echo "Starting Jaeger (pid $!, log logs/jaeger.log): UI http://localhost:16686"
  else
    echo "Jaeger is not installed (scripts/install-observability-tools.sh): services start without sending traces"
    TRACING_EXPORT_ENABLED=false
  fi
fi

for svc in "${SERVICES[@]}"; do
  if [[ -f logs/$svc.pid ]] && kill -0 "$(cat "logs/$svc.pid")" 2>/dev/null; then
    echo "$svc is already running (pid $(cat "logs/$svc.pid")); run scripts/stop-microservices.sh first" >&2
    exit 1
  fi
done

if [[ ${1:-} != --no-build ]]; then
  echo "Building (tests skipped; run ./mvnw verify for those)..."
  ./mvnw -q -B -DskipTests install
fi

export DB_URL_BASE="jdbc:postgresql://${DB_HOST:-localhost}:${DB_PORT:-5432}"
for svc in identity catalog ordering realtime notification; do
  upper=${svc^^}
  export "${upper}_DB_URL=${DB_URL_BASE}/tabletap_${svc}"
done
export MAVEN_OPTS="${MAVEN_OPTS:--Xmx128m}"
# Every service listens on 127.0.0.1 only: services are reached through the gateway, and this is a local demo.
export SERVER_ADDRESS="${SERVER_ADDRESS:-127.0.0.1}"
export EMAIL_SENDER EMAIL_FROM

for svc in "${SERVICES[@]}"; do
  profiles="microservices,local"
  [[ $svc == gateway ]] && profiles="local"
  # setsid: each service gets its own process group, so stopping it also stops the JVM Maven forked.
  setsid "$ROOT/mvnw" -q -B -pl "apps/$svc" spring-boot:run \
    -Dspring-boot.run.profiles="$profiles" \
    -Dspring-boot.run.jvmArguments="${SERVICE_JAVA_OPTS:-}" \
    > "logs/$svc.log" 2>&1 < /dev/null &
  echo $! > "logs/$svc.pid"
  echo "Starting $svc on port ${PORTS[$svc]} (pid $!, log logs/$svc.log)"
done

echo "Waiting for readiness (first start can take a few minutes)..."
deadline=$((SECONDS + ${START_TIMEOUT_SECONDS:-300}))
pending=("${SERVICES[@]}")
while (( ${#pending[@]} )) && (( SECONDS < deadline )); do
  still=()
  for svc in "${pending[@]}"; do
    if curl -fs "http://localhost:${PORTS[$svc]}/actuator/health/readiness" >/dev/null 2>&1; then
      echo "  ready: $svc"
    elif ! kill -0 "$(cat "logs/$svc.pid")" 2>/dev/null; then
      echo "  FAILED: $svc exited; see logs/$svc.log" >&2
      exit 1
    else
      still+=("$svc")
    fi
  done
  pending=("${still[@]+"${still[@]}"}")
  (( ${#pending[@]} )) && sleep 3
done
if (( ${#pending[@]} )); then
  echo "Not ready in time: ${pending[*]}; see logs/. Stop with scripts/stop-microservices.sh" >&2
  exit 1
fi
echo "All services are up. Gateway: http://localhost:8080"
[[ $TRACING_EXPORT_ENABLED == true ]] && echo "Traces: http://localhost:16686"
echo "Metrics: http://localhost:<port>/actuator/prometheus with Authorization: Bearer \$METRICS_TOKEN (docs/DESIGN.md)"
echo "Queues and dead-letter queues: sudo rabbitmqctl list_queues -p \"$RABBITMQ_VHOST\" name messages consumers"
