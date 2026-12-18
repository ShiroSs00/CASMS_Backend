#!/bin/bash
set -euo pipefail

# ==============================================================================
# CASMS Clean Core — Fail-Closed Database Deployment Gate
# Modes:
#   --mode=initial : Enforces PostgreSQL 17, DB identity, 102 Clean Core tables,
#                    Flyway B40+V41..V43 history & exact checksums, ownership/ACL,
#                    DDL/runtime role separation, AND DATA-02 baseline presence.
#   --mode=update  : Enforces all structural, Flyway, ownership, ACL & role gates
#                    without requiring exact 170,571 static row count (live data safe).
# ==============================================================================

export MSYS_NO_PATHCONV=1

VERIFY_MODE="${CASMS_VERIFY_MODE:-update}"
CONTAINER_NAME=""

while [ $# -gt 0 ]; do
  case "$1" in
    --mode=initial) VERIFY_MODE="initial"; shift ;;
    --mode=update)  VERIFY_MODE="update"; shift ;;
    --mode)         VERIFY_MODE="${2:?--mode requires initial or update}"; shift 2 ;;
    *)              CONTAINER_NAME="$1"; shift ;;
  esac
done

CONTAINER_NAME="${CONTAINER_NAME:-${CASMS_DB_CONTAINER:-casms-db}}"
DB_NAME="${COREIAM_DATABASE_NAME:-casms_be01a_prod}"

if [ "$VERIFY_MODE" != "initial" ] && [ "$VERIFY_MODE" != "update" ]; then
  echo "FAIL: Unsupported verify mode '${VERIFY_MODE}' (expected initial or update)" >&2
  exit 1
fi

run_psql() {
  docker exec "$CONTAINER_NAME" psql -v ON_ERROR_STOP=1 -U postgres -d "$DB_NAME" -tAc "$1" | tr -d '\r'
}

echo "=== CASMS Clean Core DB Gate (mode=${VERIFY_MODE}, container=${CONTAINER_NAME}, db=${DB_NAME}) ==="

echo "[1/8] Verifying database naming contract (^casms_be01a_[a-z0-9_]{1,48}$)..."
if ! printf '%s' "$DB_NAME" | grep -Eq '^casms_be01a_[a-z0-9_]{1,48}$'; then
  echo "FAIL: Invalid database name '${DB_NAME}'" >&2
  exit 1
fi
CURRENT_DB="$(run_psql "SELECT current_database();")"
if [ "$CURRENT_DB" != "$DB_NAME" ]; then
  echo "FAIL: Connected database '${CURRENT_DB}' != expected '${DB_NAME}'" >&2
  exit 1
fi
DB_OWNER="$(run_psql "SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname = current_database();")"
if [ "$DB_OWNER" != "casms_be01a_ddl" ]; then
  echo "FAIL: Database owner must be casms_be01a_ddl (got: ${DB_OWNER})" >&2
  exit 1
fi
echo "OK: Database identity '${CURRENT_DB}' owned by '${DB_OWNER}'"

echo "[2/8] Verifying PostgreSQL major version == 17..."
PG_VER="$(run_psql "SHOW server_version_num;")"
PG_MAJOR="$((PG_VER / 10000))"
if [ "$PG_MAJOR" -ne 17 ]; then
  echo "FAIL: Expected PostgreSQL 17, found server_version_num=${PG_VER}" >&2
  exit 1
fi
echo "OK: PostgreSQL major version ${PG_MAJOR} (${PG_VER})"

echo "[3/8] Verifying canonical DDL vs Runtime role separation..."
ROLES_OK="$(run_psql "
SELECT
  EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'casms_be01a_ddl' AND rolcanlogin AND NOT rolsuper AND NOT rolcreatedb AND NOT rolcreaterole)
  AND EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'casms_be01a_runtime' AND rolcanlogin AND NOT rolsuper AND NOT rolcreatedb AND NOT rolcreaterole)
  AND NOT has_schema_privilege('casms_be01a_runtime', 'public', 'CREATE')
  AND (to_regnamespace('casms_core') IS NULL OR NOT has_schema_privilege('casms_be01a_runtime', 'casms_core', 'CREATE'));
")"
if [ "$ROLES_OK" != "t" ]; then
  echo "FAIL: Canonical role separation check failed (${ROLES_OK})" >&2
  exit 1
fi
echo "OK: casms_be01a_ddl & casms_be01a_runtime least-privilege separation verified"

echo "[4/8] Verifying absence of legacy public.* objects..."
LEGACY_COUNT="$(run_psql "
SELECT count(*) FROM pg_catalog.pg_class c
JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
WHERE n.nspname = 'public' AND c.relkind IN ('r','p','v','m','f','S')
  AND c.relname <> 'flyway_schema_history';
")"
if [ "$LEGACY_COUNT" != "0" ]; then
  echo "FAIL: Detected ${LEGACY_COUNT} prohibited legacy objects in public schema" >&2
  exit 1
fi
echo "OK: Zero legacy objects in public schema"

echo "[5/8] Verifying exact 102 Clean Core base tables in casms_core..."
TABLE_COUNT="$(run_psql "
SELECT count(*) FROM information_schema.tables
WHERE table_schema = 'casms_core' AND table_type = 'BASE TABLE';
")"
if [ "$TABLE_COUNT" != "102" ]; then
  echo "FAIL: Expected 102 base tables in casms_core, found ${TABLE_COUNT}" >&2
  exit 1
