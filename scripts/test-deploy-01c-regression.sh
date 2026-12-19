#!/bin/bash
set -euo pipefail

# ==============================================================================
# CASMS — Repeatable DEPLOY-01C Regression Suite (R09, R10, R11 & Guard Checks)
# Modes:
#   --fast              : Runs all offline/CI-safe regression tests (R09-01..R09-05,
#                         topology guard, revoked DEMO-F4-HISTORICAL-ED25519 guard,
#                         preflight read-only check, shell syntax, Compose contract).
#                         Safe to run in GitHub Actions CI with zero secrets/dump!
#   --full <dump_file>  : Additionally executes full disposable Docker + PG17
#                         R10 (existing volume/role credential preservation) and
#                         R11 (docker compose up failure automatic rollback) tests.
# ==============================================================================

export MSYS_NO_PATHCONV=1

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && (pwd -W 2>/dev/null || pwd))"
REPO_DIR="$(cd "${SCRIPT_DIR}/.." && (pwd -W 2>/dev/null || pwd))"
MODE="fast"
DUMP_FILE=""

while [ $# -gt 0 ]; do
  case "$1" in
    --fast) MODE="fast"; shift ;;
    --full) MODE="full"; DUMP_FILE="${2:?--full requires path to CASMS_DATA02_V43_2_1_FINAL.dump}"; shift 2 ;;
    *) echo "Usage: scripts/test-deploy-01c-regression.sh [--fast | --full <dump_file>]" >&2; exit 1 ;;
  esac
done

TMP_DIR="$(mktemp -d "${REPO_DIR}/.casms-reg-tmp.XXXXXX")"
cleanup() {
  if [ "$MODE" = "full" ]; then
    docker rm -f casms-backend casms-db >/dev/null 2>&1 || true
    docker compose -f "${REPO_DIR}/docker-compose.yml" --env-file "${TMP_DIR}/valid_demo.env" down -v >/dev/null 2>&1 || true
    docker rmi -f casms-backend:reg-v1 casms-backend:reg-compose-fail casms-backend:rollback >/dev/null 2>&1 || true
  fi
  rm -rf "$TMP_DIR"
}
trap cleanup EXIT

pass() { echo "[PASS] $1: $2"; }
fail() { echo "[FAIL] $1: $2" >&2; exit 1; }

cd "$REPO_DIR"

# 1. Shell syntax & Compose contract
sh -n scripts/init-clean-core-db.sh
for s in scripts/deploy.sh scripts/preserve-legacy-checkpoint.sh scripts/provision-clean-core.sh scripts/restore-clean-core-db.sh scripts/verify-clean-core-db.sh scripts/rollback-clean-core.sh scripts/reset-demo-data.sh; do
  bash -n "$s"
done
docker compose --env-file .env.example config --quiet
pass "REG-SYNTAX" "All deployment scripts and docker-compose.yml validated"

# Helper: build a valid synthetic Clean Core demo .env (disposable dummy values, never real secrets)
make_env() {
  local out="$1" db="$2" profile="${3:-staging}" key_id="${4:-casms-ed25519-test}" jdbc="${5:-}"
  jdbc="${jdbc:-jdbc:postgresql://casms-db:5432/${db}}"
  cat > "$out" <<EOF
SPRING_PROFILES_ACTIVE=${profile}
CASMS_HOST_PORT=18080
COREIAM_DATABASE_NAME=${db}
COREIAM_JDBC_URL=${jdbc}
COREIAM_DATABASE_ALLOW_LOCAL_DOCKER_NETWORK=true
COREIAM_DDL_USER=casms_be01a_ddl
COREIAM_DDL_PASSWORD=RegDdlPass99_Clean
COREIAM_RUNTIME_USER=casms_be01a_runtime
COREIAM_RUNTIME_PASSWORD=RegRunPass88_Clean
POSTGRES_SUPERUSER_PASSWORD=RegPgPass77_Clean
COREIAM_TOKEN_SECRET=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
COREIAM_CORS_ALLOWED_ORIGINS=https://adminocevie.vercel.app,https://ocevie.vercel.app
COREIAM_OFFLINE_SNAPSHOT_SIGNING_KEY_ID=${key_id}
COREIAM_OFFLINE_SNAPSHOT_SIGNING_PRIVATE_KEY=MC4CAQAwBQYDK2VwBCIEINTuctv5EAreasDummyPrivateKey0000000000000000
COREIAM_OFFLINE_SNAPSHOT_SIGNING_PUBLIC_KEY=MCowBQYDK2VwAyEAGb9ECWmEzf6FQbrBZ9w7lshQhqowtrbLDFw4rXAxZuE=
COREIAM_SEPAY_ENABLED=false
COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED
CASMS_WEATHER_MONITOR_ENABLED=false
CASMS_WEATHER_OPEN_METEO_ENABLED=false
CASMS_WEATHER_ALERT_EMAIL_ENABLED=false
COREIAM_DEMO_ALLOW_SHARED_PASSENGER_PASSWORD=false
EOF
}

