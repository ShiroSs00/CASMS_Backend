#!/usr/bin/env bash
# ==============================================================================
# CASMS Clean Core — Fleet Audit & Backup-Only SSM Contract & Edge-Case Tests
# Extracts and executes the EXACT runCommand scripts from:
#   - infra/aws-ssm/CASMS-BackupDemoDbOnly.json
#   - infra/aws-ssm/CASMS-FleetReadOnlyAudit.json
# and verifies .github/workflows/fleet-demo-backup-and-audit.yml timeout/polling.
# ==============================================================================
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BACKUP_DOC="${REPO_ROOT}/infra/aws-ssm/CASMS-BackupDemoDbOnly.json"
AUDIT_DOC="${REPO_ROOT}/infra/aws-ssm/CASMS-FleetReadOnlyAudit.json"
WORKFLOW_FILE="${REPO_ROOT}/.github/workflows/fleet-demo-backup-and-audit.yml"

WORK_DIR="$(mktemp -d)"
trap 'rm -rf "${WORK_DIR}"' EXIT

BACKUP_SCRIPT="${WORK_DIR}/backup.sh"
AUDIT_SCRIPT="${WORK_DIR}/audit.sh"

# 1. Static JSON, bash -n, zero Go-template {{...}}, timeout & polling contract check
python3 - "${BACKUP_DOC}" "${AUDIT_DOC}" "${WORKFLOW_FILE}" "${BACKUP_SCRIPT}" "${AUDIT_SCRIPT}" <<'PYEOF'
import json, re, sys
backup_doc, audit_doc, wf_path, backup_out, audit_out = sys.argv[1:6]

for path, out_path, min_timeout in [
    (backup_doc, backup_out, 1800),
    (audit_doc, audit_out, 300),
]:
    with open(path, encoding="utf-8") as fh:
        raw = fh.read()
    assert "{{" not in raw and "}}" not in raw, f"Forbidden Go/SSM template braces in {path}"
    assert "AWS-RunShellScript" not in raw, f"Forbidden AWS-RunShellScript in {path}"
    data = json.loads(raw)
    step = data["mainSteps"][0]["inputs"]
    t_sec = int(step["timeoutSeconds"])
    assert t_sec >= min_timeout, f"{path} timeoutSeconds={t_sec} < {min_timeout}"
    script = "\n".join(step["runCommand"]) + "\n"
    with open(out_path, "w", encoding="utf-8", newline="\n") as out:
        out.write(script)

with open(wf_path, encoding="utf-8") as fh:
    wf = fh.read()

tm = re.search(r"timeout-minutes:\s*(\d+)", wf)
assert tm and int(tm.group(1)) >= 45, f"Workflow timeout-minutes must be >= 45"
mp = re.search(r"CASMS-BackupDemoDbOnly[\s\S]*?DELIVERY_TIMEOUT=(\d+)[\s\S]*?MAX_POLLS=(\d+)", wf)
assert mp, "Could not parse backup-only DELIVERY_TIMEOUT and MAX_POLLS"
delivery = int(mp.group(1))
polls = int(mp.group(2))
assert polls * 10 >= 2250, f"Poll window {polls*10}s < 2250s"
assert polls * 10 > delivery + 1800, f"Poll window {polls*10}s must exceed delivery({delivery})+exec(1800)"
print(f"PASS [T00] Static SSM JSON, zero Go-template, timeout({tm.group(1)}m) & polling({polls*10}s > {delivery+1800}s)")
PYEOF

bash -n "${BACKUP_SCRIPT}"
bash -n "${AUDIT_SCRIPT}"

# 2. Build mock toolchain (sudo, docker, chown, install, df) to exercise exact SSM scripts
MOCK_BIN="${WORK_DIR}/bin"
mkdir -p "${MOCK_BIN}"

cat > "${MOCK_BIN}/sudo" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
# Strip "-u ubuntu"
if [ "${1:-}" = "-u" ]; then
  shift 2
fi
exec "$@"
EOF
chmod +x "${MOCK_BIN}/sudo"

cat > "${MOCK_BIN}/chown" <<'EOF'
#!/usr/bin/env bash
# No-op in unprivileged test sandbox; real EC2 runs as root
exit 0
EOF
chmod +x "${MOCK_BIN}/chown"

cat > "${MOCK_BIN}/install" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
# Support: install -d -o root -g ubuntu -m 0750 <dir>
mode=""
target=""
while [ $# -gt 0 ]; do
  case "$1" in
    -d) shift ;;
    -o|-g) shift 2 ;;
    -m) mode="$2"; shift 2 ;;
    *) target="$1"; shift ;;
  esac
