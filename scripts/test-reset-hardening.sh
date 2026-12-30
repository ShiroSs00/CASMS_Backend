#!/usr/bin/env bash
# ==============================================================================
# CASMS DATA-04 HF03 — Reset Hardening & Fail-Closed Regression Suite (PC-01..PC-08)
# Exercises the REAL scripts/reset-demo-data.sh across 18 deterministic fault-injection
# and reset-twice scenarios using an isolated mock docker/curl harness (zero network,
# zero secrets, CI-safe).
# ==============================================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
RESET_SCRIPT="${SCRIPT_DIR}/reset-demo-data.sh"

TMP_ROOT="$(mktemp -d)"
if command -v cygpath >/dev/null 2>&1; then
  TMP_ROOT="$(cygpath -m "$TMP_ROOT")"
fi
trap 'rm -rf "$TMP_ROOT"' EXIT

PASS_CNT=0
FAIL_CNT=0
LOG_DIR="${CASMS_TEST_LOG_DIR:-${TMP_ROOT}/logs}"
mkdir -p "$LOG_DIR"

write_valid_env() {
  local env_file="$1"
  local db_name="${2:-casms_be01a_demo}"
  cat > "$env_file" <<EOF
SPRING_PROFILES_ACTIVE=staging
CASMS_HOST_PORT=8080
COREIAM_DATABASE_NAME=${db_name}
COREIAM_JDBC_URL=jdbc:postgresql://casms-db:5432/${db_name}
COREIAM_DATABASE_ALLOW_LOCAL_DOCKER_NETWORK=true
COREIAM_DDL_USER=casms_be01a_ddl
COREIAM_DDL_PASSWORD=test_ddl_pass_only
COREIAM_RUNTIME_USER=casms_be01a_runtime
COREIAM_RUNTIME_PASSWORD=test_rt_pass_only
POSTGRES_SUPERUSER_PASSWORD=test_pg_pass_only
COREIAM_TOKEN_SECRET=test_token_secret_32bytes_minimum_value
COREIAM_OFFLINE_SNAPSHOT_SIGNING_KEY_ID=casms-test-key-2026
COREIAM_OFFLINE_SNAPSHOT_SIGNING_PRIVATE_KEY=dGVzdC1wcml2YXRlLWtleQ==
COREIAM_OFFLINE_SNAPSHOT_SIGNING_PUBLIC_KEY=dGVzdC1wdWJsaWMta2V5
COREIAM_SEPAY_ENABLED=false
COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED
EOF
}

setup_sandbox() {
  local case_dir="$1"
  mkdir -p "${case_dir}/app/scripts" "${case_dir}/bin" "${case_dir}/ckpt" "${case_dir}/backups" "${case_dir}/baselines"
  cp "$RESET_SCRIPT" "${case_dir}/app/scripts/reset-demo-data.sh"
  cp "${SCRIPT_DIR}/lib-ops-guard.sh" "${case_dir}/app/scripts/lib-ops-guard.sh"
  cp "${SCRIPT_DIR}/deploy.sh" "${case_dir}/app/scripts/deploy.sh"
  cp "${SCRIPT_DIR}/provision-clean-core.sh" "${case_dir}/app/scripts/provision-clean-core.sh"
  # Minimal stub helper scripts called by reset-demo-data.sh
  cat > "${case_dir}/app/scripts/init-clean-core-db.sh" <<'EOF'
#!/bin/sh
exit 0
EOF
  cat > "${case_dir}/app/scripts/restore-clean-core-db.sh" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
if [ "${MOCK_FAIL_RESTORE_CANDIDATE:-0}" = "1" ]; then
  echo "MOCK_ERROR: restore-clean-core-db.sh failed" >&2
  exit 1
fi
exit 0
EOF
  cat > "${case_dir}/app/scripts/verify-clean-core-db.sh" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
if [ "${MOCK_FAIL_VERIFY_CANDIDATE:-0}" = "1" ]; then
  echo "MOCK_ERROR: verify-clean-core-db.sh failed" >&2
  exit 1
fi
exit 0
EOF
  chmod +x "${case_dir}/app/scripts/"*.sh
  cat > "${case_dir}/app/docker-compose.yml" <<'EOF'
services:
  casms-db:
    image: postgres:17
  casms-backend:
    image: casms-be01a:test
EOF
  write_valid_env "${case_dir}/app/.env" "casms_be01a_demo"

  # Create deterministic test dump + matching manifest
  printf 'PGDMP_TEST_FIXTURE_DATA03_HF03\n' > "${case_dir}/baselines/CASMS_DATA03_V47_HF03_FINAL.dump"
  local sha
  sha="$(sha256sum "${case_dir}/baselines/CASMS_DATA03_V47_HF03_FINAL.dump" | awk '{print $1}')"
  printf '%s  CASMS_DATA03_V47_HF03_FINAL.dump\n' "$sha" > "${case_dir}/app/scripts/DATA03_V47_HF03_RELEASE_MANIFEST.sha256"

  # State tracking file for mock docker
  printf '0\n' > "${case_dir}/compose_up_count"
  printf 'casms_be01a_demo\n' > "${case_dir}/active_container_db"
  printf 'false\n' > "${case_dir}/active_container_sepay"

  # Mock docker CLI
  cat > "${case_dir}/bin/docker" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
STATE_DIR="${MOCK_STATE_DIR}"
ENV_FILE="${MOCK_ENV_FILE}"

read_env_db() {
  grep '^COREIAM_DATABASE_NAME=' "$ENV_FILE" | tail -n1 | cut -d'=' -f2- | tr -d '\r'
}

cmd="${1:-}"
shift || true
case "$cmd" in
  ps)
    echo "becid123"
    exit 0
    ;;
  tag)
    if [ "${MOCK_FAIL_DOCKER_TAG:-0}" = "1" ]; then
      echo "MOCK_ERROR: docker tag failed" >&2
      exit 1
    fi
    exit 0
    ;;
  info)
    exit 0
    ;;
  stop)
    exit 0
    ;;
  cp)
    # docker cp <host_file> <container>:<dest>
    src="$1"
    cp "$src" "${STATE_DIR}/mock_container_bkp.dump"
    exit 0
    ;;
  logs)
    echo "Started CoreIamApplication in 2.1 seconds"
    exit 0
    ;;
  inspect)
    if [ "${1:-}" = "--type" ]; then shift 2; fi
    if [ "${1:-}" = "-f" ]; then
      fmt="${2:-}"
      case "$fmt" in
        *State.Running*) echo "true" ;;
        *State.Health*) echo "healthy" ;;
        *Config.Image*) echo "casms-be01a:test" ;;
        *Config.Env*)
          cur_db="$(cat "${STATE_DIR}/active_container_db")"
          sepay_v="$(cat "${STATE_DIR}/active_container_sepay" 2>/dev/null || echo false)"
          notif_v="$(grep -E '^COREIAM_NOTIFICATIONS_MODE=' "$ENV_FILE" | head -n1 | cut -d= -f2 || echo FAIL_CLOSED)"
          printf 'COREIAM_DATABASE_NAME=%s\nCOREIAM_JDBC_URL=jdbc:postgresql://casms-db:5432/%s\nCOREIAM_SEPAY_ENABLED=%s\nCOREIAM_NOTIFICATIONS_MODE=%s\n' "$cur_db" "$cur_db" "$sepay_v" "$notif_v"
          ;;
        *) echo "ok" ;;
      esac
      exit 0
    fi
    target="${1:-}"
    if [ "$target" = "casms-db" ]; then
      echo '[{"Id":"dbcid","Image":"sha256:pg17","State":{"Running":true,"Status":"running","Health":{"Status":"healthy"}}}]'
      exit 0
    fi
    cur_db="$(cat "${STATE_DIR}/active_container_db")"
    up_cnt="$(cat "${STATE_DIR}/compose_up_count")"
    img_id="sha256:pinned_be01a_image_v47"
    if [ "${MOCK_DRIFT_IMAGE:-0}" = "1" ] && [ "$up_cnt" -eq 1 ]; then
      img_id="sha256:drifted_unexpected_image"
    fi
    if [ "${MOCK_WRONG_CONTAINER_DB:-0}" = "1" ] && [ "$up_cnt" -eq 1 ]; then
      cur_db="casms_be01a_wrong_db"
    fi
    extra_env=""
    if [ "${MOCK_POSTBOOT_SPRING_DS_CONFLICT:-0}" = "1" ] && [ "$up_cnt" -eq 1 ]; then
      extra_env=', "SPRING_DATASOURCE_URL=jdbc:postgresql://casms-db:5432/wrong_override"'
    fi
    if [ "${MOCK_POSTBOOT_DUP_ENV:-0}" = "1" ] && [ "$up_cnt" -eq 1 ]; then
      extra_env=", \"COREIAM_DATABASE_NAME=${cur_db}\""
    fi
    cat <<JSON
