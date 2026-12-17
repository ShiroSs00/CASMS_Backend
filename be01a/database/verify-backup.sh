#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# CASMS Clean Core (be01a) — Backup Verification Script (Linux/macOS)
# Verifies .dump, .sha256, .manifest.json consistency and pg_restore TOC readability.
# ==============================================================================

DUMP_FILE="${1:?Usage: verify-backup.sh <path/to/CASMS_CORE_YYYYMMDD_HHMMSS.dump>}"
BASE="${DUMP_FILE%.dump}"
SHA_FILE="${BASE}.sha256"
MANIFEST_FILE="${BASE}.manifest.json"

[ -f "$DUMP_FILE" ] || { echo "FAIL: Missing dump file: $DUMP_FILE" >&2; exit 1; }
[ -f "$SHA_FILE" ] || { echo "FAIL: Missing sha256 file: $SHA_FILE" >&2; exit 1; }
[ -f "$MANIFEST_FILE" ] || { echo "FAIL: Missing manifest file: $MANIFEST_FILE" >&2; exit 1; }

EXPECTED_SHA="$(awk '{print $1}' "$SHA_FILE")"
ACTUAL_SHA="$(sha256sum "$DUMP_FILE" | awk '{print $1}')"
if [ "$EXPECTED_SHA" != "$ACTUAL_SHA" ]; then
  echo "FAIL: SHA-256 mismatch (expected=${EXPECTED_SHA}, actual=${ACTUAL_SHA})" >&2
  exit 1
fi

grep -q "\"archiveSha256\": \"${ACTUAL_SHA}\"" "$MANIFEST_FILE" || {
  echo "FAIL: Manifest archiveSha256 does not match actual dump SHA-256" >&2
  exit 1
}

pg_restore --list "$DUMP_FILE" >/dev/null
echo "VERIFY_BACKUP_OK: ${DUMP_FILE} (sha256=${ACTUAL_SHA})"
