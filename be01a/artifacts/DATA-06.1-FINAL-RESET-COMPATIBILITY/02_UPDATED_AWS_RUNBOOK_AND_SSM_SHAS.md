# CASMS — DATA-06.1 UPDATED AWS RUNBOOK & SSM DOCUMENT SHA-256 REGISTRY

## 1. SSM Document SHA-256 Registry (PR #151 Final)

| SSM Document Name | Repository Path | SHA-256 | Update Required? |
|---|---|---|---|
| `CASMS-ProvisionCleanCoreDemo` | `infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json` | `780ee3b9eb56d12f9b6f508ef04e6f2b0b92a5d74f5f852032121162702eae5b` | **YES** (adds `prepare-demo-cutover` mode) |
| `CASMS-BackupDemoDbOnly` | `infra/aws-ssm/CASMS-BackupDemoDbOnly.json` | `d8bff23705a559ffabc0806a0642f6145ed6d840307e6d0303f22a1ba2873ba3` | **YES** (emits atomic `*.dump.restore-proof.env` after disposable restore PASS) |
| `CASMS-ResetDemoData` | `infra/aws-ssm/CASMS-ResetDemoData.json` | `5722f7917d74d1ea8ede05f649360708dd9e65c3c8b345af333695f961da5803` | No change in DATA-06.1 |
| `CASMS-FleetReadOnlyAudit` | `infra/aws-ssm/CASMS-FleetReadOnlyAudit.json` | `9331af73905653504bc15b4012956fbf9a58e58594e7aca24ae16bf73f8103c2` | No change in DATA-06.1 |
| `CASMS-VerifyCleanCoreOnline` | `infra/aws-ssm/CASMS-VerifyCleanCoreOnline.json` | `ccb9e3278a4ada0081930e4a1e1bee0b6e0e1c5786526798c472532176ce3dc6` | No change in DATA-06.1 |

> **IAM Policy Note:** **ZERO** new AWS IAM permissions are required. Both `CASMS-GitHub-DemoOps-Role` and `CASMS-GitHub-DemoReset-Role` already hold scoped `ssm:SendCommand` access to these exact document names.

---

## 2. AWS Owner One-Time SSM Update Commands (After PR #151 Merges to `main`)

Run on AWS Account `759262713060`, region `ap-southeast-1`, from a clean checkout of `main`:

```bash
# 1. Verify exact SHA-256 before uploading
sha256sum infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json infra/aws-ssm/CASMS-BackupDemoDbOnly.json

# Expected:
# 780ee3b9eb56d12f9b6f508ef04e6f2b0b92a5d74f5f852032121162702eae5b  infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json
# d8bff23705a559ffabc0806a0642f6145ed6d840307e6d0303f22a1ba2873ba3  infra/aws-ssm/CASMS-BackupDemoDbOnly.json

# 2. Update CASMS-ProvisionCleanCoreDemo and promote new version to DefaultVersion
PROV_VER=$(aws ssm update-document \
  --region ap-southeast-1 \
  --name CASMS-ProvisionCleanCoreDemo \
  --content file://infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json \
  --document-version '$LATEST' \
  --query 'DocumentDescription.DocumentVersion' --output text)

aws ssm update-document-default-version \
  --region ap-southeast-1 \
  --name CASMS-ProvisionCleanCoreDemo \
  --document-version "${PROV_VER}"

# 3. Update CASMS-BackupDemoDbOnly and promote new version to DefaultVersion
BKP_VER=$(aws ssm update-document \
  --region ap-southeast-1 \
  --name CASMS-BackupDemoDbOnly \
  --content file://infra/aws-ssm/CASMS-BackupDemoDbOnly.json \
  --document-version '$LATEST' \
  --query 'DocumentDescription.DocumentVersion' --output text)

aws ssm update-document-default-version \
  --region ap-southeast-1 \
  --name CASMS-BackupDemoDbOnly \
  --document-version "${BKP_VER}"
```

---

## 3. Exact Execution Sequence for Online HF03 Cutover (When Approved)

1. **Merge PR #151** into `main` (after CI GREEN and reviewer approval).
2. **AWS Owner** updates `CASMS-ProvisionCleanCoreDemo` and `CASMS-BackupDemoDbOnly` DefaultVersions (Section 2 above).
3. **Sync CodeCommit** (`sync-codecommit.yml`) so EC2 receives the V48 Backend + updated `scripts/` bundle.
4. **Backup & Restore Proof:** Run `Fleet Demo Audit & Backup Only` (`mode=backup-only`). Confirm `BACKUP_AND_RESTORE_VERIFY=PASS` and atomic creation of `*.dump.restore-proof.env`.
5. **Prepare Demo Cutover:** Run `Provision Clean Core Demo` (`mode=prepare-demo-cutover`, `maintenance_confirmed=YES`, `confirmation=PREPARE_DEMO_CUTOVER_FAIL_CLOSED`). Verifies `.restore-proof.env`, backs up `.env`, sets `COREIAM_SEPAY_ENABLED=false` & `COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED`, and leaves DB/BE untouched.
6. **Preflight & Stage Candidate:** Run `Provision Clean Core Demo` (`mode=preflight`) then `stage-candidate` (validates `CASMS_DATA03_V47_HF03_FINAL.dump` SHA-256 `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`).
7. **Await Explicit Cutover Approval**, then execute `Reset Demo Data` (`RESET_DEMO_DATA`):
   - Pre-boot gate validates V47 (`107` tables, `196,105` rows, `197/197` V47 ACL).
   - Backend V48 boots, upgrades Flyway `V47 -> V48` (`467536327`), validates Hibernate.
   - Post-boot gate validates V48 (`--mode=update --require-version=48`, `197/197` V48 ACL) + live API smoke (public/sellable UUIDs, Auth/RBAC, Finance, Dashboard, 3D models).
8. **Final Read-Only Online Verification:** Run `Verify Clean Core Online` (`include_ssm_check=true`).