done
mkdir -p "${target}"
if [ -n "${mode}" ]; then chmod "${mode}" "${target}"; fi
EOF
chmod +x "${MOCK_BIN}/install"

cat > "${MOCK_BIN}/df" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
echo "Filesystem 1024-blocks Used Available Capacity Mounted on"
echo "/dev/root 10000000 1000000 ${MOCK_DF_AVAIL_KB:-2000000} 10% /"
EOF
chmod +x "${MOCK_BIN}/df"

cat > "${MOCK_BIN}/curl" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
url="${!#}"
default_fc='200:{"hourly":{"time":["2027-01-01T00:00"],"wind_gusts_10m":[10.0],"precipitation":[0.0]}}'
default_mr='200:{"hourly":{"time":["2027-01-01T00:00"],"wave_height":[0.5]}}'
spec="${MOCK_HOST_CURL_FORECAST:-${default_fc}}"
if printf '%s' "${url}" | grep -q 'marine-api'; then
  spec="${MOCK_HOST_CURL_MARINE:-${default_mr}}"
fi
if [ "${spec}" = "TIMEOUT" ]; then
  exit 28
fi
code="${spec%%:*}"
body="${spec#*:}"
printf '%s\n%s' "${body}" "${code}"
EOF
chmod +x "${MOCK_BIN}/curl"

cat > "${MOCK_BIN}/docker" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
STATE_DIR="${MOCK_DOCKER_STATE}"
CONTAINER_FS="${STATE_DIR}/container_fs"
LOG_FILE="${STATE_DIR}/docker.log"
mkdir -p "${CONTAINER_FS}/tmp"

cmd="${1:-}"; shift || true
case "${cmd}" in
  inspect)
    cat "${STATE_DIR}/inspect.json"
    ;;
  exec)
    if [ "${1:-}" = "-i" ]; then shift; fi
    container="${1:-}"; shift
    sub="${1:-}"; shift || true
    echo "EXEC ${container} ${sub} $*" >> "${LOG_FILE}"
    case "${sub}" in
      pg_dump)
        out_path=""
        while [ $# -gt 0 ]; do
          if [ "$1" = "-f" ]; then out_path="$2"; shift 2; else shift; fi
        done
        printf 'PGDMP_MOCK_VALID_CONTENT_V47_CASMS_DEMO\n' > "${CONTAINER_FS}${out_path}"
        ;;
      cat)
        cat "${CONTAINER_FS}${1}"
        ;;
      rm)
        shift # -f
        for f in "$@"; do rm -f "${CONTAINER_FS}${f}"; done
        ;;
      sh)
        # Support both: sh -lc 'command -v curl ...' AND sh -c 'cat > "/tmp/..."'
        if [ "${1:-}" = "-lc" ]; then
          if printf '%s' "${2:-}" | grep -q 'command -v curl'; then
            [ "${MOCK_CONTAINER_HAS_CURL:-1}" = "1" ] && exit 0 || exit 1
          fi
          exit 0
        fi
        shift # -c
        target="$(printf '%s' "$1" | sed -E 's/.*> *"([^"]+)".*/\1/')"
        cat > "${CONTAINER_FS}${target}"
        if [ "${MOCK_CORRUPT_VERIFY:-0}" = "1" ]; then
          printf 'CORRUPTED_BYTES' >> "${CONTAINER_FS}${target}"
        fi
        ;;
      curl)
        url="${!#}"
        default_fc='200:{"hourly":{"time":["2027-01-01T00:00"],"wind_gusts_10m":[10.0],"precipitation":[0.0]}}'
        default_mr='200:{"hourly":{"time":["2027-01-01T00:00"],"wave_height":[0.5]}}'
        spec="${MOCK_CONTAINER_CURL_FORECAST:-${default_fc}}"
        if printf '%s' "${url}" | grep -q 'marine-api'; then
          spec="${MOCK_CONTAINER_CURL_MARINE:-${default_mr}}"
        fi
        if [ "${spec}" = "TIMEOUT" ]; then
          exit 28
        fi
        code="${spec%%:*}"
        body="${spec#*:}"
        printf '%s\n%s' "${body}" "${code}"
        ;;
      sha256sum)
        sha256sum "${CONTAINER_FS}${1}"
        ;;
      pg_restore)
        if [ "${1:-}" = "--list" ]; then
          for i in $(seq 1 120); do echo "$i; 1259 16384 TABLE casms_core tbl_$i casms_be01a_ddl"; done
        else
          exit 0
        fi
        ;;
      psql)
        sql=""
        for arg in "$@"; do sql="${arg}"; done
        if printf '%s' "${sql}" | grep -q 'CREATE DATABASE'; then
          if [ "${MOCK_FAIL_CREATE_DB:-0}" = "1" ]; then
            echo "ERROR: simulated CREATE DATABASE failure" >&2
            exit 1
          fi
          echo "CREATE_DB_OK" >> "${LOG_FILE}"
        elif printf '%s' "${sql}" | grep -q 'DROP DATABASE'; then
          echo "DROP_DB_CALLED" >> "${LOG_FILE}"
        elif printf '%s' "${sql}" | grep -q 'SELECT current_database()'; then
          echo "${MOCK_PSQL_CURRENT_DB:-casms_be01a_demo}"
        elif printf '%s' "${sql}" | grep -q 'WITH eligible_cruises AS'; then
          if [ "${MOCK_WEATHER_TELEMETRY:-}" = "ERROR" ]; then
            echo "ERROR: simulated weather telemetry SQL failure" >&2
            exit 1
          elif [ "${MOCK_WEATHER_TELEMETRY:-}" = "MALFORMED" ]; then
            echo "not|valid|telemetry"
          else
            echo "${MOCK_WEATHER_TELEMETRY:-2|4|0|4|4|0|0}"
          fi
        elif printf '%s' "${sql}" | grep -q 'WHERE NOT success'; then
          echo "0"
        elif printf '%s' "${sql}" | grep -q 'rolsuper'; then
          echo "0"
        elif printf '%s' "${sql}" | grep -q 'information_schema.tables'; then
          echo "107"
        else
          echo "MOCK_SQL_OK"
        fi
        ;;
      *)
        exit 0
        ;;
    esac
    ;;
  *)
    exit 0
    ;;
