#!/usr/bin/env bash
# ==============================================================================
# CASMS Clean Core — WEATHER-ACTIVATE-01 Shell Regression Suite
# Tests BOTH scripts/provision-clean-core.sh (--mode=enable-demo-weather)
# AND infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json (self-contained D05 path).
# ==============================================================================
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PROV_SCRIPT="${REPO_ROOT}/scripts/provision-clean-core.sh"
SSM_DOC="${REPO_ROOT}/infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json"
WF_FILE="${REPO_ROOT}/.github/workflows/provision-clean-core-demo.yml"

WORK_DIR="$(mktemp -d)"
trap 'rm -rf "${WORK_DIR}"' EXIT

SSM_SCRIPT="${WORK_DIR}/ssm-enable-weather.sh"

# T00: Static JSON, workflow, bash -n & single {{ Mode }} interpolation check
python3 - "${SSM_DOC}" "${WF_FILE}" "${SSM_SCRIPT}" <<'PYEOF'
import json, re, sys
ssm_path, wf_path, out_path = sys.argv[1:4]
raw = open(ssm_path, encoding="utf-8").read()
braces = re.findall(r"\{\{[^}]+\}\}", raw)
assert braces == ["{{ Mode }}"], f"Unexpected braces in SSM doc: {braces}"
doc = json.loads(raw)
assert "enable-demo-weather" in doc["parameters"]["Mode"]["allowedValues"]
script = "\n".join(doc["mainSteps"][0]["inputs"]["runCommand"]) + "\n"
assert "AWS-RunShellScript" not in script
script = script.replace("{{ Mode }}", "enable-demo-weather")
open(out_path, "w", encoding="utf-8", newline="\n").write(script)

wf = open(wf_path, encoding="utf-8").read()
assert "enable-demo-weather" in wf
assert "ENABLE_DEMO_WEATHER" in wf
assert "maintenance_ack" in wf
print("PASS [WA00_static_ssm_and_workflow_contract]")
PYEOF

bash -n "${PROV_SCRIPT}"
bash -n "${SSM_SCRIPT}"

# Build mock toolchain (sudo, docker, curl)
MOCK_BIN="${WORK_DIR}/bin"
mkdir -p "${MOCK_BIN}"

cat > "${MOCK_BIN}/sudo" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
if [ "${1:-}" = "-u" ]; then shift 2; fi
exec "$@"
EOF
chmod +x "${MOCK_BIN}/sudo"

cat > "${MOCK_BIN}/curl" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
state_dir="${MOCK_STATE_DIR}"
count_file="${state_dir}/curl_count"
cnt=0
[ -f "${count_file}" ] && cnt="$(cat "${count_file}")"
cnt=$((cnt + 1))
echo "${cnt}" > "${count_file}"
url="${!#}"
if [ "${MOCK_FAIL_ALL_HEALTH:-0}" = "1" ]; then
  printf '503'
  exit 0
fi
if [ "${MOCK_FAIL_FIRST_RECREATE_HEALTH:-0}" = "1" ] && [ -f "${state_dir}/recreated_once" ] && [ ! -f "${state_dir}/recreated_twice" ]; then
  printf '503'
  exit 0
fi
printf '200'
EOF
chmod +x "${MOCK_BIN}/curl"

cat > "${MOCK_BIN}/docker" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
state_dir="${MOCK_STATE_DIR}"
log_file="${state_dir}/docker.log"
cmd="${1:-}"; shift || true
echo "DOCKER ${cmd} $*" >> "${log_file}"
case "${cmd}" in
  compose)
    # Record compose args; verify shell env did NOT override .env
    if [ "${1:-}" = "-f" ]; then shift 2; fi
    env_file=""
    if [ "${1:-}" = "--env-file" ]; then env_file="$2"; shift 2; fi
    sub="${1:-}"; shift || true
    if [ "${sub}" = "config" ]; then
      exit 0
    fi
    if [ "${sub}" = "up" ]; then
      echo "COMPOSE_UP $*" >> "${log_file}"
      echo "SHELL_W_MON=${CASMS_WEATHER_MONITOR_ENABLED:-UNSET}" >> "${log_file}"
      if [ -f "${state_dir}/recreated_once" ]; then
        touch "${state_dir}/recreated_twice"
        if [ "${MOCK_FAIL_ROLLBACK_UP:-0}" = "1" ]; then
          echo "ERROR: simulated rollback compose up failure" >&2
          exit 1
        fi
      else
        touch "${state_dir}/recreated_once"
      fi
      # Update container env snapshot from env_file (simulating real compose recreate)
      if [ -n "${env_file}" ] && [ -f "${env_file}" ]; then
        cp "${env_file}" "${state_dir}/container.env"
      fi
      exit 0
    fi
    ;;
  inspect)
    # Support both -f format and full JSON inspect
    fmt=""
    while [ $# -gt 0 ]; do
      case "$1" in
        --type) shift 2 ;;
        -f) fmt="$2"; shift 2 ;;
        *) shift ;;
      esac
    done
    if [ -n "${fmt}" ]; then
      echo "true|healthy"
      exit 0
    fi
    python3 - "${state_dir}/container.env" "${MOCK_IMAGE_ID:-sha256:img_v52_fixed}" <<'PYEOF'
