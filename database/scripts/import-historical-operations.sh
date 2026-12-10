#!/usr/bin/env bash
set -euo pipefail

# BE-P0-07: Split-mode QA-only wrapper for CASMS Historical Operations V4.1 (load | plan | apply | verify).
# NEVER runs against production, Supabase, or Prisma Cloud.
# NEVER reloads staging during plan, apply, or verify. NEVER uses DROP SCHEMA CASCADE.

MODE="${1:-plan}"
INPUT_SQL="${2:-database/fixtures/historical/CASMS_Historical_Operations_2026_06_11_V4_1.sql}"
APPROVED_PLAN_HASH="${3:-}"
PREFERRED_V4_1_PG_SHA256="b75f22c951efaaf346146966a81e0ffb41ce1830596f0a0fa6c231d115b9adcc"

if [[ -z "${QA_DB_URL:-}" || -z "${QA_JDBC_URL:-}" || -z "${QA_DB_USER:-}" || -z "${QA_DB_PASSWORD:-}" ]]; then
  echo "ERROR: QA_DB_URL, QA_JDBC_URL, QA_DB_USER, and QA_DB_PASSWORD must be exported." >&2
  exit 1
fi

# Strict allowlist check: localhost/127.0.0.1 and casms_qa*/casms_uat*/casms_hist* ONLY
if [[ ! "${QA_JDBC_URL}" =~ ^jdbc:postgresql://(localhost|127\.0\.0\.1):([0-9]+)/(casms_qa|casms_uat|casms_hist)[a-zA-Z0-9_-]*(\?.*)?$ ]]; then
  echo "BLOCKED: QA_JDBC_URL does not satisfy isolated QA host/database allowlist: ${QA_JDBC_URL}" >&2
  exit 1
fi
JDBC_HOST="${BASH_REMATCH[1]}"
JDBC_PORT="${BASH_REMATCH[2]}"
JDBC_DB="${QA_JDBC_URL#jdbc:postgresql://${JDBC_HOST}:${JDBC_PORT}/}"
JDBC_DB="${JDBC_DB%%\?*}"

if [[ "${QA_DB_URL}" != *"${JDBC_HOST}:${JDBC_PORT}/${JDBC_DB}"* ]]; then
  echo "BLOCKED: QA_DB_URL and QA_JDBC_URL do not target the exact same isolated QA database (${JDBC_HOST}:${JDBC_PORT}/${JDBC_DB})." >&2
  exit 1
fi

case "${MODE}" in
  load)
    if [[ ! -f "${INPUT_SQL}" ]]; then
      echo "ERROR: Input SQL fixture not found: ${INPUT_SQL}" >&2
      exit 1
    fi
    ACTUAL_SHA256="$(sha256sum "${INPUT_SQL}" | awk '{print tolower($1)}')"
    if [[ "${ACTUAL_SHA256}" != "${PREFERRED_V4_1_PG_SHA256}" ]]; then
      echo "ERROR: Fixture SHA256 mismatch. Expected PostgreSQL-verified V4.1=${PREFERRED_V4_1_PG_SHA256}, Actual=${ACTUAL_SHA256}" >&2
      exit 1
    fi
    EXISTS="$(psql "${QA_DB_URL}" -X -tAc "SELECT EXISTS(SELECT 1 FROM information_schema.schemata WHERE schema_name='casms_history_input')")"
    if [[ "${EXISTS}" == "t" ]]; then
      echo "BLOCKED: Staging schema casms_history_input already exists. Refusing overwrite (never DROP SCHEMA CASCADE)." >&2
      exit 1
    fi
    echo "=== [LOAD] Loading PostgreSQL-verified V4.1 staging schema (SHA256=${ACTUAL_SHA256}) ==="
    PGOPTIONS="-c lock_timeout=5s -c statement_timeout=120s" \
      psql "${QA_DB_URL}" -X -v ON_ERROR_STOP=1 -v fixture=on -f "${INPUT_SQL}"
    ;;

  plan|apply|verify)
    echo "=== [${MODE^^}] Running canonical historical importer without reloading staging ==="
    java -jar target/casms-0.0.1-SNAPSHOT.jar \
      --server.port=0 \
      --spring.profiles.active=dev,historical-import \
      --casms.historical.import.enabled=true \
      --casms.historical.import.mode="${MODE}" \
      --casms.historical.import.input-path="${INPUT_SQL}" \
      --casms.historical.import.approved-plan-hash="${APPROVED_PLAN_HASH}" \
      --spring.datasource.url="${QA_JDBC_URL}" \
      --spring.datasource.username="${QA_DB_USER}" \
      --spring.datasource.password="${QA_DB_PASSWORD}"
    if [[ "${MODE}" == "verify" ]]; then
      echo "=== [VERIFY-SQL] Running read-only QA domain reconciliation SQL ==="
      psql "${QA_DB_URL}" -X -v ON_ERROR_STOP=1 -f database/scripts/verify-historical-operations.sql
    fi
    ;;

  *)
    echo "Usage: $0 <load|plan|apply|verify> [input_sql] [approved_plan_hash]" >&2
    exit 1
    ;;
esac