[{
  "Id": "becid123",
  "Image": "${img_id}",
  "State": {"Running": true, "Status": "running", "Restarting": false, "Health": {"Status": "healthy"}},
  "Config": {
    "Image": "casms-be01a:test",
    "Env": [
      "COREIAM_DATABASE_NAME=${cur_db}",
      "COREIAM_JDBC_URL=jdbc:postgresql://casms-db:5432/${cur_db}"${extra_env}
    ]
  }
}]
JSON
    ;;
  compose)
    sub=""
    for a in "$@"; do
      case "$a" in up|stop|config) sub="$a"; break ;; esac
    done
    if [ "$sub" = "config" ]; then
      if [ "${MOCK_FAIL_COMPOSE_CONFIG_AFTER_EDIT:-0}" = "1" ] && grep -q '^COREIAM_SEPAY_ENABLED=false$' "$ENV_FILE"; then
        echo "MOCK_ERROR: docker compose config failed post-edit" >&2
        exit 1
      fi
      exit 0
    elif [ "$sub" = "stop" ]; then
      exit 0
    elif [ "$sub" = "up" ]; then
      cnt="$(cat "${STATE_DIR}/compose_up_count")"
      cnt=$((cnt + 1))
      printf '%s\n' "$cnt" > "${STATE_DIR}/compose_up_count"
      if [ "$cnt" -eq 1 ] && [ "${MOCK_FAIL_COMPOSE_UP_CANDIDATE:-0}" = "1" ]; then
        echo "MOCK_ERROR: docker compose up failed on candidate" >&2
        exit 1
      fi
      if [ "$cnt" -ge 2 ] && [ "${MOCK_FAIL_RECOVERY_COMPOSE_UP:-0}" = "1" ]; then
        echo "MOCK_ERROR: docker compose up failed during recovery" >&2
        exit 1
      fi
      read_env_db > "${STATE_DIR}/active_container_db"
      # Record any leaked env vars across all 4 protected prefixes (COREIAM_, SPRING_, CASMS_WEATHER_, POSTGRES_)
      : > "${STATE_DIR}/leaked_compose_env"
      while IFS= read -r _lv; do
        case "$_lv" in
          COREIAM_*|SPRING_*|CASMS_WEATHER_*|POSTGRES_*)
            printf '%s\n' "$_lv" >> "${STATE_DIR}/leaked_compose_env"
            ;;
        esac
      done < <(compgen -e)
      # Simulate real Docker Compose precedence: exported shell env overrides --env-file!
      if [ "${COREIAM_SEPAY_ENABLED+set}" = "set" ]; then
        printf '%s\n' "${COREIAM_SEPAY_ENABLED}" > "${STATE_DIR}/active_container_sepay"
      else
        grep -E '^COREIAM_SEPAY_ENABLED=' "$ENV_FILE" | tail -n1 | cut -d'=' -f2- | tr -d '\r' > "${STATE_DIR}/active_container_sepay"
      fi
      exit 0
    fi
    exit 0
    ;;
  exec)
    joined="$*"
    if [[ "$joined" == *"pg_isready"* ]]; then
      exit 0
    fi
    if [[ "$joined" == *"BUILD_PROVENANCE.txt"* ]]; then
      echo "module=be01a"
      echo "git_sha=test_v47"
      exit 0
    fi
    if [[ "$joined" == *"pg_dump"* ]]; then
      if [ "${MOCK_FAIL_PG_DUMP:-0}" = "1" ]; then
        echo "MOCK_ERROR: pg_dump failed" >&2
        exit 1
      fi
      printf 'PGDMP_BACKUP_BYTES\n' > "${STATE_DIR}/mock_pg_dump.tmp"
      exit 0
    fi
    if [[ "$joined" == *"cat /tmp/"* ]]; then
      cat "${STATE_DIR}/mock_pg_dump.tmp"
      exit 0
    fi
    if [[ "$joined" == *"rm -f"* ]]; then
      exit 0
    fi
    if [[ "$joined" == *"sha256sum"* ]]; then
      sha256sum "${STATE_DIR}/mock_container_bkp.dump" | awk '{print $1 "  /tmp/bkp.dump"}'
      exit 0
    fi
    if [[ "$joined" == *"pg_restore"* ]]; then
      if [[ "$joined" == *"--list"* ]]; then
        for i in $(seq 1 120); do printf '%s; 1234 TABLE casms_core tbl_%s\n' "$i" "$i"; done
        exit 0
      fi
      if [ "${MOCK_FAIL_BACKUP_RESTORE:-0}" = "1" ]; then
        echo "MOCK_ERROR: pg_restore verify failed" >&2
        exit 1
      fi
      exit 0
    fi
    if [[ "$joined" == *"psql"* ]]; then
      if [[ "$joined" == *"-U casms_be01a_runtime"* ]]; then
        if [[ "$joined" == *"route_leg_version"* ]]; then
          echo "ERROR: Confirmed route leg version is immutable" >&2
        elif [[ "$joined" == *"cruise_leg"* ]]; then
          echo "ERROR: Approved cruise snapshot table cruise_leg is frozen" >&2
        elif [[ "$joined" == *"CREATE TABLE"* ]]; then
          echo "ERROR: permission denied for schema casms_core" >&2
        elif [[ "$joined" == *"weather_alert_history"* ]]; then
          echo "ERROR: permission denied for table weather_alert_history" >&2
        elif [[ "$joined" == *"app_user"* ]]; then
          echo "ERROR: PASSENGER_ROLE_IMMUTABLE" >&2
        else
          echo "ERROR: permission denied / guard enforced" >&2
        fi
        exit 1
      fi
      if [[ "$joined" == *"server_version_num"* ]]; then
        echo "17"
        exit 0
      fi
      if [[ "$joined" == *"current_database()"* ]]; then
        read_env_db
        exit 0
      fi
      if [[ "$joined" == *"hold_expires_at > now()"* ]]; then
        echo "${MOCK_OPEN_HOLDS:-0}"
        exit 0
      fi
      if [[ "$joined" == *"casms_core.payment_instruction"* ]]; then
        echo "${MOCK_OPEN_PENDING_PI:-0}"
        exit 0
      fi
      if [[ "$joined" == *"flyway_schema_history"* ]]; then
        echo "0"
        exit 0
      fi
      if [[ "$joined" == *"casms.pristine_total"* ]] || [[ "$joined" == *"pg_tables"* ]] || [[ "$joined" == *"query_to_xml"* ]]; then
        echo "196105"
        exit 0
      fi
      if [[ "$joined" == *"information_schema.tables"* ]]; then
        echo "107"
        exit 0
      fi
      if [[ "$joined" == *"CREATE DATABASE"* ]] || [[ "$joined" == *"-v new_db="* ]]; then
        if [ "${MOCK_FAIL_CREATE_CAND_DB:-0}" = "1" ] && [[ "$joined" != *"_bkpverify_"* ]]; then
          echo "MOCK_ERROR: CREATE DATABASE candidate failed" >&2
          exit 1
        fi
        exit 0
      fi
      if [[ "$joined" == *"FROM casms_core.cruise WHERE status = 'APPROVED'"* ]]; then
        if [ "${MOCK_UUID_SQL_FAIL:-0}" = "1" ] && [ "$(cat "${STATE_DIR}/compose_up_count")" -eq 1 ]; then
          echo "ERROR: simulated SQL error querying cruise UUIDs" >&2
          exit 1
        fi
        if [ "${MOCK_UUID_EMPTY_DB:-0}" = "1" ] && [ "$(cat "${STATE_DIR}/compose_up_count")" -eq 1 ]; then
          exit 0
        fi
        if [ "${MOCK_UUID_MISMATCH:-0}" = "1" ] && [ "$(cat "${STATE_DIR}/compose_up_count")" -eq 1 ]; then
          printf 'c1\nc2\n'
        else
          printf 'c1\n'
        fi
        exit 0
      fi
      if [[ "$joined" == *"pg_stat_activity"* ]] && [[ "$joined" == *"casms_be01a_runtime"* ]]; then
        echo "1"
        exit 0
      fi
      if [[ "$joined" == *"pg_stat_activity"* ]]; then
        echo "0"
        exit 0
      fi
      if [[ "$joined" == *"pg_terminate_backend"* ]]; then
        echo "t"
        exit 0
      fi
      exit 0
    fi
    exit 0
    ;;
  *)
    exit 0
    ;;
esac
EOF

  # Mock curl CLI
  cat > "${case_dir}/bin/curl" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
