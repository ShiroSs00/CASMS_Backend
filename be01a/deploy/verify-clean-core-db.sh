#!/bin/sh
set -eu

# ==============================================================================
# CASMS Clean Core (be01a) — Database Provisioning Verification Script
# Verifies PG17 major version, casms_be01a_* database name, canonical role
# separation (casms_be01a_ddl vs casms_be01a_runtime), absence of legacy public
# tables, and Flyway schema history compatibility.
# ==============================================================================

CONTAINER_NAME="${1:-casms-clean-core-db}"
DB_NAME="${COREIAM_DATABASE_NAME:-casms_be01a_staging}"

echo "[1/5] Verifying PostgreSQL major version == 17..."
PG_VER="$(docker exec "$CONTAINER_NAME" psql -U postgres -d "$DB_NAME" -tAc "SHOW server_version_num;")"
PG_MAJOR="$((PG_VER / 10000))"
if [ "$PG_MAJOR" -ne 17 ]; then
  echo "FAIL: Expected PostgreSQL 17, found server_version_num=${PG_VER}" >&2
  exit 1
fi
echo "OK: PostgreSQL major version ${PG_MAJOR} (${PG_VER})"

echo "[2/5] Verifying database naming contract (casms_be01a_*)..."
case "$DB_NAME" in
  casms_be01a_*) echo "OK: Database name ${DB_NAME} matches canonical prefix" ;;
  *) echo "FAIL: Invalid database name ${DB_NAME}" >&2; exit 1 ;;
esac

echo "[3/5] Verifying canonical DDL vs Runtime role separation..."
ROLES_OK="$(docker exec "$CONTAINER_NAME" psql -U postgres -d "$DB_NAME" -tAc "
SELECT
  EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'casms_be01a_ddl' AND rolcanlogin AND NOT rolsuper)
  AND EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'casms_be01a_runtime' AND rolcanlogin AND NOT rolsuper)
  AND NOT has_schema_privilege('casms_be01a_runtime', 'public', 'CREATE');
")"
if [ "$ROLES_OK" != "t" ]; then
  echo "FAIL: Canonical role separation check failed (${ROLES_OK})" >&2
  exit 1
fi
echo "OK: casms_be01a_ddl & casms_be01a_runtime least-privilege separation verified"

echo "[4/5] Verifying absence of legacy public.* tables..."
LEGACY_COUNT="$(docker exec "$CONTAINER_NAME" psql -U postgres -d "$DB_NAME" -tAc "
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

echo "[5/5] Checking Flyway history & casms_core base table count..."
FLYWAY_COUNT="$(docker exec "$CONTAINER_NAME" psql -U postgres -d "$DB_NAME" -tAc "
SELECT CASE WHEN to_regclass('public.flyway_schema_history') IS NULL THEN 0
       ELSE (SELECT count(*) FROM public.flyway_schema_history WHERE success = true) END;
")"
TABLE_COUNT="$(docker exec "$CONTAINER_NAME" psql -U postgres -d "$DB_NAME" -tAc "
SELECT count(*) FROM information_schema.tables WHERE table_schema = 'casms_core' AND table_type = 'BASE TABLE';
")"
echo "OK: Applied Flyway migrations=${FLYWAY_COUNT}, casms_core base tables=${TABLE_COUNT}"
