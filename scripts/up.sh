#!/usr/bin/env bash
# Starts the whole server stack (PostgreSQL, Kafka, backend, dashboard) with one command.
#   ./scripts/up.sh          start or update
#   ./scripts/up.sh --down   stop (data is kept)
# On first run it creates docker/.env with random secrets. Existing values are never changed;
# variables missing from an older docker/.env are appended.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
compose="$root/docker/compose.yaml"
env_file="$root/docker/.env"

command -v docker >/dev/null || { echo "Docker is not installed." >&2; exit 1; }
docker info >/dev/null 2>&1 || { echo "Docker is not running." >&2; exit 1; }

if [[ "${1:-}" == "--down" ]]; then
  exec docker compose -f "$compose" down
fi

secret() { head -c "${1:-32}" /dev/urandom | base64 | tr -d '\n'; }
alnum() { secret 24 | tr -d '+/='; }

current() { [[ -f "$env_file" ]] && grep -E "^$1=" "$env_file" | tail -n 1 | cut -d= -f2- || true; }

[[ -f "$env_file" ]] || echo "# Created by scripts/up.sh. Keep it private: it holds the server secrets." > "$env_file"
chmod 600 "$env_file"

ensure() {
  local name="$1" value="$2" now
  now="$(current "$name")"
  if [[ -z "$now" || "$now" == "change-me" ]]; then
    sed -i.bak "/^$name=/d" "$env_file" && rm -f "$env_file.bak"
    echo "$name=$value" >> "$env_file"
    echo "docker/.env: generated $name"
  fi
}

ensure POSTGRES_PASSWORD "$(alnum)"
ensure CONTACTS_KEY "$(secret 32)"
ensure CHALLENGE_SECRET "$(secret 32)"
ensure DASHBOARD_TOKEN "$(alnum)"
ensure BACKEND_PORT 8180
ensure BACKEND_BIND 127.0.0.1
ensure DASHBOARD_PORT 8181

if ! docker compose -f "$compose" up -d --build --wait; then
  docker compose -f "$compose" ps
  echo "The stack did not become healthy. See: docker compose -f docker/compose.yaml logs" >&2
  exit 1
fi

echo
echo "AFTERLIGHT is up."
echo "  Backend API : http://127.0.0.1:$(current BACKEND_PORT)"
echo "  Dashboard   : http://127.0.0.1:$(current DASHBOARD_PORT)"
echo "  Dashboard token: DASHBOARD_TOKEN in docker/.env"
echo "  Stop        : ./scripts/up.sh --down"