esac
EOF
chmod +x "${MOCK_BIN}/docker"

run_case() {
  local name="$1"
  local script="$2"
  local expect_rc="$3"
  local inspect_json="$4"
  local env_content="$5"
  shift 5

  local case_dir="${WORK_DIR}/${name}"
  mkdir -p "${case_dir}/app" "${case_dir}/backups" "${case_dir}/state"
  printf '%s' "${inspect_json}" > "${case_dir}/state/inspect.json"
  if [ -n "${env_content}" ]; then
    printf '%s\n' "${env_content}" > "${case_dir}/app/.env"
  fi

  local out_file="${case_dir}/output.log"
  set +e
  PATH="${MOCK_BIN}:${PATH}" \
  MOCK_DOCKER_STATE="${case_dir}/state" \
  CASMS_TEST_APP_DIR="${case_dir}/app" \
  CASMS_TEST_BACKUP_PARENT="${case_dir}/backups" \
  CASMS_TEST_LOCK_FILE="${case_dir}/backup.lock" \
  "$@" \
  bash "${script}" >"${out_file}" 2>&1
  local rc=$?
  set -e

  if [ "${rc}" -ne "${expect_rc}" ]; then
    echo "FAIL [${name}]: expected exit=${expect_rc}, got=${rc}" >&2
    cat "${out_file}" >&2
    exit 1
  fi
  echo "PASS [${name}] (exit=${rc})"
}

VALID_INSPECT='[{"State":{"Running":true},"Config":{"Env":["COREIAM_JDBC_URL=jdbc:postgresql://casms-db:5432/casms_be01a_demo?sslmode=disable","COREIAM_DATABASE_NAME=casms_be01a_demo","COREIAM_DDL_PASSWORD=supersecret"]}}]'
VALID_ENV=$'COREIAM_DATABASE_NAME=casms_be01a_demo\nCOREIAM_JDBC_URL=jdbc:postgresql://casms-db:5432/casms_be01a_demo'

# T01: Valid Compose env (pre-cutover casms_be01a_demo AND post-cutover casms_be01a_data03_demo_20261227) -> audit & backup PASS + no secret leaked
run_case "T01_valid_audit" "${AUDIT_SCRIPT}" 0 "${VALID_INSPECT}" "${VALID_ENV}"
run_case "T01_valid_backup" "${BACKUP_SCRIPT}" 0 "${VALID_INSPECT}" "${VALID_ENV}"
if grep -Eq 'supersecret|jdbc:postgresql://' "${WORK_DIR}/T01_valid_backup/output.log"; then
  echo "FAIL [T01_valid_backup]: leaked JDBC URL or secret in stdout" >&2
  exit 1