fi
echo "OK: casms_core base tables = ${TABLE_COUNT}"

echo "[6/8] Verifying Flyway history (B40 + V41..V43) and exact checksums..."
FLYWAY_EXISTS="$(run_psql "SELECT CASE WHEN to_regclass('public.flyway_schema_history') IS NULL THEN '0' ELSE '1' END;")"
if [ "$FLYWAY_EXISTS" != "1" ]; then
  echo "FAIL: Missing public.flyway_schema_history" >&2
  exit 1
fi
FAILED_MIGRATIONS="$(run_psql "SELECT count(*) FROM public.flyway_schema_history WHERE success = false;")"
if [ "$FAILED_MIGRATIONS" != "0" ]; then
  echo "FAIL: Found ${FAILED_MIGRATIONS} failed migrations in flyway_schema_history" >&2
  exit 1
fi
FLYWAY_CONTRACT_OK="$(run_psql "
WITH expected(version, checksum) AS (
  VALUES
    ('40', -79344254),
    ('41', 220170717),
    ('42', 1569692058),
    ('43', 1025518274)
)
SELECT count(*) FROM expected e
JOIN public.flyway_schema_history f
  ON f.version = e.version AND f.checksum = e.checksum AND f.success = true;
")"
if [ "$FLYWAY_CONTRACT_OK" != "4" ]; then
  echo "FAIL: Flyway B40+V41..V43 checksum contract mismatch (matched=${FLYWAY_CONTRACT_OK}/4)" >&2
  run_psql "SELECT version, script, checksum, success FROM public.flyway_schema_history ORDER BY installed_rank;" >&2 || true
  exit 1
fi
echo "OK: Flyway B40+V41..V43 history & checksums verified (4/4)"

echo "[7/8] Verifying ownership and ACL across casms_core..."
SCHEMA_OWNER="$(run_psql "SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname = 'casms_core';")"
if [ "$SCHEMA_OWNER" != "casms_be01a_ddl" ]; then
  echo "FAIL: casms_core schema owner must be casms_be01a_ddl (got: ${SCHEMA_OWNER})" >&2
  exit 1
fi
NON_DDL_TABLES="$(run_psql "SELECT count(*) FROM pg_tables WHERE schemaname = 'casms_core' AND tableowner <> 'casms_be01a_ddl';")"
if [ "$NON_DDL_TABLES" != "0" ]; then
  echo "FAIL: Found ${NON_DDL_TABLES} casms_core tables not owned by casms_be01a_ddl" >&2
  exit 1
fi
MISSING_RUNTIME_ACL="$(run_psql "
SELECT count(*) FROM pg_tables
WHERE schemaname = 'casms_core'
  AND NOT (
    has_table_privilege('casms_be01a_runtime', format('%I.%I', schemaname, tablename), 'SELECT')
    AND has_table_privilege('casms_be01a_runtime', format('%I.%I', schemaname, tablename), 'INSERT')
    AND has_table_privilege('casms_be01a_runtime', format('%I.%I', schemaname, tablename), 'UPDATE')
    AND has_table_privilege('casms_be01a_runtime', format('%I.%I', schemaname, tablename), 'DELETE')
  );
")"
if [ "$MISSING_RUNTIME_ACL" != "0" ]; then
  echo "FAIL: casms_be01a_runtime missing DML privileges on ${MISSING_RUNTIME_ACL} casms_core tables" >&2
  exit 1
fi
echo "OK: Ownership (casms_be01a_ddl) & runtime least-privilege ACL verified across all 102 tables"

echo "[8/8] Verifying operational data baseline (mode=${VERIFY_MODE})..."
USER_COUNT="$(run_psql "SELECT count(*) FROM casms_core.app_user;")"
CRUISE_COUNT="$(run_psql "SELECT count(*) FROM casms_core.cruise;")"
BOOKING_COUNT="$(run_psql "SELECT count(*) FROM casms_core.booking;")"
INSPECTION_COUNT="$(run_psql "SELECT count(*) FROM casms_core.ship_inspection;")"

if [ "$VERIFY_MODE" = "initial" ]; then
  if [ "$USER_COUNT" -lt 55 ] || [ "$CRUISE_COUNT" -lt 24 ] || [ "$BOOKING_COUNT" -lt 100 ] || [ "$INSPECTION_COUNT" -lt 240 ]; then
    echo "FAIL: Initial cutover requires restored DATA-02 baseline (users=${USER_COUNT}, cruises=${CRUISE_COUNT}, bookings=${BOOKING_COUNT}, inspections=${INSPECTION_COUNT})" >&2
    exit 1
  fi
  echo "OK: Initial DATA-02 baseline verified (users=${USER_COUNT}, cruises=${CRUISE_COUNT}, bookings=${BOOKING_COUNT}, inspections=${INSPECTION_COUNT})"
else
  if [ "$USER_COUNT" -lt 1 ] || [ "$CRUISE_COUNT" -lt 1 ]; then
    echo "FAIL: Operational Clean Core database appears empty (users=${USER_COUNT}, cruises=${CRUISE_COUNT})" >&2
    exit 1
  fi
  echo "OK: Live Clean Core database operational baseline verified (users=${USER_COUNT}, cruises=${CRUISE_COUNT}, bookings=${BOOKING_COUNT}, inspections=${INSPECTION_COUNT})"
fi

echo "=== DB GATE PASSED ==="
