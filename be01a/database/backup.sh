#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# CASMS Clean Core (be01a) — Canonical PostgreSQL 17 Backup Script (Linux/macOS)
# Produces atomic timestamped triplet outside Git:
#   CASMS_CORE_YYYYMMDD_HHMMSS.dump (.manifest.json + .sha256)
# NEVER writes passwords or private keys into manifest or repo.
# ==============================================================================

SOURCE_DB="${1:?Usage: backup.sh <source_db> <output_dir> [environment]}"
OUT_DIR="${2:?Usage: backup.sh <source_db> <output_dir> [environment]}"
ENV_NAME="${3:-local}"
PGHOST="${PGHOST:-127.0.0.1}"
PGPORT="${PGPORT:-5432}"
PGUSER="${PGUSER:-postgres}"

case "$SOURCE_DB" in
  casms_be01a_*) ;;
  *) echo "FAIL: Source DB must match casms_be01a_* (got: $SOURCE_DB)" >&2; exit 1 ;;
esac

mkdir -p "$OUT_DIR"
chmod 700 "$OUT_DIR" 2>/dev/null || true

PG_MAJOR="$(psql -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d "$SOURCE_DB" -tAc "SELECT current_setting('server_version_num')::int / 10000;")"
if [ "$PG_MAJOR" -ne 17 ]; then
  echo "FAIL: Expected PostgreSQL 17, got major version ${PG_MAJOR}" >&2
  exit 1
fi

TS="$(date -u +%Y%m%d_%H%M%S)"
CREATED_UTC="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
BASE_NAME="CASMS_CORE_${TS}"
TMP_DUMP="${OUT_DIR}/.${BASE_NAME}.dump.tmp"
FINAL_DUMP="${OUT_DIR}/${BASE_NAME}.dump"
FINAL_SHA="${OUT_DIR}/${BASE_NAME}.sha256"
FINAL_MANIFEST="${OUT_DIR}/${BASE_NAME}.manifest.json"

pg_dump -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d "$SOURCE_DB" \
  --format=custom --compress=6 --blobs --no-owner --file="$TMP_DUMP"

pg_restore --list "$TMP_DUMP" >/dev/null
chmod 600 "$TMP_DUMP" 2>/dev/null || true
mv "$TMP_DUMP" "$FINAL_DUMP"

SHA256="$(sha256sum "$FINAL_DUMP" | awk '{print $1}')"
BYTES="$(wc -c < "$FINAL_DUMP" | tr -d ' ')"
echo "${SHA256}  ${BASE_NAME}.dump" > "$FINAL_SHA"
chmod 600 "$FINAL_SHA" 2>/dev/null || true

PG_VER="$(psql -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d "$SOURCE_DB" -tAc "SHOW server_version;")"
PGDUMP_VER="$(pg_dump --version | head -n 1)"
LATEST_VER="$(psql -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d "$SOURCE_DB" -tAc "SELECT COALESCE(max(version::int)::text, '0') FROM public.flyway_schema_history WHERE success AND version ~ '^[0-9]+$';")"
LINEAGE="$(psql -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d "$SOURCE_DB" -tAc "SELECT CASE WHEN EXISTS (SELECT 1 FROM public.flyway_schema_history WHERE success AND type='SQL_BASELINE') THEN 'BASELINE' ELSE 'VERSIONED' END;")"
FW_HASH="$(psql -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d "$SOURCE_DB" -tAc "SELECT encode(digest(string_agg(version||':'||COALESCE(checksum::text,''), ',' ORDER BY installed_rank), 'sha256'), 'hex') FROM public.flyway_schema_history WHERE success;" 2>/dev/null || echo "${SHA256}")"
TBL_CNT="$(psql -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d "$SOURCE_DB" -tAc "SELECT count(*) FROM information_schema.tables WHERE table_schema='casms_core' AND table_type='BASE TABLE';")"
SCHEMA_FP="$(psql -h "$PGHOST" -p "$PGPORT" -U "$PGUSER" -d "$SOURCE_DB" -tAc "SELECT string_agg(table_name||':'||column_name||':'||udt_name, '|' ORDER BY table_name, ordinal_position) FROM information_schema.columns WHERE table_schema='casms_core';" | sha256sum | awk '{print $1}')"

cat > "$FINAL_MANIFEST" <<EOF
{
  "manifestVersion": "1.0",
  "format": "pg_dump-custom",
  "sourceDatabase": "${SOURCE_DB}",
  "environment": "${ENV_NAME}",
  "postgresVersion": "${PG_VER}",
  "pgDumpVersion": "${PGDUMP_VER}",
  "createdAtUtc": "${CREATED_UTC}",
  "flywayLineage": "${LINEAGE}",
  "latestFlywayVersion": "${LATEST_VER}",
  "flywayChecksumHash": "${FW_HASH}",
  "archiveFileName": "${BASE_NAME}.dump",
  "archiveBytes": ${BYTES},
  "archiveSha256": "${SHA256}",
  "schemaFingerprintSha256": "${SCHEMA_FP}",
  "baseTableCount": ${TBL_CNT},
  "extensions": ["plpgsql"],
  "nonSecretRecoveryRefs": {
    "ddlRole": "casms_be01a_ddl",
    "runtimeRole": "casms_be01a_runtime",
    "ed25519KeyringNote": "Restore active & retired Ed25519 keys from external secret store; never stored in backup.",
    "secretStoreNote": "Restore DB passwords, JWT secret, SePay and SMTP credentials separately from secret store."
  }
}
EOF
chmod 600 "$FINAL_MANIFEST" 2>/dev/null || true
echo "BACKUP_OK: ${FINAL_DUMP} (${BYTES} bytes, sha256=${SHA256})"
