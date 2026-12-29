# CASMS — DATA-06.1 FINAL RESET COMPATIBILITY REPORT

## 1. Executive Verdict

**FINAL STATUS:** `READY_FOR_ONLINE_RESET` *(pending PR #151 merge + AWS Owner DefaultVersion update for `CASMS-ProvisionCleanCoreDemo` and `CASMS-BackupDemoDbOnly`)*

- **Repository:** `ShiroSs00/CASMS_Backend`
- **PR:** `#151` (`feat/data06-prepare-demo-cutover`)
- **Synced `origin/main` Baseline:** `0affed6a4399dbd3ddf1aeb82a542ec48c3f8f8c` (preserves 100% of PR #150 & Flyway **V48** business logic untouched; zero edits in `be01a/src/`, FE, Mobile, APK, or HF03 SQL dump)
- **Official Dump (Unchanged):** `CASMS_DATA03_V47_HF03_FINAL.dump` (`60,486,333` bytes, SHA-256 `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`)
- **Online Mutation Guard:** ZERO online AWS deployments, resets, or production/demo database mutations were executed during DATA-06.1.
- **Additional AWS Permissions Required:** **NONE** (no IAM policy changes or new AWS permissions required).

---

## 2. Live V47 -> V48 Upgrade & Runtime Verification Proof (PostgreSQL 17.12)

Full matrix recorded in `01_V47_TO_V48_COMPATIBILITY_MATRIX.csv` (**7/7 PASS**):

| Check ID | Scope | Verified Evidence | Verdict |
|---|---|---|---|
| `PRE-BOOT-V47` | Pre-boot HF03 V47 Baseline & ACL | `107` tables, `196,105` rows, Flyway `V47`, `scripts/verify-clean-core-db.sh --mode=initial --require-version=47` PASS (`197/197` V47 ACL), dump SHA-256 verified | **PASS** |
| `POST-BOOT-V48-DB` | Flyway V47 -> V48 Upgrade, Hibernate & V48 ACL | Latest V48 Backend JAR booted cleanly; Flyway applied `V48` (`48\|467536327\|t`); Hibernate `ddl-auto=validate` PASS; `scripts/verify-clean-core-db.sh --mode=update --require-version=48` PASS (`197/197` V48 ACL) | **PASS** |
| `POST-BOOT-V48-SHORE` | V48 Policy, Column Width & Shore Integrity Trigger | `fleet_standard_catalog_policy` = `BHAYA_SOUL,CAPELLA_CRUISE,BHAYA-SOUL-V1.1,CAPELLA-V1.1`; `payment_reconciliation.resolution_note` max length = `2000`; negative `ONSHORE` `offering_window` insert on `DRAFT` cruise rejected with `ERRCODE 23514` (`guard_offering_window_shore_integrity()`) | **PASS** |
| `API-PUBLIC-V48` | Public Cruises & Sellability UUID Parity | `GET /api/public/cruises` HTTP `200`; `16/16` exact public UUIDs; `8/8` exact sellable UUIDs; `transactionReady=true` count = `0` (fail-closed) | **PASS** |
| `API-AUTH-RBAC-V48` | Auth Fail-Closed & Negative RBAC | Unauthenticated `GET /api/auth/me` = `401`; `PASSENGER` `GET /api/admin/users` = `403`; `PASSENGER` `GET /api/finance/reconciliations` = `403` | **PASS** |
| `API-FIN-DASH-V48` | Finance & Operations Dashboards | `GET /api/finance/dashboard` = `200` (`bookings=3571`), `GET /api/finance/reconciliations` = `200`, `GET /api/operations/dashboard` = `200` | **PASS** |
| `API-3D-MODELS-V48` | 3D Ship Models & GLB Asset Integrity | `GET /api/ship-models` = `200` (`BHAYA_SOUL` & `CAPELLA_CRUISE`); Capella GLB = `200` (`8,359,532` bytes, SHA-256 `6a042ceb9139cee4...`) | **PASS** |

---

## 3. Hardening Changes Implemented in DATA-06.1

1. **Pre-boot V47 vs Post-boot V48+ Separation (`scripts/reset-demo-data.sh`, `.github/workflows/be01a-clean-core-ci.yml`)**
   - `scripts/reset-demo-data.sh` now explicitly distinguishes `PRE_BOOT_FLYWAY_VERSION` (default `47` for the restored HF03 dump) from dynamic `POST_BOOT_FLYWAY_VERSION` (auto-detected from `be01a/src/main/resources/db/core-migration/V*__*.sql`, resolving to `48`).
   - Post-boot verification executes `scripts/verify-clean-core-db.sh --mode=update --require-version="${POST_BOOT_FLYWAY_VERSION}"` and records both versions in `last-demo-reset.env`.
   - `.github/workflows/be01a-clean-core-ci.yml` fresh DB gate updated to `--require-version=48` with explicit JAR verification for `V48__fleet_standard_catalog_policy_live_model_codes.sql`.
2. **True Restore-Proof Gate (`infra/aws-ssm/CASMS-BackupDemoDbOnly.json`, `scripts/provision-clean-core.sh`)**
   - `CASMS-BackupDemoDbOnly.json` now atomically writes `${DUMP_PATH}.restore-proof.env` (`0440 root:ubuntu`) **only after** disposable `pg_restore --exit-on-error` + `RESTORED_FAILED_FW=0` + `RESTORED_TABLES>=102` + `RESTORED_SECDEF=0` succeed.
   - `scripts/provision-clean-core.sh --mode=prepare-demo-cutover` now **rejects** `.dump` + `.sha256` without a valid `.restore-proof.env` and enforces exact matching of `RESTORE_PROOF_STATUS=PASS`, `SOURCE_DB == COREIAM_DATABASE_NAME`, `BACKUP_FILE`, `BACKUP_SHA256 == actual sha256`, `RESTORED_TABLES >= 102`, `RESTORED_FAILED_FW=0`, and `RESTORED_SECDEF=0`.
3. **PG 17 Locale Collation Parity Fix (`scripts/verify-clean-core-db.sh`)**
   - Fixed a false-positive ACL diff between Debian `postgres:17.12` (`en_US.utf8`) and Alpine `postgres:17-alpine` (`C` collation) by sorting both baseline and actual ACL streams with `LC_ALL=C sort` prior to `diff -u`.
4. **Expanded Regression Suite (`scripts/test-reset-hardening.sh`, `scripts/test-fleet-backup-audit.sh`)**
   - Added `T41` (reject `.dump` + `.sha256` without `.restore-proof.env`), `T42` (reject mismatched `SOURCE_DB` in restore proof), and `T43` (verify `PRE_BOOT_FLYWAY_VERSION=47` / `POST_BOOT_FLYWAY_VERSION=48` separation) -> **43/43 PASS**.
   - Added `.restore-proof.env` assertions (`RESTORE_PROOF_STATUS=PASS`, `SOURCE_DB`, `RESTORED_FAILED_FW=0`, `RESTORED_SECDEF=0`) to `T01_valid_backup` in `scripts/test-fleet-backup-audit.sh`.

---

## 4. Scope Compliance Confirmation

- **FE / Mobile / APK:** Untouched.
- **Business Logic (`be01a/src/`):** Untouched (zero diff vs `origin/main` `0affed6a`).
- **HF03 Dump:** Untouched (`CASMS_DATA03_V47_HF03_FINAL.dump` upgraded cleanly from V47 -> V48 on boot; no dump regeneration needed).
- **Online Environment:** Untouched (no reset or deploy triggered).
