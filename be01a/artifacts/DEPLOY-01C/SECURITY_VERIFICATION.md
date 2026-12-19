# CASMS — DEPLOY-01C Security Verification

1. **R06 Password Exposure Eliminated (`scripts/init-clean-core-db.sh`):**
   - Replaced raw `SELECT set_config(...)` output with boolean-wrapped `SELECT (set_config(...) IS NOT NULL)` under `psql -q` with stdout redirected to `/dev/null`.
   - **Sentinel Test (`T26`):** Executed `init-clean-core-db.sh` with disposable sentinel password `SENTINEL_DEPLOY01C_NO_LEAK_99` and verified **`0` occurrences** of sentinel, DDL, runtime, or JWT secrets in script stdout, `docker logs casms-db`, and all provisioning/deployment logs (`CREDENTIAL_LEAKS=0`).
2. **Protected `.env` Provisioning (`scripts/provision-clean-core.sh`):**
   - Generates secrets & Ed25519 keypairs in memory (`openssl genpkey -algorithm ED25519` — zero temp key files written to disk) with `umask 077` and `chmod 600`.
   - Rejects revoked historical key IDs, preserves existing valid secrets on retry/resume, and enforces `COREIAM_SEPAY_ENABLED=false` and `COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED`.
3. **Database Least-Privilege & ACL Integrity (`T22`, `T23`):**
   - `186/186` exact object-by-object ACL & ownership parity against Flyway `B40 + V41..V43`, `5/5` `SECURITY DEFINER` functions owned by `casms_be01a_ddl` (`0` superuser), and negative DB guards (`CREATE TABLE` denied, append-only `DELETE` denied, V43 confirmed route immutability enforced) all PASS.
4. **No Secrets or Dumps in Git:** Verified zero `.env`, `.dump`, private keys, or credentials tracked in repository.
