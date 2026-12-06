#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"

if ! command -v docker >/dev/null 2>&1; then
  echo "Error: docker is not installed. On Ubuntu/Debian install with: curl -fsSL https://get.docker.com | sh"
  exit 1
fi

if ! docker compose version >/dev/null 2>&1; then
  echo "Error: 'docker compose' plugin is missing. Install docker-compose-plugin first."
  exit 1
fi

gen_secret() {
  if command -v openssl >/dev/null 2>&1; then
    openssl rand -base64 36 | tr -dc 'A-Za-z0-9' | head -c "$1"
  else
    tr -dc 'A-Za-z0-9' </dev/urandom | head -c "$1"
  fi
}

if [ ! -f .env ]; then
  DB_PASS="$(gen_secret 24)"
  JWT_SECRET="$(gen_secret 48)"
  ADMIN_PASS="$(gen_secret 18)"

  cat > .env <<EOF
APP_BIND_HOST=${APP_BIND_HOST:-127.0.0.1}
SERVER_PORT=${SERVER_PORT:-8080}
JAVA_TOOL_OPTIONS="-Xms256m -Xmx512m"
DB_NAME=tenderhaat
DB_USER=tenderhaat
DB_PASSWORD=${DB_PASS}
FLYWAY_ENABLED=true
APP_JWT_SECRET=${JWT_SECRET}
APP_JWT_EXPIRY_MINUTES=120
BOOTSTRAP_ADMIN_EMAIL=${BOOTSTRAP_ADMIN_EMAIL:-admin@tenderhaat.local}
BOOTSTRAP_ADMIN_PASSWORD=${ADMIN_PASS}
GRAFANA_ADMIN_PASSWORD=$(gen_secret 24)
EOF
  chmod 600 .env
  echo "Created .env with randomly generated DB_PASSWORD, APP_JWT_SECRET, and BOOTSTRAP_ADMIN_PASSWORD."
  echo "Inspect .env locally with 'cat .env' to retrieve your generated admin credentials."
else
  echo "Using existing .env file."
fi

if ! grep -q '^GRAFANA_ADMIN_PASSWORD=' .env; then
  printf 'GRAFANA_ADMIN_PASSWORD=%s\n' "$(gen_secret 24)" >> .env
  chmod 600 .env
  echo "Added a generated Grafana admin password to .env."
fi

set -a
# shellcheck disable=SC1091
source .env
set +a

echo "Starting TenderHaat containers using docker-compose.vps.yml..."
docker compose -f docker-compose.vps.yml up -d --build

HEALTH_URL="http://127.0.0.1:${SERVER_PORT:-8080}/actuator/health"
echo "Waiting for application health at ${HEALTH_URL}..."
for attempt in $(seq 1 30); do
  if curl -fsS "${HEALTH_URL}" | grep -q '"status":"UP"'; then
    echo "TenderHaat is UP and healthy."
    docker compose -f docker-compose.vps.yml ps
    exit 0
  fi
  sleep 2
done

echo "Warning: Application did not report healthy within 60s. Recent logs:"
docker compose -f docker-compose.vps.yml logs --tail=50 app
exit 1