STATE_DIR="${MOCK_STATE_DIR}"
joined="$*"
cnt="$(cat "${STATE_DIR}/compose_up_count")"
if [[ "$joined" == *"/api/public/cruises"* ]]; then
  out_f=""
  write_code=0
  args=("$@")
  for ((i=0; i<${#args[@]}; i++)); do
    if [ "${args[$i]}" = "-o" ] && [ $((i+1)) -lt ${#args[@]} ]; then
      out_f="${args[$((i+1))]}"
    elif [ "${args[$i]}" = "-w" ]; then
      write_code=1
    fi
  done
  body='[{"id":"c1","code":"OV-1","saleState":"OPEN","sellable":true,"transactionReady":false}]'
  if [ "$cnt" -eq 1 ] && [ "${MOCK_UNHEALTHY_CATALOG:-0}" = "1" ]; then
    # HTTP 200 but transactionReady=true (must fail health gate!)
    body='[{"id":"c1","code":"OV-1","saleState":"OPEN","sellable":true,"transactionReady":true}]'
  elif [ "${MOCK_SEPAY_PUBLIC_TX_READY:-0}" = "1" ]; then
    body='[{"id":"c1","code":"OV-1","saleState":"OPEN","sellable":true,"transactionReady":true}]'
  fi
  if [ -n "$out_f" ]; then
    printf '%s\n' "$body" > "$out_f"
    if [ "$write_code" -eq 1 ]; then printf '%s' "${MOCK_PUBLIC_HTTP_CODE:-200}"; fi
  else
    printf '%s\n' "$body"
  fi
  exit 0
fi
if [[ "$joined" == *"/api/auth/login"* ]]; then
  printf '{"accessToken":"mock-jwt-token"}\n'
  exit 0
fi
if [[ "$joined" == *"/api/auth/me"* ]]; then
  if [[ "$joined" == *"Authorization: Bearer"* ]]; then
    printf '{"role":"OK"}\n'
  else
    printf '401'
  fi
  exit 0
fi
if [[ "$joined" == *"/api/admin/users"* ]]; then
  printf '403'
  exit 0
fi
if [[ "$joined" == *"/api/internal/finance/dashboard"* ]]; then
  printf '{"confirmedBookings":3571}\n'
  exit 0
fi
if [[ "$joined" == *"/api/internal/finance/reconciliations"* ]]; then
  printf '{"items":[]}\n'
  exit 0
fi
if [[ "$joined" == *"/api/ship-models"* ]] && [[ "$joined" == *"/asset"* ]]; then
  printf '200'
  exit 0
fi
if [[ "$joined" == *"/api/ship-models"* ]]; then
  printf '{"items":[{"code":"BHAYA_SOUL"},{"code":"CAPELLA_CRUISE"}]}\n'
  exit 0
fi
printf '200'
EOF
  chmod +x "${case_dir}/bin/docker" "${case_dir}/bin/curl"
}

run_case() {
  local id="$1"
  local desc="$2"
  local expect_rc="$3"
  local setup_fn="$4"
  local check_fn="${5:-true}"

  local case_dir="${TMP_ROOT}/${id}"
  setup_sandbox "$case_dir"
  "$setup_fn" "$case_dir"

  local bin_path="${case_dir}/bin"
  if command -v cygpath >/dev/null 2>&1; then
    bin_path="$(cygpath -u "$bin_path")"
  fi
  local out_log="${LOG_DIR}/${id}.log"
  local rc=0
  (
    export PATH="${bin_path}:${PATH}"
    export MOCK_STATE_DIR="${case_dir}"
    export MOCK_ENV_FILE="${case_dir}/app/.env"
    export CASMS_APP_DIR="${case_dir}/app"
    export CASMS_ENV_FILE="${case_dir}/app/.env"
    export CASMS_COMPOSE_FILE="${case_dir}/app/docker-compose.yml"
    export CASMS_CHECKPOINT_DIR="${case_dir}/ckpt"
    export CASMS_RESET_BACKUP_DIR="${case_dir}/backups"
    export CASMS_BASELINE_DUMP_PATH="${case_dir}/baselines/CASMS_DATA03_V47_HF03_FINAL.dump"
    export CASMS_DUMP_MANIFEST="${case_dir}/app/scripts/DATA03_V47_HF03_RELEASE_MANIFEST.sha256"
    export CASMS_RESET_TARGET_ENV="${CASMS_RESET_TARGET_ENV:-demo}"
    export CASMS_RESET_CONFIRMATION="${CASMS_RESET_CONFIRMATION:-RESET_DEMO_DATA}"
    export CASMS_READY_TIMEOUT_SECONDS=6
    bash "${case_dir}/app/scripts/reset-demo-data.sh"
  ) >"$out_log" 2>&1 || rc=$?

  local ok=1
  if [ "$expect_rc" = "0" ] && [ "$rc" -ne 0 ]; then ok=0; fi
  if [ "$expect_rc" = "NZ" ] && [ "$rc" -eq 0 ]; then ok=0; fi
  if [ "$ok" = "1" ]; then
    if ! "$check_fn" "$case_dir" "$out_log"; then
      ok=0
    fi
  fi

  if [ "$ok" = "1" ]; then
    PASS_CNT=$((PASS_CNT + 1))
    echo "[PASS] ${id}: ${desc} (rc=${rc})"
  else
    FAIL_CNT=$((FAIL_CNT + 1))
    echo "[FAIL] ${id}: ${desc} (expected=${expect_rc}, actual_rc=${rc})"
    tail -n 20 "$out_log" | sed 's/^/       /'
  fi
}

# --- Test setup/assertion hooks ---
s_t01() { export CASMS_RESET_CONFIRMATION="WRONG_CONFIRM"; }
s_t02() { write_valid_env "$1/app/.env" "casms_prod_main"; }
s_t03() { sed -i 's|casms-db:5432|rds.external.aws:5432|' "$1/app/.env"; }
s_t04() { printf 'COREIAM_DATABASE_NAME=casms_be01a_demo_dup\n' >> "$1/app/.env"; }
s_t05() { printf 'SPRING_DATASOURCE_URL=jdbc:postgresql://casms-db:5432/other\n' >> "$1/app/.env"; }
s_t06() { grep -v '^COREIAM_TOKEN_SECRET=' "$1/app/.env" > "$1/app/.env.tmp" && mv "$1/app/.env.tmp" "$1/app/.env"; }
s_t07() { printf 'CORRUPTED_BYTES\n' > "$1/baselines/CASMS_DATA03_V47_HF03_FINAL.dump"; }
s_t08() { mkdir -p "$1/ckpt/casms-ops.lock"; printf 'other-op pid=99999\n' > "$1/ckpt/casms-ops.lock/owner"; }
s_t09() { printf 'PREVIOUS_RECOVERY_FAILED\n' > "$1/ckpt/recovery-failed-20261227.report"; }
s_t10() { export MOCK_FAIL_PG_DUMP=1; }
s_t11() { export MOCK_FAIL_BACKUP_RESTORE=1; }
s_t12() { export MOCK_FAIL_CREATE_CAND_DB=1; }
s_t13() { export MOCK_FAIL_COMPOSE_UP_CANDIDATE=1; }
s_t14() { export MOCK_UNHEALTHY_CATALOG=1; }
s_t15() { export MOCK_WRONG_CONTAINER_DB=1; }
s_t16() { export MOCK_DRIFT_IMAGE=1; }
s_t17() { export MOCK_FAIL_COMPOSE_UP_CANDIDATE=1; export MOCK_FAIL_RECOVERY_COMPOSE_UP=1; }
s_t18() { :; }

c_env_unchanged() {
  grep -q '^COREIAM_DATABASE_NAME=casms_be01a_demo$' "$1/app/.env"
}
c_rolled_back_clean() {
  grep -q '^COREIAM_DATABASE_NAME=casms_be01a_demo$' "$1/app/.env" &&
  [ ! -f "$1/ckpt/maintenance.active" ] &&
  grep -q 'ROLLBACK_RECOVERY=VERIFIED_PASS' "$2"
}
c_recovery_failed_closed() {
  [ -f "$1/ckpt/maintenance.active" ] &&
  ls "$1/ckpt"/recovery-failed-*.report >/dev/null 2>&1 &&
  grep -q 'CRITICAL: RECOVERY_FAILED' "$2"
}

run_case T01 "Reject invalid confirmation" NZ s_t01 c_env_unchanged
unset CASMS_RESET_CONFIRMATION
c_prod_rejected() {
  grep -q '^COREIAM_DATABASE_NAME=casms_prod_main$' "$1/app/.env" &&
  grep -qi 'non-demo\|demo database\|Refusing' "$2"
}
run_case T02 "Reject production/non-demo DB name" NZ s_t02 c_prod_rejected
run_case T03 "Reject remote/external JDBC host" NZ s_t03 c_env_unchanged
run_case T04 "Reject duplicate key in .env (PC-01)" NZ s_t04 c_env_unchanged
run_case T05 "Reject conflicting SPRING_DATASOURCE_URL (PC-01)" NZ s_t05 c_env_unchanged
run_case T06 "Reject missing required secret" NZ s_t06 c_env_unchanged
run_case T07 "Reject dump SHA-256 mismatch before mutation" NZ s_t07 c_env_unchanged
run_case T08 "Reject concurrent ops lock" NZ s_t08 c_env_unchanged
run_case T09 "Block reset when prior recovery-failed report exists (PC-02)" NZ s_t09 c_env_unchanged
run_case T10 "Fail-closed on pre-reset pg_dump failure" NZ s_t10 c_env_unchanged
unset MOCK_FAIL_PG_DUMP
run_case T11 "Fail-closed on pre-reset backup pg_restore verification failure" NZ s_t11 c_env_unchanged
unset MOCK_FAIL_BACKUP_RESTORE
run_case T12 "Fail-closed on candidate CREATE DATABASE failure" NZ s_t12 c_env_unchanged
unset MOCK_FAIL_CREATE_CAND_DB
run_case T13 "Candidate compose up failure rolls back & verifies old DB (PC-02)" NZ s_t13 c_rolled_back_clean
unset MOCK_FAIL_COMPOSE_UP_CANDIDATE
run_case T14 "Candidate HTTP 200 with transactionReady=true rolls back (PC-03)" NZ s_t14 c_rolled_back_clean
unset MOCK_UNHEALTHY_CATALOG
run_case T15 "Candidate HTTP 200 on WRONG DB rolls back (PC-03)" NZ s_t15 c_rolled_back_clean
unset MOCK_WRONG_CONTAINER_DB
run_case T16 "Candidate HTTP 200 with drifted Image ID rolls back (PC-03)" NZ s_t16 c_rolled_back_clean
unset MOCK_DRIFT_IMAGE
run_case T17 "Recovery FAILURE retains maintenance.active & writes recovery-failed report (PC-02)" NZ s_t17 c_recovery_failed_closed
unset MOCK_FAIL_COMPOSE_UP_CANDIDATE MOCK_FAIL_RECOVERY_COMPOSE_UP

# T18: Sequential Reset-Twice in the SAME sandbox (casms_be01a_demo -> cand1 -> cand2)
T18_DIR="${TMP_ROOT}/T18"
setup_sandbox "$T18_DIR"
T18_LOG="${LOG_DIR}/T18.log"
T18_OK=1
T18_BIN="${T18_DIR}/bin"
if command -v cygpath >/dev/null 2>&1; then
  T18_BIN="$(cygpath -u "$T18_BIN")"
fi
(
  export PATH="${T18_BIN}:${PATH}"
  export MOCK_STATE_DIR="${T18_DIR}"
  export MOCK_ENV_FILE="${T18_DIR}/app/.env"
  export CASMS_APP_DIR="${T18_DIR}/app"
  export CASMS_ENV_FILE="${T18_DIR}/app/.env"
  export CASMS_COMPOSE_FILE="${T18_DIR}/app/docker-compose.yml"
  export CASMS_CHECKPOINT_DIR="${T18_DIR}/ckpt"
  export CASMS_RESET_BACKUP_DIR="${T18_DIR}/backups"
  export CASMS_BASELINE_DUMP_PATH="${T18_DIR}/baselines/CASMS_DATA03_V47_HF03_FINAL.dump"
  export CASMS_DUMP_MANIFEST="${T18_DIR}/app/scripts/DATA03_V47_HF03_RELEASE_MANIFEST.sha256"
  export CASMS_RESET_TARGET_ENV="demo"
  export CASMS_RESET_CONFIRMATION="RESET_DEMO_DATA"
  export CASMS_READY_TIMEOUT_SECONDS=6
  echo "--- RESET #1 ---"
  bash "${T18_DIR}/app/scripts/reset-demo-data.sh"
  sleep 1
  echo "--- RESET #2 ---"
  bash "${T18_DIR}/app/scripts/reset-demo-data.sh"
) >"$T18_LOG" 2>&1 || T18_OK=0

DB_AFTER_2="$(grep '^COREIAM_DATABASE_NAME=' "${T18_DIR}/app/.env" | cut -d'=' -f2- | tr -d '\r')"
if [ "$T18_OK" = "1" ] && [ "$DB_AFTER_2" != "casms_be01a_demo" ] && [ ! -f "${T18_DIR}/ckpt/maintenance.active" ] && [ -f "${T18_DIR}/ckpt/last-demo-reset.env" ] && grep -q '^AUTH_RBAC_FINANCE_3D_SMOKE=NOT_RUN_MISSING_CREDENTIALS$' "${T18_DIR}/ckpt/last-demo-reset.env" && grep -q '^ONLINE_ACCEPTANCE_STATUS=PENDING_AUTH_RBAC_FINANCE_3D_SMOKE$' "${T18_DIR}/ckpt/last-demo-reset.env"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T18: Sequential reset-twice succeeded (final_db=${DB_AFTER_2}, ONLINE_ACCEPTANCE_STATUS=PENDING_AUTH_RBAC_FINANCE_3D_SMOKE)"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T18: Sequential reset-twice failed (db=${DB_AFTER_2})"
  tail -n 25 "$T18_LOG" | sed 's/^/       /'
fi

# T19: deploy.sh BLOCKED when recovery-failed-*.report or maintenance.active exists
T19_DIR="${TMP_ROOT}/T19"
setup_sandbox "$T19_DIR"
printf 'PRIOR_RECOVERY_FAILED\n' > "${T19_DIR}/ckpt/recovery-failed-20261227.report"
T19_RC=0
(
  export CASMS_APP_DIR="${T19_DIR}/app"
  export CASMS_ENV_FILE="${T19_DIR}/app/.env"
  export CASMS_COMPOSE_FILE="${T19_DIR}/app/docker-compose.yml"
  export CASMS_CHECKPOINT_DIR="${T19_DIR}/ckpt"
  bash "${T19_DIR}/app/scripts/deploy.sh"
) >"${LOG_DIR}/T19.log" 2>&1 || T19_RC=$?
if [ "$T19_RC" -ne 0 ] && grep -q 'Unresolved prior recovery failure report' "${LOG_DIR}/T19.log" && grep -q '^COREIAM_DATABASE_NAME=casms_be01a_demo$' "${T19_DIR}/app/.env"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T19: deploy.sh blocked fail-closed when recovery-failed report exists (rc=${T19_RC})"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T19: deploy.sh was not blocked by recovery-failed report (rc=${T19_RC})"
fi

# T20: provision-clean-core.sh --mode=stage-candidate BLOCKED by recovery marker, --mode=preflight (read-only) PASSES
T20_DIR="${TMP_ROOT}/T20"
setup_sandbox "$T20_DIR"
T20_BIN="${T20_DIR}/bin"
if command -v cygpath >/dev/null 2>&1; then T20_BIN="$(cygpath -u "$T20_BIN")"; fi
printf 'PRIOR_RECOVERY_FAILED\n' > "${T20_DIR}/ckpt/recovery-failed-20261227.report"
T20_STAGE_RC=0
(
  export PATH="${T20_BIN}:${PATH}"
  export MOCK_STATE_DIR="${T20_DIR}"
  export MOCK_ENV_FILE="${T20_DIR}/app/.env"
  export CASMS_APP_DIR="${T20_DIR}/app"
  export CASMS_CHECKPOINT_DIR="${T20_DIR}/ckpt"
  export CASMS_PROVISION_TARGET_ENV=demo
  export CASMS_PROVISION_CONFIRMATION=PROVISION_CLEAN_CORE_DEMO
  bash "${T20_DIR}/app/scripts/provision-clean-core.sh" --mode=stage-candidate \
    --env-file="${T20_DIR}/app/.env" --compose-file="${T20_DIR}/app/docker-compose.yml" \
    --dump-file="${T20_DIR}/baselines/CASMS_DATA03_V47_HF03_FINAL.dump" \
    --manifest="${T20_DIR}/app/scripts/DATA03_V47_HF03_RELEASE_MANIFEST.sha256"
) >"${LOG_DIR}/T20_stage.log" 2>&1 || T20_STAGE_RC=$?
T20_PRE_RC=0
(
  export PATH="${T20_BIN}:${PATH}"
  export MOCK_STATE_DIR="${T20_DIR}"
  export MOCK_ENV_FILE="${T20_DIR}/app/.env"
  export CASMS_APP_DIR="${T20_DIR}/app"
  export CASMS_CHECKPOINT_DIR="${T20_DIR}/ckpt"
  bash "${T20_DIR}/app/scripts/provision-clean-core.sh" --mode=preflight \
    --env-file="${T20_DIR}/app/.env" --compose-file="${T20_DIR}/app/docker-compose.yml"
) >"${LOG_DIR}/T20_preflight.log" 2>&1 || T20_PRE_RC=$?
if [ "$T20_STAGE_RC" -ne 0 ] && [ "$T20_PRE_RC" -eq 0 ] && grep -q 'Unresolved prior recovery failure report' "${LOG_DIR}/T20_stage.log"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T20: stage-candidate blocked by recovery marker (rc=${T20_STAGE_RC}) while read-only preflight passed (rc=0)"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T20: stage_rc=${T20_STAGE_RC} preflight_rc=${T20_PRE_RC}"
fi

# T21: Authorized recovery path logs audit entry and NEVER auto-deletes recovery-failed-*.report
T21_DIR="${TMP_ROOT}/T21"
setup_sandbox "$T21_DIR"
printf 'PRIOR_RECOVERY_FAILED\n' > "${T21_DIR}/ckpt/recovery-failed-20261227.report"
T21_RC=0
(
  source "${T21_DIR}/app/scripts/lib-ops-guard.sh"
  export CASMS_RECOVERY_AUTH_MODE="AUTHORIZED_RECOVERY"
  export CASMS_RECOVERY_REASON="operator-verified-incident-ticket-143"
  casms_assert_no_active_recovery_or_maintenance "${T21_DIR}/ckpt" "manual-recovery"
) >"${LOG_DIR}/T21.log" 2>&1 || T21_RC=$?
if [ "$T21_RC" -eq 0 ] && [ -f "${T21_DIR}/ckpt/recovery-failed-20261227.report" ] && grep -q 'operator-verified-incident-ticket-143' "${T21_DIR}/ckpt/recovery-audit.log"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T21: Authorized recovery audited to recovery-audit.log without auto-deleting marker"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T21: Authorized recovery check failed (rc=${T21_RC})"
fi

# T22: Ledger write failure fails closed & retains maintenance.active
T22_DIR="${TMP_ROOT}/T22"
setup_sandbox "$T22_DIR"
T22_BIN="${T22_DIR}/bin"
if command -v cygpath >/dev/null 2>&1; then T22_BIN="$(cygpath -u "$T22_BIN")"; fi
T22_RC=0
(
  export PATH="${T22_BIN}:${PATH}"
  export MOCK_STATE_DIR="${T22_DIR}"
  export MOCK_ENV_FILE="${T22_DIR}/app/.env"
  export CASMS_APP_DIR="${T22_DIR}/app"
  export CASMS_ENV_FILE="${T22_DIR}/app/.env"
  export CASMS_COMPOSE_FILE="${T22_DIR}/app/docker-compose.yml"
  export CASMS_CHECKPOINT_DIR="${T22_DIR}/ckpt"
  export CASMS_RESET_BACKUP_DIR="${T22_DIR}/backups"
  export CASMS_BASELINE_DUMP_PATH="${T22_DIR}/baselines/CASMS_DATA03_V47_HF03_FINAL.dump"
  export CASMS_DUMP_MANIFEST="${T22_DIR}/app/scripts/DATA03_V47_HF03_RELEASE_MANIFEST.sha256"
  export CASMS_RESET_TARGET_ENV="demo"
  export CASMS_RESET_CONFIRMATION="RESET_DEMO_DATA"
  export CASMS_READY_TIMEOUT_SECONDS=6
  export CASMS_RESET_LEDGER_FILE="${T22_DIR}/nonexistent_dir/last-demo-reset.env"
  export MOCK_FAIL_RECOVERY_COMPOSE_UP=1
  bash "${T22_DIR}/app/scripts/reset-demo-data.sh"
) >"${LOG_DIR}/T22.log" 2>&1 || T22_RC=$?
if [ "$T22_RC" -ne 0 ] && [ -f "${T22_DIR}/ckpt/maintenance.active" ] && ls "${T22_DIR}/ckpt"/recovery-failed-*.report >/dev/null 2>&1; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T22: Ledger write failure fails closed (maintenance.active retained + recovery-failed report written)"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T22: Ledger failure did not fail closed (rc=${T22_RC})"
fi

# T23: Production bypass CASMS_RESET_SKIP_BACKEND_INSPECT must NOT exist in reset-demo-data.sh
if ! grep -q 'CASMS_RESET_SKIP_BACKEND_INSPECT' "$RESET_SCRIPT"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T23: Production bypass CASMS_RESET_SKIP_BACKEND_INSPECT is completely absent from reset-demo-data.sh"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T23: Production bypass CASMS_RESET_SKIP_BACKEND_INSPECT still present!"
fi

# T24: deploy.sh rejects duplicate .env keys and conflicting SPRING_DATASOURCE_URL
T24_DIR="${TMP_ROOT}/T24"
setup_sandbox "$T24_DIR"
printf 'SPRING_DATASOURCE_URL=jdbc:postgresql://casms-db:5432/wrong_override_db\n' >> "${T24_DIR}/app/.env"
T24_RC=0
(
  export CASMS_APP_DIR="${T24_DIR}/app"
  export CASMS_ENV_FILE="${T24_DIR}/app/.env"
  export CASMS_COMPOSE_FILE="${T24_DIR}/app/docker-compose.yml"
  export CASMS_CHECKPOINT_DIR="${T24_DIR}/ckpt"
  bash "${T24_DIR}/app/scripts/deploy.sh"
) >"${LOG_DIR}/T24.log" 2>&1 || T24_RC=$?
if [ "$T24_RC" -ne 0 ] && grep -q 'SPRING_DATASOURCE_URL conflicts' "${LOG_DIR}/T24.log"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T24: deploy.sh rejected conflicting SPRING_DATASOURCE_URL (rc=${T24_RC})"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T24: deploy.sh failed to reject conflicting SPRING_DATASOURCE_URL (rc=${T24_RC})"
fi

# T25: Post-boot container SPRING_DATASOURCE_URL conflict -> rejected & rolled back
s_t25() { export MOCK_POSTBOOT_SPRING_DS_CONFLICT=1; }
run_case T25 "Post-boot container SPRING_DATASOURCE_URL conflict rolls back" NZ s_t25 c_rolled_back_clean
unset MOCK_POSTBOOT_SPRING_DS_CONFLICT

# T26: Post-boot container duplicate COREIAM_DATABASE_NAME -> rejected & rolled back
s_t26() { export MOCK_POSTBOOT_DUP_ENV=1; }
run_case T26 "Post-boot container duplicate env rolls back" NZ s_t26 c_rolled_back_clean
unset MOCK_POSTBOOT_DUP_ENV

# T27: Public/sellable UUID set mismatch between DB and API -> rejected & rolled back
s_t27() { export MOCK_UUID_MISMATCH=1; }
run_case T27 "Public/sellable UUID set mismatch rolls back" NZ s_t27 c_rolled_back_clean
unset MOCK_UUID_MISMATCH

# T28: CASMS_REQUIRE_AUTH_SMOKE=true with missing credentials -> fails closed (never marks PASS)
s_t28() { export CASMS_REQUIRE_AUTH_SMOKE=true; }
c_t28() { grep -q 'FAIL_MISSING_CREDENTIALS' "$2" && grep -q 'ROLLBACK_RECOVERY=VERIFIED_PASS' "$2"; }
run_case T28 "Required auth smoke with missing credentials fails closed" NZ s_t28 c_t28
unset CASMS_REQUIRE_AUTH_SMOKE

# T29: Full Auth + RBAC (403) + Finance (dashboard+reconciliations) + 3D GLB assets smoke PASS when credentials provided
s_t29() {
  export CASMS_REQUIRE_AUTH_SMOKE=true
  export CASMS_SMOKE_OPS_USER=ops-01
  export CASMS_SMOKE_OPS_PASSWORD=mock-pw
  export CASMS_SMOKE_FIN_USER=fin-01
  export CASMS_SMOKE_FIN_PASSWORD=mock-pw
  export CASMS_SMOKE_PAX_USER=pax-01
  export CASMS_SMOKE_PAX_PASSWORD=mock-pw
}
c_t29() { grep -q '^AUTH_RBAC_FINANCE_3D_SMOKE=PASS$' "$1/ckpt/last-demo-reset.env" && grep -q '^ONLINE_ACCEPTANCE_STATUS=PASS$' "$1/ckpt/last-demo-reset.env"; }
run_case T29 "Full Auth+RBAC+Finance+3D GLB smoke PASS with credentials" 0 s_t29 c_t29
unset CASMS_REQUIRE_AUTH_SMOKE CASMS_SMOKE_OPS_USER CASMS_SMOKE_OPS_PASSWORD CASMS_SMOKE_FIN_USER CASMS_SMOKE_FIN_PASSWORD CASMS_SMOKE_PAX_USER CASMS_SMOKE_PAX_PASSWORD

# T30: Recovery authorization rejects short/empty reason (<8 chars) & requires verified audit entry
T30_DIR="${TMP_ROOT}/T30"
setup_sandbox "$T30_DIR"
printf 'PRIOR_RECOVERY_FAILED\n' > "${T30_DIR}/ckpt/recovery-failed-20261227.report"
T30_BAD_RC=0
(
  source "${T30_DIR}/app/scripts/lib-ops-guard.sh"
  export CASMS_RECOVERY_AUTH_MODE="AUTHORIZED_RECOVERY"
  export CASMS_RECOVERY_REASON="short"
  casms_assert_no_active_recovery_or_maintenance "${T30_DIR}/ckpt" "manual-recovery"
) >"${LOG_DIR}/T30_bad.log" 2>&1 || T30_BAD_RC=$?
if [ "$T30_BAD_RC" -ne 0 ] && grep -q 'at least 8 characters' "${LOG_DIR}/T30_bad.log" && [ -f "${T30_DIR}/ckpt/recovery-failed-20261227.report" ]; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T30: Recovery authorization rejected invalid short reason (rc=${T30_BAD_RC}, marker preserved)"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T30: Recovery authorization did not reject short reason (rc=${T30_BAD_RC})"
fi

# T31: SQL error when querying public/sellable UUIDs must NOT be swallowed -> rolls back cleanly
s_t31() { export MOCK_UUID_SQL_FAIL=1; }
c_t31() { grep -q 'SQL failure querying expected public cruise UUIDs' "$2" && c_rolled_back_clean "$1" "$2"; }
run_case T31 "SQL error querying public/sellable UUIDs fails closed & rolls back" NZ s_t31 c_t31
unset MOCK_UUID_SQL_FAIL

# T32: Empty DB public UUID set vs non-empty API must fail parity check & roll back
s_t32() { export MOCK_UUID_EMPTY_DB=1; }
c_t32() { grep -q 'Public cruise UUID set mismatch (api=1, db=0)' "$2" && c_rolled_back_clean "$1" "$2"; }
run_case T32 "Empty DB public UUID set vs non-empty API fails parity & rolls back" NZ s_t32 c_t32
unset MOCK_UUID_EMPTY_DB

# T33: Audit & Backup SSM documents enforce docker inspect --type container
if grep -q 'docker inspect --type container' "${REPO_ROOT}/infra/aws-ssm/CASMS-FleetReadOnlyAudit.json" && \
   grep -q 'docker inspect --type container' "${REPO_ROOT}/infra/aws-ssm/CASMS-BackupDemoDbOnly.json"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T33: Audit & Backup SSM documents enforce docker inspect --type container"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T33: Missing docker inspect --type container in audit/backup SSM docs"
fi

# Helper to seed a verified pre-cutover backup AND restore proof bundle (.dump + .sha256 + .restore-proof.env)
seed_backup_proof() {
  local bdir="$1"
  local src_db="${2:-casms_be01a_demo}"
  mkdir -p "$bdir"
  printf 'PGDMP_VERIFIED_PRE_CUTOVER_BACKUP\n' > "${bdir}/casms_be01a_demo_20261229.dump"
  local bsha
  bsha="$(sha256sum "${bdir}/casms_be01a_demo_20261229.dump" | awk '{print $1}')"
  printf '%s  casms_be01a_demo_20261229.dump\n' "$bsha" > "${bdir}/casms_be01a_demo_20261229.dump.sha256"
  cat > "${bdir}/casms_be01a_demo_20261229.dump.restore-proof.env" <<EOF
RESTORE_PROOF_STATUS=PASS
SOURCE_DB=${src_db}
BACKUP_FILE=casms_be01a_demo_20261229.dump
BACKUP_SHA256=${bsha}
RESTORED_TABLES=107
RESTORED_FAILED_FW=0
RESTORED_SECDEF=0
VERIFIED_AT_UTC=2026-12-29T05:00:00Z
EOF
}

run_prepare_cutover() {
  local d="$1"; local log="$2"
  local bp="${d}/bin"
  if command -v cygpath >/dev/null 2>&1; then bp="$(cygpath -u "$bp")"; fi
  (
    export PATH="${bp}:${PATH}"
    export MOCK_STATE_DIR="${d}"
    export MOCK_ENV_FILE="${d}/app/.env"
    export CASMS_APP_DIR="${d}/app"
    export CASMS_CHECKPOINT_DIR="${d}/ckpt"
    export CASMS_PRE_CUTOVER_BACKUP_DIR="${d}/pre-cutover"
    bash "${d}/app/scripts/provision-clean-core.sh" --mode=prepare-demo-cutover \
      --env-file="${d}/app/.env" --compose-file="${d}/app/docker-compose.yml"
  ) >"$log" 2>&1
}

# T34: prepare-demo-cutover rejects missing maintenance ack -> .env untouched
T34_DIR="${TMP_ROOT}/T34"; setup_sandbox "$T34_DIR"
sed -i 's/^COREIAM_SEPAY_ENABLED=false/COREIAM_SEPAY_ENABLED=true/' "${T34_DIR}/app/.env"
seed_backup_proof "${T34_DIR}/pre-cutover"
T34_RC=0
CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=PREPARE_DEMO_CUTOVER CASMS_MAINTENANCE_ACKNOWLEDGED=NO \
  run_prepare_cutover "$T34_DIR" "${LOG_DIR}/T34.log" || T34_RC=$?
if [ "$T34_RC" -ne 0 ] && grep -q '^COREIAM_SEPAY_ENABLED=true$' "${T34_DIR}/app/.env"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T34: prepare-demo-cutover rejected missing maintenance ack (rc=${T34_RC}, .env untouched)"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T34: prepare-demo-cutover did not reject missing maintenance ack (rc=${T34_RC})"
fi

# T35: prepare-demo-cutover rejects missing backup/restore proof -> .env untouched
T35_DIR="${TMP_ROOT}/T35"; setup_sandbox "$T35_DIR"
sed -i 's/^COREIAM_SEPAY_ENABLED=false/COREIAM_SEPAY_ENABLED=true/' "${T35_DIR}/app/.env"
T35_RC=0
CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=PREPARE_DEMO_CUTOVER CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  run_prepare_cutover "$T35_DIR" "${LOG_DIR}/T35.log" || T35_RC=$?
if [ "$T35_RC" -ne 0 ] && grep -q 'no verified pre-cutover backup/restore proof' "${LOG_DIR}/T35.log" && grep -q '^COREIAM_SEPAY_ENABLED=true$' "${T35_DIR}/app/.env"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T35: prepare-demo-cutover rejected missing backup proof (rc=${T35_RC}, .env untouched)"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T35: prepare-demo-cutover did not reject missing backup proof (rc=${T35_RC})"
fi

# T36: prepare-demo-cutover blocked by recovery-failed-*.report -> .env untouched
T36_DIR="${TMP_ROOT}/T36"; setup_sandbox "$T36_DIR"
sed -i 's/^COREIAM_SEPAY_ENABLED=false/COREIAM_SEPAY_ENABLED=true/' "${T36_DIR}/app/.env"
seed_backup_proof "${T36_DIR}/pre-cutover"
printf 'PRIOR_RECOVERY_FAILED\n' > "${T36_DIR}/ckpt/recovery-failed-20261229.report"
T36_RC=0
CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=PREPARE_DEMO_CUTOVER CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  run_prepare_cutover "$T36_DIR" "${LOG_DIR}/T36.log" || T36_RC=$?
if [ "$T36_RC" -ne 0 ] && grep -q 'Unresolved prior recovery failure report' "${LOG_DIR}/T36.log" && grep -q '^COREIAM_SEPAY_ENABLED=true$' "${T36_DIR}/app/.env"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T36: prepare-demo-cutover blocked by recovery-failed marker (rc=${T36_RC}, .env untouched)"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T36: prepare-demo-cutover not blocked by recovery marker (rc=${T36_RC})"
fi

# T37: prepare-demo-cutover rejects production DB -> .env untouched
T37_DIR="${TMP_ROOT}/T37"; setup_sandbox "$T37_DIR"
write_valid_env "${T37_DIR}/app/.env" "casms_be01a_prod"
sed -i 's/^COREIAM_SEPAY_ENABLED=false/COREIAM_SEPAY_ENABLED=true/' "${T37_DIR}/app/.env"
seed_backup_proof "${T37_DIR}/pre-cutover" "casms_be01a_prod"
T37_RC=0
CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=PREPARE_DEMO_CUTOVER CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  run_prepare_cutover "$T37_DIR" "${LOG_DIR}/T37.log" || T37_RC=$?
if [ "$T37_RC" -ne 0 ] && grep -q 'NOT an approved demo database' "${LOG_DIR}/T37.log" && grep -q '^COREIAM_SEPAY_ENABLED=true$' "${T37_DIR}/app/.env"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T37: prepare-demo-cutover rejected production DB (rc=${T37_RC}, .env untouched)"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T37: prepare-demo-cutover did not reject production DB (rc=${T37_RC})"
fi

# T38: prepare-demo-cutover happy path — edits ONLY 2 keys, preserves all secrets, zero secret logs, zero DB/BE restarts
T38_DIR="${TMP_ROOT}/T38"; setup_sandbox "$T38_DIR"
sed -i 's/^COREIAM_SEPAY_ENABLED=false/COREIAM_SEPAY_ENABLED=true/' "${T38_DIR}/app/.env"
sed -i 's/^COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED/COREIAM_NOTIFICATIONS_MODE=SMTP_LIVE/' "${T38_DIR}/app/.env"
seed_backup_proof "${T38_DIR}/pre-cutover"
T38_RC=0
CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=PREPARE_DEMO_CUTOVER CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  run_prepare_cutover "$T38_DIR" "${LOG_DIR}/T38.log" || T38_RC=$?
if [ "$T38_RC" -eq 0 ] && \
   grep -q '^COREIAM_SEPAY_ENABLED=false$' "${T38_DIR}/app/.env" && \
   grep -q '^COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED$' "${T38_DIR}/app/.env" && \
   grep -q '^COREIAM_TOKEN_SECRET=test_token_secret_32bytes_minimum_value$' "${T38_DIR}/app/.env" && \
   ! grep -q 'test_token_secret_32bytes_minimum_value\|test_ddl_pass_only\|test_rt_pass_only' "${LOG_DIR}/T38.log" && \
   [ "$(cat "${T38_DIR}/compose_up_count")" = "0" ] && \
   grep -q '^DATABASE_MODIFIED=false$' "${T38_DIR}/ckpt/last-prepare-demo-cutover.env" && \
   grep -q '^BACKEND_RESTARTED=false$' "${T38_DIR}/ckpt/last-prepare-demo-cutover.env"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T38: prepare-demo-cutover updated ONLY 2 safety keys, preserved credentials, zero secret leaks, zero DB/BE restarts"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T38: prepare-demo-cutover happy path failed (rc=${T38_RC})"
  tail -n 15 "${LOG_DIR}/T38.log" | sed 's/^/       /'
fi

# T39: prepare-demo-cutover auto-rolls back .env if post-edit validation fails
T39_DIR="${TMP_ROOT}/T39"; setup_sandbox "$T39_DIR"
sed -i 's/^COREIAM_SEPAY_ENABLED=false/COREIAM_SEPAY_ENABLED=true/' "${T39_DIR}/app/.env"
sed -i 's/^COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED/COREIAM_NOTIFICATIONS_MODE=SMTP_LIVE/' "${T39_DIR}/app/.env"
T39_BEFORE_SHA="$(sha256sum "${T39_DIR}/app/.env" | awk '{print $1}')"
seed_backup_proof "${T39_DIR}/pre-cutover"
T39_RC=0
MOCK_FAIL_COMPOSE_CONFIG_AFTER_EDIT=1 CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=PREPARE_DEMO_CUTOVER CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  run_prepare_cutover "$T39_DIR" "${LOG_DIR}/T39.log" || T39_RC=$?
T39_AFTER_SHA="$(sha256sum "${T39_DIR}/app/.env" | awk '{print $1}')"
if [ "$T39_RC" -ne 0 ] && [ "$T39_BEFORE_SHA" = "$T39_AFTER_SHA" ] && grep -q 'ROLLBACK: Restored previous .env' "${LOG_DIR}/T39.log"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T39: prepare-demo-cutover auto-rolled back .env byte-for-byte on post-edit failure (rc=${T39_RC})"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T39: prepare-demo-cutover rollback failed (rc=${T39_RC}, before=${T39_BEFORE_SHA}, after=${T39_AFTER_SHA})"
fi

# T40: Workflow & SSM document static contract for prepare-demo-cutover
if grep -q 'prepare-demo-cutover' "${REPO_ROOT}/.github/workflows/provision-clean-core-demo.yml" && \
   grep -q 'PREPARE_DEMO_CUTOVER' "${REPO_ROOT}/.github/workflows/provision-clean-core-demo.yml" && \
   grep -q 'maintenance_ack' "${REPO_ROOT}/.github/workflows/provision-clean-core-demo.yml" && \
   grep -q 'environment: demo' "${REPO_ROOT}/.github/workflows/provision-clean-core-demo.yml" && \
   grep -q '"prepare-demo-cutover"' "${REPO_ROOT}/infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json" && \
   ! grep -q '"AWS-RunShellScript"' "${REPO_ROOT}/infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T40: Workflow & SSM document static contract verified for prepare-demo-cutover"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T40: Workflow or SSM document missing prepare-demo-cutover contract"
fi

# T41: .dump + .sha256 WITHOUT .restore-proof.env MUST be rejected (checksum alone != restore proof)
T41_DIR="${TMP_ROOT}/T41"; setup_sandbox "$T41_DIR"
sed -i 's/^COREIAM_SEPAY_ENABLED=false/COREIAM_SEPAY_ENABLED=true/' "${T41_DIR}/app/.env"
seed_backup_proof "${T41_DIR}/pre-cutover"
rm -f "${T41_DIR}/pre-cutover/"*.restore-proof.env
T41_RC=0
CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=PREPARE_DEMO_CUTOVER CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  run_prepare_cutover "$T41_DIR" "${LOG_DIR}/T41.log" || T41_RC=$?
if [ "$T41_RC" -ne 0 ] && grep -q 'restore-proof.env' "${LOG_DIR}/T41.log" && grep -q '^COREIAM_SEPAY_ENABLED=true$' "${T41_DIR}/app/.env"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T41: prepare-demo-cutover rejected .dump+.sha256 without .restore-proof.env (rc=${T41_RC})"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T41: prepare-demo-cutover wrongly accepted .dump+.sha256 without restore proof (rc=${T41_RC})"
fi

# T42: .restore-proof.env with wrong SOURCE_DB MUST be rejected
T42_DIR="${TMP_ROOT}/T42"; setup_sandbox "$T42_DIR"
sed -i 's/^COREIAM_SEPAY_ENABLED=false/COREIAM_SEPAY_ENABLED=true/' "${T42_DIR}/app/.env"
seed_backup_proof "${T42_DIR}/pre-cutover" "casms_be01a_demo_different_source"
T42_RC=0
CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=PREPARE_DEMO_CUTOVER CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  run_prepare_cutover "$T42_DIR" "${LOG_DIR}/T42.log" || T42_RC=$?
if [ "$T42_RC" -ne 0 ] && grep -q '^COREIAM_SEPAY_ENABLED=true$' "${T42_DIR}/app/.env"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T42: prepare-demo-cutover rejected restore proof from wrong SOURCE_DB (rc=${T42_RC})"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T42: prepare-demo-cutover did not reject wrong SOURCE_DB proof (rc=${T42_RC})"
fi

# T43: reset-demo-data.sh distinguishes PRE_BOOT_FLYWAY_VERSION=47 from POST_BOOT_FLYWAY_VERSION=48
s_t43() {
  mkdir -p "$1/app/be01a/src/main/resources/db/core-migration"
  touch "$1/app/be01a/src/main/resources/db/core-migration/V47__base.sql"
  touch "$1/app/be01a/src/main/resources/db/core-migration/V48__upgrade.sql"
}
c_t43() {
  grep -q '^PRE_BOOT_FLYWAY_VERSION=47$' "$1/ckpt/last-demo-reset.env" &&
  grep -q '^POST_BOOT_FLYWAY_VERSION=48$' "$1/ckpt/last-demo-reset.env" &&
  grep -q 'Verifying post-boot runtime Flyway V48' "$2"
}
run_case T43 "reset-demo-data.sh verifies pre-boot V47 baseline & dynamic post-boot V48 schema" 0 s_t43 c_t43

# ==============================================================================
# DATA-08: enable-demo-sepay regression tests (T44..T50)
# ==============================================================================
ACTIVE_V48_DB="casms_be01a_data03_demo_20261229_072503"

seed_sepay_env() {
  local f="$1"
  local db="${2:-${ACTIVE_V48_DB}}"
  write_valid_env "$f" "$db"
  cat >> "$f" <<'EOF'
COREIAM_SEPAY_API_KEY=sepay_test_api_key_redacted_32bytes
COREIAM_SEPAY_BANK_NAME=MBBank
COREIAM_SEPAY_ACCOUNT_NUMBER=0123456789
COREIAM_SEPAY_ACCOUNT_NAME=CONG TY OCEVIE DEMO
EOF
}

run_enable_sepay() {
  local d="$1"; local log="$2"
  local bp="${d}/bin"
  if command -v cygpath >/dev/null 2>&1; then bp="$(cygpath -u "$bp")"; fi
  (
    export PATH="${bp}:${PATH}"
    export MOCK_STATE_DIR="${d}"
    export MOCK_ENV_FILE="${d}/app/.env"
    export CASMS_APP_DIR="${d}/app"
    export CASMS_CHECKPOINT_DIR="${d}/ckpt"
    export CASMS_PRE_CUTOVER_BACKUP_DIR="${d}/pre-cutover"
    export CASMS_EXPECTED_ACTIVE_DB="${ACTIVE_V48_DB}"
    export CASMS_SEPAY_READY_POLLS=2
    export CASMS_SEPAY_READY_SLEEP=0
    bash "${d}/app/scripts/provision-clean-core.sh" --mode=enable-demo-sepay \
      --env-file="${d}/app/.env" --compose-file="${d}/app/docker-compose.yml"
  ) >"$log" 2>&1
}

# T44: enable-demo-sepay happy path — flips ONLY COREIAM_SEPAY_ENABLED=true, keeps JDBC/credentials/FAIL_CLOSED, restarts ONLY backend, verifies transactionReady=true
T44_DIR="${TMP_ROOT}/T44"; setup_sandbox "$T44_DIR"
seed_sepay_env "${T44_DIR}/app/.env" "${ACTIVE_V48_DB}"
printf '%s\n' "${ACTIVE_V48_DB}" > "${T44_DIR}/active_container_db"
seed_backup_proof "${T44_DIR}/pre-cutover" "${ACTIVE_V48_DB}"
T44_RC=0
MOCK_SEPAY_PUBLIC_TX_READY=1 CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_SEPAY CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  run_enable_sepay "$T44_DIR" "${LOG_DIR}/T44.log" || T44_RC=$?
if [ "$T44_RC" -eq 0 ] && \
   grep -q '^COREIAM_SEPAY_ENABLED=true$' "${T44_DIR}/app/.env" && \
   grep -q '^COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED$' "${T44_DIR}/app/.env" && \
   grep -q "^COREIAM_DATABASE_NAME=${ACTIVE_V48_DB}$" "${T44_DIR}/app/.env" && \
   ! grep -q 'sepay_test_api_key_redacted_32bytes\|test_token_secret_32bytes_minimum_value' "${LOG_DIR}/T44.log" && \
   [ "$(cat "${T44_DIR}/compose_up_count")" = "1" ] && \
   grep -q '^COREIAM_SEPAY_ENABLED=true$' "${T44_DIR}/ckpt/last-enable-demo-sepay.env" && \
   grep -q '^DATABASE_MODIFIED=false$' "${T44_DIR}/ckpt/last-enable-demo-sepay.env"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T44: enable-demo-sepay updated ONLY COREIAM_SEPAY_ENABLED=true, kept DB/credentials/FAIL_CLOSED, zero secret leaks, verified transactionReady=true"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T44: enable-demo-sepay happy path failed (rc=${T44_RC})"
  tail -n 20 "${LOG_DIR}/T44.log" | sed 's/^/       /'
fi

# T45: enable-demo-sepay rejects missing confirmation / maintenance_ack
T45_DIR="${TMP_ROOT}/T45"; setup_sandbox "$T45_DIR"
seed_sepay_env "${T45_DIR}/app/.env" "${ACTIVE_V48_DB}"
printf '%s\n' "${ACTIVE_V48_DB}" > "${T45_DIR}/active_container_db"
seed_backup_proof "${T45_DIR}/pre-cutover" "${ACTIVE_V48_DB}"
T45_RC=0
CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=WRONG CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  run_enable_sepay "$T45_DIR" "${LOG_DIR}/T45.log" || T45_RC=$?
if [ "$T45_RC" -ne 0 ] && grep -q '^COREIAM_SEPAY_ENABLED=false$' "${T45_DIR}/app/.env"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T45: enable-demo-sepay rejected invalid confirmation (rc=${T45_RC}, .env untouched)"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T45: enable-demo-sepay did not reject invalid confirmation (rc=${T45_RC})"
fi

# T46: enable-demo-sepay rejects wrong active database (must match casms_be01a_data03_demo_20261229_072503)
T46_DIR="${TMP_ROOT}/T46"; setup_sandbox "$T46_DIR"
seed_sepay_env "${T46_DIR}/app/.env" "casms_be01a_demo"
printf 'casms_be01a_demo\n' > "${T46_DIR}/active_container_db"
seed_backup_proof "${T46_DIR}/pre-cutover" "casms_be01a_demo"
T46_RC=0
CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_SEPAY CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  run_enable_sepay "$T46_DIR" "${LOG_DIR}/T46.log" || T46_RC=$?
if [ "$T46_RC" -ne 0 ] && grep -q 'does not match expected active V48 demo database' "${LOG_DIR}/T46.log" && grep -q '^COREIAM_SEPAY_ENABLED=false$' "${T46_DIR}/app/.env"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T46: enable-demo-sepay rejected wrong active database (rc=${T46_RC}, .env untouched)"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T46: enable-demo-sepay did not reject wrong active DB (rc=${T46_RC})"
fi

# T47: enable-demo-sepay rejects open transactable historical hold (open_holds > 0)
T47_DIR="${TMP_ROOT}/T47"; setup_sandbox "$T47_DIR"
seed_sepay_env "${T47_DIR}/app/.env" "${ACTIVE_V48_DB}"
printf '%s\n' "${ACTIVE_V48_DB}" > "${T47_DIR}/active_container_db"
seed_backup_proof "${T47_DIR}/pre-cutover" "${ACTIVE_V48_DB}"
T47_RC=0
MOCK_OPEN_HOLDS=2 CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_SEPAY CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  run_enable_sepay "$T47_DIR" "${LOG_DIR}/T47.log" || T47_RC=$?
if [ "$T47_RC" -ne 0 ] && grep -q 'detected transactable historical holds' "${LOG_DIR}/T47.log" && grep -q '^COREIAM_SEPAY_ENABLED=false$' "${T47_DIR}/app/.env"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T47: enable-demo-sepay blocked when open historical hold detected (rc=${T47_RC})"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T47: enable-demo-sepay did not block on open historical hold (rc=${T47_RC})"
fi

# T48: enable-demo-sepay rejects missing SePay credentials (blank COREIAM_SEPAY_API_KEY)
T48_DIR="${TMP_ROOT}/T48"; setup_sandbox "$T48_DIR"
write_valid_env "${T48_DIR}/app/.env" "${ACTIVE_V48_DB}"
printf '%s\n' "${ACTIVE_V48_DB}" > "${T48_DIR}/active_container_db"
seed_backup_proof "${T48_DIR}/pre-cutover" "${ACTIVE_V48_DB}"
T48_RC=0
CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_SEPAY CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  run_enable_sepay "$T48_DIR" "${LOG_DIR}/T48.log" || T48_RC=$?
if [ "$T48_RC" -ne 0 ] && grep -q 'Missing required SePay configuration' "${LOG_DIR}/T48.log" && grep -q '^COREIAM_SEPAY_ENABLED=false$' "${T48_DIR}/app/.env"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T48: enable-demo-sepay rejected missing SePay credentials (rc=${T48_RC})"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T48: enable-demo-sepay did not reject missing SePay credentials (rc=${T48_RC})"
fi

# T49: enable-demo-sepay auto-rolls back ONLY SePay + restarts backend + verifies live container state on txReady=false (stays on active DB!)
T49_DIR="${TMP_ROOT}/T49"; setup_sandbox "$T49_DIR"
seed_sepay_env "${T49_DIR}/app/.env" "${ACTIVE_V48_DB}"
printf '%s\n' "${ACTIVE_V48_DB}" > "${T49_DIR}/active_container_db"
seed_backup_proof "${T49_DIR}/pre-cutover" "${ACTIVE_V48_DB}"
T49_BEFORE_SHA="$(sha256sum "${T49_DIR}/app/.env" | awk '{print $1}')"
T49_RC=0
MOCK_SEPAY_PUBLIC_TX_READY=0 CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_SEPAY CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  run_enable_sepay "$T49_DIR" "${LOG_DIR}/T49.log" || T49_RC=$?
T49_AFTER_SHA="$(sha256sum "${T49_DIR}/app/.env" | awk '{print $1}')"
if [ "$T49_RC" -ne 0 ] && \
   [ "$T49_BEFORE_SHA" = "$T49_AFTER_SHA" ] && \
   grep -q '^COREIAM_SEPAY_ENABLED=false$' "${T49_DIR}/app/.env" && \
   grep -q "^COREIAM_DATABASE_NAME=${ACTIVE_V48_DB}$" "${T49_DIR}/app/.env" && \
   [ "$(cat "${T49_DIR}/active_container_sepay")" = "false" ] && \
   [ "$(cat "${T49_DIR}/active_container_db")" = "${ACTIVE_V48_DB}" ] && \
   [ "$(cat "${T49_DIR}/compose_up_count")" = "2" ] && \
   grep -q 'ROLLBACK_COMPLETE: SePay reverted on active DB' "${LOG_DIR}/T49.log" && \
   ! ls "${T49_DIR}/ckpt/"recovery-failed-*.report >/dev/null 2>&1; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T49: enable-demo-sepay auto-rolled back SePay & verified live container state (sepay=false, db=${ACTIVE_V48_DB}, 0 recovery markers)"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T49: enable-demo-sepay rollback failed (rc=${T49_RC}, up_cnt=$(cat "${T49_DIR}/compose_up_count"), sepay=$(cat "${T49_DIR}/active_container_sepay"))"
  tail -n 20 "${LOG_DIR}/T49.log" | sed 's/^/       /'
fi

# T50: Workflow & SSM document static contract for enable-demo-sepay + zero DB gate test bypass in runtime
if grep -q 'enable-demo-sepay' "${REPO_ROOT}/.github/workflows/provision-clean-core-demo.yml" && \
   grep -q 'ENABLE_DEMO_SEPAY' "${REPO_ROOT}/.github/workflows/provision-clean-core-demo.yml" && \
   grep -q '"enable-demo-sepay"' "${REPO_ROOT}/infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json" && \
   grep -q 'casms_be01a_data03_demo_20261229_072503' "${REPO_ROOT}/infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json" && \
   ! grep -q '"AWS-RunShellScript"' "${REPO_ROOT}/infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json" && \
   ! grep -q 'CASMS_SKIP_DB_GATE_FOR_TEST' "${REPO_ROOT}/scripts/provision-clean-core.sh"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T50: Workflow & SSM static contract verified + zero CASMS_SKIP_DB_GATE_FOR_TEST in provision-clean-core.sh"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T50: Static contract or DB gate bypass check failed"
fi

# T51: Stale exported shell env across ALL 4 groups (COREIAM_, SPRING_, CASMS_WEATHER_, POSTGRES_) must NOT override --env-file on forward OR rollback compose up
T51_DIR="${TMP_ROOT}/T51"; setup_sandbox "$T51_DIR"
seed_sepay_env "${T51_DIR}/app/.env" "${ACTIVE_V48_DB}"
printf '%s\n' "${ACTIVE_V48_DB}" > "${T51_DIR}/active_container_db"
seed_backup_proof "${T51_DIR}/pre-cutover" "${ACTIVE_V48_DB}"
T51_RC=0
COREIAM_SEPAY_ENABLED=false \
SPRING_PROFILES_ACTIVE=stale_override \
CASMS_WEATHER_MONITOR_ENABLED=true \
POSTGRES_SUPERUSER_PASSWORD=stale_override \
MOCK_SEPAY_PUBLIC_TX_READY=1 CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_SEPAY CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  run_enable_sepay "$T51_DIR" "${LOG_DIR}/T51.log" || T51_RC=$?
T51_RB_DIR="${TMP_ROOT}/T51_rb"; setup_sandbox "$T51_RB_DIR"
seed_sepay_env "${T51_RB_DIR}/app/.env" "${ACTIVE_V48_DB}"
printf '%s\n' "${ACTIVE_V48_DB}" > "${T51_RB_DIR}/active_container_db"
seed_backup_proof "${T51_RB_DIR}/pre-cutover" "${ACTIVE_V48_DB}"
T51_RB_RC=0
COREIAM_SEPAY_ENABLED=true \
SPRING_PROFILES_ACTIVE=stale_override \
CASMS_WEATHER_MONITOR_ENABLED=true \
POSTGRES_SUPERUSER_PASSWORD=stale_override \
MOCK_SEPAY_PUBLIC_TX_READY=0 CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_SEPAY CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  run_enable_sepay "$T51_RB_DIR" "${LOG_DIR}/T51_rb.log" || T51_RB_RC=$?
if [ "$T51_RC" -eq 0 ] && \
   [ "$(cat "${T51_DIR}/active_container_sepay")" = "true" ] && \
   [ ! -s "${T51_DIR}/leaked_compose_env" ] && \
   [ "$T51_RB_RC" -ne 0 ] && \
   [ "$(cat "${T51_RB_DIR}/active_container_sepay")" = "false" ] && \
   [ ! -s "${T51_RB_DIR}/leaked_compose_env" ]; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T51: All 4 exported env groups (COREIAM_, SPRING_, CASMS_WEATHER_, POSTGRES_) sanitized on BOTH forward and rollback compose up"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T51: Shell env override leaked (fwd_rc=${T51_RC}, fwd_leaked=$(tr '\n' ',' < "${T51_DIR}/leaked_compose_env" 2>/dev/null), rb_rc=${T51_RB_RC}, rb_leaked=$(tr '\n' ',' < "${T51_RB_DIR}/leaked_compose_env" 2>/dev/null))"
  tail -n 15 "${LOG_DIR}/T51.log" | sed 's/^/       /'
  tail -n 15 "${LOG_DIR}/T51_rb.log" | sed 's/^/       /'
fi

# T52: Rollback restart failure MUST NOT print ROLLBACK_COMPLETE, MUST write recovery-failed-*.report & block subsequent ops
T52_DIR="${TMP_ROOT}/T52"; setup_sandbox "$T52_DIR"
seed_sepay_env "${T52_DIR}/app/.env" "${ACTIVE_V48_DB}"
printf '%s\n' "${ACTIVE_V48_DB}" > "${T52_DIR}/active_container_db"
seed_backup_proof "${T52_DIR}/pre-cutover" "${ACTIVE_V48_DB}"
T52_RC=0
MOCK_SEPAY_PUBLIC_TX_READY=0 MOCK_FAIL_RECOVERY_COMPOSE_UP=1 CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_SEPAY CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  run_enable_sepay "$T52_DIR" "${LOG_DIR}/T52.log" || T52_RC=$?
T52_NEXT_RC=0
MOCK_SEPAY_PUBLIC_TX_READY=1 CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_SEPAY CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  run_enable_sepay "$T52_DIR" "${LOG_DIR}/T52_next.log" || T52_NEXT_RC=$?
if [ "$T52_RC" -ne 0 ] && \
   ! grep -q 'ROLLBACK_COMPLETE' "${LOG_DIR}/T52.log" && \
   grep -q 'ROLLBACK_FAILED' "${LOG_DIR}/T52.log" && \
   ls "${T52_DIR}/ckpt/"recovery-failed-enable-demo-sepay-*.report >/dev/null 2>&1 && \
   [ "$T52_NEXT_RC" -ne 0 ] && \
   grep -q 'Unresolved prior recovery failure report' "${LOG_DIR}/T52_next.log"; then
  PASS_CNT=$((PASS_CNT + 1))
  echo "[PASS] T52: Rollback restart failure omitted ROLLBACK_COMPLETE, persisted recovery-failed marker & blocked subsequent op"
else
  FAIL_CNT=$((FAIL_CNT + 1))
  echo "[FAIL] T52: Rollback failure handling did not persist marker or block next op (rc=${T52_RC}, next_rc=${T52_NEXT_RC})"
  tail -n 15 "${LOG_DIR}/T52.log" | sed 's/^/       /'
  tail -n 10 "${LOG_DIR}/T52_next.log" | sed 's/^/       /'
fi

echo "=== SUMMARY: PASS=${PASS_CNT}, FAIL=${FAIL_CNT} ==="
[ "$FAIL_CNT" -eq 0 ]
