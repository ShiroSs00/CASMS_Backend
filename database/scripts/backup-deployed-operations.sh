#!/usr/bin/env bash
# RELEASE-09C: Controlled PostgreSQL Custom-Format Backup with Streaming SHA-256 & Immutable Manifest
# Never prints credentials or full connection URLs.
set -euo pipefail
umask 077

: "${SOURCE_PG_URL:?SOURCE_PG_URL is required}"
: "${HISTORICAL_EXPECTED_TARGET_ID:?HISTORICAL_EXPECTED_TARGET_ID is required}"
: "${HISTORICAL_ALLOWED_DB_NAME:?HISTORICAL_ALLOWED_DB_NAME is required}"
: "${HISTORICAL_DATASET_ID:=CASMS-HIST-2026-06-11}"
: "${BACKUP_OUTPUT_DIR:=target/historical-backups}"
: "${AUTHORIZED_APPROVED_BY:=RELEASE-OPS}"

mkdir -p "${BACKUP_OUTPUT_DIR}"
TS="$(date -u +%Y%m%dT%H%M%SZ)"
CREATED_AT="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
BACKUP_FILE="${BACKUP_OUTPUT_DIR}/casms_${HISTORICAL_EXPECTED_TARGET_ID}_${TS}.dump"
MANIFEST_FILE="${BACKUP_OUTPUT_DIR}/casms_${HISTORICAL_EXPECTED_TARGET_ID}_${TS}.manifest.json"

echo "[BACKUP 1/4] Verifying live source database identity (target=${HISTORICAL_EXPECTED_TARGET_ID})..."
LIVE_DB="$(psql "${SOURCE_PG_URL}" -X -tAc "SELECT current_database();")"
if [[ "${LIVE_DB}" != "${HISTORICAL_ALLOWED_DB_NAME}" ]]; then
  echo "BLOCKED: Live database '${LIVE_DB}' != HISTORICAL_ALLOWED_DB_NAME '${HISTORICAL_ALLOWED_DB_NAME}'." >&2
  exit 1
fi

LINEAGE="$(psql "${SOURCE_PG_URL}" -X -tAc "
  SELECT CASE
    WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='214' AND success=true) THEN 'LEGACY_V214'
    WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='213' AND success=true) THEN 'LEGACY_V213'
    WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='64' AND success=true) THEN 'NATIVE_V64'
    ELSE 'UNKNOWN'
  END;
")"

BASELINE_FINGERPRINT="$(psql "${SOURCE_PG_URL}" -X -tAc "
  SELECT encode(digest(
    'ships=' || (SELECT count(*) FROM \"Ship\") ||
    '|cabins=' || (SELECT count(*) FROM \"Cabin\") ||
    '|cruises=' || (SELECT count(*) FROM \"Cruise\") ||
    '|bookings=' || (SELECT count(*) FROM \"Booking\") ||
    '|payments=' || (SELECT count(*) FROM \"Payment\") ||
    '|suppliers=' || (SELECT count(*) FROM \"Supplier\") ||
    '|grossFare=' || COALESCE((SELECT SUM(agreed_fare_amount)::text FROM \"Booking\" WHERE booking_status='Confirmed'), '0'),
    'sha256'), 'hex');
" 2>/dev/null || psql "${SOURCE_PG_URL}" -X -tAc "
  SELECT md5(
    'ships=' || (SELECT count(*) FROM \"Ship\") ||
    '|cabins=' || (SELECT count(*) FROM \"Cabin\") ||
    '|cruises=' || (SELECT count(*) FROM \"Cruise\") ||
    '|bookings=' || (SELECT count(*) FROM \"Booking\") ||
    '|payments=' || (SELECT count(*) FROM \"Payment\") ||
    '|suppliers=' || (SELECT count(*) FROM \"Supplier\") ||
    '|grossFare=' || COALESCE((SELECT SUM(agreed_fare_amount)::text FROM \"Booking\" WHERE booking_status='Confirmed'), '0'));
")"

echo "[BACKUP 2/4] Creating custom-format PostgreSQL dump (lineage=${LINEAGE})..."
pg_dump "${SOURCE_PG_URL}" \
  --format=custom \
  --no-owner \
  --no-privileges \
  --file="${BACKUP_FILE}"

echo "[BACKUP 3/4] Computing streaming SHA-256 and artifact size..."
ARTIFACT_SHA="$(sha256sum "${BACKUP_FILE}" | awk '{print $1}')"
ARTIFACT_SIZE="$(wc -c < "${BACKUP_FILE}" | tr -d ' ')"

if [[ "${ARTIFACT_SIZE}" -le 0 ]]; then
  echo "BLOCKED: Backup artifact is empty." >&2
  exit 1
fi

echo "[BACKUP 4/4] Writing immutable backup manifest to ${MANIFEST_FILE}..."
cat > "${MANIFEST_FILE}" <<JSON
{
  "targetDatabaseId": "${HISTORICAL_EXPECTED_TARGET_ID}",
  "targetDatabaseName": "${LIVE_DB}",
  "datasetId": "${HISTORICAL_DATASET_ID}",
  "createdAt": "${CREATED_AT}",
  "integritySha256": "${ARTIFACT_SHA}",
  "artifactSizeBytes": ${ARTIFACT_SIZE},
  "backupArtifactPath": "${BACKUP_FILE}",
  "verifiedLineage": "${LINEAGE}",
  "baselineDataFingerprint": "${BASELINE_FINGERPRINT}",
  "authorizedApprovedBy": "${AUTHORIZED_APPROVED_BY}"
}
JSON

chmod 600 "${BACKUP_FILE}" "${MANIFEST_FILE}"
echo "[BACKUP OK] artifact=${BACKUP_FILE} sizeBytes=${ARTIFACT_SIZE} sha256=${ARTIFACT_SHA} lineage=${LINEAGE} manifest=${MANIFEST_FILE}"
