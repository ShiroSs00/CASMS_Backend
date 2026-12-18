#!/bin/bash
set -euo pipefail

# ==============================================================================
# CASMS Clean Core — Explicit Standalone Database Restore Script
# NEVER invoked automatically by scripts/deploy.sh.
# Requires CASMS_DB_RESTORE_CONFIRMED=YES and an EMPTY target casms_be01a_* DB.
# ==============================================================================

DUMP_FILE="${1:?Usage: CASMS_DB_RESTORE_CONFIRMED=YES scripts/restore-clean-core-db.sh <dump_file> [container_name]}"
CONTAINER_NAME="${2:-casms-db}"
DB_NAME="${COREIAM_DATABASE_NAME:?COREIAM_DATABASE_NAME must be set (casms_be01a_*)}"

if [ "${CASMS_DB_RESTORE_CONFIRMED:-NO}" != "YES" ]; then
  echo "ERROR: Explicit confirmation required: set CASMS_DB_RESTORE_CONFIRMED=YES" >&2
  exit 1
fi

case "$DB_NAME" in
  casms_be01a_*) ;;
  *) echo "ERROR: COREIAM_DATABASE_NAME must start with casms_be01a_." >&2; exit 1 ;;
esac

if [ ! -f "$DUMP_FILE" ]; then
  echo "ERROR: Dump file not found: $DUMP_FILE" >&2
  exit 1
fi

EXISTING_TABLES="$(docker exec "$CONTAINER_NAME" psql -U postgres -d "$DB_NAME" -tAc \
  "SELECT count(*) FROM information_schema.tables WHERE table_schema IN ('casms_core','public') AND table_type='BASE TABLE';")"
if [ "$EXISTING_TABLES" != "0" ]; then
  echo "ERROR: Target database ${DB_NAME} is not empty (${EXISTING_TABLES} tables). Refusing overwrite." >&2
  exit 1
fi

docker cp "$DUMP_FILE" "${CONTAINER_NAME}:/tmp/casms_restore.dump"
docker exec "$CONTAINER_NAME" pg_restore -U postgres -d "$DB_NAME" --exit-on-error /tmp/casms_restore.dump
docker exec "$CONTAINER_NAME" rm -f /tmp/casms_restore.dump

sh scripts/verify-clean-core-db.sh "$CONTAINER_NAME"
echo "OK: Restored ${DUMP_FILE} into ${DB_NAME}"
