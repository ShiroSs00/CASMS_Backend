#!/usr/bin/env bash
# RELEASE-09C: Real Backup Restore Verification into an Isolated Recovery Database
# NEVER restores into the source database. Produces authenticated restore evidence bound to artifact SHA-256.
set -euo pipefail
umask 077

: "${BACKUP_MANIFEST_PATH:?BACKUP_MANIFEST_PATH is required}"
: "${RECOVERY_PG_URL:?RECOVERY_PG_URL is required}"
: "${RECOVERY_TARGET_ID:?RECOVERY_TARGET_ID is required}"
: "${RECOVERY_ALLOWED_DB_NAME:?RECOVERY_ALLOWED_DB_NAME is required}"

if [[ ! -f "${BACKUP_MANIFEST_PATH}" ]]; then
  echo "BLOCKED: Backup manifest not found at '${BACKUP_MANIFEST_PATH}'." >&2
  exit 1
fi

read_json_field() {
  local file="$1"
  local key="$2"
  sed -n "s/^[[:space:]]*\"${key}\"[[:space:]]*:[[:space:]]*\"\([^\"]*\)\".*/\1/p" "${file}" | head -n 1
}

SRC_TARGET_ID="$(read_json_field "${BACKUP_MANIFEST_PATH}" targetDatabaseId)"
BACKUP_FILE="$(read_json_field "${BACKUP_MANIFEST_PATH}" backupArtifactPath)"
EXPECTED_SHA="$(read_json_field "${BACKUP_MANIFEST_PATH}" integritySha256)"
EXPECTED_LINEAGE="$(read_json_field "${BACKUP_MANIFEST_PATH}" verifiedLineage)"
EXPECTED_FINGERPRINT="$(read_json_field "${BACKUP_MANIFEST_PATH}" baselineDataFingerprint)"

if [[ -z "${SRC_TARGET_ID}" || "${SRC_TARGET_ID}" == "${RECOVERY_TARGET_ID}" ]]; then
  echo "BLOCKED: Recovery target '${RECOVERY_TARGET_ID}' MUST be separate from source target '${SRC_TARGET_ID}'." >&2
  exit 1
fi
if [[ ! -f "${BACKUP_FILE}" ]]; then
  echo "BLOCKED: Backup artifact not found at '${BACKUP_FILE}'." >&2
  exit 1
fi

echo "[RESTORE-VERIFY 1/4] Verifying backup artifact SHA-256 before restore..."
ACTUAL_SHA="$(sha256sum "${BACKUP_FILE}" | awk '{print $1}')"
if [[ "${ACTUAL_SHA,,}" != "${EXPECTED_SHA,,}" ]]; then
  echo "BLOCKED: Backup artifact SHA-256 mismatch. expected=${EXPECTED_SHA} actual=${ACTUAL_SHA}" >&2
  exit 1
fi

LIVE_RECOVERY_DB="$(psql "${RECOVERY_PG_URL}" -X -tAc "SELECT current_database();")"
if [[ "${LIVE_RECOVERY_DB}" != "${RECOVERY_ALLOWED_DB_NAME}" ]]; then
  echo "BLOCKED: Recovery database '${LIVE_RECOVERY_DB}' != RECOVERY_ALLOWED_DB_NAME '${RECOVERY_ALLOWED_DB_NAME}'." >&2
  exit 1
fi
# FINAL-01: Fail-closed recovery target verification (NO || true suppression).
# Recovery DB MUST have independently provisioned public.casms_target_identity with
# environment_classification = 'RECOVERY' and target_database_id = RECOVERY_TARGET_ID (!= SRC_TARGET_ID).
HAS_REC_META="$(psql "${RECOVERY_PG_URL}" -X -v ON_ERROR_STOP=1 -tAc "SELECT CASE WHEN to_regclass('public.casms_target_identity') IS NOT NULL THEN '1' ELSE '0' END;")"
if [[ "${HAS_REC_META}" != "1" ]]; then
  echo "BLOCKED: Recovery database missing mandatory public.casms_target_identity (must be independently prepared with environment_classification='RECOVERY')." >&2
  exit 1
fi
REC_META_CHECK="$(psql "${RECOVERY_PG_URL}" -X -v ON_ERROR_STOP=1 -tA \
  -v src_target_id="${SRC_TARGET_ID}" \
  -v rec_target_id="${RECOVERY_TARGET_ID}" <<'SQL'
SELECT CASE
  WHEN (SELECT COUNT(*) FROM public.casms_target_identity) <> 1 THEN 'INVALID_ROW_COUNT'
  WHEN EXISTS (
    SELECT 1 FROM public.casms_target_identity
    WHERE UPPER(TRIM(environment_classification)) = 'RECOVERY'
      AND TRIM(target_database_id) = TRIM(:'rec_target_id')
      AND TRIM(target_database_id) <> TRIM(:'src_target_id')
  ) THEN 'OK_RECOVERY'
  ELSE 'FORBIDDEN_RECOVERY_TARGET'
END;
SQL
)"
if [[ "${REC_META_CHECK}" != "OK_RECOVERY" ]]; then
  echo "BLOCKED: Recovery target identity check failed (${REC_META_CHECK}); recovery target must be an isolated RECOVERY DB distinct from source '${SRC_TARGET_ID}'." >&2
  exit 1
fi

echo "[RESTORE-VERIFY 2/4] Transactionally restoring into isolated recovery target '${RECOVERY_TARGET_ID}' (db=${LIVE_RECOVERY_DB})..."
# Preserve recovery identity so restored source metadata never overwrites recovery classification
psql "${RECOVERY_PG_URL}" -X -v ON_ERROR_STOP=1 -c "DROP TABLE IF EXISTS public.casms_target_identity;" >/dev/null
pg_restore \
  --dbname="${RECOVERY_PG_URL}" \
  --single-transaction \
  --exit-on-error \
  --no-owner \
  --no-privileges \
  "${BACKUP_FILE}"
