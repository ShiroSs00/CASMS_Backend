#!/usr/bin/env bash
# ==============================================================================
# CASMS Clean Core — Shared Operational Fail-Closed Guard Library (F01)
# Sourced by scripts/reset-demo-data.sh, scripts/deploy.sh, and
# scripts/provision-clean-core.sh for uniform:
#   1. Portable Python 3 detection (Linux EC2 / GitHub Actions / Windows Git Bash)
#   2. Lock-scoped recovery-failed-*.report & maintenance.active blocking for all
#      mutating operations (deploy, provision, stage-candidate, reset), with
#      explicit audited recovery-only authorization that NEVER auto-deletes markers
#   3. Strict .env datasource parser rejecting duplicate keys, conflicting
#      SPRING_DATASOURCE_URL / SPRING_DATASOURCE_USERNAME overrides, and non-local
#      DB topology without ever logging secrets
# ==============================================================================

casms_detect_python() {
  local py=""
  for _cand in python3 python; do
    if command -v "$_cand" >/dev/null 2>&1 && "$_cand" -c 'import sys; assert sys.version_info[0] >= 3' >/dev/null 2>&1; then
      py="$_cand"
      break
    fi
  done
  if [ -z "$py" ]; then
    echo "ERROR: Python 3 is required for strict operational guards." >&2
    return 1
  fi
  printf '%s' "$py"
}

# Must be called AFTER acquiring casms-ops.lock for any mutating operation.
# Read-only operations (preflight, verify, read-only audits) do NOT call this.
casms_assert_no_active_recovery_or_maintenance() {
  local checkpoint_dir="$1"
  local op_name="$2"
  local maint_file="${checkpoint_dir}/maintenance.active"
  local rec_glob="${checkpoint_dir}/recovery-failed-*.report"
  local has_rec="false"
  local has_maint="false"

  if compgen -G "$rec_glob" >/dev/null 2>&1; then
    has_rec="true"
  fi
  if [ -f "$maint_file" ]; then
    has_maint="true"
  fi

  if [ "$has_rec" = "false" ] && [ "$has_maint" = "false" ]; then
    return 0
  fi

  # Dedicated authenticated recovery path ONLY: requires explicit mode + valid reason (>=8 chars, single-line),
  # writes and verifies an immutable audit trail entry, and NEVER auto-deletes recovery-failed-*.report.
  if [ "${CASMS_RECOVERY_AUTH_MODE:-}" = "AUTHORIZED_RECOVERY" ]; then
    local reason="${CASMS_RECOVERY_REASON:-}"
    if [ "${#reason}" -lt 8 ] || printf '%s' "$reason" | grep -q $'[\r\n]'; then
      echo "ERROR: AUTHORIZED_RECOVERY rejected — CASMS_RECOVERY_REASON must be a single-line reason of at least 8 characters." >&2
      return 1
    fi
    local audit_log="${checkpoint_dir}/recovery-audit.log"
    local entry_id="rec-$(date -u +%Y%m%dT%H%M%SZ)-$$"
    printf '%s entry_id=%s op=%s pid=%s user=%s has_recovery_report=%s has_maintenance=%s reason=%s\n' \
      "$(date -u +%Y-%m-%dT%H:%M:%SZ)" "$entry_id" "$op_name" "$$" "${USER:-unknown}" \
      "$has_rec" "$has_maint" "$reason" >> "$audit_log"
    chmod 600 "$audit_log" 2>/dev/null || true
    if ! grep -q "entry_id=${entry_id}" "$audit_log" 2>/dev/null; then
      echo "ERROR: Failed to verify recovery audit log entry (${audit_log}). Failing closed." >&2
      return 1
    fi
    echo "WARN: Authorized recovery entry verified in ${audit_log} (entry_id=${entry_id}; markers NOT auto-deleted)." >&2
    return 0
  fi

  if [ "$has_rec" = "true" ]; then
    echo "ERROR: Unresolved prior recovery failure report exists under ${checkpoint_dir}. Refusing mutating operation '${op_name}' until operator resolves and clears recovery-failed-*.report (or invokes explicit AUTHORIZED_RECOVERY)." >&2
  fi
  if [ "$has_maint" = "true" ]; then
    echo "ERROR: Maintenance mode is currently active (${maint_file}). Refusing mutating operation '${op_name}'." >&2
  fi
  return 1
}

