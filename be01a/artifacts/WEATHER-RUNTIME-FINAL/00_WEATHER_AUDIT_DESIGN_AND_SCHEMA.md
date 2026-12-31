# CASMS — Weather Runtime Read-Only Audit Design & Schema (`00_WEATHER_AUDIT_DESIGN_AND_SCHEMA`)

- **Baseline Online:** `ShiroSs00/CASMS_Backend` `main` SHA `9cedd7e78bb0b96f215be173ebc43ce5f1e7a1f3`, Flyway `V52`, Online Acceptance Run [`53035993363`](https://github.com/ShiroSs00/CASMS_Backend/actions/runs/53035993363) (`BACKEND_ONLINE_GO=PASS`).
- **Scope:** Strictly read-only weather runtime verification extension on `infra/aws-ssm/CASMS-FleetReadOnlyAudit.json` + controlled activation plan. Zero Java/SQL/FE changes, zero DB reset, zero V52 redeploy, zero weather activation or `POST /api/ops/weather-monitoring/run` invocation.

## 1. Extended Read-Only Telemetry (`infra/aws-ssm/CASMS-FleetReadOnlyAudit.json`)

1. **Allowlisted Container Env Only (Zero Secrets / Never Prints Full Env):**
   - `CASMS_WEATHER_MONITOR_ENABLED`
   - `CASMS_WEATHER_OPEN_METEO_ENABLED`
   - `CASMS_WEATHER_ALERT_EMAIL_ENABLED`
   - `CASMS_WEATHER_MONITOR_INTERVAL_MS` (explicit value or `10800000 (default)`)
2. **Backend-Side Open-Meteo Connectivity Probe (Read-Only `GET`, 5s timeout, HTTP status code only):**
   - `OPEN_METEO_MARINE_HTTP`: `https://marine-api.open-meteo.com/v1/marine?latitude=20.9101&longitude=107.1839&hourly=wave_height&timezone=Asia%2FHo_Chi_Minh&forecast_days=1`
   - `OPEN_METEO_FORECAST_HTTP`: `https://api.open-meteo.com/v1/forecast?latitude=20.9101&longitude=107.1839&hourly=wind_gusts_10m,precipitation&timezone=Asia%2FHo_Chi_Minh&forecast_days=1`
   - Executed inside `casms-backend` container if `curl` is present, falling back to EC2 host `curl`.
3. **Strictly `REPEATABLE READ READ ONLY` PostgreSQL Queries (`casms_be01a_data03_demo_20261229_072503`):**
   - Active ports with vs missing `(latitude, longitude)` (`casms_core.port WHERE status = 'ACTIVE'`).
   - Eligible cruises within the 7-day monitoring horizon (`status IN ('DRAFT','PENDING_APPROVAL','APPROVED','IN_PROGRESS') AND departure_at <= now() + interval '7 days' AND return_at >= now() - interval '6 hours'`).
   - Total count and latest `fetched_at` of `casms_core.weather_reference`.
   - Breakdown of `casms_core.weather_reference` by `availability_status`.
   - `SYSTEM_JOB` provenance breakdown separating automated scheduler (`triggered_by_actor_id IS NULL`) vs manual operator (`triggered_by_actor_id IS NOT NULL`), including count and latest `fetched_at`.
   - Alert count grouped by `alert_status` from `casms_core.weather_alert`.

## 2. Deterministic Runtime Verdict Taxonomy

The audit emits `WEATHER_RUNTIME_STATUS` using strict fail-closed precedence (never returning `WEATHER_RUNTIME_PASS` merely because an API returns `200` or `0` alerts):

| Verdict | Condition |
| :--- | :--- |
| `MONITOR_DISABLED` | `CASMS_WEATHER_MONITOR_ENABLED != true` |
| `PROVIDER_UNAVAILABLE` | `CASMS_WEATHER_OPEN_METEO_ENABLED != true` OR `OPEN_METEO_MARINE_HTTP != 200` OR `OPEN_METEO_FORECAST_HTTP != 200` |
| `NO_ELIGIBLE_CRUISES` | `eligible_cruises_7d == 0` |
| `SCHEDULER_NOT_VERIFIED` | `WEATHER_AUTO_SCHEDULER_REFS == 0` OR `WEATHER_AUTO_AVAILABLE_REFS == 0` (no verified automated `SYSTEM_JOB` with `triggered_by_actor_id IS NULL` and `availability_status = 'AVAILABLE'`) |
| `WEATHER_RUNTIME_PASS` | Monitor enabled + Open-Meteo enabled & reachable (`200`/`200`) + `eligible_cruises_7d > 0` + automated `SYSTEM_JOB` `AVAILABLE` reference verified |
