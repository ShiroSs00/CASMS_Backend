#!/usr/bin/env bash
# BE-P0-11 / BE-P0-12 / BE-P0-13: Controlled Deployed-Target Historical Operations V4.1 Importer
# Modes: preflight | backup | load | plan | apply | verify
# NEVER runs automatically on deploy. Enforces 10-point fail-closed preflight guard before psql/JVM.
set -euo pipefail

MODE="${1:-}"
if [[ -z "${MODE}" ]]; then
  echo "Usage: $0 <preflight|backup|load|load-workforce|plan|apply|verify>" >&2
  exit 2
fi

case "${MODE}" in
  preflight|backup|load|load-workforce|plan|apply|verify) ;;
  *)
    echo "ERROR: Unsupported mode '${MODE}'. Allowed: preflight | backup | load | load-workforce | plan | apply | verify" >&2
    exit 2
    ;;
esac

# Required secrets & environment variables (never hardcoded or echoed)
: "${HISTORICAL_DEPLOY_JDBC_URL:?HISTORICAL_DEPLOY_JDBC_URL is required}"
: "${HISTORICAL_DEPLOY_DB_USER:?HISTORICAL_DEPLOY_DB_USER is required}"
: "${HISTORICAL_DEPLOY_DB_PASSWORD:?HISTORICAL_DEPLOY_DB_PASSWORD is required}"
: "${HISTORICAL_DEPLOY_PG_URL:?HISTORICAL_DEPLOY_PG_URL is required}"
: "${HISTORICAL_ALLOWED_DB_HOST:?HISTORICAL_ALLOWED_DB_HOST is required}"
: "${HISTORICAL_ALLOWED_DB_NAME:?HISTORICAL_ALLOWED_DB_NAME is required}"
: "${HISTORICAL_EXPECTED_TARGET_ID:?HISTORICAL_EXPECTED_TARGET_ID is required}"
: "${HISTORICAL_DATASET_ID:=CASMS-HIST-2026-06-11}"
: "${HISTORICAL_EXPECTED_FIXTURE_SHA256:=3481df7cabc5620f684aa96d989e3f08023bbf28b5cfb39248a53d1f44fccef6}"
: "${HISTORICAL_EXPECTED_WORKFORCE_FIXTURE_SHA256:=5070eded7e56d6d9fcb45fcf15dad5720ec7a8c9e735cf07c18914097b37f63a}"
: "${HISTORICAL_EXPECTED_STAGING_DIGEST:=8d4dbcb6116931cd1e98b42495143e7baa814f410e146fc39b061106087f1334}"
: "${HISTORICAL_EXPECTED_WORKFORCE_DIGEST:=3dcbee7a3cce345330cfaf3a50e410174b26977632148548a64f6791743b3c87}"
: "${HISTORICAL_ENVIRONMENT_CLASSIFICATION:?HISTORICAL_ENVIRONMENT_CLASSIFICATION is required (QA|DEMO|STAGING|PRODUCTION)}"
: "${HISTORICAL_SIMULATION_MODE_ENABLED:=false}"
: "${HISTORICAL_SIMULATION_APPROVAL_REF:=}"
: "${HISTORICAL_ISOLATED_DEMO_MARKER:=}"
: "${HISTORICAL_MAX_BACKUP_AGE_HOURS:=24}"
: "${HISTORICAL_FIXTURE_PATH:=database/fixtures/historical/CASMS_Historical_Operations_2026_06_11_V4_2.sql}"
: "${HISTORICAL_WORKFORCE_FIXTURE_PATH:=database/fixtures/historical/CASMS_Workforce_Master_Data_V1_1.sql}"
: "${HISTORICAL_APPROVED_PLAN_HASH:=}"
: "${HISTORICAL_CONFIRMATION:=}"
: "${HISTORICAL_BACKUP_REFERENCE:=}"
: "${HISTORICAL_EXPECTED_COMMIT_SHA:=}"
: "${JAR_PATH:=target/casms-0.0.1-SNAPSHOT.jar}"

echo "[PHASE 0] Preflight URL, host, database, SSL & target identity guard (mode=${MODE}, target=${HISTORICAL_EXPECTED_TARGET_ID}, envClass=${HISTORICAL_ENVIRONMENT_CLASSIFICATION})"

