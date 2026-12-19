#!/bin/bash
set -euo pipefail

# ==============================================================================
# CASMS Clean Core — AWS CodeDeploy BeforeInstall Legacy Checkpoint Preserve
# Runs BEFORE CodeDeploy copies/overwrites files in /home/ubuntu/casms.
# - Safely REUSES an intact, untampered pre-existing Legacy checkpoint on retry
#   of an interrupted initial cutover (even if /home/ubuntu/casms/docker-compose.yml
#   was already overwritten in an earlier attempt).
# - Rejects tampered checkpoints (SHA-256 mismatch) or Clean Core contamination.
# ==============================================================================

export MSYS_NO_PATHCONV=1

APP_DIR="${CASMS_APP_DIR:-/home/ubuntu/casms}"
BACKEND_CONTAINER="${CASMS_BACKEND_CONTAINER:-casms-backend}"
HOST_PORT="${CASMS_HOST_PORT:-8080}"

resolve_checkpoint_dir() {
  if [ -n "${CASMS_CHECKPOINT_DIR:-}" ]; then
    printf '%s' "$CASMS_CHECKPOINT_DIR"
    return
  fi
  if mkdir -p /var/backups/casms/cutover-checkpoint >/dev/null 2>&1 && [ -w /var/backups/casms/cutover-checkpoint ]; then
    printf '%s' "/var/backups/casms/cutover-checkpoint"
  else
    printf '%s' "${HOME}/.casms-checkpoints"
  fi
}

CHECKPOINT_DIR="$(resolve_checkpoint_dir)"
LEGACY_CP_DIR="${CHECKPOINT_DIR}/legacy-cutover"

verify_existing_checkpoint() {
  local dir="$1"
  local expected_img="$2"
  [ -f "${dir}/metadata.env" ] || return 1
  [ -f "${dir}/legacy-docker-compose.yml" ] || return 1
  [ -f "${dir}/legacy.env" ] || return 1

  local cp_img cp_compose_sha cp_env_sha actual_compose_sha actual_env_sha
  cp_img="$(awk -F= '$1=="LEGACY_IMAGE_ID"{print $2; exit}' "${dir}/metadata.env" | tr -d '\r')"
  cp_compose_sha="$(awk -F= '$1=="LEGACY_COMPOSE_SHA256"{print $2; exit}' "${dir}/metadata.env" | tr -d '\r')"
  cp_env_sha="$(awk -F= '$1=="LEGACY_ENV_SHA256"{print $2; exit}' "${dir}/metadata.env" | tr -d '\r')"

  [ -n "$cp_img" ] && [ "$cp_img" = "$expected_img" ] || return 1
  [ -n "$cp_compose_sha" ] && [ -n "$cp_env_sha" ] || return 1

  actual_compose_sha="$(sha256sum "${dir}/legacy-docker-compose.yml" | awk '{print $1}')"
  actual_env_sha="$(sha256sum "${dir}/legacy.env" | awk '{print $1}')"
  [ "$actual_compose_sha" = "$cp_compose_sha" ] || return 2
  [ "$actual_env_sha" = "$cp_env_sha" ] || return 2

  if grep -Eq 'COREIAM_DATABASE_NAME|casms_be01a_' "${dir}/legacy-docker-compose.yml"; then return 2; fi
  if grep -Eq '^COREIAM_DATABASE_NAME=casms_be01a_' "${dir}/legacy.env"; then return 2; fi
  return 0
}

EXISTING_CID="$(docker ps -a --filter "name=^/${BACKEND_CONTAINER}$" --format '{{.ID}}' | head -n1 | tr -d '\r')"
if [ -z "$EXISTING_CID" ]; then
  echo "BeforeInstall: No existing '${BACKEND_CONTAINER}' container found; nothing to preserve."
  exit 0
fi

