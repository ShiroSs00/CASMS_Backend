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
REQUIRE_VERSION="${CASMS_REQUIRE_FLYWAY_VERSION:-}"
CONTAINER_NAME=""

while [ $# -gt 0 ]; do
  case "$1" in
    --mode=initial) VERIFY_MODE="initial"; shift ;;
    --mode=update)  VERIFY_MODE="update"; shift ;;
    --mode)         VERIFY_MODE="${2:?--mode requires initial or update}"; shift 2 ;;
    --require-version=*) REQUIRE_VERSION="${1#*=}"; shift ;;
    --require-version)   REQUIRE_VERSION="${2:?--require-version requires version number}"; shift 2 ;;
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
  if [ "$CONTAINER_NAME" = "LOCAL" ]; then
    psql -h "${PGHOST:-127.0.0.1}" -p "${PGPORT:-5432}" -v ON_ERROR_STOP=1 -U "${PGUSER:-postgres}" -d "$DB_NAME" -tAc "$1" | tr -d '\r'
  else
    docker exec "$CONTAINER_NAME" psql -v ON_ERROR_STOP=1 -U postgres -d "$DB_NAME" -tAc "$1" | tr -d '\r'
  fi
}

run_psql_pipe() {
  if [ "$CONTAINER_NAME" = "LOCAL" ]; then
    psql -h "${PGHOST:-127.0.0.1}" -p "${PGPORT:-5432}" -v ON_ERROR_STOP=1 -U "${PGUSER:-postgres}" -d "$DB_NAME" -tAF '|' -c "$1"
  else
    docker exec "$CONTAINER_NAME" psql -v ON_ERROR_STOP=1 -U postgres -d "$DB_NAME" -tAF '|' -c "$1"
  fi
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

echo "[5/8] Verifying Flyway history (B40 + V41..V49) and exact checksums..."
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
LATEST_VERSION="$(run_psql "SELECT COALESCE(max(CAST(version AS integer)), 0) FROM public.flyway_schema_history WHERE success = true AND version ~ '^[0-9]+$';")"
if [ "$LATEST_VERSION" -lt 43 ] || [ "$LATEST_VERSION" -gt 52 ]; then
  echo "FAIL: Unsupported latest Flyway schema version '${LATEST_VERSION}' (supported: 43..52)" >&2
  exit 1
fi
if [ -n "$REQUIRE_VERSION" ] && [ "$LATEST_VERSION" -lt "$REQUIRE_VERSION" ]; then
  echo "FAIL: Required Flyway version ${REQUIRE_VERSION} is NOT applied (found latest=${LATEST_VERSION})." >&2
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

check_migration_checksum() {
  local ver="$1"
  local expected_chk="$2"
  local ok
  ok="$(run_psql "SELECT count(*) FROM public.flyway_schema_history WHERE version = '${ver}' AND checksum = ${expected_chk} AND success = true;")"
  if [ "$ok" != "1" ]; then
    echo "FAIL: Flyway V${ver} checksum contract mismatch (expected ${expected_chk})" >&2
    run_psql "SELECT version, script, checksum, success FROM public.flyway_schema_history ORDER BY installed_rank;" >&2 || true
    exit 1
  fi
}

if [ "$LATEST_VERSION" -ge 44 ]; then check_migration_checksum 44 1129286435; fi
if [ "$LATEST_VERSION" -ge 45 ]; then check_migration_checksum 45 623199981; fi
if [ "$LATEST_VERSION" -ge 46 ]; then check_migration_checksum 46 37121133; fi
if [ "$LATEST_VERSION" -ge 47 ]; then check_migration_checksum 47 -1027431378; fi
if [ "$LATEST_VERSION" -ge 48 ]; then check_migration_checksum 48 467536327; fi
if [ "$LATEST_VERSION" -ge 49 ]; then check_migration_checksum 49 997331537; fi
if [ "$LATEST_VERSION" -ge 50 ]; then check_migration_checksum 50 477277486; fi
if [ "$LATEST_VERSION" -ge 51 ]; then check_migration_checksum 51 -266935726; fi
if [ "$LATEST_VERSION" -ge 52 ]; then check_migration_checksum 52 501282928; fi

MATCHED_COUNT="$((LATEST_VERSION - 39))"
echo "OK: Flyway B40+V41..V${LATEST_VERSION} history & checksums verified (${MATCHED_COUNT}/${MATCHED_COUNT})"

echo "[6/8] Verifying exact Clean Core base table count for V${LATEST_VERSION}..."
case "$LATEST_VERSION" in
  43|44|45) EXPECTED_TABLES="102" ;;
  46)       EXPECTED_TABLES="103" ;;
  47|48|49|50|51|52) EXPECTED_TABLES="107" ;;
  *)
    echo "FAIL: No table count contract for Flyway version ${LATEST_VERSION}" >&2
    exit 1
    ;;
