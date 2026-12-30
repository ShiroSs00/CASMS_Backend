# CASMS — DATA-08: SINGLE SSM DOCUMENT UPDATE & EXECUTION RUNBOOK

## 1. Only 1 SSM Document Requires Update

| SSM Document Name | File Path | Exact SHA-256 | IAM Changes Needed? |
|---|---|---|---|
| `CASMS-ProvisionCleanCoreDemo` | `infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json` | `73875381cfa378b14f796dca1461bde04343d24731a7c45f049acf6d17c14ba2` | **NONE** |

All other SSM documents (`CASMS-BackupDemoDbOnly`, `CASMS-ResetDemoData`, `CASMS-FleetReadOnlyAudit`, `CASMS-VerifyCleanCoreOnline`) are **unchanged**.

---

## 2. AWS Owner One-Time Update Command (After PR Merges to `main`)

Run on AWS Account `759262713060`, region `ap-southeast-1`, from a clean checkout of `main`:

```bash
# 1. Verify exact SHA-256
sha256sum infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json
# Expected: 73875381cfa378b14f796dca1461bde04343d24731a7c45f049acf6d17c14ba2

# 2. Upload new version & promote to DefaultVersion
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
```

---

## 3. Approved Online Execution Sequence (After Approval)

1. **Merge DATA-08 PR** into `main` (after CI GREEN).
2. **AWS Owner** updates `CASMS-ProvisionCleanCoreDemo` `DefaultVersion` (Section 2 above).
3. **Sync CodeCommit** (`sync-codecommit.yml`) so EC2 `/home/ubuntu/casms/scripts/provision-clean-core.sh` receives the `enable-demo-sepay` mode (zero DB reset, zero data change).
4. **Ensure Active DB Backup + Restore Proof:** Run `Fleet Demo Audit & Backup Only` (`mode=backup-only`) so `/var/backups/casms/pre-cutover/` contains a verified `*.dump.restore-proof.env` with `SOURCE_DB=casms_be01a_data03_demo_20261229_072503` and `RESTORE_PROOF_STATUS=PASS`.
5. **Enable SePay on Active DB:** Run `Provision Clean Core Demo` on `main` (`environment: demo`):
   - `mode = enable-demo-sepay`
   - `confirmation = ENABLE_DEMO_SEPAY`
   - `maintenance_ack = true`
6. **Final Online Verification:** Run `Verify Clean Core Online` (`include_ssm_check=true`) and verify `GET https://fcraft.io.vn/api/public/cruises` shows `sellable=8`, `transactionReady=8`, while `COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED` remains intact.
