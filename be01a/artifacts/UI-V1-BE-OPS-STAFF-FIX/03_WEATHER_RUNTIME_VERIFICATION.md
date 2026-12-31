# CASMS — Weather Monitoring Read-Only Runtime Verification (`03_WEATHER_RUNTIME_VERIFICATION`)

> **LIVE AWS RUNTIME VERDICT:** **`RUNTIME_NOT_VERIFIED`**
> Live AWS EC2 container environment flags (`CASMS_WEATHER_MONITOR_ENABLED`, `CASMS_WEATHER_OPEN_METEO_ENABLED`, `CASMS_WEATHER_ALERT_EMAIL_ENABLED`), live scheduler tick logs, and live DB weather provenance rows **cannot be verified read-only** with the currently scoped AWS/SSM permissions. We explicitly **do NOT conclude** that live AWS flags are `false` merely from default source code values, and we **do NOT mark live weather runtime as PASS**.

## 1. Read-Only Code & Architecture Audit (Source Verified)

- **Controller:** `be01a/src/main/java/com/casms/coreiam/WeatherMonitoringApi.java`
  - Manual sweep trigger: **`POST /api/ops/weather-monitoring/run`** (`OPERATIONS_MANAGER`) — **WRITE endpoint** (creates/updates weather alerts and run history; must **NEVER** be called as a read-only check).
  - Read endpoints: `GET /api/ops/weather-bulletins`, `GET /api/ops/weather-alerts`, `GET /api/ops/weather-alerts/{id}/history`, `GET /api/cruises/{id}/weather-references`, `GET /api/cruises/{id}/weather-reviews`.
- **Service:** `be01a/src/main/java/com/casms/coreiam/WeatherMonitoringService.java`
  - Scheduled sweep: `@Scheduled(fixedDelayString = "${casms.weather.monitor.interval-ms:10800000}")` (default 3h), gated by `casms.weather.monitor.enabled` (source default `false`).
  - Provenance separation: scheduled tick passes `triggeredByActorId = null` (`SYSTEM_JOB`), whereas manual `POST /api/ops/weather-monitoring/run` passes `triggeredByActorId = actor.id()` (`SYSTEM_JOB`).
  - Multi-instance lock: dedicated JDBC `Connection` for session-level `pg_try_advisory_lock(hashtext('casms_weather_monitor_sweep'))` / unlock.
  - Append-only history: `weather_alert_history` blocks `DELETE` at DB ACL level; deterministic `material_hash` deduplicates adjacent hazardous hourly episodes.
- **Provider Adapter:** `be01a/src/main/java/com/casms/coreiam/WeatherProviderAdapter.java`
  - Live fetch gated by `casms.weather.open-meteo.enabled` (source default `false`).
  - Explicit status handling: missing port coordinates -> `UNAVAILABLE`; `validAt > now + 7d` -> `OUTSIDE_HORIZON`; `validAt < now - 6h` -> `STALE`; `liveEnabled == false` -> `UNAVAILABLE`.
  - 600s per-`(lat, lon)` success cache + 30s bounded backoff (honoring `Retry-After` up to 120s).
- **Local Test Coverage:** Verified PASS in `BeHandoffG1G6_20261230UnitTest` (7/7 PASS) and `PostgresSc01AndDbFinalTest` (PASS).

## 2. Read-Only Online & AWS/SSM Scope Audit

- **Public HTTPS Health (`https://fcraft.io.vn/api/public/cruises`):** `HTTP 200` (11,989 bytes).
- **Open-Meteo Upstream Reachability (Read-Only Probe from local runner):**
  - `https://marine-api.open-meteo.com/v1/marine?latitude=20.9101&longitude=107.1839&hourly=wave_height&timezone=Asia%2FHo_Chi_Minh&forecast_days=1` -> `HTTP 200` (853 bytes)
  - `https://api.open-meteo.com/v1/forecast?latitude=20.9101&longitude=107.1839&hourly=wind_gusts_10m,precipitation&timezone=Asia%2FHo_Chi_Minh&forecast_days=1` -> `HTTP 200` (1,019 bytes)
- **AWS/SSM Read-Only Capability Audit (`infra/aws-ssm/*.json`):**
  - Audited all 4 scoped custom SSM documents (`CASMS-VerifyCleanCoreOnline.json`, `CASMS-FleetReadOnlyAudit.json`, `CASMS-BackupDemoDbOnly.json`, `CASMS-ProvisionCleanCoreDemo.json`).
  - None of the existing read-only SSM documents inspect `CASMS_WEATHER_MONITOR_ENABLED` / `CASMS_WEATHER_OPEN_METEO_ENABLED` / `CASMS_WEATHER_ALERT_EMAIL_ENABLED` from `docker inspect casms-backend`, nor do they query `casms_core.weather_alert`, `weather_alert_history`, `weather_reference`, or `port` coordinate coverage on the live EC2 database.
  - `CASMS-GitHub-DemoOps-Role` intentionally excludes `AWS-RunShellScript`.
  - **Result:** Live AWS container weather flags, scheduler execution logs, provider status, and DB provenance are recorded as **`RUNTIME_NOT_VERIFIED`** (not inferred from `.env.example` or `docker-compose.yml` defaults).

## 3. Safe Verification & Activation Plan (Zero Online Mutation Taken)

1. **Read-only live verification first (no state change):** Extend `CASMS-VerifyCleanCoreOnline.json` or `CASMS-FleetReadOnlyAudit.json` (with AWS Owner updating SSM DefaultVersion) to print boolean-only values of `CASMS_WEATHER_MONITOR_ENABLED`, `CASMS_WEATHER_OPEN_METEO_ENABLED`, `CASMS_WEATHER_ALERT_EMAIL_ENABLED` from `casms-backend` container config (never secrets), plus read-only counts from `casms_core.port` (missing lat/lon count) and latest timestamps/provenance from `casms_core.weather_alert` / `weather_alert_history`.
2. **Controlled activation (only after PO approval):** If live verification confirms weather flags are `false`, add a dedicated audited mode (mirroring `enable-demo-sepay`) to update only `CASMS_WEATHER_MONITOR_ENABLED=true` and `CASMS_WEATHER_OPEN_METEO_ENABLED=true` (keeping `CASMS_WEATHER_ALERT_EMAIL_ENABLED=false` while SMTP is `FAIL_CLOSED`), then optionally trigger `POST /api/ops/weather-monitoring/run` as `OPERATIONS_MANAGER` once approved as a write action.