esac
TABLE_COUNT="$(run_psql "
SELECT count(*) FROM information_schema.tables
WHERE table_schema = 'casms_core' AND table_type = 'BASE TABLE';
")"
if [ "$TABLE_COUNT" != "$EXPECTED_TABLES" ]; then
  echo "FAIL: Expected ${EXPECTED_TABLES} base tables in casms_core for V${LATEST_VERSION}, found ${TABLE_COUNT}" >&2
  exit 1
fi
echo "OK: casms_core base tables = ${TABLE_COUNT} (V${LATEST_VERSION} contract)"

echo "[7/8] Verifying exact object-by-object ownership, SECURITY DEFINER & ACL parity against canonical Flyway V${LATEST_VERSION} baseline..."
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if [ -n "${CASMS_ACL_BASELINE:-}" ]; then
  ACL_BASELINE="$CASMS_ACL_BASELINE"
else
  ACL_BASELINE="${SCRIPT_DIR}/CLEAN_CORE_V${LATEST_VERSION}_ACL_BASELINE.tsv"
fi
if [ ! -f "$ACL_BASELINE" ]; then
  echo "FAIL: Missing canonical ACL baseline manifest: ${ACL_BASELINE}" >&2
  exit 1
fi

SUPER_SECDEF="$(run_psql "
SELECT count(*) FROM pg_proc p
JOIN pg_namespace n ON n.oid = p.pronamespace
JOIN pg_roles r ON r.oid = p.proowner
WHERE n.nspname = 'casms_core' AND p.prosecdef = true AND r.rolsuper = true;
")"
if [ "$SUPER_SECDEF" != "0" ]; then
  echo "FAIL: Found ${SUPER_SECDEF} SECURITY DEFINER functions in casms_core owned by superuser!" >&2
  exit 1
fi

TMP_ACTUAL_ACL="$(mktemp)"
TMP_BASE_ACL="$(mktemp)"
trap 'rm -f "$TMP_ACTUAL_ACL" "$TMP_BASE_ACL"' EXIT
{
  run_psql_pipe "
    SELECT 'SCHEMA', nspname, pg_get_userbyid(nspowner), coalesce(nspacl::text,'NULL')
    FROM pg_namespace WHERE nspname IN ('public','casms_core') ORDER BY 2;
  "
  run_psql_pipe "
    SELECT 'REL', n.nspname||'.'||c.relname, c.relkind, pg_get_userbyid(c.relowner), coalesce(c.relacl::text,'NULL')
    FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
    WHERE (n.nspname='casms_core' OR (n.nspname='public' AND c.relname='flyway_schema_history'))
      AND c.relkind IN ('r','p','v','m','S')
    ORDER BY 2;
  "
  run_psql_pipe "
    SELECT 'COL', n.nspname||'.'||c.relname||'.'||a.attname, coalesce(a.attacl::text,'NULL')
    FROM pg_attribute a JOIN pg_class c ON c.oid=a.attrelid JOIN pg_namespace n ON n.oid=c.relnamespace
    WHERE n.nspname='casms_core' AND a.attacl IS NOT NULL
    ORDER BY 2;
  "
  run_psql_pipe "
    SELECT 'FN', p.oid::regprocedure::text, pg_get_userbyid(p.proowner), p.prosecdef::text, coalesce(p.proacl::text,'NULL')
    FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
    WHERE n.nspname='casms_core'
    ORDER BY 2;
  "
  run_psql_pipe "
    SELECT 'DEFACL', pg_get_userbyid(d.defaclrole), coalesce(n.nspname,'GLOBAL'), d.defaclobjtype, coalesce(d.defaclacl::text,'NULL')
    FROM pg_default_acl d LEFT JOIN pg_namespace n ON n.oid=d.defaclnamespace
    ORDER BY 2,3,4;
  "
} | tr -d '\r' | sed '/^$/d' | LC_ALL=C sort > "$TMP_ACTUAL_ACL"
tr -d '\r' < "$ACL_BASELINE" | sed '/^$/d' | LC_ALL=C sort > "$TMP_BASE_ACL"