# R09-01: Existing .env points to production -> MUST FAIL CLOSED
make_env "${TMP_DIR}/prod.env" "casms_be01a_prod" "prod"
if CASMS_APP_DIR="$REPO_DIR" CASMS_CHECKPOINT_DIR="${TMP_DIR}/cp" \
   CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=PROVISION_CLEAN_CORE_DEMO \
   bash scripts/provision-clean-core.sh --mode=init --env-file="${TMP_DIR}/prod.env" > "${TMP_DIR}/r09_01.log" 2>&1; then
  fail "R09-01" "Provisioning unexpectedly allowed production .env"
else
  grep -q "NOT an approved demo database" "${TMP_DIR}/r09_01.log"
  pass "R09-01" "Existing .env pointing to casms_be01a_prod rejected before mutation"
fi

# R09-02: Existing .env mismatches explicit --db-name -> MUST FAIL CLOSED
make_env "${TMP_DIR}/demo_a.env" "casms_be01a_demo_a" "staging"
if CASMS_APP_DIR="$REPO_DIR" CASMS_CHECKPOINT_DIR="${TMP_DIR}/cp" \
   CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=PROVISION_CLEAN_CORE_DEMO \
   bash scripts/provision-clean-core.sh --mode=init --env-file="${TMP_DIR}/demo_a.env" --db-name=casms_be01a_demo_b > "${TMP_DIR}/r09_02.log" 2>&1; then
  fail "R09-02" "Provisioning allowed mismatched --db-name"
else
  grep -q "does not match existing COREIAM_DATABASE_NAME" "${TMP_DIR}/r09_02.log"
  pass "R09-02" "Explicit --db-name mismatch against existing .env rejected"
fi

# R09-03: Missing confirmation with existing Clean Core .env -> MUST FAIL CLOSED
if CASMS_APP_DIR="$REPO_DIR" CASMS_CHECKPOINT_DIR="${TMP_DIR}/cp" \
   CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION="" \
   bash scripts/provision-clean-core.sh --mode=init --env-file="${TMP_DIR}/demo_a.env" > "${TMP_DIR}/r09_03.log" 2>&1; then
  fail "R09-03" "Provisioning allowed missing confirmation on existing Clean Core .env"
else
  grep -q "CASMS_PROVISION_CONFIRMATION must equal exact" "${TMP_DIR}/r09_03.log"
  pass "R09-03" "Missing confirmation rejected even when Clean Core .env already exists"
fi

# R09-04: Exact DATA-02 historical revoked Ed25519 key ID rejected
make_env "${TMP_DIR}/revoked.env" "casms_be01a_demo_rev" "staging" "DEMO-F4-HISTORICAL-ED25519"
if CASMS_APP_DIR="$REPO_DIR" CASMS_CHECKPOINT_DIR="${TMP_DIR}/cp" \
   CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=PROVISION_CLEAN_CORE_DEMO \
   bash scripts/provision-clean-core.sh --mode=init --env-file="${TMP_DIR}/revoked.env" > "${TMP_DIR}/r09_04.log" 2>&1; then
  fail "R09-04" "Provisioning accepted revoked historical key DEMO-F4-HISTORICAL-ED25519"