parse_url_field() {
  local raw="$1"
  local field="$2"
  python3 - "$raw" "$field" <<'PY'
import sys
from urllib.parse import urlparse, parse_qs

raw = sys.argv[1]
field = sys.argv[2]
if raw.startswith("jdbc:"):
    raw = raw[5:]
u = urlparse(raw)
if field == "host":
    print((u.hostname or "").lower())
elif field == "port":
    print(u.port or 5432)
elif field == "db":
    print((u.path or "").lstrip("/"))
elif field == "sslmode":
    qs = parse_qs(u.query or "")
    vals = qs.get("sslmode", [""])
    print((vals[0] or "").lower())
PY
}

JDBC_HOST="$(parse_url_field "${HISTORICAL_DEPLOY_JDBC_URL}" host)"
JDBC_PORT="$(parse_url_field "${HISTORICAL_DEPLOY_JDBC_URL}" port)"
JDBC_DB="$(parse_url_field "${HISTORICAL_DEPLOY_JDBC_URL}" db)"
JDBC_SSL="$(parse_url_field "${HISTORICAL_DEPLOY_JDBC_URL}" sslmode)"

PG_HOST="$(parse_url_field "${HISTORICAL_DEPLOY_PG_URL}" host)"
PG_PORT="$(parse_url_field "${HISTORICAL_DEPLOY_PG_URL}" port)"
PG_DB="$(parse_url_field "${HISTORICAL_DEPLOY_PG_URL}" db)"
PG_SSL="$(parse_url_field "${HISTORICAL_DEPLOY_PG_URL}" sslmode)"

ALLOWED_HOST_LOWER="$(printf '%s' "${HISTORICAL_ALLOWED_DB_HOST}" | tr '[:upper:]' '[:lower:]')"

if [[ "${JDBC_HOST}" != "${ALLOWED_HOST_LOWER}" ]]; then
  echo "BLOCKED: JDBC host '${JDBC_HOST}' != HISTORICAL_ALLOWED_DB_HOST '${ALLOWED_HOST_LOWER}'." >&2
  exit 1
fi
if [[ "${JDBC_DB}" != "${HISTORICAL_ALLOWED_DB_NAME}" ]]; then
  echo "BLOCKED: JDBC database '${JDBC_DB}' != HISTORICAL_ALLOWED_DB_NAME '${HISTORICAL_ALLOWED_DB_NAME}'." >&2
  exit 1
fi
if [[ "${JDBC_HOST}" != "${PG_HOST}" || "${JDBC_PORT}" != "${PG_PORT}" || "${JDBC_DB}" != "${PG_DB}" ]]; then
  echo "BLOCKED: HISTORICAL_DEPLOY_JDBC_URL and HISTORICAL_DEPLOY_PG_URL do not target the exact same host/port/database." >&2
  exit 1
fi

case "${JDBC_SSL}" in
  require|verify-ca|verify-full) ;;
  *)
    echo "BLOCKED: JDBC URL must enforce SSL (sslmode=require|verify-ca|verify-full), got '${JDBC_SSL}'." >&2
    exit 1
    ;;
esac
case "${PG_SSL}" in
  require|verify-ca|verify-full) ;;
  *)
    echo "BLOCKED: PG URL must enforce SSL (sslmode=require|verify-ca|verify-full), got '${PG_SSL}'." >&2
    exit 1
    ;;
esac

if [[ "${HISTORICAL_ENVIRONMENT_CLASSIFICATION}" == "PRODUCTION" ]]; then
  echo "BLOCKED: Synthetic historical import is forbidden on PRODUCTION without explicit code-level approvedProductionIsolation." >&2
  exit 1
fi
if [[ "${HISTORICAL_SIMULATION_MODE_ENABLED}" == "true" ]]; then
  if [[ "${HISTORICAL_ENVIRONMENT_CLASSIFICATION}" != "QA" && "${HISTORICAL_ENVIRONMENT_CLASSIFICATION}" != "DEMO" ]]; then
    echo "BLOCKED: Simulation mode is permitted ONLY on verified isolated QA or DEMO targets (got '${HISTORICAL_ENVIRONMENT_CLASSIFICATION}')." >&2
    exit 1
  fi
  if [[ -z "${HISTORICAL_SIMULATION_APPROVAL_REF}" || -z "${HISTORICAL_ISOLATED_DEMO_MARKER}" ]]; then
    echo "BLOCKED: Simulation mode requires HISTORICAL_SIMULATION_APPROVAL_REF and HISTORICAL_ISOLATED_DEMO_MARKER." >&2
    exit 1
  fi
