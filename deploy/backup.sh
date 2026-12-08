#!/usr/bin/env sh
# Backs up the OpenFinance360 database with pg_dump (custom format, compressed).
# Usage: ./backup.sh [directory]   (default: ./backups). Keeps the last KEEP dumps (default 30).
set -eu
cd "$(dirname "$0")"
DIR="${1:-./backups}"
KEEP="${KEEP:-30}"
mkdir -p "$DIR"
FILE="$DIR/openfinance360-$(date +%Y%m%d-%H%M%S).dump"
docker compose exec -T database pg_dump -U openfinance360 -d openfinance360 --format=custom --no-owner > "$FILE.part"
mv "$FILE.part" "$FILE"
echo "Backup written: $FILE ($(du -h "$FILE" | cut -f1))"
# Rotation: delete the oldest dumps beyond KEEP.
ls -1t "$DIR"/openfinance360-*.dump 2>/dev/null | tail -n +"$((KEEP + 1))" | while read -r old; do rm -f "$old"; echo "Removed old backup: $old"; done
