#!/bin/bash
set -euo pipefail

# ==============================================================================
# CASMS Clean Core — Hardened Standalone Database Restore Script
# - NEVER invoked automatically by scripts/deploy.sh.
# - Verifies SHA-256 against official release manifest.
# - Requires CASMS_DB_RESTORE_CONFIRMED=YES and CASMS_DB_RESTORE_TARGET_DB match.
# - Validates DB name against ^casms_be01a_[a-z0-9_]{1,48}$.
# - Refuses non-empty or contaminated target databases.
# - Executes atomic restore (--single-transaction --exit-on-error) with cleanup trap.
# - Reconciles ownership/ACL and runs verify-clean-core-db.sh --mode=initial.
# ==============================================================================

export MSYS_NO_PATHCONV=1

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MANIFEST_FILE="${CASMS_DUMP_MANIFEST:-${SCRIPT_DIR}/DATA03_V47_HF02_RELEASE_MANIFEST.sha256}"
REQUIRE_VERSION="${CASMS_REQUIRE_FLYWAY_VERSION:-47}"

while [ $# -gt 0 ]; do
  case "$1" in
    --manifest) MANIFEST_FILE="${2:?--manifest requires a file path}"; shift 2 ;;
    --manifest=*) MANIFEST_FILE="${1#*=}"; shift ;;
    *) break ;;
  esac
done

DUMP_FILE="${1:?Usage: CASMS_DB_RESTORE_CONFIRMED=YES CASMS_DB_RESTORE_TARGET_DB=<db> scripts/restore-clean-core-db.sh [--manifest <file>] <dump_file> [container_name]}"
CONTAINER_NAME="${2:-${CASMS_DB_CONTAINER:-casms-db}}"
DB_NAME="${COREIAM_DATABASE_NAME:?COREIAM_DATABASE_NAME must be set}"

if [ "${CASMS_DB_RESTORE_CONFIRMED:-NO}" != "YES" ]; then
  echo "ERROR: Explicit confirmation required: set CASMS_DB_RESTORE_CONFIRMED=YES" >&2
  exit 1
fi

if ! printf '%s' "$DB_NAME" | grep -Eq '^casms_be01a_[a-z0-9_]{1,48}$'; then
  echo "ERROR: COREIAM_DATABASE_NAME must match ^casms_be01a_[a-z0-9_]{1,48}$ (got: ${DB_NAME})" >&2
  exit 1
fi

if [ "${CASMS_DB_RESTORE_TARGET_DB:-}" != "$DB_NAME" ]; then
  echo "ERROR: Explicit target database confirmation required: set CASMS_DB_RESTORE_TARGET_DB=${DB_NAME}" >&2
  exit 1
fi

if [ ! -f "$DUMP_FILE" ]; then
  echo "ERROR: Dump file not found: $DUMP_FILE" >&2
  exit 1
fi

if [ ! -f "$MANIFEST_FILE" ]; then
  echo "ERROR: Release checksum manifest not found: $MANIFEST_FILE" >&2
  exit 1
fi

# 1. Verify SHA-256 against official release manifest
DUMP_BASENAME="$(basename "$DUMP_FILE")"
EXPECTED_SHA="$(awk -v fname="$DUMP_BASENAME" '$2 == fname { print tolower($1); exit }' "$MANIFEST_FILE" | tr -d '\r')"
if [ -z "$EXPECTED_SHA" ]; then
  echo "ERROR: Dump '${DUMP_BASENAME}' is not listed in release manifest '${MANIFEST_FILE}'" >&2
  exit 1
fi
ACTUAL_SHA="$(sha256sum "$DUMP_FILE" | awk '{ print tolower($1) }')"
if [ "$ACTUAL_SHA" != "$EXPECTED_SHA" ]; then
  echo "ERROR: SHA-256 mismatch for ${DUMP_BASENAME}!" >&2
  echo "  Expected: ${EXPECTED_SHA}" >&2
  echo "  Actual:   ${ACTUAL_SHA}" >&2
  exit 1
fi
echo "OK: SHA-256 verified against manifest (${ACTUAL_SHA})"

# 2. Verify target database exists and is completely empty (no tables/views/sequences/casms_core schema)
DB_EXISTS="$(docker exec "$CONTAINER_NAME" psql -v ON_ERROR_STOP=1 -U postgres -d postgres -tAc \
  "SELECT count(*) FROM pg_database WHERE datname = '${DB_NAME}';" | tr -d '\r')"
if [ "$DB_EXISTS" != "1" ]; then
  echo "ERROR: Target database '${DB_NAME}' does not exist in container '${CONTAINER_NAME}'." >&2
  exit 1
fi

NON_EMPTY_OBJECTS="$(docker exec "$CONTAINER_NAME" psql -v ON_ERROR_STOP=1 -U postgres -d "$DB_NAME" -tAc "
SELECT
  (SELECT count(*) FROM pg_namespace WHERE nspname = 'casms_core')
  + (SELECT count(*) FROM pg_catalog.pg_class c
     JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
     WHERE n.nspname IN ('public','casms_core') AND c.relkind IN ('r','p','v','m','f','S'));