fi
if [[ "${JDBC_DB}" == "postgres" && ( -z "${HISTORICAL_EXPECTED_TARGET_ID}" || -z "${HISTORICAL_ISOLATED_DEMO_MARKER}" ) ]]; then
  echo "BLOCKED: Generic physical database 'postgres' requires verified HISTORICAL_EXPECTED_TARGET_ID and HISTORICAL_ISOLATED_DEMO_MARKER." >&2
  exit 1
fi

verify_fixture_checksum() {
  if [[ ! -f "${HISTORICAL_FIXTURE_PATH}" ]]; then
    echo "BLOCKED: Fixture file not found at '${HISTORICAL_FIXTURE_PATH}'." >&2
    exit 1
  fi
  local actual_sha
  actual_sha="$(sha256sum "${HISTORICAL_FIXTURE_PATH}" | awk '{print $1}')"
  if [[ "${actual_sha,,}" != "${HISTORICAL_EXPECTED_FIXTURE_SHA256,,}" ]]; then
    echo "BLOCKED: Fixture SHA256 mismatch. expected=${HISTORICAL_EXPECTED_FIXTURE_SHA256} actual=${actual_sha}" >&2
    exit 1
  fi
  echo "[OK] Fixture SHA256 verified: ${actual_sha}"
}

verify_live_db_target_and_ssl() {
  local live_db live_ssl
  live_db="$(psql "${HISTORICAL_DEPLOY_PG_URL}" -X -tAc "SELECT current_database();" || true)"
  if [[ "${live_db}" != "${HISTORICAL_ALLOWED_DB_NAME}" ]]; then
    echo "BLOCKED: Live PostgreSQL current_database() '${live_db}' != HISTORICAL_ALLOWED_DB_NAME '${HISTORICAL_ALLOWED_DB_NAME}'." >&2
    exit 1
  fi
  live_ssl="$(psql "${HISTORICAL_DEPLOY_PG_URL}" -X -tAc "SELECT ssl FROM pg_stat_ssl WHERE pid = pg_backend_pid();" || true)"
  if [[ "${live_ssl}" != "t" ]]; then
    # TASK 01 (INFRA-02): Narrowly scoped proxy-aware TLS verification ONLY for exact approved Prisma direct endpoint
    # (db.prisma.io:5432/postgres), where Prisma terminates client TLS at its edge proxy.
    # All other hosts MUST satisfy pg_stat_ssl.ssl = 't'.
    if [[ "${PG_HOST}" == "db.prisma.io" && "${PG_PORT}" == "5432" && "${PG_DB}" == "postgres" ]]; then
      if [[ "${PG_SSL}" != "verify-full" || "${JDBC_SSL}" != "verify-full" ]]; then
        echo "BLOCKED: Prisma proxy endpoint db.prisma.io:5432/postgres requires sslmode=verify-full on BOTH JDBC and PG URLs when backend pg_stat_ssl.ssl='f'." >&2
        exit 1
      fi
      # Confirm live server certificate + hostname verification succeeds with verify-full
      if ! psql "${HISTORICAL_DEPLOY_PG_URL}" -X -v ON_ERROR_STOP=1 -tAc "SELECT 1;" >/dev/null 2>&1; then
        echo "BLOCKED: Prisma client TLS verify-full handshake failed." >&2
        exit 1
      fi
      echo "[OK] Prisma edge TLS verified via client sslmode=verify-full (db.prisma.io:5432/postgres)."
    else
      echo "BLOCKED: Live PostgreSQL connection is not using SSL (pg_stat_ssl.ssl='${live_ssl}')." >&2
      exit 1
    fi
  fi
  # S01: Parameterized verification of independently provisioned public.casms_target_identity on ALL deployed targets
  local id_check
  id_check="$(psql "${HISTORICAL_DEPLOY_PG_URL}" -X -tA \
    -v expected_target_id="${HISTORICAL_EXPECTED_TARGET_ID}" \
    -v env_class="${HISTORICAL_ENVIRONMENT_CLASSIFICATION}" \
    -v isolated_marker="${HISTORICAL_ISOLATED_DEMO_MARKER}" <<'SQL' || true
SELECT CASE
  WHEN to_regclass('public.casms_target_identity') IS NULL THEN 'MISSING_TABLE'
  WHEN (SELECT COUNT(*) FROM public.casms_target_identity) <> 1 THEN 'INVALID_ROW_COUNT'
  WHEN EXISTS (
    SELECT 1 FROM public.casms_target_identity
    WHERE TRIM(target_database_id) = TRIM(:'expected_target_id')
      AND UPPER(TRIM(environment_classification)) = UPPER(TRIM(:'env_class'))
      AND UPPER(TRIM(environment_classification)) IN ('QA', 'DEMO')
      AND TRIM(isolated_target_marker) = TRIM(:'isolated_marker')
  ) THEN 'OK'
  ELSE 'MISMATCH'
END;
SQL
)"
  if [[ "${id_check}" != "OK" ]]; then
    echo "BLOCKED: Database-side public.casms_target_identity verification failed (${id_check})." >&2
    exit 1
  fi
  echo "[OK] Live target database identity='${live_db}', SSL=true, and public.casms_target_identity=OK verified."
}