fi
grep -q 'BACKUP_AND_RESTORE_VERIFY=PASS' "${WORK_DIR}/T01_valid_backup/output.log"
grep -q 'DROP_DB_CALLED' "${WORK_DIR}/T01_valid_backup/state/docker.log"
PROOF_FILE="$(find "${WORK_DIR}/T01_valid_backup/backups" -name '*.dump.restore-proof.env' | head -n 1)"
test -n "${PROOF_FILE}"
grep -q '^RESTORE_PROOF_STATUS=PASS$' "${PROOF_FILE}"
grep -q '^SOURCE_DB=casms_be01a_demo$' "${PROOF_FILE}"
grep -q '^RESTORED_FAILED_FW=0$' "${PROOF_FILE}"
grep -q '^RESTORED_SECDEF=0$' "${PROOF_FILE}"

DATA03_INSPECT='[{"State":{"Running":true},"Config":{"Env":["COREIAM_JDBC_URL=jdbc:postgresql://casms-db:5432/casms_be01a_data03_demo_20261227","COREIAM_DATABASE_NAME=casms_be01a_data03_demo_20261227"]}}]'
DATA03_ENV=$'COREIAM_DATABASE_NAME=casms_be01a_data03_demo_20261227\nCOREIAM_JDBC_URL=jdbc:postgresql://casms-db:5432/casms_be01a_data03_demo_20261227'
run_case "T01B_data03_dynamic_audit" "${AUDIT_SCRIPT}" 0 "${DATA03_INSPECT}" "${DATA03_ENV}" env MOCK_PSQL_CURRENT_DB=casms_be01a_data03_demo_20261227
run_case "T01B_data03_dynamic_backup" "${BACKUP_SCRIPT}" 0 "${DATA03_INSPECT}" "${DATA03_ENV}" env MOCK_PSQL_CURRENT_DB=casms_be01a_data03_demo_20261227
grep -q 'VERIFIED_BACKEND_TARGET=casms-db:5432/casms_be01a_data03_demo_20261227' "${WORK_DIR}/T01B_data03_dynamic_backup/output.log"

# T01C: Verify DATA-03 HF03 release manifest & active baseline transition (no active DATA-02 in reset/provision/verify SSM)
grep -q 'b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae  CASMS_DATA03_V47_HF03_FINAL.dump' "${REPO_ROOT}/scripts/DATA03_V47_HF03_RELEASE_MANIFEST.sha256"
for doc in CASMS-ResetDemoData.json CASMS-ProvisionCleanCoreDemo.json CASMS-VerifyCleanCoreOnline.json; do
  grep -q 'CASMS_DATA03_V47_HF03_FINAL.dump' "${REPO_ROOT}/infra/aws-ssm/${doc}"
  if grep -q 'CASMS_DATA02_V43_2_1_FINAL.dump' "${REPO_ROOT}/infra/aws-ssm/${doc}"; then
    echo "FAIL [T01C]: Active SSM doc ${doc} still references DATA-02!" >&2
    exit 1
  fi
done
echo "PASS [T01C_data03_manifest_and_ssm_transition]"

# T02: Mismatched target DB (prod) -> FAIL CLOSED
BAD_DB_INSPECT='[{"State":{"Running":true},"Config":{"Env":["COREIAM_JDBC_URL=jdbc:postgresql://casms-db:5432/casms_be01a_prod","COREIAM_DATABASE_NAME=casms_be01a_prod"]}}]'
run_case "T02_mismatched_db_backup" "${BACKUP_SCRIPT}" 1 "${BAD_DB_INSPECT}" "${VALID_ENV}"
run_case "T02_mismatched_db_audit" "${AUDIT_SCRIPT}" 1 "${BAD_DB_INSPECT}" "${VALID_ENV}"

# T03: Mismatched JDBC host/port -> FAIL CLOSED
BAD_HOST_INSPECT='[{"State":{"Running":true},"Config":{"Env":["COREIAM_JDBC_URL=jdbc:postgresql://evil-db:5432/casms_be01a_demo","COREIAM_DATABASE_NAME=casms_be01a_demo"]}}]'
run_case "T03_mismatched_host" "${BACKUP_SCRIPT}" 1 "${BAD_HOST_INSPECT}" "${VALID_ENV}"