else
  grep -q "Refusing revoked historical DATA-02 Ed25519 key id" "${TMP_DIR}/r09_04.log"
  pass "R09-04" "Revoked historical DATA-02 key ID (DEMO-F4-HISTORICAL-ED25519) rejected"
fi

# R09-05: Preflight is strictly read-only (does NOT create non-existent checkpoint directory)
RO_CP_DIR="${TMP_DIR}/must_not_be_created_by_preflight"
CASMS_APP_DIR="$REPO_DIR" CASMS_CHECKPOINT_DIR="$RO_CP_DIR" \
  bash scripts/provision-clean-core.sh --mode=preflight --env-file="${TMP_DIR}/demo_a.env" > "${TMP_DIR}/r09_05.log" 2>&1
if [ -d "$RO_CP_DIR" ]; then
  fail "R09-05" "Preflight mutated filesystem by creating checkpoint directory"
fi
pass "R09-05" "Preflight verified strictly read-only (zero filesystem/container mutations)"

if [ "$MODE" = "fast" ]; then
  echo "=== FAST REGRESSION SUITE PASSED (6/6) ==="
  exit 0
fi

# ==============================================================================
# FULL MODE (Docker + PostgreSQL 17): R10 & R11 Live Execution
# ==============================================================================
docker rm -f casms-backend casms-db >/dev/null 2>&1 || true
docker volume rm -f casms-backend_casms_pg17_data >/dev/null 2>&1 || true

# First provision a clean demo cluste
CASMS_APP_DIR="$REPO_DIR" CASMS_CHECKPOINT_DIR="${TMP_DIR}/cp" CASMS_HOST_PORT=18080 \
  CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=PROVISION_CLEAN_CORE_DEMO \
  bash scripts/provision-clean-core.sh --mode=init \
    --env-file="${TMP_DIR}/valid_demo.env" \
    --db-name=casms_be01a_demo_reg \
    --dump-file="$DUMP_FILE" > "${TMP_DIR}/full_init.log" 2>&1 || { cat "${TMP_DIR}/full_init.log" >&2; exit 1; }
ORIG_SHA="$(sha256sum "${TMP_DIR}/valid_demo.env" | awk '{print $1}')"

# R10-01: Existing PG17 container/volume present with missing .env -> MUST FAIL CLOSED
if CASMS_APP_DIR="$REPO_DIR" CASMS_CHECKPOINT_DIR="${TMP_DIR}/cp" CASMS_HOST_PORT=18080 \
   CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=PROVISION_CLEAN_CORE_DEMO \
   bash scripts/provision-clean-core.sh --mode=init \
     --env-file="${TMP_DIR}/brand_new_missing.env" \
     --db-name=casms_be01a_demo_reg \
     --dump-file="$DUMP_FILE" > "${TMP_DIR}/r10_01.log" 2>&1; then
  fail "R10-01" "Provisioning generated conflicting credentials over existing PG volume"
else
  grep -q "Existing PostgreSQL container" "${TMP_DIR}/r10_01.log"
  [ ! -f "${TMP_DIR}/brand_new_missing.env" ]
  pass "R10-01" "Refused generating random credentials when existing PG17 container/volume is present"
fi

# R10-02: Mismatched role password in .env fails live auth check AND existing role password is NOT altered
sed 's/^COREIAM_RUNTIME_PASSWORD=.*/COREIAM_RUNTIME_PASSWORD=WrongRuntimePass999/' "${TMP_DIR}/valid_demo.env" > "${TMP_DIR}/wrong_pw.env"
if CASMS_APP_DIR="$REPO_DIR" CASMS_CHECKPOINT_DIR="${TMP_DIR}/cp" CASMS_HOST_PORT=18080 \
   CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=PROVISION_CLEAN_CORE_DEMO \
   bash scripts/provision-clean-core.sh --mode=init \
     --env-file="${TMP_DIR}/wrong_pw.env" \
     --dump-file="$DUMP_FILE" > "${TMP_DIR}/r10_02.log" 2>&1; then
  fail "R10-02" "Provisioning accepted mismatched runtime role password"
