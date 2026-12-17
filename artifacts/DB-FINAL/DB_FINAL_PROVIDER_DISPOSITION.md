# DB-FINAL Managed Database & External Provider Disposition

## 1. Managed PostgreSQL 17 Provider Assessment
| Requirement | Clean Core Requirement | Status |
|---|---|---|
| Engine Version | PostgreSQL 17.x (`server_version_num >= 170000`) | Verified on local PG 17.12 & GitHub CI PGDG PG 17 |
| Database Naming | Dedicated `casms_be01a_<env>` database | Required before staging/production cutover |
| Role Separation | Dedicated `casms_be01a_ddl` + `casms_be01a_runtime` roles | Verified locally & in CI; managed provider provisioning pending |
| Direct Connection & TLS | Direct non-pooled DDL connection + verified TLS (`sslmode=verify-full`) | Required in production |
| Extensions | `pgcrypto` | Verified in `V1` and `B40` |
| Prisma / Supabase Managed DB | Candidate only; not mutated or tested live during DB-FINAL | `MANAGED_DB_PROVIDER_COMPATIBILITY_NOT_VERIFIED` |

## 2. External Service Providers (SC-BE07 / SC-BE08 / P04.2)
- **Open-Meteo Marine & Forecast API**: Integrated in `WeatherProviderAdapter.java`, disabled by default (`casms.weather.open-meteo.enabled=false`). Zero live network calls in CI.
- **Official Vietnam Weather Warning Feed (NCHMF)**: No verified official public machine-readable API endpoint configured. Manual OPS ingestion (`weather_bulletin`, `MANUAL_INGESTION`) implemented; flag `OFFICIAL_WEATHER_WARNING_FEED_CONFIGURATION_REQUIRED` preserved.
- **Maritime Routing API / Electronic Chart Dataset**: No licensed external routing API configured. `POST /api/route-legs/estimate` supports OPS-confirmed legs, operator-sourced distances, and explicitly-caveated Haversine geographic lower-bound reference; flag `MARITIME_ROUTE_PROVIDER_CONFIGURATION_REQUIRED` preserved.
- **OPS Weather Alert Email / Passenger Email Transport**: `OPS_EMAIL_CONFIGURATION_PENDING` and `P04_2_PROVIDER_CONFIGURATION_REQUIRED` preserved until production SMTP credentials are provisioned.