# T04: Conflict between COREIAM_JDBC_URL and optional SPRING_DATASOURCE_URL -> FAIL CLOSED
CONFLICT_INSPECT='[{"State":{"Running":true},"Config":{"Env":["COREIAM_JDBC_URL=jdbc:postgresql://casms-db:5432/casms_be01a_demo","COREIAM_DATABASE_NAME=casms_be01a_demo","SPRING_DATASOURCE_URL=jdbc:postgresql://casms-db:5432/other_db"]}}]'
run_case "T04_spring_url_conflict" "${BACKUP_SCRIPT}" 1 "${CONFLICT_INSPECT}" "${VALID_ENV}"

# T05: Backend container stopped -> FAIL CLOSED on both audit and backup
STOPPED_INSPECT='[{"State":{"Running":false},"Config":{"Env":["COREIAM_JDBC_URL=jdbc:postgresql://casms-db:5432/casms_be01a_demo","COREIAM_DATABASE_NAME=casms_be01a_demo"]}}]'
run_case "T05_stopped_audit" "${AUDIT_SCRIPT}" 1 "${STOPPED_INSPECT}" "${VALID_ENV}"
run_case "T05_stopped_backup" "${BACKUP_SCRIPT}" 1 "${STOPPED_INSPECT}" "${VALID_ENV}"

# T06: Corrupted host dump during restore check -> FAIL CLOSED
run_case "T06_corrupted_dump" "${BACKUP_SCRIPT}" 1 "${VALID_INSPECT}" "${VALID_ENV}" env MOCK_CORRUPT_VERIFY=1

# T07: Failed CREATE DATABASE -> FAIL CLOSED AND must NOT run DROP DATABASE
run_case "T07_failed_create_db" "${BACKUP_SCRIPT}" 1 "${VALID_INSPECT}" "${VALID_ENV}" env MOCK_FAIL_CREATE_DB=1
if grep -q 'DROP_DB_CALLED' "${WORK_DIR}/T07_failed_create_db/state/docker.log"; then
  echo "FAIL [T07_failed_create_db]: DROP DATABASE was executed even though CREATE DATABASE failed!" >&2
  exit 1
fi
echo "PASS [T07_no_drop_on_create_fail]"

# T08: Concurrent run (flock contention) -> FAIL CLOSED
LOCK_DIR="${WORK_DIR}/T08_concurrent"
mkdir -p "${LOCK_DIR}/app" "${LOCK_DIR}/backups" "${LOCK_DIR}/state"
printf '%s' "${VALID_INSPECT}" > "${LOCK_DIR}/state/inspect.json"
printf '%s\n' "${VALID_ENV}" > "${LOCK_DIR}/app/.env"
exec 8>"${LOCK_DIR}/backup.lock"
flock -x 8
set +e
PATH="${MOCK_BIN}:${PATH}" \
MOCK_DOCKER_STATE="${LOCK_DIR}/state" \
CASMS_TEST_APP_DIR="${LOCK_DIR}/app" \
CASMS_TEST_BACKUP_PARENT="${LOCK_DIR}/backups" \
CASMS_TEST_LOCK_FILE="${LOCK_DIR}/backup.lock" \
bash "${BACKUP_SCRIPT}" >"${LOCK_DIR}/output.log" 2>&1
rc_t08=$?
set -e
exec 8>&-
test "${rc_t08}" -eq 1
grep -q 'flock contention' "${LOCK_DIR}/output.log"
echo "PASS [T08_concurrent_flock] (exit=${rc_t08})"

# T09: Insufficient free disk space -> FAIL CLOSED
run_case "T09_low_disk_space" "${BACKUP_SCRIPT}" 1 "${VALID_INSPECT}" "${VALID_ENV}" env MOCK_DF_AVAIL_KB=1024

# T10: Shared casms-ops.lock contention with deploy/reset -> FAIL CLOSED
SHARED_LOCK_DIR="${WORK_DIR}/T10_shared_ops_lock"
mkdir -p "${SHARED_LOCK_DIR}/app" "${SHARED_LOCK_DIR}/backups/cutover-checkpoint/casms-ops.lock" "${SHARED_LOCK_DIR}/state"
printf 'deploy pid=99999\n' > "${SHARED_LOCK_DIR}/backups/cutover-checkpoint/casms-ops.lock/owner"
printf '%s' "${VALID_INSPECT}" > "${SHARED_LOCK_DIR}/state/inspect.json"
printf '%s\n' "${VALID_ENV}" > "${SHARED_LOCK_DIR}/app/.env"
set +e
PATH="${MOCK_BIN}:${PATH}" \
MOCK_DOCKER_STATE="${SHARED_LOCK_DIR}/state" \
CASMS_TEST_APP_DIR="${SHARED_LOCK_DIR}/app" \
CASMS_TEST_BACKUP_PARENT="${SHARED_LOCK_DIR}/backups" \
CASMS_TEST_LOCK_FILE="${SHARED_LOCK_DIR}/backup.lock" \
bash "${BACKUP_SCRIPT}" >"${SHARED_LOCK_DIR}/output.log" 2>&1
rc_t10=$?
set -e
test "${rc_t10}" -eq 1
grep -q 'Concurrent CASMS operation in progress' "${SHARED_LOCK_DIR}/output.log"
echo "PASS [T10_shared_ops_lock_contention] (exit=${rc_t10})"

