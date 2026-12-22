# V44 Backup & Rollback Safety Gate (`BE-R2-FINAL-RELEASE`)

## Status: `ACCESS_REQUIRED` (Blocks Online AWS Deploy Until AWS Owner Backup)

### 1. Flyway V44 Migration Profile
- **Migration:** `V44__iam_r01_passenger_role_immutability.sql` (checksum `1129286435`).
- **Schema Impact:** Additive trigger function `casms_core.guard_passenger_role_immutable()` + `BEFORE UPDATE` trigger on `casms_core.app_user`. Base table count remains **102**; canonical ACL count transitions **186 -> 187**.
- **Verification Script Compatibility:** `scripts/verify-clean-core-db.sh` supports both pre-V44 (186 ACL) and post-V44 (187 ACL). Note: SSM document `CASMS-VerifyCleanCoreOnline` log label still prints "Flyway V43", while the underlying `verify-clean-core-db.sh` checks actual `flyway_schema_history` rows and selects V43 or V44 ACL baseline dynamically.

### 2. Old Clean Core Image Rollback Compatibility Finding (CRITICAL)
- **Live Running Image (`source_digest=40889090...`, pre-V44):** Configured in `be01a/src/main/resources/application.yml` with `spring.flyway.validate-on-migrate: true` and default Flyway 10 `ignoreMigrationPatterns` (does NOT ignore `*:missing`).
- **Rollback Consequence:** If V44 is applied to `casms_be01a_demo` and `scripts/deploy.sh` / `rollback-clean-core.sh --mode=app-update` rolls back to the pre-V44 `casms-backend:rollback` image, **the old image WILL FAIL Flyway validation at startup** (`Detected applied migration not resolved locally: 44`).
- **Safe Recovery Options (NEVER drop trigger, delete `flyway_schema_history`, or reset to DATA-02 pristine):**
  1. **Mandatory Pre-Deploy Live Backup:** AWS Owner takes a fresh `pg_dump -Fc` backup of current live `casms_be01a_demo` (`users=4904, cruises=241, bookings=3029, inspections=241`) before deploying V44, records SHA-256, and verifies `pg_restore --list`.
  2. **Rollback Path A (App-level V44-compatible rollback):** If an R2 app defect occurs after V44 succeeds, roll back to commit `c89f3900` (PR #130 merged on `main`, which includes V44) rather than pre-V44 `5112df06`.
  3. **Rollback Path B (Full DB+App Recovery):** If pre-V44 restoration is required, restore the pre-deploy live `pg_dump -Fc` backup using `scripts/rollback-clean-core.sh --mode=db-recovery` and restart the pinned pre-V44 image.

### 3. Why Live Backup Is `ACCESS_REQUIRED`
- Existing GitHub Actions OIDC/SSM roles (`CASMS-GitHub-DemoOps-Role`, `CASMS-GitHub-DemoReset-Role`) only permit the 3 scoped custom SSM documents (`CASMS-VerifyCleanCoreOnline`, `CASMS-ProvisionCleanCoreDemo`, `CASMS-ResetDemoData`) and read-only CodePipeline/CodeDeploy. None permits taking a live `pg_dump -Fc` backup.
- Per strict security guardrails, we did NOT request wildcard/shell IAM permissions and did NOT trigger `Sync main to AWS CodeCommit` before live backup.

### 4. Exact Scoped Command for AWS Owner (Single One-Time Action Before Deploy)
```bash
# Run on EC2 i-06e21e7a9772eabe5 (ap-southeast-1) as ubuntu/root — read-only pg_dump of current live DB
BACKUP_DIR="/var/backups/casms/pre-v44-$(date -u +%Y%m%dT%H%M%SZ)"
sudo install -d -m 0750 -o root -g ubuntu "$BACKUP_DIR"
BACKUP_FILE="${BACKUP_DIR}/casms_be01a_demo_pre_v44.dump"
sudo -u ubuntu docker exec casms-db pg_dump -U postgres -d casms_be01a_demo -Fc > "$BACKUP_FILE"
sudo chmod 0440 "$BACKUP_FILE"
sha256sum "$BACKUP_FILE" | sudo tee "${BACKUP_FILE}.sha256"
pg_restore --list "$BACKUP_FILE" | head -n 20
```
