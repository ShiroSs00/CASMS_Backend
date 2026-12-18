# CASMS Clean Core — Local Deployment Rehearsal & LEG-R1 R5 Verification

## Part A: LEG-07 End-to-End Docker Compose Functional Acceptance (PASS)
- Restored approved `CASMS_DATA02_V43_2_1_FINAL.dump` (`73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d`) into PostgreSQL 17 (`102/102` tables, `170,571` static rows).
- Booted single Clean Core container (`casms-backend` on `127.0.0.1:8080`, `module=be01a`, Java 21 non-root `casms:10001`).
- Live HTTP acceptance: `55/55` real HTTP logins PASS, `240/240` readiness PASS (`0` missing inspection), `8/8` `APPROVED/PENDING` departure gates PASS (`422`), `46/46` HTTP smoke PASS, repeat `POST /api/internal/bookings/expire-holds` idempotent (`expiredCount=0`, `total_rows=170,577`).

## Part B: LEG-R1 R5 Real Disposable Deployment Script Verification (14/14 PASS)

Executed directly against the real repository scripts (`scripts/init-clean-core-db.sh`, `scripts/restore-clean-core-db.sh`, `scripts/verify-clean-core-db.sh`, `scripts/deploy.sh`, `scripts/rollback-clean-core.sh`) on disposable PostgreSQL 17 + Docker containers:

| ID | Scenario | Expected | Actual | Status | Evidence |
|---|---|---|---|---|---|
| R5-01 | `init-clean-core-db.sh` special-char passwords & identifier validation | PASS | PASS | **PASS** | Both `casms_be01a_ddl` and `casms_be01a_runtime` authenticated with single-quote/special-char passwords |
| R5-02 | `deploy.sh` against empty DB (no DATA-02 restored) | FAIL_CLOSED | FAIL_CLOSED | **PASS** | Blocked initial cutover on empty DB (`0/102` tables) |
| R5-03 | `restore-clean-core-db.sh` invalid SHA-256 checksum | FAIL_CLOSED | FAIL_CLOSED | **PASS** | Rejected tampered dump on SHA-256 mismatch against manifest |
| R5-04 | `restore-clean-core-db.sh` mid-restore failure | FAIL_CLOSED_CLEAN | FAIL_CLOSED_CLEAN | **PASS** | Atomic `--single-transaction` rollback left `0` objects and `EXIT` trap cleaned `0` temp dumps |
| R5-05 | Official DATA-02 V43.2.1 restore + repeat overwrite guard | PASS | PASS | **PASS** | Restored `102` tables + Flyway `B40+V41..V43` checksums `4/4` + ownership/ACL verified; repeat restore refused; `0` temp dumps left |
| R5-06 | `verify-clean-core-db.sh` on DB missing tables/migrations | FAIL_CLOSED | FAIL_CLOSED | **PASS** | Blocked incomplete schema (`1/102` tables) |
| R5-07 | `deploy.sh` with wrong image provenance (`alpine:3.20`) | FAIL_CLOSED | FAIL_CLOSED | **PASS** | Rejected at pre-switch provenance gate before touching running container |
| R5-08 | `deploy.sh` initial cutover replacing Legacy container (`casms-legacy` project + name/port conflict) | PASS | PASS | **PASS** | Auto-detected `initial_cutover`, preserved Legacy immutable image + compose + env, replaced conflicting container, Clean Core healthy (Hibernate validated + `200` catalog + `401` auth gate) |
| R5-09 | `deploy.sh` host port conflict with unrelated container | FAIL_CLOSED | FAIL_CLOSED | **PASS** | Detected host port bound by unrelated container and aborted |
| R5-10 | `deploy.sh` Clean Core update preserving live data (no `170,571` row lock) | PASS | PASS | **PASS** | Auto-detected `clean_core_update`, switched immutable image IDs, preserved live data (`booking_audit_log=6085`) |
| R5-11 | `deploy.sh` backend readiness failure (broken runtime credentials) | FAIL_CLOSED | FAIL_CLOSED | **PASS** | Detected failed Spring/DB startup, preserved prior rollback checkpoint, exited non-zero |
| R5-12A | `rollback-clean-core.sh --mode=app-update` | PASS | PASS | **PASS** | Restored exact previous Clean Core immutable image ID without touching DB |
| R5-12B | `rollback-clean-core.sh --mode=db-recovery` without confirmation | FAIL_CLOSED | FAIL_CLOSED | **PASS** | Refused automatic overwrite of live database |
| R5-12C | `rollback-clean-core.sh --mode=initial-cutover` | PASS | PASS | **PASS** | Restored exact Legacy immutable image with Legacy Compose + Legacy env (`0` Clean Core env vars leaked) |

All disposable containers, networks, volumes, and temporary `.env` files were destroyed upon completion.