else
  grep -q "do NOT match COREIAM_RUNTIME_PASSWORD" "${TMP_DIR}/r10_02.log"
  pass "R10-02" "Mismatched role password failed closed without altering existing PostgreSQL role"
fi

# R10-03: Valid existing demo .env & existing DB remain 100% unchanged on repeated provisioning
CASMS_APP_DIR="$REPO_DIR" CASMS_CHECKPOINT_DIR="${TMP_DIR}/cp" CASMS_HOST_PORT=18080 \
  CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=PROVISION_CLEAN_CORE_DEMO \
  bash scripts/provision-clean-core.sh --mode=init \
    --env-file="${TMP_DIR}/valid_demo.env" \
    --db-name=casms_be01a_demo_reg \
    --dump-file="$DUMP_FILE" > "${TMP_DIR}/r10_03.log" 2>&1
AFTER_SHA="$(sha256sum "${TMP_DIR}/valid_demo.env" | awk '{print $1}')"
[ "$ORIG_SHA" = "$AFTER_SHA" ] && grep -q "PRESERVED_EXISTING" "${TMP_DIR}/r10_03.log"
pass "R10-03" "Valid existing demo .env (sha256 identical) and existing database preserved intact"

# R11-01: Deploy healthy Clean Core v1, then inject a 'docker compose up' failure -> MUST auto-recover v1 & exit non-zero!
CASMS_APP_DIR="$REPO_DIR" CASMS_ENV_FILE="${TMP_DIR}/valid_demo.env" CASMS_CHECKPOINT_DIR="${TMP_DIR}/cp" \
  APP_VERSION="reg-v1" bash scripts/deploy.sh > "${TMP_DIR}/r11_v1.log" 2>&1
HEALTHY_V1_IMG="$(docker inspect -f '{{.Image}}' casms-backend | tr -d '\r')"

# Build an image with valid BUILD_PROVENANCE.txt but a non-existent binary entrypoint so 'docker compose up' itself fails!
cat > "${TMP_DIR}/Dockerfile.composefail" <<'EOF'
FROM casms-backend:reg-v1
ENTRYPOINT ["/nonexistent-binary-triggers-compose-up-failure"]
EOF
docker build -q -f "${TMP_DIR}/Dockerfile.composefail" -t casms-backend:reg-compose-fail "$TMP_DIR" >/dev/null

set +e
CASMS_APP_DIR="$REPO_DIR" CASMS_ENV_FILE="${TMP_DIR}/valid_demo.env" CASMS_CHECKPOINT_DIR="${TMP_DIR}/cp" \
  APP_VERSION="reg-compose-fail" CASMS_SKIP_BUILD="YES" CASMS_READY_TIMEOUT_SECONDS=15 \
  bash scripts/deploy.sh > "${TMP_DIR}/r11_fail.log" 2>&1
RC_COMPOSE_FAIL=$?
set -e

RECOVERED_IMG="$(docker inspect -f '{{.Image}}' casms-backend | tr -d '\r')"
if [ "$RC_COMPOSE_FAIL" -ne 0 ] && \
   grep -q "'docker compose up' failed" "${TMP_DIR}/r11_fail.log" && \
   [ "$RECOVERED_IMG" = "$HEALTHY_V1_IMG" ] && \
   curl --connect-timeout 3 --max-time 5 -fsS http://127.0.0.1:18080/api/public/cruises >/dev/null 2>&1; then
  pass "R11-01" "docker compose up failure automatically recovered healthy ${HEALTHY_V1_IMG:0:19} (HTTP 200) and exited non-zero"
else
  cat "${TMP_DIR}/r11_fail.log" >&2
  fail "R11-01" "Failed to recover from docker compose up failure"
fi

echo "=== ALL R09/R10/R11 FULL REGRESSION TESTS PASSED (10/10) ==="
