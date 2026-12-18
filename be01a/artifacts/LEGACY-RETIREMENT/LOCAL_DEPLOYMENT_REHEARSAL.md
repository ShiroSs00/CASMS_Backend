# CASMS — Local Docker Deployment Rehearsal Report (LEG-07)

- **Compose Stack:** Root `docker-compose.yml` (`casms-db` PG17 private + `casms-backend` on `127.0.0.1:8080`).
- **Config Validation:** `docker compose config --quiet` -> **PASS**.
- **Root Docker Build:** `docker compose build casms-backend` -> **PASS** (`BUILD SUCCESS`, non-root `casms:10001`, verified `B40__casms_core_baseline.sql` + `V43` inside JAR, zero legacy migrations).
- **Database Restore:** Restored `CASMS_DATA02_V43_2_1_FINAL.dump` into `casms-db` (`casms_be01a_rehearsal`) -> **`102/102`** tables, **`170,571`** static rows.
- **Container Startup & Provenance:**
  - `GET http://127.0.0.1:8080/api/public/cruises` -> **`HTTP 200`** (`9` cruises: `6` OPEN + `3` NOT_OPEN).
  - `/app/BUILD_PROVENANCE.txt`: `module=be01a`, `artifact=com.casms:casms-be01a:0.0.1-SNAPSHOT`, `java_version=21`, `migration_location=classpath:db/core-migration`.
- **Live Container Acceptance Suite (against `casms-backend:8080`):**
  - `55/55` real HTTP logins across all 9 HumanRoles -> **PASS**.
  - `240/240` cruise readiness (`0` `SHIP_INSPECTION_MISSING`) -> **PASS**.
  - `8/8` `APPROVED/PENDING` departure gate (`T3_INSPECTION_NOT_READY`, `422`) -> **PASS**.
  - `46/46` HTTP smoke tests (including exact Finance Dashboard VND totals) -> **PASS**.
  - `POST /api/internal/bookings/expire-holds` repeat idempotency (`expiredCount=0`, `booking_audit_log=6,085`, `total_rows=170,577`) -> **PASS**.
- **Cleanup:** `docker compose down -v` and temporary rehearsal `.env` removed cleanly.
