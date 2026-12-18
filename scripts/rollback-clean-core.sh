#!/bin/bash
set -euo pipefail

# ==============================================================================
# CASMS Clean Core — Separated Rollback Script (LEG-R1 R4)
# Strictly separates:
#   --mode=initial-cutover : Restores preserved Legacy image, Compose config &
#                            Legacy env/DB checkpoint. NEVER boots Legacy image
#                            with Clean Core .env.
#   --mode=app-update      : Restores previous Clean Core immutable Image ID
#                            with Clean Core Compose & .env without touching DB.
#   --mode=db-recovery     : Guarded database recovery — NEVER overwrites a live
#                            database with new transactions unless explicitly
#                            confirmed with safety backup first.
# ==============================================================================

export MSYS_NO_PATHCONV=1

APP_DIR="${CASMS_APP_DIR:-/home/ubuntu/casms}"
cd "$APP_DIR"

COMPOSE_FILE="${CASMS_COMPOSE_FILE:-docker-compose.yml}"
ENV_FILE="${CASMS_ENV_FILE:-.env}"
BACKEND_CONTAINER="${CASMS_BACKEND_CONTAINER:-casms-backend}"
EXPECTED_COMPOSE_SERVICE="${CASMS_COMPOSE_SERVICE:-casms-backend}"
if [ -n "${CASMS_CHECKPOINT_DIR:-}" ]; then
  CHECKPOINT_DIR="$CASMS_CHECKPOINT_DIR"
elif [ -d /var/backups/casms/cutover-checkpoint ]; then
  CHECKPOINT_DIR="/var/backups/casms/cutover-checkpoint"
else
  CHECKPOINT_DIR="${HOME}/.casms-checkpoints"
fi
ROLLBACK_MODE=""
BACKUP_FILE=""
MANIFEST_FILE=""

while [ $# -gt 0 ]; do
  case "$1" in
    --mode=*) ROLLBACK_MODE="${1#*=}"; shift ;;
    --mode)   ROLLBACK_MODE="${2:?--mode required}"; shift 2 ;;
    --backup-file=*) BACKUP_FILE="${1#*=}"; shift ;;
    --backup-file)   BACKUP_FILE="${2:?--backup-file required}"; shift 2 ;;
    --manifest=*) MANIFEST_FILE="${1#*=}"; shift ;;
    --manifest)   MANIFEST_FILE="${2:?--manifest required}"; shift 2 ;;
    *) echo "ERROR: Unknown argument: $1" >&2; exit 1 ;;
  esac
done

