#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"
if [ ! -f .env ]; then
  echo "Error: .env file not found."
  exit 1
fi

set -a
# shellcheck disable=SC1091
source .env
set +a

mkdir -p backups
OUT_FILE="backups/tenderhaat_$(date +%Y%m%d_%H%M%S).sql.gz"
docker exec tenderhaat-postgres pg_dump -U "${DB_USER:-tenderhaat}" -d "${DB_NAME:-tenderhaat}" --clean --if-exists --no-owner --no-privileges | gzip > "${OUT_FILE}"
echo "Saved database backup to ${OUT_FILE}"
