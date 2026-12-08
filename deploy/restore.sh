#!/usr/bin/env sh
# Restores a dump made by backup.sh. Replaces ALL the current data.
# Usage: ./restore.sh backups/openfinance360-YYYYMMDD-HHMMSS.dump
set -eu
cd "$(dirname "$0")"
FILE="${1:?Usage: ./restore.sh <dump file>}"
[ -f "$FILE" ] || { echo "File not found: $FILE" >&2; exit 1; }
printf 'This replaces all the data of OpenFinance360 with %s. Type "restore" to continue: ' "$FILE"
read -r answer
[ "$answer" = "restore" ] || { echo "Cancelled."; exit 1; }
docker compose stop backend
docker compose exec -T database psql -U openfinance360 -d postgres -v ON_ERROR_STOP=1 \
  -c "DROP DATABASE IF EXISTS openfinance360 WITH (FORCE);" -c "CREATE DATABASE openfinance360 OWNER openfinance360;"
docker compose exec -T database pg_restore -U openfinance360 -d openfinance360 --no-owner --exit-on-error < "$FILE"
docker compose start backend
echo "Restored from $FILE. The backend restarted; check it with: docker compose ps"