case "$ROLLBACK_MODE" in
  initial-cutover)
    LEGACY_CP_DIR="${CHECKPOINT_DIR}/legacy-cutover"
    if [ ! -f "${LEGACY_CP_DIR}/metadata.env" ]; then
      echo "ERROR: Missing Legacy cutover checkpoint at ${LEGACY_CP_DIR}/metadata.env" >&2
      exit 1
    fi
    # shellcheck disable=SC1090
    source "${LEGACY_CP_DIR}/metadata.env"

    if [ ! -f "${LEGACY_CP_DIR}/legacy.env" ]; then
      echo "ERROR: Missing preserved Legacy environment file (${LEGACY_CP_DIR}/legacy.env). Refusing to start Legacy image with Clean Core .env!" >&2
      exit 1
    fi
    if [ ! -f "${LEGACY_CP_DIR}/legacy-docker-compose.yml" ]; then
      echo "ERROR: Missing preserved Legacy Compose file (${LEGACY_CP_DIR}/legacy-docker-compose.yml)." >&2
      exit 1
    fi
    if ! docker image inspect "${LEGACY_IMAGE_ID}" >/dev/null 2>&1; then
      echo "ERROR: Preserved Legacy image ID '${LEGACY_IMAGE_ID}' is not present in local Docker daemon." >&2
      exit 1
    fi

    echo "=== Rolling back initial cutover to preserved Legacy checkpoint (${LEGACY_IMAGE_ID}) ==="
    docker stop "$BACKEND_CONTAINER" >/dev/null 2>&1 || true
    docker rm "$BACKEND_CONTAINER" >/dev/null 2>&1 || true

    # Restore exact preserved image tag & boot using preserved Legacy compose + Legacy env
    if [ -n "${LEGACY_IMAGE_REF:-}" ]; then
      docker tag "${LEGACY_IMAGE_ID}" "${LEGACY_IMAGE_REF}"
    fi
    docker compose \
      -p "${LEGACY_COMPOSE_PROJECT:-casms-legacy}" \
      -f "${LEGACY_CP_DIR}/legacy-docker-compose.yml" \
      --env-file "${LEGACY_CP_DIR}/legacy.env" \
      up -d --no-build --force-recreate "${LEGACY_COMPOSE_SERVICE:-casms-backend}"

    RESTORED_IMG="$(docker inspect -f '{{.Image}}' "${LEGACY_CONTAINER_NAME:-$BACKEND_CONTAINER}" | tr -d '\r')"
    if [ "$RESTORED_IMG" != "$LEGACY_IMAGE_ID" ]; then
      echo "ERROR: Restored container image (${RESTORED_IMG}) != preserved Legacy image (${LEGACY_IMAGE_ID})." >&2
      exit 1
    fi
    rm -f "${CHECKPOINT_DIR}/clean-core-active.marker"
    echo "OK: Initial cutover rolled back to Legacy image ${LEGACY_IMAGE_ID} with Legacy env/Compose."
    ;;

  app-update)
    if [ ! -f "${CHECKPOINT_DIR}/last-clean-core-image-id.txt" ]; then
      echo "ERROR: Missing ${CHECKPOINT_DIR}/last-clean-core-image-id.txt — no previous Clean Core image ID recorded." >&2
      exit 1
    fi
    PREV_IMAGE_ID="$(tr -d '\r\n' < "${CHECKPOINT_DIR}/last-clean-core-image-id.txt")"
    if ! docker image inspect "$PREV_IMAGE_ID" >/dev/null 2>&1; then
      echo "ERROR: Previous Clean Core image ID '${PREV_IMAGE_ID}' not found in Docker daemon." >&2
      exit 1
    fi
    if ! docker run --rm --entrypoint cat "$PREV_IMAGE_ID" /app/BUILD_PROVENANCE.txt 2>/dev/null | grep -q '^module=be01a$'; then
      echo "ERROR: Previous image '${PREV_IMAGE_ID}' is not a valid Clean Core image." >&2
      exit 1
    fi

    while IFS= read -r line || [ -n "$line" ]; do
      line="${line%$'\r'}"
      case "$line" in ""|\#*) continue ;; esac
      if [[ "$line" =~ ^([A-Za-z_][A-Za-z0-9_]*)=(.*)$ ]]; then
        k="${BASH_REMATCH[1]}"; v="${BASH_REMATCH[2]}"
        if [[ "$v" == \"*\" && "$v" == *\" && ${#v} -ge 2 ]]; then v="${v:1:${#v}-2}"; fi
        if [[ "$v" == \'*\' && "$v" == *\' && ${#v} -ge 2 ]]; then v="${v:1:${#v}-2}"; fi
        export "${k}=${v}"
      fi
    done < "$ENV_FILE"
    HOST_PORT="${CASMS_HOST_PORT:-8080}"
    APP_VERSION="${APP_VERSION:-latest}"

    echo "=== Rolling back Clean Core application to immutable image ${PREV_IMAGE_ID} (DB untouched) ==="
    docker tag "$PREV_IMAGE_ID" "casms-backend:${APP_VERSION}"
    docker compose -f "$COMPOSE_FILE" --env-file "$ENV_FILE" up -d --no-deps --no-build --force-recreate "$EXPECTED_COMPOSE_SERVICE"

    for _ in $(seq 1 30); do
      if docker logs "$BACKEND_CONTAINER" 2>&1 | grep -q 'Started CoreIamApplication' && \
         curl -fsS "http://127.0.0.1:${HOST_PORT}/api/public/cruises" >/dev/null 2>&1; then
        echo "OK: Clean Core rolled back to ${PREV_IMAGE_ID} and healthy."
        exit 0
      fi
      sleep 2
    done
    echo "ERROR: Rolled-back Clean Core container failed readiness check." >&2
    exit 1
    ;;

  db-recovery)
    echo "=== Guarded Database Backup/Restore Recovery ==="
    if [ "${CASMS_DB_RECOVERY_CONFIRMED:-NO}" != "YES" ] || [ "${CASMS_DB_ALLOW_DATA_LOSS:-NO}" != "YES" ]; then
      echo "ERROR: Refusing to overwrite a live Clean Core database automatically." >&2
      echo "Database recovery requires explicit operator approval:" >&2
      echo "  1. Take a fresh pg_dump backup of current live DB first." >&2
      echo "  2. Provision a NEW empty casms_be01a_* database (never overwrite live transactions in place)." >&2
      echo "  3. Run restore-clean-core-db.sh into the new DB with CASMS_DB_RESTORE_CONFIRMED=YES and CASMS_DB_RESTORE_TARGET_DB=<new_db>." >&2
      echo "  4. If overriding intentionally, pass CASMS_DB_RECOVERY_CONFIRMED=YES CASMS_DB_ALLOW_DATA_LOSS=YES --backup-file <file> --manifest <file>." >&2
      exit 1
    fi
    if [ -z "$BACKUP_FILE" ] || [ ! -f "$BACKUP_FILE" ]; then
      echo "ERROR: Valid --backup-file is required for db-recovery." >&2
      exit 1
    fi
    echo "Invoking hardened restore-clean-core-db.sh with explicit confirmation..."
    CASMS_DB_RESTORE_CONFIRMED=YES \
      CASMS_DB_RESTORE_TARGET_DB="${COREIAM_DATABASE_NAME:?COREIAM_DATABASE_NAME required}" \
      bash "${APP_DIR}/scripts/restore-clean-core-db.sh" ${MANIFEST_FILE:+--manifest "$MANIFEST_FILE"} "$BACKUP_FILE"
    ;;

  *)
    echo "Usage: scripts/rollback-clean-core.sh --mode=<initial-cutover|app-update|db-recovery>" >&2
    exit 1
    ;;
esac
