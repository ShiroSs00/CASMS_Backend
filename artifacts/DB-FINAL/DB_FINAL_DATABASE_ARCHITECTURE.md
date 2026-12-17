# CASMS Clean Core — Single Primary Database Architecture

## 1. Authoritative Topology
- **Target**: Exactly **one authoritative PostgreSQL 17.x database per environment** (`casms_be01a_<env>`), single application schema `casms_core`, Flyway history in `public.flyway_schema_history`.
- **No secondary active database for backups**; no onboard Edge PostgreSQL database for Clean Core.
- **POS Client Persistence**: Unsent usage/attendance events are stored locally on POS devices and synchronized post-voyage via canonical `/api/offline/*` endpoints. Operational snapshots (`offline_snapshot`) are read-only operational bundles, NOT database backups.
- **Passenger Mobile Cache**: Read-only local cache only; zero offline bookings or payments.

## 2. Security & Least-Privilege Role Separation
- **DDL Role (`casms_be01a_ddl`)**: Owns database and `casms_core` schema; executes Flyway migrations (`V1–V40` or `B40`) exclusively.
- **Runtime Role (`casms_be01a_runtime`)**: Holds DML-only grants (`SELECT`, `INSERT`, `UPDATE`, targeted `DELETE`) on `casms_core` tables and read-only `SELECT` on `public.flyway_schema_history`. Zero `CREATE`/`ALTER`/`DROP` privileges (`has_schema_privilege(runtime, 'casms_core', 'CREATE') = false`).
- **Database Naming & Isolation Guard**: Enforced in `IsolatedFlywayConfiguration.java`, `V1__core_iam.sql`, and `B40__casms_core_baseline.sql` (`^casms_be01a_[a-z0-9_]{1,48}$`). Legacy root databases and non-PG17 servers fail fast.

## 3. Active vs Legacy vs Backup Separation
| Component | Classification | Notes |
|---|---|---|
| `be01a/` + `casms_core` (`V1–V40` / `B40`) | `ACTIVE_CLEAN_CORE` | Canonical Clean Core runtime & schema |
| `be01a/database/` (`backup.*`, `restore.*`, `verify-backup.sh`) | `ACTIVE_CLEAN_CORE` | Portable pg_dump/pg_restore backup & drill toolkit |
| `be01a/deploy/`, `be01a/Dockerfile`, `be01a/docker-compose.yml` | `ACTIVE_CLEAN_CORE` | Dedicated Clean Core deployment package |
| Root legacy Spring Boot runtime, `V200–V214`, `Dockerfile`, `deploy.sh` | `ACTIVE_LEGACY_CUTOVER_REQUIRED` | Untouched until authorized production cutover |
| `.github/workflows/sync-codecommit.yml` | `ACTIVE_LEGACY_CUTOVER_REQUIRED` | Manual `workflow_dispatch` only; zero auto-triggers |
| `docker-compose.edge.yml`, `scripts/edge/` | `ARCHIVE` | Legacy shipboard Edge DB — not used by Clean Core |
