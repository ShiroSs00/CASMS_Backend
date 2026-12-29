# AWS Owner SSM DefaultVersion Update & Post-Activation Sequence

## 1. Single Scoped SSM Document Update Required (After PR Merge to `main`)
No `AdminAccess`, no `AWS-RunShellScript`, and no AWS rebuild required.
After merging this PR to `main`, AWS Owner updates **only** `CASMS-ProvisionCleanCoreDemo` from `infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json` (SHA-256 `780ee3b9eb56d12f9b6f508ef04e6f2b0b92a5d74f5f852032121162702eae5b`):

```bash
DOC_VER="$(aws ssm update-document \
  --region ap-southeast-1 \
  --name CASMS-ProvisionCleanCoreDemo \
  --content file://infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json \
  --document-version '$LATEST' \
  --document-format JSON \
  --query 'DocumentDescription.DocumentVersion' \
  --output text)"

aws ssm update-document-default-version \
  --region ap-southeast-1 \
  --name CASMS-ProvisionCleanCoreDemo \
  --document-version "${DOC_VER}"
```

## 2. Approved Post-Activation Execution Sequence
1. Merge PR -> verify post-merge CI GREEN.
2. AWS Owner updates `CASMS-ProvisionCleanCoreDemo` DefaultVersion (and ensures latest `main` bundle is synced to `/home/ubuntu/casms` via `sync-codecommit.yml` after live backup/restore proof PASS).
3. Dispatch `Provision Clean Core Demo`:
   - `mode = prepare-demo-cutover`
   - `confirmation = PREPARE_DEMO_CUTOVER`
   - `maintenance_ack = true`
4. Dispatch `Provision Clean Core Demo`:
   - `mode = preflight` (read-only verify)
5. Dispatch `Provision Clean Core Demo`:
   - `mode = stage-candidate`
   - `confirmation = PROVISION_CLEAN_CORE_DEMO`
6. **STOP and await explicit reset/cutover approval** before dispatching `Reset Demo Data` (`RESET_DEMO_DATA`).

## 3. Rollback of `.env` (If Ever Needed Before Reset)
Restore exact pre-edit `.env` recorded in `/var/backups/casms/cutover-checkpoint/last-prepare-demo-cutover.env` (`ENV_BACKUP_FILE`, verified by `BEFORE_ENV_SHA256`, `chmod 600`).