# ==============================================================================
# Weather Runtime Read-Only Audit Verdict Regression (W01 .. W10)
# ==============================================================================
W_ON_INSPECT='[{"State":{"Running":true},"Config":{"Env":["COREIAM_JDBC_URL=jdbc:postgresql://casms-db:5432/casms_be01a_demo","COREIAM_DATABASE_NAME=casms_be01a_demo","CASMS_WEATHER_MONITOR_ENABLED=true","CASMS_WEATHER_OPEN_METEO_ENABLED=true","CASMS_WEATHER_ALERT_EMAIL_ENABLED=false","CASMS_WEATHER_MONITOR_INTERVAL_MS=10800000","COREIAM_DDL_PASSWORD=supersecret_pw","COREIAM_TOKEN_SECRET=supersecret_jwt","COREIAM_SEPAY_API_KEY=supersecret_sepay","COREIAM_SMTP_PASSWORD=supersecret_smtp"]}}]'

# W01: Monitor disabled (default/false) -> MONITOR_DISABLED
run_case "W01_monitor_disabled" "${AUDIT_SCRIPT}" 0 "${VALID_INSPECT}" "${VALID_ENV}"
grep -q '^WEATHER_RUNTIME_STATUS=MONITOR_DISABLED$' "${WORK_DIR}/W01_monitor_disabled/output.log"

# W02: Provider error (HTTP 503, timeout, or non-JSON HTTP 200) -> PROVIDER_UNAVAILABLE
run_case "W02A_provider_503" "${AUDIT_SCRIPT}" 0 "${W_ON_INSPECT}" "${VALID_ENV}" env MOCK_CONTAINER_CURL_MARINE="503:error"
grep -q '^WEATHER_RUNTIME_STATUS=PROVIDER_UNAVAILABLE$' "${WORK_DIR}/W02A_provider_503/output.log"
run_case "W02B_provider_timeout" "${AUDIT_SCRIPT}" 0 "${W_ON_INSPECT}" "${VALID_ENV}" env MOCK_CONTAINER_CURL_FORECAST="TIMEOUT"
grep -q '^WEATHER_RUNTIME_STATUS=PROVIDER_UNAVAILABLE$' "${WORK_DIR}/W02B_provider_timeout/output.log"
run_case "W02C_provider_200_non_json" "${AUDIT_SCRIPT}" 0 "${W_ON_INSPECT}" "${VALID_ENV}" env MOCK_CONTAINER_CURL_MARINE="200:<html>proxy error</html>"
grep -q '^OPEN_METEO_MARINE_HTTP=200 PAYLOAD_STATUS=INVALID_PAYLOAD PAYLOAD_OK=false$' "${WORK_DIR}/W02C_provider_200_non_json/output.log"
grep -q '^WEATHER_RUNTIME_STATUS=PROVIDER_UNAVAILABLE$' "${WORK_DIR}/W02C_provider_200_non_json/output.log"
run_case "W02D_provider_200_missing_time" "${AUDIT_SCRIPT}" 0 "${W_ON_INSPECT}" "${VALID_ENV}" env MOCK_CONTAINER_CURL_MARINE='200:{"hourly":{"wave_height":[0.5]}}'
grep -q '^OPEN_METEO_MARINE_HTTP=200 PAYLOAD_STATUS=INVALID_PAYLOAD PAYLOAD_OK=false$' "${WORK_DIR}/W02D_provider_200_missing_time/output.log"
grep -q '^WEATHER_RUNTIME_STATUS=PROVIDER_UNAVAILABLE$' "${WORK_DIR}/W02D_provider_200_missing_time/output.log"
run_case "W02E_provider_200_null_values" "${AUDIT_SCRIPT}" 0 "${W_ON_INSPECT}" "${VALID_ENV}" env MOCK_CONTAINER_CURL_MARINE='200:{"hourly":{"time":["2027-01-01T00:00"],"wave_height":[null]}}'
grep -q '^OPEN_METEO_MARINE_HTTP=200 PAYLOAD_STATUS=VALID_EMPTY_VALUES PAYLOAD_OK=false$' "${WORK_DIR}/W02E_provider_200_null_values/output.log"
grep -q '^WEATHER_RUNTIME_STATUS=PROVIDER_UNAVAILABLE$' "${WORK_DIR}/W02E_provider_200_null_values/output.log"