EXISTING_STATE="$(docker inspect -f '{{.State.Status}}' "$EXISTING_CID" | tr -d '\r')"
EXISTING_IMAGE_ID="$(docker inspect -f '{{.Image}}' "$EXISTING_CID" | tr -d '\r')"
EXISTING_IMAGE_REF="$(docker inspect -f '{{.Config.Image}}' "$EXISTING_CID" | tr -d '\r')"
EXISTING_PROJECT="$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}' "$EXISTING_CID" | tr -d '\r')"
EXISTING_SERVICE="$(docker inspect -f '{{index .Config.Labels "com.docker.compose.service"}}' "$EXISTING_CID" | tr -d '\r')"
EXISTING_CONFIG_FILES="$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project.config_files"}}' "$EXISTING_CID" | tr -d '\r')"
EXISTING_WORKDIR="$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project.working_dir"}}' "$EXISTING_CID" | tr -d '\r')"

EXISTING_IS_CLEAN_CORE="false"
if [ "$EXISTING_STATE" = "running" ]; then
  if docker exec "$EXISTING_CID" grep -q '^module=be01a$' /app/BUILD_PROVENANCE.txt >/dev/null 2>&1; then
    EXISTING_IS_CLEAN_CORE="true"
  fi
elif [ -n "$EXISTING_IMAGE_ID" ]; then
  if docker run --rm --entrypoint cat "$EXISTING_IMAGE_ID" /app/BUILD_PROVENANCE.txt 2>/dev/null | grep -q '^module=be01a$'; then
    EXISTING_IS_CLEAN_CORE="true"
  fi
fi

if [ "$EXISTING_IS_CLEAN_CORE" = "true" ]; then
  echo "BeforeInstall: Existing '${BACKEND_CONTAINER}' is already Clean Core (be01a); skipping Legacy capture."
  exit 0
fi

# Reuse intact pre-existing Legacy checkpoint on retry of an interrupted cutove
if [ -d "$LEGACY_CP_DIR" ]; then
  set +e
  verify_existing_checkpoint "$LEGACY_CP_DIR" "$EXISTING_IMAGE_ID"
  VRC=$?
  set -e
  if [ "$VRC" -eq 0 ]; then
    echo "OK: BeforeInstall verified and reused existing intact Legacy checkpoint at ${LEGACY_CP_DIR} (image_id=${EXISTING_IMAGE_ID})"
    exit 0
  elif [ "$VRC" -eq 2 ]; then
    echo "ERROR: Pre-existing Legacy checkpoint at ${LEGACY_CP_DIR} failed SHA-256 / integrity verification (tampered or contaminated). Refusing to overwrite or proceed!" >&2
    exit 1
  fi
fi

echo "BeforeInstall: Detected Legacy '${BACKEND_CONTAINER}' (id=${EXISTING_CID}, image_id=${EXISTING_IMAGE_ID}). Preserving rollback checkpoint..."

LEGACY_SRC_COMPOSE="${CASMS_LEGACY_COMPOSE_FILE:-}"
if [ -z "$LEGACY_SRC_COMPOSE" ] && [ -n "$EXISTING_CONFIG_FILES" ]; then
  LEGACY_SRC_COMPOSE="$(printf '%s' "$EXISTING_CONFIG_FILES" | cut -d',' -f1)"
fi
if [ -z "$LEGACY_SRC_COMPOSE" ] && [ -f "${APP_DIR}/docker-compose.yml" ]; then
  LEGACY_SRC_COMPOSE="${APP_DIR}/docker-compose.yml"
fi

LEGACY_SRC_ENV="${CASMS_LEGACY_ENV_FILE:-}"
if [ -z "$LEGACY_SRC_ENV" ] && [ -n "$EXISTING_WORKDIR" ] && [ -f "${EXISTING_WORKDIR}/.env" ]; then
  LEGACY_SRC_ENV="${EXISTING_WORKDIR}/.env"
