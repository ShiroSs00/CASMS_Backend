# Quiesced Backup & Full Disposable Restore Drill (`HF03-PRE-02`)

Proves **PC-05** on real PostgreSQL 17.12 with the full `DATA-03 V47 HF03` dataset:

1. **Full Quiesce Verification:** Active backend writers terminated via `pg_terminate_backend` and verified `SELECT count(*) FROM pg_stat_activity WHERE datname = <src_db> AND pid <> pg_backend_pid()` == **`0`** before starting `pg_dump -Fc`.
2. **Atomic Backup & Checksum:**
   - Cycle 1 backup (`casms_be01a_demo`): `60,486,619` bytes, SHA-256 `af06a516ced5a484...`, `pg_restore --list` = `1,278` entries.
   - Cycle 2 backup (`casms_be01a_data03_cand_1`): `60,486,583` bytes, SHA-256 `c2d226a516dd2f39...`, `pg_restore --list` = `1,278` entries.
3. **Full Disposable Restore of Exact Saved Backup:**
   - Restored each saved backup into a fresh temporary PostgreSQL 17 database (`casms_be01a_bkpverify_c1` / `casms_be01a_bkpverify_c2`) with `pg_restore --exit-on-error`.
   - Verified `107/107` base tables and exact row count (`196,107` on post-boot Cycle 1 source; `196,105` on pristine Cycle 2 source), then dropped the temporary verification database cleanly.
4. **Fault-Injection Coverage (`scripts/test-reset-hardening.sh`):**
   - `T10`: Simulated `pg_dump` failure -> aborts fail-closed before creating candidate DB; `.env` and `CURRENT_DB` untouched.
   - `T11`: Simulated `pg_restore` verification failure -> aborts fail-closed before creating candidate DB; temporary verify DB dropped via `CREATED_VERIFY_BKP_DB=1` guard.
