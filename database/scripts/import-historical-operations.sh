#!/usr/bin/env bash
set -euo pipefail

# Safe QA-only wrapper for CASMS Historical Operations V4 (plan -> apply -> verify).
# NEVER run against production, Supabase, or Prisma Cloud.

INPUT_SQL="${1:-database/fixtures/historical/CASMS_Historical_Operations_2026_06_11_V4_1.sql}"
MODE="${2:-plan}"
APPROVED_PLAN_HASH="${3:-}"
V4_SHA256="c710f7ca7a16a578eaf09ca2341895d6236c6714d9694b7f535fcae4a5b39554"
V4_1_SHA256="ac3ccc79ffe1f2fd77e79d2e63c127aa02eaff2a6edbf6b7cd6fba56042df5c1"
V4_1_PG_SHA256="b75f22c951efaaf346146966a81e0ffb41ce1830596f0a0fa6c231d115b9adcc"

if [[ -z "${QA_DB_URL:-}" || -z "${QA_JDBC_URL:-}" || -z "${QA_DB_USER:-}" || -z "${QA_DB_PASSWORD:-}" ]]; then
  echo "ERROR: QA_DB_URL, QA_JDBC_URL, QA_DB_USER, and QA_DB_PASSWORD must be explicitly exported for QA PostgreSQL." >&2
  exit 1
fi

if [[ "${QA_DB_URL,,}" == *"db.prisma.io"* || "${QA_DB_URL,,}" == *"supabase"* || "${QA_DB_URL,,}" == *"prod"* ]]; then
  echo "BLOCKED: Production database URL detected. Refusing to run historical fixture." >&2
  exit 1
fi

if [[ ! -f "${INPUT_SQL}" ]]; then
  echo "ERROR: Input SQL fixture not found: ${INPUT_SQL}" >&2
  exit 1
fi

ACTUAL_SHA256="$(sha256sum "${INPUT_SQL}" | awk '{print tolower($1)}')"
if [[ "${ACTUAL_SHA256}" != "${V4_1_PG_SHA256}" && "${ACTUAL_SHA256}" != "${V4_1_SHA256}" && "${ACTUAL_SHA256}" != "${V4_SHA256}" ]]; then
  echo "ERROR: SHA256 mismatch for ${INPUT_SQL}. Actual=${ACTUAL_SHA256}" >&2
  exit 1
fi

echo "=== 1. Loading V4/V4.1 staging schema into isolated QA database (SHA256=${ACTUAL_SHA256}) ==="
PGOPTIONS="-c lock_timeout=5s -c statement_timeout=120s" psql "${QA_DB_URL}" -X -v ON_ERROR_STOP=1 -v fixture=on -f "${INPUT_SQL}"

echo "=== 2. Running canonical historical importer (mode=${MODE}) ==="
java -jar target/casms-0.0.1-SNAPSHOT.jar \
  --spring.profiles.active=historical-import \
  --casms.historical.import.enabled=true \
  --casms.historical.import.mode="${MODE}" \
  --casms.historical.import.approved-plan-hash="${APPROVED_PLAN_HASH}" \
  --spring.datasource.url="${QA_JDBC_URL}" \
  --spring.datasource.username="${QA_DB_USER}" \
  --spring.datasource.password="${QA_DB_PASSWORD}"

if [[ "${MODE}" == "verify" ]]; then
  echo "=== 3. Running read-only QA domain verification SQL ==="
  psql "${QA_DB_URL}" -X -v ON_ERROR_STOP=1 -f database/scripts/verify-historical-operations.sql
fi
