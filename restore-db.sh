#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"
if [ $# -lt 1 ]; then
  echo "Usage: $0 <path-to-sql-or-sql.gz>"
  exit 1
fi

BACKUP_FILE="$1"
if [ ! -f "${BACKUP_FILE}" ]; then
  echo "Error: file not found: ${BACKUP_FILE}"
  exit 1
fi

if [ ! -f .env ]; then
  echo "Error: .env file not found."
  exit 1
fi

set -a
# shellcheck disable=SC1091
source .env
set +a

echo "Stopping app before restoring database..."
docker compose -f docker-compose.vps.yml stop app

if [[ "${BACKUP_FILE}" == *.gz ]]; then
  gunzip -c "${BACKUP_FILE}" | docker exec -i tenderhaat-postgres psql -U "${DB_USER:-tenderhaat}" -d "${DB_NAME:-tenderhaat}"
else
  docker exec -i tenderhaat-postgres psql -U "${DB_USER:-tenderhaat}" -d "${DB_NAME:-tenderhaat}" < "${BACKUP_FILE}"
fi

echo "Starting app after database restore..."
docker compose -f docker-compose.vps.yml start app
