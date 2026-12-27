# DATA-04B — Deployment & Reset Baseline Transition (DATA-02 → DATA-03 V47 HF02)

- **Official Release Manifest:** `scripts/DATA03_V47_HF02_RELEASE_MANIFEST.sha256`
  - `077450ac84b447bfc278fcb3fabe398b67c7c8507a27ba7e37bf594a03af070e  CASMS_DATA03_V47_HF02_FINAL.dump`
- **Legacy Rollback Preservation:** `scripts/DATA02_V43_2_1_RELEASE_MANIFEST.sha256` retained strictly for emergency rollback; removed from all active baseline defaults.

## Updated Components

1. `scripts/DATA03_V47_HF02_RELEASE_MANIFEST.sha256`: Pinned official DATA-03 HF02 SHA-256.
2. `scripts/verify-clean-core-db.sh`: Enforces DATA-03 V47 HF02 initial baseline (`users>=3180, cruises>=234, bookings>=3671, inspections>=234`, `107` tables, `8/8` Flyway `B40+V41..V47`, `197/197` ACL) while retaining V43 rollback compatibility.
3. `scripts/restore-clean-core-db.sh`: Defaults to `DATA03_V47_HF02_RELEASE_MANIFEST.sha256` and `--require-version=47`.
4. `scripts/reset-demo-data.sh`: Defaults to `/var/lib/casms/baselines/CASMS_DATA03_V47_HF02_FINAL.dump`, `107` tables, `196,107` exact pristine rows pre-boot, `197/197` ACL, `8/8` Flyway `B40+V41..V47`, approved demo DB regex `^casms_be01a_(demo|data03_demo)[a-z0-9_]*$`, `NEW_DB=casms_be01a_data03_demo_<ts>`, 6 negative DB guards (including V44 `PASSENGER_ROLE_IMMUTABLE`), shared `casms-ops.lock`, secret preservation, and automatic rollback.
5. `scripts/provision-clean-core.sh`: Defaults to DATA-03 HF02 dump/manifest, approves `^casms_be01a_(demo|data03_demo)[a-z0-9_]*$`, rejects both `DATA03-HISTORICAL-ED25519` and `DEMO-F4-HISTORICAL-ED25519`.
6. `.github/workflows/reset-demo-data.yml`: Updated to DATA-03 V47 HF02, `timeout-minutes: 35`, `MAX_POLL_ATTEMPTS: 145` (`1450s > 120+1200`).
7. `infra/aws-ssm/CASMS-ResetDemoData.json`, `CASMS-ProvisionCleanCoreDemo.json`, `CASMS-VerifyCleanCoreOnline.json`: Pointed active baseline to `/var/lib/casms/baselines/CASMS_DATA03_V47_HF02_FINAL.dump` and `DATA03_V47_HF02_RELEASE_MANIFEST.sha256`.
8. `infra/aws-ssm/CASMS-BackupDemoDbOnly.json` & `CASMS-FleetReadOnlyAudit.json`: Dynamic active demo DB detection from running `casms-backend` (`COREIAM_JDBC_URL` + `COREIAM_DATABASE_NAME` + `.env` + `psql current_database()`) restricted strictly to `^casms_be01a_(demo|data03_demo)[a-z0-9_]*$` on `casms-db:5432`; backup shares `casms-ops.lock` with deploy/reset.
9. `scripts/test-fleet-backup-audit.sh`: Expanded to 12/12 contract tests covering pre-cutover `casms_be01a_demo`, post-cutover `casms_be01a_data03_demo_*`, shared `casms-ops.lock` contention, and DATA-03 manifest/SSM transition.
