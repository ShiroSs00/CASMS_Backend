# CASMS — Weather Monitoring Read-Only Runtime Verification (`03_WEATHER_RUNTIME_VERIFICATION`)

## 1. Read-Only Code & Architecture Audit

- **Service:** `be01a/src/main/java/com/casms/coreiam/WeatherMonitoringService.java`
  - Scheduled sweep: `@Scheduled(fixedDelayString = "${casms.weather.monitor.interval-ms:10800000}")` (every 3h), gated by `casms.weather.monitor.enabled` (default `false`).
  - Manual sweep: `POST /api/weather-monitoring/sweep` (`OPERATIONS_MANAGER`), invokes `runMonitoringSweepInternal("SYSTEM_JOB", actor.id())` vs scheduled `runMonitoringSweepInternal("SYSTEM_JOB", null)` — clear provenance separation (`triggeredByActorId`).
  - Multi-instance concurrency safety: pins a dedicated JDBC `Connection` for session-level `pg_try_advisory_lock(hashtext('casms_weather_monitor_sweep'))` / unlock.
  - Alert deduplication & history: deterministic `material_hash` coalescing adjacent hazardous hours; `weather_alert_history` is append-only (enforced by runtime DB ACL `DELETE` denial).
- **Provider Adapter:** `be01a/src/main/java/com/casms/coreiam/WeatherProviderAdapter.java`
  - Live fetch gated by `casms.weather.open-meteo.enabled` (default `false` — fail-closed).
  - Status taxonomy explicitly handled:
    - Missing port coordinates -> `UNAVAILABLE`
    - `validAt > now + 7 days` -> `OUTSIDE_HORIZON`
    - `validAt < now - 6 hours` -> `STALE`
    - `liveEnabled == false` -> `UNAVAILABLE` (fail-closed)
  - Independent 600s success caching for Marine & Forecast endpoints per `(lat, lon)`, bounded failure backoff (`30s`, respecting `Retry-After` up to `120s`).
- **Unit & Integration Test Coverage:** Verified PASS in `BeHandoffG1G6_20261230UnitTest` (7/7 PASS) and `PostgresSc01AndDbFinalTest` (PASS).

## 2. Online & Infrastructure Read-Only Verification

- **Online API Health (`https://fcraft.io.vn/api/public/cruises`):** `HTTP 200` (11,989 bytes).
- **Last Verified AWS Online Gate:** `Verify Clean Core Online` Run `52473564761` (`SUCCESS`, `BACKEND_ONLINE_GO=PASS`) on `casms_be01a_data03_demo_20261229_072503` (107 tables, PostgreSQL 17.12). Note: Live AWS has NOT yet been deployed with PR #160/#162 (`V50..V52`) or this PR (per strict no-deploy guardrail).
- **Live AWS Weather Flags Status:** **DISABLED (FAIL-CLOSED)**
  - Confirmed in `.env.example` (L62-64), `docker-compose.yml` (L84-86), and `scripts/provision-clean-core.sh` (L738-740):
    - `CASMS_WEATHER_MONITOR_ENABLED=false`
    - `CASMS_WEATHER_OPEN_METEO_ENABLED=false`
    - `CASMS_WEATHER_ALERT_EMAIL_ENABLED=false`
  - No SSM mode currently enables weather flags on EC2 (`CASMS-ProvisionCleanCoreDemo.json` only exposes `preflight`, `init`, `resume`, `verify`, `stage-candidate`, `prepare-demo-cutover`, `enable-demo-sepay`).
- **Open-Meteo Upstream Connectivity Probe (Read-Only):**
  - `https://marine-api.open-meteo.com/v1/marine?latitude=20.9101&longitude=107.1839&hourly=wave_height&timezone=Asia%2FHo_Chi_Minh&forecast_days=1` -> **`HTTP 200`** (853 bytes)
  - `https://api.open-meteo.com/v1/forecast?latitude=20.9101&longitude=107.1839&hourly=wind_gusts_10m,precipitation&timezone=Asia%2FHo_Chi_Minh&forecast_days=1` -> **`HTTP 200`** (1,019 bytes)

## 3. Blocker & Safe Activation Plan (Zero Online Mutation Taken)

- **Blocker for Live Auto-Weather Alerts:** `CASMS_WEATHER_MONITOR_ENABLED=false` and `CASMS_WEATHER_OPEN_METEO_ENABLED=false` on EC2 `.env`.
- **Recommended Safe Activation Plan (When PO Approves):**
  1. Add a dedicated audited mode (e.g., `enable-demo-weather`) to `provision-clean-core.sh`, `CASMS-ProvisionCleanCoreDemo.json`, and `provision-clean-core-demo.yml` (mirroring the proven `enable-demo-sepay` pattern: backup `.env`, update ONLY `CASMS_WEATHER_MONITOR_ENABLED=true` and `CASMS_WEATHER_OPEN_METEO_ENABLED=true`, keep `CASMS_WEATHER_ALERT_EMAIL_ENABLED=false` while SMTP is `FAIL_CLOSED`, restart only `casms-backend`, verify health + rollback on failure).
  2. Verify all active operational ports have confirmed `(latitude, longitude)` coordinates so sweeps do not degrade to `UNAVAILABLE`.
  3. Trigger 1 read-only/manual `OPERATIONS_MANAGER` sweep (`POST /api/weather-monitoring/sweep`) and confirm `SYSTEM_JOB` alerts populate without duplicate rows.
