# FLEET-STANDARD-01.2 — Flyway & Exact ACL Verification (FS-R11 & FS-R14)

## 1. Schema Version Progression (Distinguishing Pre-Boot, Live, and Target States)

| State | Flyway Version | Base Tables (`casms_core`) | Exact ACL Objects | Exact Flyway Checksum | Purpose |
|---|---:|---:|---:|---:|---|
| **DATA-02 V43.2.1 Pristine (Pre-Boot)** | `43` | `102` | `186` (`CLEAN_CORE_V43_ACL_BASELINE.tsv`) | `1025518274` | Restored pristine dump before backend boot |
| **IAM-R01** | `44` | `102` | `187` (`CLEAN_CORE_V44_ACL_BASELINE.tsv`) | `1129286435` | Passenger role immutability trigger |
| **IAM-04 (Prior `main`)** | `45` | `102` | `187` (`CLEAN_CORE_V45_ACL_BASELINE.tsv`) | `623199981` | `app_user.contact_email` |
| **IAM-R02 (Merged PR #138)** | `46` | `103` | `189` (`CLEAN_CORE_V46_ACL_BASELINE.tsv`) | `37121133` | `otp_rate_limit_event` + `guard_no_passenger_admin_invite()` |
| **FLEET-STANDARD-01.2 (Target PR #139)** | `47` | `107` | `197` (`CLEAN_CORE_V47_ACL_BASELINE.tsv`) | `-1027431378` | `fleet_standard_catalog_policy`, `ship_model_cabin_profile`, `ship_model_cabin_profile_allowed_type`, `ship_model_binding` + 4 `SECURITY DEFINER` functions |

## 2. SECURITY DEFINER Audit (Zero Superuser Ownership, Zero `PUBLIC` Execute)

All 4 new `SECURITY DEFINER` functions introduced in `V47`:

| Function | Owner | `prosecdef` | `search_path` | `PUBLIC` Execute | Runtime Execute |
|---|---|---:|---|---|---|
| `casms_core.seed_initial_ship_model_binding()` | `casms_be01a_ddl` (non-superuser) | `true` | `pg_catalog, casms_core` | **REVOKED** | **REVOKED** (trigger-only) |
| `casms_core.execute_authorized_ship_model_cutover(uuid,uuid,integer,bigint,uuid,text)` | `casms_be01a_ddl` (non-superuser) | `true` | `pg_catalog, casms_core` | **REVOKED** | `GRANT EXECUTE` (requires active `ADMIN`/`OPERATIONS_MANAGER` + `casms.actor_id` context match) |
| `casms_core.set_model_version_standard_eligibility(uuid,text,uuid)` | `casms_be01a_ddl` (non-superuser) | `true` | `pg_catalog, casms_core` | **REVOKED** | `GRANT EXECUTE` (requires `FLEET_MODEL_VERSION` + `casms.actor_id` context match) |
| `casms_core.set_fleet_standard_catalog_policy(boolean,text,uuid)` | `casms_be01a_ddl` (non-superuser) | `true` | `pg_catalog, casms_core` | **REVOKED** | `GRANT EXECUTE` (requires `ADMIN` + `casms.actor_id` context match) |

## 3. Direct Runtime DML Restrictions Verified

- `casms_core.ship_model_binding`: `SELECT` only for `casms_be01a_runtime` (`INSERT`/`UPDATE`/`DELETE` denied).
- `casms_core.fleet_standard_catalog_policy`: `SELECT` only for `casms_be01a_runtime`.
- `casms_core.ship_model_version.standard_eligibility`: Direct `UPDATE` revoked from `casms_be01a_runtime`; governed solely through `set_model_version_standard_eligibility(...)`.

## 4. Real PostgreSQL 17 Verification Status

- **Status:** **PASS** (`BE01A Clean Core CI` Run `51973642338`, Job `160693980682`, `18m46s`, verified code HEAD `144935c70a4c3418e9f91a06566b85542035f748`).
- Verified directly on real PostgreSQL 17.12 databases via `bash scripts/verify-clean-core-db.sh --mode=update --require-version={45,46,47} LOCAL`:
  - **V45:** `102` tables, `6/6` checksums (`B40 + V41..V45`), `187/187` exact ACL parity, `0` superuser `SECURITY DEFINER`.
  - **V46 (IAM-R02):** `103` tables, `7/7` checksums (`B40 + V41..V46`), `189/189` exact ACL parity, `0` superuser `SECURITY DEFINER`.
  - **V47 (FLEET-STANDARD-01.2):** `107` tables, `8/8` checksums (`B40 + V41..V47`), `197/197` exact ACL parity, `0` superuser `SECURITY DEFINER`, `0` `PUBLIC` `EXECUTE` on all 4 V47 `SECURITY DEFINER` functions.