if ! diff -u "$TMP_BASE_ACL" "$TMP_ACTUAL_ACL" > /tmp/casms_acl_diff.$$ 2>&1; then
  echo "FAIL: Object-by-object ACL / ownership drift detected against canonical Flyway V${LATEST_VERSION} baseline!" >&2
  head -n 60 /tmp/casms_acl_diff.$$ >&2
  rm -f /tmp/casms_acl_diff.$$
  exit 1
fi
rm -f /tmp/casms_acl_diff.$$
ACL_COUNT="$(wc -l < "$TMP_ACTUAL_ACL" | tr -d ' ')"
echo "OK: Exact ACL, ownership, SECURITY DEFINER & default-privileges parity verified (${ACL_COUNT}/${ACL_COUNT} objects, 0 superuser SECURITY DEFINER)"

echo "[8/8] Verifying operational data baseline (mode=${VERIFY_MODE})..."
USER_COUNT="$(run_psql "SELECT count(*) FROM casms_core.app_user;")"
CRUISE_COUNT="$(run_psql "SELECT count(*) FROM casms_core.cruise;")"
BOOKING_COUNT="$(run_psql "SELECT count(*) FROM casms_core.booking;")"
INSPECTION_COUNT="$(run_psql "SELECT count(*) FROM casms_core.ship_inspection;")"

if [ "$VERIFY_MODE" = "initial" ]; then
  if [ "$LATEST_VERSION" -ge 47 ]; then
    if [ "$USER_COUNT" -lt 3180 ] || [ "$CRUISE_COUNT" -lt 234 ] || [ "$BOOKING_COUNT" -lt 3671 ] || [ "$INSPECTION_COUNT" -lt 234 ]; then
      echo "FAIL: Initial V47 cutover requires restored DATA-03 HF03 baseline (users=${USER_COUNT}, cruises=${CRUISE_COUNT}, bookings=${BOOKING_COUNT}, inspections=${INSPECTION_COUNT})" >&2
      exit 1
    fi
    echo "OK: Initial DATA-03 V47 HF03 baseline verified (users=${USER_COUNT}, cruises=${CRUISE_COUNT}, bookings=${BOOKING_COUNT}, inspections=${INSPECTION_COUNT})"
  else
    if [ "$USER_COUNT" -lt 55 ] || [ "$CRUISE_COUNT" -lt 24 ] || [ "$BOOKING_COUNT" -lt 100 ] || [ "$INSPECTION_COUNT" -lt 240 ]; then
      echo "FAIL: Initial cutover requires restored DATA-02 baseline (users=${USER_COUNT}, cruises=${CRUISE_COUNT}, bookings=${BOOKING_COUNT}, inspections=${INSPECTION_COUNT})" >&2
      exit 1
    fi
    echo "OK: Initial DATA-02 rollback baseline verified (users=${USER_COUNT}, cruises=${CRUISE_COUNT}, bookings=${BOOKING_COUNT}, inspections=${INSPECTION_COUNT})"
  fi
else
  if [ "$USER_COUNT" -lt 1 ] || [ "$CRUISE_COUNT" -lt 1 ]; then
    echo "FAIL: Operational Clean Core database appears empty (users=${USER_COUNT}, cruises=${CRUISE_COUNT})" >&2
    exit 1
  fi
  echo "OK: Live Clean Core database operational baseline verified (users=${USER_COUNT}, cruises=${CRUISE_COUNT}, bookings=${BOOKING_COUNT}, inspections=${INSPECTION_COUNT})"
fi

echo "=== DB GATE PASSED ==="
