#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# CASMS Clean Core (be01a) — Safe PostgreSQL 17 Restore Script (Linux/macOS)
# Restores ONLY into a NEW empty disposable casms_be01a_* PG17 target.
# Refuses source DB, non-empty DB, wrong PG major, missing roles, or invalid hash.
# ==============================================================================

DUMP_FILE="${1:?Usage: restore.sh <dump_file> <new_target_db>}"
TARGET_DB="${2:?Usage: restore.sh <dump_file> <new_target_db>}"
PGHOST="${PGHOST:-127.0.0.1}"
PGPORT="${PGPORT:-5432}"
PGUSER="${PGUSER:-postgres}"

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
bash "${SCRIPT_DIR}/verify-backup.sh" "$DUMP_FILE"

case "$TARGET_DB" in
  casms_be01a_*) ;;
  *) echo "FAIL: Target DB must match casms_be01a_* (got: $TARGET_DB)" >&2; exit 1 ;;
esac

MANIFEST_FILE="${DUMP_FILE%.dump}.manifest.json"
SOURCE_DB="$(grep -o '"sourceDatabase": *"[^"]*"' "$MANIFEST_FILE" | cut -d'"' -f4)"
if [ "$TARGET_DB" = "$SOURCE_DB" ]; then
  echo "FAIL: Refusing to restore into source database (${SOURCE_DB})" >&2
  exit 1
fi

PG_MAJOR="$(psql -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d postgres -tAc "SELECT current_setting('server_version_num')::int / 10000;")"
if [ "$PG_MAJOR" -ne 17 ]; then
  echo "FAIL: Expected PostgreSQL 17 target, found major ${PG_MAJOR}" >&2
  exit 1
fi

ROLES_OK="$(psql -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d postgres -tAc "SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname='casms_be01a_ddl') AND EXISTS (SELECT 1 FROM pg_roles WHERE rolname='casms_be01a_runtime');")"
if [ "$ROLES_OK" != "t" ]; then
  echo "FAIL: Required roles casms_be01a_ddl and casms_be01a_runtime must be provisioned first" >&2
  exit 1
fi

DB_EXISTS="$(psql -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname='${TARGET_DB}';")"
if [ "$DB_EXISTS" = "1" ]; then
  OBJ_CNT="$(psql -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d "$TARGET_DB" -tAc "SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname IN ('public','casms_core') AND c.relkind IN ('r','p','v','m','S');")"
  if [ "$OBJ_CNT" != "0" ]; then
    echo "FAIL: Refusing to restore into non-empty target database ${TARGET_DB} (objects=${OBJ_CNT})" >&2
    exit 1
  fi
else
  psql -v ON_ERROR_STOP=1 -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d postgres -c "CREATE DATABASE ${TARGET_DB} OWNER casms_be01a_ddl;"
fi

pg_restore -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d "$TARGET_DB" \
  --single-transaction --exit-on-error --no-owner --role=casms_be01a_ddl "$DUMP_FILE"

psql -v ON_ERROR_STOP=1 -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d "$TARGET_DB" -c "GRANT SELECT ON public.flyway_schema_history TO casms_be01a_runtime;"
echo "RESTORE_OK: ${TARGET_DB} restored cleanly from ${DUMP_FILE}"