import json, sys
env_list = []
for raw in open(sys.argv[1], encoding="utf-8"):
    s = raw.strip()
    if s and not s.startswith("#") and "=" in s:
        env_list.append(s)
out = [{
    "Image": sys.argv[2],
    "State": {"Running": True, "Health": {"Status": "healthy"}},
    "Config": {"Env": env_list, "Labels": {"org.casms.source_digest": "2256b10d"}}
}]
print(json.dumps(out))
PYEOF
    ;;
  exec)
    if [ "${1:-}" = "-i" ]; then shift; fi
    container="${1:-}"; shift
    sub="${1:-}"; shift || true
    echo "EXEC ${container} ${sub}" >> "${log_file}"
    if [ "${sub}" = "psql" ]; then
      echo "${MOCK_FW_RESULT:-52|0|107}"
    fi
    ;;
  info|version)
    exit 0
    ;;
esac
EOF
chmod +x "${MOCK_BIN}/docker"

make_fixture() {
  local name="$1"
  local env_text="$2"
  local dir="${WORK_DIR}/${name}"
  mkdir -p "${dir}/app/scripts" "${dir}/app/be01a" "${dir}/cp" "${dir}/state"
  cat > "${dir}/app/docker-compose.yml" <<'YAML'
services:
  backend:
    image: casms-backend:latest
YAML
  printf '%s\n' "${env_text}" > "${dir}/app/.env"
  chmod 600 "${dir}/app/.env"
  cp "${dir}/app/.env" "${dir}/state/container.env"
  echo "${dir}"
}

BASE_DEMO_ENV=$'POSTGRES_SUPERUSER_PASSWORD=supersecret_pg\nCOREIAM_DATABASE_NAME=casms_be01a_data03_demo_20261229_072503\nCOREIAM_JDBC_URL=jdbc:postgresql://casms-db:5432/casms_be01a_data03_demo_20261229_072503\nCOREIAM_DDL_USER=casms_be01a_ddl\nCOREIAM_DDL_PASSWORD=supersecret_ddl\nCOREIAM_RUNTIME_USER=casms_be01a_runtime\nCOREIAM_RUNTIME_PASSWORD=supersecret_rt\nCOREIAM_TOKEN_SECRET=supersecret_jwt_0123456789abcdef\nCOREIAM_OFFLINE_SNAPSHOT_SIGNING_KEY_ID=casms-ed25519-v1\nCOREIAM_OFFLINE_SNAPSHOT_SIGNING_PRIVATE_KEY=supersecret_priv\nCOREIAM_OFFLINE_SNAPSHOT_SIGNING_PUBLIC_KEY=pub_key_123\nCOREIAM_SEPAY_ENABLED=true\nCOREIAM_SEPAY_API_KEY=supersecret_sepay\nCOREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED\nCOREIAM_SMTP_PASSWORD=supersecret_smtp\nCASMS_WEATHER_MONITOR_ENABLED=false\nCASMS_WEATHER_OPEN_METEO_ENABLED=false\nCASMS_WEATHER_ALERT_EMAIL_ENABLED=false'

run_prov() {
  local dir="$1" expect_rc="$2" label="$3"; shift 3
  local out="${dir}/out.log"
  set +e
  PATH="${MOCK_BIN}:${PATH}" \
  MOCK_STATE_DIR="${dir}/state" \
  CASMS_APP_DIR="${dir}/app" \
  CASMS_CHECKPOINT_DIR="${dir}/cp" \
  CASMS_PUBLIC_API_URL="https://fcraft.io.vn/api/public/cruises" \
  CASMS_WEATHER_HEALTH_WAIT_SECONDS=4 \
  "$@" \
  bash "${PROV_SCRIPT}" --mode=enable-demo-weather >"${out}" 2>&1
  local rc=$?
  set -e
  if [ "${rc}" -ne "${expect_rc}" ]; then
    echo "FAIL [${label}]: expected exit=${expect_rc}, got=${rc}" >&2
    cat "${out}" >&2
    exit 1
  fi
  echo "PASS [${label}] (exit=${rc})"
}