fi
if [ -z "$LEGACY_SRC_ENV" ] && [ -f "${APP_DIR}/.env" ]; then
  LEGACY_SRC_ENV="${APP_DIR}/.env"
fi

if [ -z "$LEGACY_SRC_COMPOSE" ] || [ ! -f "$LEGACY_SRC_COMPOSE" ]; then
  echo "ERROR: BeforeInstall cannot locate Legacy Compose file (checked labels & ${APP_DIR}/docker-compose.yml). Aborting before CodeDeploy overwrite!" >&2
  exit 1
fi
if grep -Eq 'COREIAM_DATABASE_NAME|casms_be01a_' "$LEGACY_SRC_COMPOSE"; then
  echo "ERROR: Compose file '${LEGACY_SRC_COMPOSE}' already contains Clean Core markers — refusing to record Clean Core Compose as Legacy checkpoint!" >&2
  exit 1
fi

if [ -z "$LEGACY_SRC_ENV" ] || [ ! -f "$LEGACY_SRC_ENV" ]; then
  echo "ERROR: BeforeInstall cannot locate Legacy .env file (checked workdir & ${APP_DIR}/.env). Aborting before CodeDeploy overwrite!" >&2
  exit 1
fi
if grep -Eq '^COREIAM_DATABASE_NAME=casms_be01a_' "$LEGACY_SRC_ENV"; then
  echo "ERROR: Env file '${LEGACY_SRC_ENV}' contains Clean Core COREIAM_DATABASE_NAME — refusing to record Clean Core env as Legacy checkpoint!" >&2
  exit 1
fi

mkdir -p "$LEGACY_CP_DIR"
chmod 700 "$CHECKPOINT_DIR" "$LEGACY_CP_DIR"

docker inspect "$EXISTING_CID" > "${LEGACY_CP_DIR}/container-inspect.json"
chmod 600 "${LEGACY_CP_DIR}/container-inspect.json"
docker tag "$EXISTING_IMAGE_ID" casms-backend:legacy-cutover-checkpoint

cp "$LEGACY_SRC_COMPOSE" "${LEGACY_CP_DIR}/legacy-docker-compose.yml"
chmod 600 "${LEGACY_CP_DIR}/legacy-docker-compose.yml"
LEGACY_COMPOSE_SHA="$(sha256sum "${LEGACY_CP_DIR}/legacy-docker-compose.yml" | awk '{print $1}')"

cp "$LEGACY_SRC_ENV" "${LEGACY_CP_DIR}/legacy.env"
chmod 600 "${LEGACY_CP_DIR}/legacy.env"
LEGACY_ENV_SHA="$(sha256sum "${LEGACY_CP_DIR}/legacy.env" | awk '{print $1}')"

cat > "${LEGACY_CP_DIR}/metadata.env" <<EOF
CHECKPOINT_STAGE=BeforeInstall
LEGACY_CONTAINER_NAME=${BACKEND_CONTAINER}
LEGACY_IMAGE_ID=${EXISTING_IMAGE_ID}
LEGACY_IMAGE_REF=${EXISTING_IMAGE_REF}
LEGACY_COMPOSE_PROJECT=${EXISTING_PROJECT}
LEGACY_COMPOSE_SERVICE=${EXISTING_SERVICE}
LEGACY_HOST_PORT=${HOST_PORT}
LEGACY_COMPOSE_SHA256=${LEGACY_COMPOSE_SHA}
LEGACY_ENV_SHA256=${LEGACY_ENV_SHA}
LEGACY_CAPTURED_AT=$(date -u +%Y-%m-%dT%H:%M:%SZ)
EOF
chmod 600 "${LEGACY_CP_DIR}/metadata.env"

echo "OK: BeforeInstall preserved Legacy rollback checkpoint at ${LEGACY_CP_DIR} (image_id=${EXISTING_IMAGE_ID}, compose_sha=${LEGACY_COMPOSE_SHA:0:12})"