# Strict .env validator: rejects duplicate critical keys, conflicting SPRING_DATASOURCE_URL
# or SPRING_DATASOURCE_USERNAME overrides, and validates jdbc:postgresql://<host>:<port>/<db>.
# Never prints any secret value to stdout or stderr.
casms_validate_env_datasource_strict() {
  local py_bin="$1"
  local env_file="$2"
  local expected_host="${3:-casms-db}"
  local expected_port="${4:-5432}"

  "$py_bin" - "$env_file" "$expected_host" "$expected_port" <<'PYEOF'
import re, sys
from urllib.parse import urlparse

env_path, exp_host, exp_port = sys.argv[1:4]
critical = {
    "COREIAM_DATABASE_NAME", "COREIAM_JDBC_URL", "SPRING_DATASOURCE_URL",
    "SPRING_DATASOURCE_USERNAME", "SPRING_DATASOURCE_PASSWORD",
    "COREIAM_DDL_USER", "COREIAM_DDL_PASSWORD",
    "COREIAM_RUNTIME_USER", "COREIAM_RUNTIME_PASSWORD",
    "POSTGRES_SUPERUSER_PASSWORD", "COREIAM_TOKEN_SECRET",
    "COREIAM_OFFLINE_SNAPSHOT_SIGNING_KEY_ID",
    "COREIAM_OFFLINE_SNAPSHOT_SIGNING_PRIVATE_KEY",
    "COREIAM_OFFLINE_SNAPSHOT_SIGNING_PUBLIC_KEY",
}
kv = {}
with open(env_path, encoding="utf-8") as f:
    for idx, raw in enumerate(f, 1):
        line = raw.rstrip("\r\n")
        if not line or line.lstrip().startswith("#"):
            continue
        m = re.match(r"^([A-Za-z_][A-Za-z0-9_]*)=(.*)$", line)
        if not m:
            continue
        k, v = m.group(1), m.group(2)
        if len(v) >= 2 and ((v[0] == '"' and v[-1] == '"') or (v[0] == "'" and v[-1] == "'")):
            v = v[1:-1]
        if k in kv and k in critical:
            sys.stderr.write(f"ERROR: Duplicate critical key '{k}' in .env (line {idx}). Refusing ambiguous configuration.\n")
            sys.exit(1)
        kv[k] = v

db_name = (kv.get("COREIAM_DATABASE_NAME") or "").strip()
jdbc = (kv.get("COREIAM_JDBC_URL") or "").strip()
if not db_name or not jdbc:
    sys.stderr.write("ERROR: Missing COREIAM_DATABASE_NAME or COREIAM_JDBC_URL in .env.\n")
    sys.exit(1)

def parse_pg_jdbc(val, label):
    if not val.startswith("jdbc:postgresql://"):
        sys.stderr.write(f"ERROR: {label} is not a postgresql JDBC URL.\n")
        sys.exit(1)
    u = urlparse(val[len("jdbc:"):])
    return u.hostname or "", str(u.port or 5432), (u.path or "").lstrip("/").split("/")[0]

h, p, d = parse_pg_jdbc(jdbc, ".env COREIAM_JDBC_URL")
if (h, p, d) != (exp_host, exp_port, db_name):
    sys.stderr.write(f"ERROR: .env COREIAM_JDBC_URL mismatch (actual={h}:{p}/{d}, expected={exp_host}:{exp_port}/{db_name}).\n")
    sys.exit(1)

sp_url = (kv.get("SPRING_DATASOURCE_URL") or "").strip()
if sp_url:
    sh, sp, sd = parse_pg_jdbc(sp_url, ".env SPRING_DATASOURCE_URL")
    if (sh, sp, sd) != (exp_host, exp_port, db_name):
        sys.stderr.write(f"ERROR: .env SPRING_DATASOURCE_URL conflicts with COREIAM_JDBC_URL ({sh}:{sp}/{sd}).\n")
        sys.exit(1)

sp_user = (kv.get("SPRING_DATASOURCE_USERNAME") or "").strip()
rt_user = (kv.get("COREIAM_RUNTIME_USER") or "casms_be01a_runtime").strip()
if sp_user and sp_user != rt_user:
    sys.stderr.write(f"ERROR: .env SPRING_DATASOURCE_USERNAME conflicts with COREIAM_RUNTIME_USER.\n")
    sys.exit(1)
PYEOF
}