# WA01: Wrong confirmation & missing maintenance_ack -> FAIL CLOSED
d="$(make_fixture WA01_bad_confirm "${BASE_DEMO_ENV}")"
run_prov "${d}" 1 "WA01A_bad_confirmation" env CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=WRONG CASMS_MAINTENANCE_ACKNOWLEDGED=YES
run_prov "${d}" 1 "WA01B_missing_maint_ack" env CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_WEATHER CASMS_MAINTENANCE_ACKNOWLEDGED=NO

# WA02: Non-demo target DB (production) -> FAIL CLOSED
PROD_ENV="${BASE_DEMO_ENV//casms_be01a_data03_demo_20261229_072503/casms_be01a_prod}"
d="$(make_fixture WA02_prod_db "${PROD_ENV}")"
run_prov "${d}" 1 "WA02_non_demo_db_rejected" env CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_WEATHER CASMS_MAINTENANCE_ACKNOWLEDGED=YES

# WA03: Shared casms-ops.lock contention -> FAIL CLOSED
d="$(make_fixture WA03_lock "${BASE_DEMO_ENV}")"
mkdir -p "${d}/cp/casms-ops.lock"
echo "other pid=999" > "${d}/cp/casms-ops.lock/owner"
run_prov "${d}" 1 "WA03_lock_contention" env CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_WEATHER CASMS_MAINTENANCE_ACKNOWLEDGED=YES

# WA04: Happy path + shell env override immunity + SePay/datasource/DB preserved + no DB restart + zero secrets leaked
d="$(make_fixture WA04_happy "${BASE_DEMO_ENV}")"
run_prov "${d}" 0 "WA04_happy_path" env \
  CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_WEATHER CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  CASMS_WEATHER_MONITOR_ENABLED=false
grep -q '^WEATHER_ACTIVATION_STATUS=ENABLED_VERIFIED$' "${d}/out.log"
grep -q '^CASMS_WEATHER_MONITOR_ENABLED=true$' "${d}/app/.env"
grep -q '^CASMS_WEATHER_OPEN_METEO_ENABLED=true$' "${d}/app/.env"
grep -q '^CASMS_WEATHER_ALERT_EMAIL_ENABLED=false$' "${d}/app/.env"
grep -q '^COREIAM_SEPAY_ENABLED=true$' "${d}/app/.env"
grep -q '^COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED$' "${d}/app/.env"
grep -q '^COMPOSE_UP -d --no-deps --no-build --force-recreate backend$' "${d}/state/docker.log"
grep -q '^SHELL_W_MON=UNSET$' "${d}/state/docker.log"
if grep -Eq 'casms-db.*(restart|stop|up)' "${d}/state/docker.log"; then
  echo "FAIL [WA04]: DB container must never be restarted" >&2; exit 1
fi
if grep -Eq 'supersecret_pg|supersecret_ddl|supersecret_rt|supersecret_jwt|supersecret_priv|supersecret_sepay|supersecret_smtp' "${d}/out.log"; then
  echo "FAIL [WA04]: secret leaked in stdout/stderr" >&2; exit 1
fi
echo "PASS [WA04B_no_db_restart_sepay_preserved_no_secrets]"

# WA05: Idempotent no-op when already enabled
rm -f "${d}/state/docker.log"
run_prov "${d}" 0 "WA05_idempotent_noop" env CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_WEATHER CASMS_MAINTENANCE_ACKNOWLEDGED=YES
grep -q '^IDEMPOTENT_NOOP=true$' "${d}/out.log"
grep -q '^WEATHER_ACTIVATION_STATUS=ALREADY_ENABLED$' "${d}/out.log"
if grep -q 'COMPOSE_UP' "${d}/state/docker.log"; then
  echo "FAIL [WA05]: idempotent no-op must not recreate container" >&2; exit 1
fi
echo "PASS [WA05B_idempotent_zero_recreate]"