psql "${RECOVERY_PG_URL}" -X -v ON_ERROR_STOP=1 -v rec_target_id="${RECOVERY_TARGET_ID}" <<'SQL' >/dev/null
CREATE TABLE IF NOT EXISTS public.casms_target_identity (
  target_database_id text PRIMARY KEY,
  environment_classification text NOT NULL,
  isolated_target_marker text NOT NULL
);
TRUNCATE public.casms_target_identity;
INSERT INTO public.casms_target_identity VALUES (:'rec_target_id', 'RECOVERY', 'ISOLATED-RECOVERY-TARGET');
SQL

echo "[RESTORE-VERIFY 3/4] Verifying restored schema lineage, critical counts, and financial fingerprint..."
RESTORED_LINEAGE="$(psql "${RECOVERY_PG_URL}" -X -tAc "
  SELECT CASE
    WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='214' AND success=true) THEN 'LEGACY_V214'
    WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='213' AND success=true) THEN 'LEGACY_V213'
    WHEN EXISTS(SELECT 1 FROM flyway_schema_history WHERE version='64' AND success=true) THEN 'NATIVE_V64'
    ELSE 'UNKNOWN'
  END;
")"

RESTORED_FINGERPRINT="$(psql "${RECOVERY_PG_URL}" -X -tAc "
  SELECT encode(digest(
    'ships=' || (SELECT count(*) FROM \"Ship\") ||
    '|cabins=' || (SELECT count(*) FROM \"Cabin\") ||
    '|cruises=' || (SELECT count(*) FROM \"Cruise\") ||
    '|bookings=' || (SELECT count(*) FROM \"Booking\") ||
    '|payments=' || (SELECT count(*) FROM \"Payment\") ||
    '|suppliers=' || (SELECT count(*) FROM \"Supplier\") ||
    '|grossFare=' || COALESCE((SELECT SUM(agreed_fare_amount)::text FROM \"Booking\" WHERE booking_status='Confirmed'), '0'),
    'sha256'), 'hex');
" 2>/dev/null || psql "${RECOVERY_PG_URL}" -X -tAc "
  SELECT md5(
    'ships=' || (SELECT count(*) FROM \"Ship\") ||
    '|cabins=' || (SELECT count(*) FROM \"Cabin\") ||
    '|cruises=' || (SELECT count(*) FROM \"Cruise\") ||
    '|bookings=' || (SELECT count(*) FROM \"Booking\") ||
    '|payments=' || (SELECT count(*) FROM \"Payment\") ||
    '|suppliers=' || (SELECT count(*) FROM \"Supplier\") ||
    '|grossFare=' || COALESCE((SELECT SUM(agreed_fare_amount)::text FROM \"Booking\" WHERE booking_status='Confirmed'), '0'));
")"

if [[ "${RESTORED_LINEAGE}" != "${EXPECTED_LINEAGE}" ]]; then
  echo "BLOCKED: Restored lineage '${RESTORED_LINEAGE}' != expected '${EXPECTED_LINEAGE}'." >&2
  exit 1
fi
if [[ "${RESTORED_FINGERPRINT}" != "${EXPECTED_FINGERPRINT}" ]]; then
  echo "BLOCKED: Restored baseline fingerprint '${RESTORED_FINGERPRINT}' != expected '${EXPECTED_FINGERPRINT}'." >&2
  exit 1
fi

COMPLETED_AT="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
EVIDENCE_FILE="${BACKUP_MANIFEST_PATH%.manifest.json}.restore-evidence.json"

echo "[RESTORE-VERIFY 4/4] Writing authenticated restore evidence to ${EVIDENCE_FILE}..."
cat > "${EVIDENCE_FILE}" <<JSON
{
  "restoreStatus": "PASSED",
  "sourceTargetDatabaseId": "${SRC_TARGET_ID}",
  "restoreTargetDatabaseId": "${RECOVERY_TARGET_ID}",
  "restoreDatabaseName": "${LIVE_RECOVERY_DB}",
  "sourceBackupSha256": "${ACTUAL_SHA}",
  "verifiedLineage": "${RESTORED_LINEAGE}",
  "baselineDataFingerprint": "${RESTORED_FINGERPRINT}",
  "restoreCompletedAt": "${COMPLETED_AT}"
}
JSON

EVIDENCE_SHA="$(sha256sum "${EVIDENCE_FILE}" | awk '{print $1}')"
printf '%s  %s\n' "${EVIDENCE_SHA}" "$(basename "${EVIDENCE_FILE}")" > "${EVIDENCE_FILE}.sha256"
# S02: Keep original backup manifest 100% immutable; write separate combined verification bundle
BUNDLE_FILE="${BACKUP_MANIFEST_PATH%.manifest.json}.verified-bundle.json"
sed '$d' "${BACKUP_MANIFEST_PATH}" | sed '$ s/$/,/' > "${BUNDLE_FILE}"
cat >> "${BUNDLE_FILE}" <<JSON
  "restoreVerificationEvidenceRef": "${EVIDENCE_FILE}",
  "restoreEvidenceSha256": "${EVIDENCE_SHA}"
}
JSON
chmod 600 "${EVIDENCE_FILE}" "${EVIDENCE_FILE}.sha256" "${BUNDLE_FILE}"

echo "[RESTORE-VERIFY OK] status=PASSED lineage=${RESTORED_LINEAGE} fingerprint=${RESTORED_FINGERPRINT} evidence=${EVIDENCE_FILE} evidenceSha=${EVIDENCE_SHA} bundle=${BUNDLE_FILE}"