# W03: Host reachable 200 but container probe unavailable -> HOST_ONLY & RUNTIME_NOT_VERIFIED (never PASS!)
run_case "W03_host_only_not_container" "${AUDIT_SCRIPT}" 0 "${W_ON_INSPECT}" "${VALID_ENV}" env MOCK_CONTAINER_HAS_CURL=0
grep -q '^OPEN_METEO_PROBE_SOURCE=HOST_ONLY$' "${WORK_DIR}/W03_host_only_not_container/output.log"
grep -q '^WEATHER_RUNTIME_STATUS=RUNTIME_NOT_VERIFIED$' "${WORK_DIR}/W03_host_only_not_container/output.log"

# W04: No eligible cruises in 7-day horizon -> NO_ELIGIBLE_CRUISES
run_case "W04_no_eligible_cruises" "${AUDIT_SCRIPT}" 0 "${W_ON_INSPECT}" "${VALID_ENV}" env MOCK_WEATHER_TELEMETRY="0|0|0|0|0|0|0"
grep -q '^WEATHER_RUNTIME_STATUS=NO_ELIGIBLE_CRUISES$' "${WORK_DIR}/W04_no_eligible_cruises/output.log"

# W05: Historical/stale automated data only (0 fresh) -> SCHEDULER_NOT_VERIFIED
run_case "W05_historical_stale_only" "${AUDIT_SCRIPT}" 0 "${W_ON_INSPECT}" "${VALID_ENV}" env MOCK_WEATHER_TELEMETRY="2|4|0|0|0|0|12"
grep -q '^WEATHER_RUNTIME_STATUS=SCHEDULER_NOT_VERIFIED$' "${WORK_DIR}/W05_historical_stale_only/output.log"

# W06: Manual operator sweeps only (0 automated) -> SCHEDULER_NOT_VERIFIED
run_case "W06_manual_only" "${AUDIT_SCRIPT}" 0 "${W_ON_INSPECT}" "${VALID_ENV}" env MOCK_WEATHER_TELEMETRY="2|4|0|0|0|5|0"
grep -q '^WEATHER_RUNTIME_STATUS=SCHEDULER_NOT_VERIFIED$' "${WORK_DIR}/W06_manual_only/output.log"

# W07: SQL error or malformed telemetry -> RUNTIME_NOT_VERIFIED (zero silent 0|0|0 fallback)
run_case "W07A_sql_error" "${AUDIT_SCRIPT}" 0 "${W_ON_INSPECT}" "${VALID_ENV}" env MOCK_WEATHER_TELEMETRY="ERROR"
grep -q '^WEATHER_RUNTIME_STATUS=RUNTIME_NOT_VERIFIED$' "${WORK_DIR}/W07A_sql_error/output.log"
run_case "W07B_sql_malformed" "${AUDIT_SCRIPT}" 0 "${W_ON_INSPECT}" "${VALID_ENV}" env MOCK_WEATHER_TELEMETRY="MALFORMED"
grep -q '^WEATHER_RUNTIME_STATUS=RUNTIME_NOT_VERIFIED$' "${WORK_DIR}/W07B_sql_malformed/output.log"