# WA06: Duplicate key in .env -> FAIL CLOSED
DUP_ENV="${BASE_DEMO_ENV}"$'\nCASMS_WEATHER_MONITOR_ENABLED=false'
d="$(make_fixture WA06_dup "${DUP_ENV}")"
run_prov "${d}" 3 "WA06_duplicate_env_key_rejected" env CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_WEATHER CASMS_MAINTENANCE_ACKNOWLEDGED=YES
grep -q "Duplicate key 'CASMS_WEATHER_MONITOR_ENABLED'" "${d}/out.log"

# WA07: Health check fail -> automatic rollback succeeds, .env restored, zero recovery marker
d="$(make_fixture WA07_rollback_ok "${BASE_DEMO_ENV}")"
run_prov "${d}" 1 "WA07_health_fail_auto_rollback" env \
  CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_WEATHER CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  MOCK_FAIL_FIRST_RECREATE_HEALTH=1
grep -q '^WEATHER_ACTIVATION_ROLLBACK=COMPLETE$' "${d}/out.log"
grep -q '^CASMS_WEATHER_MONITOR_ENABLED=false$' "${d}/app/.env"
grep -q '^CASMS_WEATHER_OPEN_METEO_ENABLED=false$' "${d}/app/.env"
if compgen -G "${d}/cp/recovery-failed-*.report" >/dev/null; then
  echo "FAIL [WA07]: unexpected recovery-failed report written after clean rollback" >&2; exit 1
fi
echo "PASS [WA07B_rollback_restored_env_no_marker]"

# WA08: Rollback fails -> canonical recovery-failed-*.report written and blocks subsequent run
d="$(make_fixture WA08_rollback_fail "${BASE_DEMO_ENV}")"
run_prov "${d}" 1 "WA08A_rollback_fail_writes_marker" env \
  CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_WEATHER CASMS_MAINTENANCE_ACKNOWLEDGED=YES \
  MOCK_FAIL_ALL_HEALTH=1 MOCK_FAIL_ROLLBACK_UP=1
REC_REPORT="$(compgen -G "${d}/cp/recovery-failed-enable-demo-weather-*.report" | head -n1 || true)"
test -n "${REC_REPORT}" && test -f "${REC_REPORT}"
grep -q '^RECOVERY_REQUIRED=true$' "${REC_REPORT}"
run_prov "${d}" 1 "WA08B_recovery_marker_blocks_next_run" env \
  CASMS_PROVISION_TARGET_ENV=demo CASMS_PROVISION_CONFIRMATION=ENABLE_DEMO_WEATHER CASMS_MAINTENANCE_ACKNOWLEDGED=YES
grep -q 'Unresolved prior recovery failure report' "${d}/out.log"

# WA09: Self-contained SSM Document path (D05: when EC2 does not have updated provision-clean-core.sh)
d="$(make_fixture WA09_ssm_self_contained "${BASE_DEMO_ENV}")"
set +e
PATH="${MOCK_BIN}:${PATH}" \
MOCK_STATE_DIR="${d}/state" \
CASMS_TEST_APP_DIR="${d}/app" \
CASMS_TEST_CHECKPOINT_DIR="${d}/cp" \
CASMS_PUBLIC_API_URL="https://fcraft.io.vn/api/public/cruises" \
CASMS_WEATHER_HEALTH_WAIT_SECONDS=4 \
bash "${SSM_SCRIPT}" >"${d}/out.log" 2>&1
rc_wa09=$?
set -e
if [ "${rc_wa09}" -ne 0 ]; then
  echo "FAIL [WA09_ssm_self_contained]: exit=${rc_wa09}" >&2
  cat "${d}/out.log" >&2
  exit 1
fi
grep -q '^SCRIPT_PROVENANCE=SSM_SELF_CONTAINED' "${d}/out.log"
grep -q '^WEATHER_ACTIVATION_STATUS=ENABLED_VERIFIED$' "${d}/out.log"
grep -q '^CASMS_WEATHER_MONITOR_ENABLED=true$' "${d}/app/.env"
grep -q '^COREIAM_SEPAY_ENABLED=true$' "${d}/app/.env"
if grep -Eq 'supersecret_ddl|supersecret_jwt|supersecret_sepay|supersecret_smtp' "${d}/out.log"; then
  echo "FAIL [WA09]: secret leaked" >&2; exit 1
fi
echo "PASS [WA09_ssm_self_contained_d05_provenance]"

echo "=== ALL WEATHER ACTIVATION CONTRACT TESTS PASSED (14/14) ==="