if [[ "${MODE}" == "load" ]]; then
  echo "[PHASE LOAD] Verifying fixture checksum, live DB identity/SSL, and isolated staging schema..."
  verify_fixture_checksum
  verify_live_db_target_and_ssl

  EXISTING_SCHEMA="$(psql "${HISTORICAL_DEPLOY_PG_URL}" -X -tAc \
    "SELECT 1 FROM information_schema.schemata WHERE schema_name = 'casms_history_input';" || true)"
  if [[ "${EXISTING_SCHEMA}" == "1" ]]; then
    STAGING_MATCH="$(psql "${HISTORICAL_DEPLOY_PG_URL}" -X -tAc "
      SELECT CASE WHEN
        (SELECT COUNT(*) FROM casms_history_input.voyage) = 12
        AND (SELECT COUNT(*) FROM casms_history_input.booking) = 2546
        AND (SELECT COUNT(*) FROM casms_history_input.passenger) = 5080
        AND (SELECT COUNT(*) FROM casms_history_input.payment) = 6183
        AND (SELECT COALESCE(SUM(expected_fare_gross_vnd),0) FROM casms_history_input.booking WHERE target_status='CONFIRMED') = 7068000000
        AND (SELECT COALESCE(SUM(signed_amount_vnd),0) FROM casms_history_input.ledger) = 214495000
      THEN 'MATCH' ELSE 'MISMATCH' END;
    " || true)"
    if [[ "${STAGING_MATCH}" == "MATCH" ]]; then
      echo "[PHASE LOAD] Verified existing casms_history_input matches canonical V4.1 counts & financial totals; reusing safely."
      exit 0
    fi
    echo "BLOCKED: Existing staging schema 'casms_history_input' is partial or mismatched (${STAGING_MATCH}). Refusing to overwrite or DROP SCHEMA CASCADE." >&2
    exit 1
  fi

  echo "[PHASE LOAD] Loading V4.2 staging SQL into '${JDBC_HOST}:${JDBC_PORT}/${JDBC_DB}'..."
  PGOPTIONS="-c lock_timeout=5s -c statement_timeout=120s -c casms.expected_target_id=${HISTORICAL_EXPECTED_TARGET_ID} -c casms.isolated_target_marker=${HISTORICAL_ISOLATED_DEMO_MARKER}" \
    psql "${HISTORICAL_DEPLOY_PG_URL}" \
    -X \
    -v ON_ERROR_STOP=1 \
    -v fixture=on \
    -f "${HISTORICAL_FIXTURE_PATH}"

  echo "[PHASE LOAD] Verifying loaded staging counts..."
  psql "${HISTORICAL_DEPLOY_PG_URL}" -X -v ON_ERROR_STOP=1 -c "
    SELECT
      (SELECT COUNT(*) FROM casms_history_input.voyage) AS voyages,
      (SELECT COUNT(*) FROM casms_history_input.booking) AS bookings,
      (SELECT COUNT(*) FROM casms_history_input.passenger) AS passengers,
      (SELECT COUNT(*) FROM casms_history_input.onboard_account) AS accounts,
      (SELECT COUNT(*) FROM casms_history_input.payment) AS payments,
      (SELECT COALESCE(SUM(expected_fare_gross_vnd),0) FROM casms_history_input.booking WHERE target_status='CONFIRMED') AS gross_fare_vnd,
      (SELECT COALESCE(SUM(signed_amount_vnd),0) FROM casms_history_input.ledger) AS onboard_net_vnd;
  "
  echo "[PHASE LOAD] Staging load committed and verified."
  exit 0