" | tr -d '\r')"
if [ "$NON_EMPTY_OBJECTS" != "0" ]; then
  echo "ERROR: Target database '${DB_NAME}' is not empty (${NON_EMPTY_OBJECTS} existing schema/objects). Refusing overwrite." >&2
  exit 1
fi

# 3. Copy dump to container with guaranteed cleanup trap (both success & failure)
TMP_CONTAINER_DUMP="/tmp/casms_restore.$$.dump"
cleanup() {
  docker exec "$CONTAINER_NAME" rm -f "$TMP_CONTAINER_DUMP" >/dev/null 2>&1 || true
}
trap cleanup EXIT

echo "Copying verified dump into container ${CONTAINER_NAME}..."
docker cp "$DUMP_FILE" "${CONTAINER_NAME}:${TMP_CONTAINER_DUMP}"

# 4. Atomic restore (--single-transaction rolls back completely on any error)
echo "Executing atomic pg_restore into ${DB_NAME}..."
if ! docker exec "$CONTAINER_NAME" pg_restore \
  -U postgres \
  -d "$DB_NAME" \
  --single-transaction \
  --exit-on-error \
  --no-owner \
  "$TMP_CONTAINER_DUMP"; then
  echo "ERROR: Atomic pg_restore failed and rolled back. Verifying target database remains clean..." >&2
  POST_FAIL_OBJECTS="$(docker exec "$CONTAINER_NAME" psql -U postgres -d "$DB_NAME" -tAc "
    SELECT (SELECT count(*) FROM pg_namespace WHERE nspname = 'casms_core')
      + (SELECT count(*) FROM pg_catalog.pg_class c
         JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
         WHERE n.nspname IN ('public','casms_core') AND c.relkind IN ('r','p','v','m','f','S'));
  " | tr -d '\r' || echo unknown)"
  echo "Post-rollback object count in ${DB_NAME}: ${POST_FAIL_OBJECTS}" >&2
  exit 1
fi

# 5. Enforce canonical ownership ONLY (casms_be01a_ddl) — preserve exact dump ACLs
#    (NEVER blanket-grant DML on all tables or add default privileges not in B40+V41..V43)
echo "Reconciling canonical ownership (casms_be01a_ddl) while preserving exact Flyway B40+V41..V43 ACLs..."
docker exec -i "$CONTAINER_NAME" psql -v ON_ERROR_STOP=1 -U postgres -d "$DB_NAME" -v db_name="$DB_NAME" <<'SQL'
ALTER DATABASE :"db_name" OWNER TO casms_be01a_ddl;
ALTER SCHEMA casms_core OWNER TO casms_be01a_ddl;

DO $$
DECLARE
  r RECORD;
BEGIN
  FOR r IN SELECT tablename FROM pg_tables WHERE schemaname = 'casms_core' LOOP
    EXECUTE format('ALTER TABLE casms_core.%I OWNER TO casms_be01a_ddl', r.tablename);
  END LOOP;
  FOR r IN SELECT sequencename FROM pg_sequences WHERE schemaname = 'casms_core' LOOP
    EXECUTE format('ALTER SEQUENCE casms_core.%I OWNER TO casms_be01a_ddl', r.sequencename);
  END LOOP;
  FOR r IN SELECT viewname FROM pg_views WHERE schemaname = 'casms_core' LOOP
    EXECUTE format('ALTER VIEW casms_core.%I OWNER TO casms_be01a_ddl', r.viewname);
  END LOOP;
  FOR r IN
    SELECT p.oid::regprocedure AS sig, p.prokind
    FROM pg_proc p
    JOIN pg_namespace n ON n.oid = p.pronamespace
    WHERE n.nspname = 'casms_core'
  LOOP
    IF r.prokind = 'p' THEN
      EXECUTE format('ALTER PROCEDURE %s OWNER TO casms_be01a_ddl', r.sig);
    ELSE
      EXECUTE format('ALTER FUNCTION %s OWNER TO casms_be01a_ddl', r.sig);
    END IF;
  END LOOP;
  IF to_regclass('public.flyway_schema_history') IS NOT NULL THEN
    ALTER TABLE public.flyway_schema_history OWNER TO casms_be01a_ddl;
  END IF;
END $$;

REVOKE ALL ON DATABASE :"db_name" FROM PUBLIC;
GRANT CONNECT ON DATABASE :"db_name" TO casms_be01a_ddl, casms_be01a_runtime;

REVOKE CREATE ON SCHEMA public FROM PUBLIC, casms_be01a_runtime;
GRANT USAGE, CREATE ON SCHEMA public TO casms_be01a_ddl;
GRANT USAGE ON SCHEMA public TO casms_be01a_runtime;
SQL

# 6. Run full initial DB verification gate (default V47: 107 tables, 8/8 Flyway checksums, 197/197 ACL, DATA-03 baseline)
bash "${SCRIPT_DIR}/verify-clean-core-db.sh" --mode=initial --require-version="${REQUIRE_VERSION}" "$CONTAINER_NAME"
echo "OK: Restored and verified ${DUMP_BASENAME} into ${DB_NAME}"
