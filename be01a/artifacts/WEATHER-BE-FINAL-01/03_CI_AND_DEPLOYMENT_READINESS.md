# CASMS — WEATHER-BE-FINAL-01 CI & Deployment Readiness (`03_CI_AND_DEPLOYMENT_READINESS`)

## 1. Local Verification
- Single Backend compile + targeted unit tests (`mvn -f be01a/pom.xml test -Dtest=WeatherMonitoringFinalUnitTest,BeHandoffG1G6_20261230UnitTest`): **13/13 PASS** (zero live Open-Meteo dependency).

## 2. Mandatory CI Gate (`BE01A Clean Core CI`)
- Executed via Pull Request on `ShiroSs00/CASMS_Backend` (`fix/weather-be-final-01` → `main`), covering:
  - Fresh PostgreSQL 17 Flyway `B40 + V41..V52`, Hibernate validate, OpenAPI/Sequence parity, and full regression (including updated `PostgresSc01AndDbFinalTest` and new `WeatherMonitoringFinalUnitTest`).
  - Official PG17 Deployment DB Gate (`--require-version=52`), historical upgrade lineage, single-backend root build, and deployment shell regressions.

## 3. Deployment & Post-Deploy Acceptance Plan
- **Database:** Zero migration required (stays on Flyway V52, 107 tables, 198 ACL). No DB reset, no manual deletion of historical `weather_alert` / `weather_reference` rows.
- **Online Rollout (only after PO approves merge & CodeCommit sync):**
  1. Merge PR into `main` and confirm post-merge `BE01A Clean Core CI` is `SUCCESS`.
  2. Sync `main` to AWS CodeCommit via `Sync main to AWS CodeCommit` workflow to deploy updated Backend V52 container (keeping existing `.env` with `CASMS_WEATHER_MONITOR_ENABLED=true`, `CASMS_WEATHER_OPEN_METEO_ENABLED=true`, `CASMS_WEATHER_ALERT_EMAIL_ENABLED=false`).
  3. Trigger OPS sweep or wait for scheduled tick and verify previously false `FORECAST_DATA_GAP` alerts for `2027-01-08`–`2027-01-09` naturally transition to `RESOLVED` once full Marine + Forecast coverage is recorded.
  4. Run `Fleet Demo Audit & Backup Only` (`mode=audit`) to confirm live `WEATHER_RUNTIME_STATUS=WEATHER_RUNTIME_PASS` before declaring online runtime acceptance.

## 4. Verdict
- **Merge Readiness:** `WEATHER_BE_MERGE_READY` (pending PR CI `SUCCESS` confirmation).
- **Online Runtime Status:** Not yet declared `WEATHER_RUNTIME_PASS` until post-deploy online verification completes.