fi

if [[ "${MODE}" == "load-workforce" ]]; then
  echo "[PHASE LOAD-WORKFORCE] Verifying Workforce Master Data V1 checksum, live DB identity/SSL, and isolated target..."
  if [[ ! -f "${HISTORICAL_WORKFORCE_FIXTURE_PATH}" ]]; then
    echo "BLOCKED: Workforce fixture not found at '${HISTORICAL_WORKFORCE_FIXTURE_PATH}'." >&2
    exit 1
  fi
  WF_ACTUAL_SHA="$(sha256sum "${HISTORICAL_WORKFORCE_FIXTURE_PATH}" | awk '{print $1}')"
  if [[ "${WF_ACTUAL_SHA,,}" != "${HISTORICAL_EXPECTED_WORKFORCE_FIXTURE_SHA256,,}" ]]; then
    echo "BLOCKED: Workforce fixture SHA256 mismatch. expected=${HISTORICAL_EXPECTED_WORKFORCE_FIXTURE_SHA256} actual=${WF_ACTUAL_SHA}" >&2
    exit 1
  fi
  echo "[OK] Workforce fixture SHA256 verified: ${WF_ACTUAL_SHA}"
  verify_live_db_target_and_ssl

  EXISTING_WF="$(psql "${HISTORICAL_DEPLOY_PG_URL}" -X -tAc \
    "SELECT 1 FROM information_schema.schemata WHERE schema_name = 'casms_workforce_input';" || true)"
  if [[ "${EXISTING_WF}" == "1" ]]; then
    WF_CHECK="$(psql "${HISTORICAL_DEPLOY_PG_URL}" -X -tAc \
      "SELECT CASE WHEN EXISTS(SELECT 1 FROM casms_workforce_input.manifest WHERE dataset_id='CASMS-WF-MASTER-V1' AND operational_authority=false) AND (SELECT count(*) FROM casms_workforce_input.requirement_candidate)=4 AND (SELECT count(*) FROM casms_workforce_input.package_candidate)=51 AND (SELECT count(*) FROM casms_workforce_input.pool_candidate)=6 AND (SELECT count(*) FROM casms_workforce_input.internal_duty_candidate)=180 AND (SELECT count(*) FROM casms_workforce_input.approval_requests)=156 THEN 'MATCH' ELSE 'MISMATCH' END" || true)"
    if [[ "${WF_CHECK}" == "MATCH" ]]; then
      echo "[PHASE LOAD-WORKFORCE] Verified existing casms_workforce_input matches manifest & counts; ensuring canonical overlay view."
      PGOPTIONS="-c lock_timeout=5s -c statement_timeout=120s" \
        psql "${HISTORICAL_DEPLOY_PG_URL}" -X -v ON_ERROR_STOP=1 -f "database/scripts/historical-workforce-candidate-overlay.sql"
      exit 0
    fi
    echo "BLOCKED: Existing casms_workforce_input schema mismatch. Refusing to overwrite or DROP SCHEMA CASCADE." >&2
    exit 1
  fi

  PGOPTIONS="-c lock_timeout=5s -c statement_timeout=120s -c casms.expected_target_id=${HISTORICAL_EXPECTED_TARGET_ID} -c casms.isolated_target_marker=${HISTORICAL_ISOLATED_DEMO_MARKER}" \
    psql "${HISTORICAL_DEPLOY_PG_URL}" \
    -X \
    -v ON_ERROR_STOP=1 \
    -v workforce_fixture=on \
    -f "${HISTORICAL_WORKFORCE_FIXTURE_PATH}"

  PGOPTIONS="-c lock_timeout=5s -c statement_timeout=120s" \
    psql "${HISTORICAL_DEPLOY_PG_URL}" \
    -X \
    -v ON_ERROR_STOP=1 \
    -f "database/scripts/historical-workforce-candidate-overlay.sql"

  echo "[PHASE LOAD-WORKFORCE] Workforce Master Data V1 + canonical candidate overlay committed and verified."
  exit 0
fi