# W08: Invalid weather boolean or interval config -> RUNTIME_NOT_VERIFIED
BAD_BOOL_INSPECT='[{"State":{"Running":true},"Config":{"Env":["COREIAM_JDBC_URL=jdbc:postgresql://casms-db:5432/casms_be01a_demo","COREIAM_DATABASE_NAME=casms_be01a_demo","CASMS_WEATHER_MONITOR_ENABLED=maybe","CASMS_WEATHER_OPEN_METEO_ENABLED=true"]}}]'
run_case "W08A_invalid_bool_config" "${AUDIT_SCRIPT}" 0 "${BAD_BOOL_INSPECT}" "${VALID_ENV}"
grep -q '^WEATHER_CONFIG_VALID=false$' "${WORK_DIR}/W08A_invalid_bool_config/output.log"
grep -q '^WEATHER_RUNTIME_STATUS=RUNTIME_NOT_VERIFIED$' "${WORK_DIR}/W08A_invalid_bool_config/output.log"
BAD_IV_INSPECT='[{"State":{"Running":true},"Config":{"Env":["COREIAM_JDBC_URL=jdbc:postgresql://casms-db:5432/casms_be01a_demo","COREIAM_DATABASE_NAME=casms_be01a_demo","CASMS_WEATHER_MONITOR_ENABLED=true","CASMS_WEATHER_OPEN_METEO_ENABLED=true","CASMS_WEATHER_MONITOR_INTERVAL_MS=abc"]}}]'
run_case "W08B_invalid_interval_config" "${AUDIT_SCRIPT}" 0 "${BAD_IV_INSPECT}" "${VALID_ENV}"
grep -q '^WEATHER_CONFIG_VALID=false$' "${WORK_DIR}/W08B_invalid_interval_config/output.log"
grep -q '^WEATHER_RUNTIME_STATUS=RUNTIME_NOT_VERIFIED$' "${WORK_DIR}/W08B_invalid_interval_config/output.log"

# W09A: Partial stop coverage (1/4 stops) -> scheduler active, coverage PARTIAL (never misreported as FULL)
run_case "W09A_partial_stop_coverage" "${AUDIT_SCRIPT}" 0 "${W_ON_INSPECT}" "${VALID_ENV}" env MOCK_WEATHER_TELEMETRY="2|4|0|1|1|0|0"
grep -q '^WEATHER_SCHEDULER_ACTIVE=true WEATHER_STOP_COVERAGE=1/4 WEATHER_COVERAGE_STATUS=PARTIAL$' "${WORK_DIR}/W09A_partial_stop_coverage/output.log"
grep -q '^WEATHER_RUNTIME_STATUS=WEATHER_RUNTIME_PASS$' "${WORK_DIR}/W09A_partial_stop_coverage/output.log"

# W09B & W10: Full stop coverage (4/4 stops) + operational-time SQL parity + SSM 24KB stdout safety + zero secret leaks
run_case "W09B_full_stop_coverage" "${AUDIT_SCRIPT}" 0 "${W_ON_INSPECT}" "${VALID_ENV}" env MOCK_WEATHER_TELEMETRY="2|4|0|4|4|0|0"
grep -q '^OPEN_METEO_PROBE_SOURCE=CONTAINER$' "${WORK_DIR}/W09B_full_stop_coverage/output.log"
grep -q '^OPEN_METEO_MARINE_HTTP=200 PAYLOAD_STATUS=VALID_DATA PAYLOAD_OK=true$' "${WORK_DIR}/W09B_full_stop_coverage/output.log"
grep -q '^OPEN_METEO_FORECAST_HTTP=200 PAYLOAD_STATUS=VALID_DATA PAYLOAD_OK=true$' "${WORK_DIR}/W09B_full_stop_coverage/output.log"
grep -q '^WEATHER_SCHEDULER_ACTIVE=true WEATHER_STOP_COVERAGE=4/4 WEATHER_COVERAGE_STATUS=FULL$' "${WORK_DIR}/W09B_full_stop_coverage/output.log"
grep -q '^WEATHER_RUNTIME_STATUS=WEATHER_RUNTIME_PASS$' "${WORK_DIR}/W09B_full_stop_coverage/output.log"
OUT_BYTES="$(wc -c < "${WORK_DIR}/W09B_full_stop_coverage/output.log")"
test "${OUT_BYTES}" -lt 20000
grep -q 'actual_stop_event' "${AUDIT_SCRIPT}"
grep -q 'operational_stop_estimate' "${AUDIT_SCRIPT}"
grep -q 'eff_arrival_at' "${AUDIT_SCRIPT}"
grep -q 'eff_departure_at' "${AUDIT_SCRIPT}"
if grep -Eq 'supersecret_pw|supersecret_jwt|supersecret_sepay|supersecret_smtp|jdbc:postgresql://' "${WORK_DIR}/W09B_full_stop_coverage/output.log"; then
  echo "FAIL [W10_no_secrets_leaked]: secret or JDBC URL leaked in weather audit output" >&2
  exit 1
fi
echo "PASS [W10_no_secrets_leaked_and_ssm_stdout_safety]"

echo "=== ALL FLEET BACKUP & AUDIT CONTRACT TESTS PASSED (28/28) ==="
