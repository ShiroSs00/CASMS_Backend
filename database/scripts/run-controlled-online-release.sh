#!/usr/bin/env bash
# FINAL-05: Local Controlled Online Demo Release Orchestrator
# Stage-by-stage manual execution: preflight | backup-and-verify | load | load-workforce | plan | apply | verify
# NEVER runs APPLY automatically. Requires explicit release commit, TLS, DEMO target identity,
# verified backup+restore bundle, and target-specific approved planHash.
set -euo pipefail
umask 077

STAGE="${1:-}"
if [[ -z "${STAGE}" ]]; then
  echo "Usage: $0 <preflight|backup-and-verify|load|load-workforce|plan|apply|verify>" >&2
  exit 2
fi

: "${HISTORICAL_DEPLOY_JDBC_URL:?HISTORICAL_DEPLOY_JDBC_URL is required (sslmode=require)}"
: "${HISTORICAL_DEPLOY_DB_USER:?HISTORICAL_DEPLOY_DB_USER is required}"
: "${HISTORICAL_DEPLOY_DB_PASSWORD:?HISTORICAL_DEPLOY_DB_PASSWORD is required}"
: "${HISTORICAL_DEPLOY_PG_URL:?HISTORICAL_DEPLOY_PG_URL is required (sslmode=require)}"
: "${HISTORICAL_ALLOWED_DB_HOST:?HISTORICAL_ALLOWED_DB_HOST is required}"
: "${HISTORICAL_ALLOWED_DB_NAME:?HISTORICAL_ALLOWED_DB_NAME is required}"
: "${HISTORICAL_EXPECTED_TARGET_ID:?HISTORICAL_EXPECTED_TARGET_ID is required}"
: "${HISTORICAL_ENVIRONMENT_CLASSIFICATION:?HISTORICAL_ENVIRONMENT_CLASSIFICATION is required (DEMO)}"
: "${HISTORICAL_ISOLATED_DEMO_MARKER:?HISTORICAL_ISOLATED_DEMO_MARKER is required}"
: "${HISTORICAL_SIMULATION_MODE_ENABLED:=true}"
: "${HISTORICAL_SIMULATION_APPROVAL_REF:?HISTORICAL_SIMULATION_APPROVAL_REF is required}"
: "${HISTORICAL_EXPECTED_COMMIT_SHA:?HISTORICAL_EXPECTED_COMMIT_SHA (explicit approved release commit SHA) is required}"
: "${HISTORICAL_EXPECTED_STAGING_DIGEST:=8d4dbcb6116931cd1e98b42495143e7baa814f410e146fc39b061106087f1334}"
: "${HISTORICAL_EXPECTED_WORKFORCE_DIGEST:=3dcbee7a3cce345330cfaf3a50e410174b26977632148548a64f6791743b3c87}"
: "${JAR_PATH:=target/casms-0.0.1-SNAPSHOT.jar}"

# HOTFIX-04: Verify checkout HEAD matches approved release commit SHA, clean tracked tree, and JAR provenance
if command -v git >/dev/null 2>&1 && git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
  CURRENT_HEAD="$(git rev-parse HEAD)"
  if [[ "${CURRENT_HEAD}" != "${HISTORICAL_EXPECTED_COMMIT_SHA}" ]]; then
    echo "BLOCKED: Working checkout HEAD '${CURRENT_HEAD}' != approved HISTORICAL_EXPECTED_COMMIT_SHA '${HISTORICAL_EXPECTED_COMMIT_SHA}'." >&2
    exit 1
  fi
  if ! git diff --quiet || ! git diff --cached --quiet; then
    echo "BLOCKED: Tracked working tree has uncommitted modifications. Use a clean approved release checkout." >&2
    exit 1
  fi
fi

if [[ "${STAGE}" == "load" || "${STAGE}" == "load-workforce" || "${STAGE}" == "apply" ]]; then
  if [[ "${HISTORICAL_MAINTENANCE_WINDOW_CONFIRMED:-false}" != "true" ]]; then
    echo "BLOCKED: Mutating stage '${STAGE}' requires explicit HISTORICAL_MAINTENANCE_WINDOW_CONFIRMED=true (application write-freeze active)." >&2
    exit 1
  fi
fi

if [[ "${HISTORICAL_ENVIRONMENT_CLASSIFICATION}" != "DEMO" && "${HISTORICAL_ENVIRONMENT_CLASSIFICATION}" != "QA" ]]; then
  echo "BLOCKED: Local online release orchestrator only permits DEMO or QA isolated targets (got '${HISTORICAL_ENVIRONMENT_CLASSIFICATION}')." >&2
  exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

case "${STAGE}" in
  backup-and-verify)
    : "${RECOVERY_PG_URL:?RECOVERY_PG_URL (separate isolated RECOVERY PostgreSQL URL) is required}"
    : "${RECOVERY_TARGET_ID:?RECOVERY_TARGET_ID is required}"
    : "${RECOVERY_ALLOWED_DB_NAME:?RECOVERY_ALLOWED_DB_NAME is required}"
    : "${BACKUP_OUTPUT_DIR:=target/online-release-backups}"
    SOURCE_PG_URL="${HISTORICAL_DEPLOY_PG_URL}" \
      BACKUP_OUTPUT_DIR="${BACKUP_OUTPUT_DIR}" \
      bash "${SCRIPT_DIR}/backup-deployed-operations.sh"
    LATEST_MANIFEST="$(ls -1t "${BACKUP_OUTPUT_DIR}"/*.manifest.json | head -n 1)"
    BACKUP_MANIFEST_PATH="${LATEST_MANIFEST}" \
      bash "${SCRIPT_DIR}/verify-deployed-backup-restore.sh"
    echo "[RELEASE] Verified backup bundle ready: ${LATEST_MANIFEST%.manifest.json}.verified-bundle.json"
    ;;
  preflight|load|load-workforce|plan|apply|verify)
    if [[ "${STAGE}" == "apply" ]]; then
      : "${HISTORICAL_BACKUP_REFERENCE:?HISTORICAL_BACKUP_REFERENCE (*.verified-bundle.json) is required for APPLY}"
      : "${HISTORICAL_APPROVED_PLAN_HASH:?HISTORICAL_APPROVED_PLAN_HASH (from target PLAN) is required for APPLY}"
      : "${HISTORICAL_CONFIRMATION:?HISTORICAL_CONFIRMATION='APPLY-CASMS-HISTORICAL-V4_1' is required for APPLY}"
    fi
    export HISTORICAL_EXPECTED_COMMIT_SHA HISTORICAL_SIMULATION_MODE_ENABLED HISTORICAL_EXPECTED_STAGING_DIGEST HISTORICAL_EXPECTED_WORKFORCE_DIGEST
    bash "${SCRIPT_DIR}/import-deployed-operations.sh" "${STAGE}"
    ;;
  *)
    echo "ERROR: Unsupported stage '${STAGE}'." >&2
    exit 2
    ;;
esac