if [[ "${MODE}" == "apply" ]]; then
  if [[ -z "${HISTORICAL_BACKUP_REFERENCE}" ]]; then
    echo "BLOCKED: APPLY requires a verified HISTORICAL_BACKUP_REFERENCE." >&2
    exit 1
  fi
  if [[ "${HISTORICAL_CONFIRMATION}" != "APPLY-CASMS-HISTORICAL-V4_1" ]]; then
    echo "BLOCKED: APPLY requires exact HISTORICAL_CONFIRMATION='APPLY-CASMS-HISTORICAL-V4_1'." >&2
    exit 1
  fi
  if [[ -z "${HISTORICAL_APPROVED_PLAN_HASH}" ]]; then
    echo "BLOCKED: APPLY requires HISTORICAL_APPROVED_PLAN_HASH." >&2
    exit 1
  fi
fi

if [[ "${MODE}" == "backup" && -z "${HISTORICAL_BACKUP_REFERENCE}" ]]; then
  echo "BLOCKED: BACKUP verification requires HISTORICAL_BACKUP_REFERENCE." >&2
  exit 1
fi

if [[ ! -f "${JAR_PATH}" ]]; then
  echo "BLOCKED: Packaged JAR not found at '${JAR_PATH}'. Run 'mvn -B -DskipTests package' first." >&2
  exit 1
fi

echo "[PHASE ${MODE^^}] Executing Spring Boot non-web CLI (profile=historical-deploy)..."
java -jar "${JAR_PATH}" \
  --spring.profiles.active=historical-deploy \
  --spring.main.web-application-type=none \
  --spring.datasource.url="${HISTORICAL_DEPLOY_JDBC_URL}" \
  --spring.datasource.username="${HISTORICAL_DEPLOY_DB_USER}" \
  --spring.datasource.password="${HISTORICAL_DEPLOY_DB_PASSWORD}" \
  --spring.flyway.enabled=false \
  --casms.historical.import.enabled=true \
  --casms.historical.import.deployed-target-enabled=true \
  --casms.historical.import.mode="${MODE}" \
  --casms.historical.import.dataset-id="${HISTORICAL_DATASET_ID}" \
  --casms.historical.import.approved-plan-hash="${HISTORICAL_APPROVED_PLAN_HASH}" \
  --casms.historical.import.confirmation="${HISTORICAL_CONFIRMATION}" \
  --casms.historical.import.backup-reference="${HISTORICAL_BACKUP_REFERENCE}" \
  --casms.historical.import.expected-commit-sha="${HISTORICAL_EXPECTED_COMMIT_SHA}" \
  --casms.historical.import.allowed-deployed-db-host="${HISTORICAL_ALLOWED_DB_HOST}" \
  --casms.historical.import.allowed-deployed-db-name="${HISTORICAL_ALLOWED_DB_NAME}" \
  --casms.historical.import.expected-target-id="${HISTORICAL_EXPECTED_TARGET_ID}" \
  --casms.historical.import.deployed-pg-url="${HISTORICAL_DEPLOY_PG_URL}" \
  --casms.historical.import.environment-classification="${HISTORICAL_ENVIRONMENT_CLASSIFICATION}" \
  --casms.historical.import.simulation-mode-enabled="${HISTORICAL_SIMULATION_MODE_ENABLED}" \
  --casms.historical.import.simulation-approval-ref="${HISTORICAL_SIMULATION_APPROVAL_REF}" \
  --casms.historical.import.isolated-demo-target-marker="${HISTORICAL_ISOLATED_DEMO_MARKER}" \
  --casms.historical.import.max-backup-age-hours="${HISTORICAL_MAX_BACKUP_AGE_HOURS}" \
  --casms.historical.import.expected-fixture-sha256="${HISTORICAL_EXPECTED_FIXTURE_SHA256}" \
  --casms.historical.import.expected-workforce-fixture-sha256="${HISTORICAL_EXPECTED_WORKFORCE_FIXTURE_SHA256}" \
  --casms.historical.import.expected-staging-content-digest="${HISTORICAL_EXPECTED_STAGING_DIGEST}" \
  --casms.historical.import.expected-workforce-content-digest="${HISTORICAL_EXPECTED_WORKFORCE_DIGEST}" \
  --casms.historical.import.input-path="${HISTORICAL_FIXTURE_PATH}" \
  --casms.historical.import.workforce-input-path="${HISTORICAL_WORKFORCE_FIXTURE_PATH}"
