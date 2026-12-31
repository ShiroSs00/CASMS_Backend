# CASMS — Controlled Weather Activation Plan (`02_CONTROLLED_ACTIVATION_PLAN`)

> **STATUS:** **DESIGN ONLY — NOT EXECUTED.** No `.env` changes, no container restart, no `POST /api/ops/weather-monitoring/run` call performed.

## 1. Preconditions Before Activation
1. Merge the read-only SSM audit extension (`CASMS-FleetReadOnlyAudit.json`) and have AWS Owner update `CASMS-FleetReadOnlyAudit` DefaultVersion.
2. Run `Fleet Demo Audit & Backup Only` (`mode=audit`) on `main` to observe actual live telemetry:
   - Confirm whether `WEATHER_RUNTIME_STATUS=MONITOR_DISABLED` or `PROVIDER_UNAVAILABLE`.
   - Confirm `OPEN_METEO_MARINE_HTTP=200` and `OPEN_METEO_FORECAST_HTTP=200` from the live EC2/backend container environment.
   - Confirm `ports_missing_coords = 0` (or remediate missing port coordinates first).
3. Obtain explicit PO approval to enable live weather polling.

## 2. Controlled Activation Mechanism (Mirroring `enable-demo-sepay`)
When PO approves activation, implement a dedicated mode `enable-demo-weather` across:
- `scripts/provision-clean-core.sh`
- `infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json`
- `.github/workflows/provision-clean-core-demo.yml`

### Strict Invariants for `enable-demo-weather`:
- **Branch & Environment Gate:** `main` branch + GitHub Environment `demo` + explicit `confirmation=ENABLE_DEMO_WEATHER` + `maintenance_ack=true`.
- **Backup & DB Identity Gate:** Verify active DB is `casms_be01a_data03_demo_20261229_072503` (Flyway `V52`) and a valid restore proof exists before touching `.env`.
- **Surgical `.env` Edit Only:**
  - Backup current `.env` atomically with `0600` permissions.
  - Modify **ONLY** two keys:
    - `CASMS_WEATHER_MONITOR_ENABLED=true`
    - `CASMS_WEATHER_OPEN_METEO_ENABLED=true`
  - **Preserve untouched:** `CASMS_WEATHER_ALERT_EMAIL_ENABLED=false`, `COREIAM_SEPAY_*`, `COREIAM_SMTP_*`, `COREIAM_NOTIFICATIONS_MODE`, `COREIAM_JDBC_URL`, `COREIAM_DATABASE_NAME`, credentials, signing keys, and Flyway `V52`.
- **Restart & Rollback:**
  - Restart only `casms-backend` using `run_clean_compose_up_backend` (preventing shell env overrides).
  - Verify `/api/public/cruises` HTTP `200`, Flyway `V52`, and active DB identity.
  - On any failure, automatically restore the `.env` backup, restart `casms-backend`, and verify rollback health.

## 3. Post-Activation Verification
1. Wait for 1 scheduled tick (or optionally run 1 PO-approved `POST /api/ops/weather-monitoring/run` as `OPERATIONS_MANAGER`, noting `triggered_by_actor_id IS NOT NULL` distinguishes manual from scheduled).
2. Re-run `Fleet Demo Audit & Backup Only` (`mode=audit`) and confirm:
   - `CASMS_WEATHER_MONITOR_ENABLED=true`, `CASMS_WEATHER_OPEN_METEO_ENABLED=true`, `CASMS_WEATHER_ALERT_EMAIL_ENABLED=false`.
   - `WEATHER_AUTO_SCHEDULER_REFS > 0` and `WEATHER_AUTO_AVAILABLE_REFS > 0`.
   - `WEATHER_RUNTIME_STATUS=WEATHER_RUNTIME_PASS` (or `NO_ELIGIBLE_CRUISES` if no cruises fall within 7 days).
