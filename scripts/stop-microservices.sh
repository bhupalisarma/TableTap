#!/usr/bin/env bash
# Stops the services started by scripts/start-microservices.sh (graceful first, then forced after 30 s), and
# Jaeger if that script started it.
# PostgreSQL, RabbitMQ and Redis keep running; stop those with: sudo service <name> stop
set -euo pipefail
cd "$(dirname "$0")/.."
SERVICES=(gateway identity-service catalog-service ordering-service realtime-service notification-service)

stopped=0
for svc in "${SERVICES[@]}"; do
  pidfile=logs/$svc.pid
  [[ -f $pidfile ]] || continue
  pid=$(cat "$pidfile")
  if kill -0 "$pid" 2>/dev/null; then
    kill -TERM -- "-$pid" 2>/dev/null || kill -TERM "$pid" 2>/dev/null || true   # the whole process group
    echo "Stopping $svc (pid $pid)"
    stopped=$((stopped + 1))
  fi
done

deadline=$((SECONDS + 30))
for svc in "${SERVICES[@]}"; do
  pidfile=logs/$svc.pid
  [[ -f $pidfile ]] || continue
  pid=$(cat "$pidfile")
  while kill -0 -- "-$pid" 2>/dev/null && (( SECONDS < deadline )); do sleep 1; done
  if kill -0 -- "-$pid" 2>/dev/null; then
    echo "$svc did not stop in time; forcing"
    kill -KILL -- "-$pid" 2>/dev/null || true
  fi
  rm -f "$pidfile"
done
if [[ -f logs/jaeger.pid ]]; then
  pid=$(cat logs/jaeger.pid)
  if kill -0 "$pid" 2>/dev/null; then
    kill -TERM -- "-$pid" 2>/dev/null || kill -TERM "$pid" 2>/dev/null || true
    echo "Stopping Jaeger (pid $pid)"
  fi
  rm -f logs/jaeger.pid
fi
echo "Stopped $stopped service(s)."
