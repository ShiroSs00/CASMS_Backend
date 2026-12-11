#!/usr/bin/env bash
set -euo pipefail

# BE-P0-07 / HR-01: Split-mode QA-only wrapper for CASMS Historical Operations V4.1 & Workforce V1
# Modes: preflight | load | load-workforce | plan | apply | verify
# NEVER runs against production, Supabase, or Prisma Cloud.
# NEVER reloads staging during plan, apply, or verify. NEVER uses DROP SCHEMA CASCADE.

MODE="${1:-plan}"
INPUT_SQL="${2:-database/fixtures/historical/CASMS_Historical_Operations_2026_06_11_V4_1.sql}"
APPROVED_PLAN_HASH="${3:-}"
WORKFORCE_SQL="${WORKFORCE_SQL:-database/fixtures/historical/CASMS_Workforce_Master_Data_V1.sql}"
PREFERRED_V4_1_PG_SHA256="b75f22c951efaaf346146966a81e0ffb41ce1830596f0a0fa6c231d115b9adcc"
EXPECTED_WORKFORCE_V1_SHA256="d0961e11cc300af499501faa132e6d0390ff1194f2dc3cde5f1143b28d8d3872"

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

  load-workforce)
    if [[ ! -f "${WORKFORCE_SQL}" ]]; then
      echo "ERROR: Workforce master data SQL fixture not found: ${WORKFORCE_SQL}" >&2
      exit 1
    fi
    WF_SHA256="$(sha256sum "${WORKFORCE_SQL}" | awk '{print tolower($1)}')"
    if [[ "${WF_SHA256}" != "${EXPECTED_WORKFORCE_V1_SHA256}" ]]; then
      echo "ERROR: Workforce fixture SHA256 mismatch. Expected=${EXPECTED_WORKFORCE_V1_SHA256}, Actual=${WF_SHA256}" >&2
      exit 1
    fi
    HIST_EXISTS="$(psql "${QA_DB_URL}" -X -tAc "SELECT EXISTS(SELECT 1 FROM information_schema.schemata WHERE schema_name='casms_history_input')")"
    if [[ "${HIST_EXISTS}" != "t" ]]; then
      echo "BLOCKED: casms_history_input must be loaded before load-workforce." >&2
      exit 1
    fi
    WF_EXISTS="$(psql "${QA_DB_URL}" -X -tAc "SELECT EXISTS(SELECT 1 FROM information_schema.schemata WHERE schema_name='casms_workforce_input')")"
    if [[ "${WF_EXISTS}" == "t" ]]; then
      WF_CHECK="$(psql "${QA_DB_URL}" -X -tAc "SELECT CASE WHEN EXISTS(SELECT 1 FROM casms_workforce_input.manifest WHERE dataset_id='CASMS-WF-MASTER-V1' AND operational_authority=false) AND (SELECT count(*) FROM casms_workforce_input.requirement_candidate)=4 AND (SELECT count(*) FROM casms_workforce_input.package_candidate)=51 AND (SELECT count(*) FROM casms_workforce_input.pool_candidate)=6 AND (SELECT count(*) FROM casms_workforce_input.internal_duty_candidate)=180 AND (SELECT count(*) FROM casms_workforce_input.approval_requests)=156 THEN 'MATCH' ELSE 'MISMATCH' END")"
      if [[ "${WF_CHECK}" == "MATCH" ]]; then
        echo "=== [LOAD-WORKFORCE] Reusing verified existing casms_workforce_input schema (SHA256=${WF_SHA256}) and ensuring canonical overlay view ==="
        PGOPTIONS="-c lock_timeout=5s -c statement_timeout=120s" \
          psql "${QA_DB_URL}" -X -v ON_ERROR_STOP=1 -f "database/scripts/historical-workforce-candidate-overlay.sql"
        exit 0
      fi
      echo "BLOCKED: Existing casms_workforce_input does not match expected manifest/counts. Refusing DROP SCHEMA CASCADE." >&2
      exit 1
    fi
    echo "=== [LOAD-WORKFORCE] Loading Workforce Master Data V1 fixture (SHA256=${WF_SHA256}) ==="
    PGOPTIONS="-c lock_timeout=5s -c statement_timeout=120s" \
      psql "${QA_DB_URL}" -X -v ON_ERROR_STOP=1 -v workforce_fixture=on -f "${WORKFORCE_SQL}"
    PGOPTIONS="-c lock_timeout=5s -c statement_timeout=120s" \
      psql "${QA_DB_URL}" -X -v ON_ERROR_STOP=1 -f "database/scripts/historical-workforce-candidate-overlay.sql"
    ;;

  preflight|plan|apply|verify)
    echo "=== [${MODE^^}] Running canonical historical importer (non-web CLI, without reloading staging) ==="
    java -jar target/casms-0.0.1-SNAPSHOT.jar \
      --spring.main.web-application-type=none \
      --spring.profiles.active=historical-import \
      --spring.flyway.enabled=false \
      --casms.historical.import.enabled=true \
      --casms.historical.import.mode="${MODE}" \
      --casms.historical.import.input-path="${INPUT_SQL}" \
      --casms.historical.import.workforce-input-path="${WORKFORCE_SQL}" \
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
    echo "Usage: $0 <preflight|load|load-workforce|plan|apply|verify> [input_sql] [approved_plan_hash]" >&2
    exit 1
    ;;
esac
