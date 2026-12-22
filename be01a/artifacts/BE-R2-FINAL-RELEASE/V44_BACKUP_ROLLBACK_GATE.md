# V44 Backup & Rollback Safety Gate (`BE-R2-FINAL-RELEASE`)

## Status: `ACCESS_REQUIRED` (Blocks Online AWS Deploy Until AWS Owner Backup)

### 1. Flyway V44 Migration Profile
- **Migration:** `V44__iam_r01_passenger_role_immutability.sql` (checksum `1129286435`).
- **Schema Impact:** Additive trigger function `casms_core.guard_passenger_role_immutable()` + `BEFORE UPDATE` trigger on `casms_core.app_user`. Base table count remains **102**; canonical ACL count transitions **186 -> 187**.
- **Verification Script Compatibility:** `scripts/verify-clean-core-db.sh` supports both pre-V44 (186 ACL) and post-V44 (187 ACL). Note: SSM document `CASMS-VerifyCleanCoreOnline` log label still prints "Flyway V43", while the underlying `verify-clean-core-db.sh` checks actual `flyway_schema_history` rows and selects V43 or V44 ACL baseline dynamically.

### 2. Old Clean Core Image Rollback Compatibility (Requires Empirical Rehearsal)
- **Live Running Image (`source_digest=40889090...`, pre-V44):** Uses Spring Boot 3.3.4 / Flyway 10 with `spring.flyway.validate-on-migrate: true` and default `ignoreMigrationPatterns` (`*:future` per Redgate Flyway docs).
- **No Unverified Assumption:** Because Flyway 10 defaults `ignoreMigrationPatterns` to `*:future`, a V44 migration applied in DB may be treated as `future` rather than failing validation — OR may still interact with `IsolatedFlywayConfiguration` / `verify-clean-core-db.sh` / app behavior. Therefore, **old-image compatibility MUST be empirically rehearsed** by booting the actual pre-V44 image AND the `c89f3900` (V44-without-R2) image on a V44-migrated PG17 clone before declaring `APP_ROLLBACK_REHEARSAL_PASS`.
- **Safe Recovery Options (NEVER drop trigger, delete `flyway_schema_history`, or reset to DATA-02 pristine):**
  1. **Mandatory Pre-Deploy Live Backup:** AWS Owner takes a fresh `pg_dump -Fc` backup of current live `casms_be01a_demo` before deploying V44, verifies `pg_restore --list` inside `casms-db` and SHA-256.
  2. **Rollback Path A (App-level V44-compatible rollback):** Pin an immutable artifact built from `c89f3900` (PR #130, V44 without R2) and rehearse it on a V44 clone.
  3. **Rollback Path B (Full DB+App Recovery):** If pre-V44 DB restoration is required, restore the pre-deploy live backup into a new clean DB target after operator approval (keeping both DBs for investigation; never overwrite live DB blindly).

### 3. Why Live Backup Is `ACCESS_REQUIRED`
- Existing GitHub Actions OIDC/SSM roles (`CASMS-GitHub-DemoOps-Role`, `CASMS-GitHub-DemoReset-Role`) only permit the 3 scoped custom SSM documents (`CASMS-VerifyCleanCoreOnline`, `CASMS-ProvisionCleanCoreDemo`, `CASMS-ResetDemoData`) and read-only CodePipeline/CodeDeploy. None permits taking a live `pg_dump -Fc` backup.
- Per strict security guardrails, we did NOT request wildcard/shell IAM permissions and did NOT trigger `Sync main to AWS CodeCommit` before live backup.

### 4. Exact Scoped Command for AWS Owner (Single One-Time Action Before Deploy)
```bash
sudo bash <<'CASMS_BACKUP'
set -euo pipefail
umask 077
docker inspect casms-db >/dev/null
docker exec casms-db psql -U postgres -d casms_be01a_demo -Atc 'SELECT current_database()'
test "$(docker exec casms-db psql -U postgres -d casms_be01a_demo -Atc 'SELECT current_database()')" = casms_be01a_demo
d="/var/backups/casms/pre-v44-$(date -u +%Y%m%dT%H%M%SZ)"
install -d -m 0700 -o root -g root "$d"
df -h "$d"
f="$d/casms_be01a_demo_pre_v44.dump"
docker exec casms-db pg_dump -U postgres -d casms_be01a_demo -Fc > "$f"
test -s "$f"
docker exec -i casms-db pg_restore --list < "$f" > "$d/restore.toc"
test -s "$d/restore.toc"
(cd "$d"; sha256sum "$(basename "$f")" > SHA256SUMS.txt; sha256sum -c SHA256SUMS.txt)
stat -c 'backup_bytes=%s' "$f"
printf 'backup_path=%s\n' "$f"
CASMS_BACKUP
```
