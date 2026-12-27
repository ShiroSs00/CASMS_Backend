# F04 — GitHub Actions Workflow Audit & Minimal AWS Owner Blocker Checklist

## 1. Workflow & Trigger Safety Audit
- **`.github/workflows/sync-codecommit.yml`:** Strictly `on: workflow_dispatch` AND gated by `if: github.event_name == 'workflow_dispatch' && github.ref == 'refs/heads/main'`. **Cannot** auto-trigger on PR merge or push; pushing to CodeCommit requires an explicit manual dispatch after merge and approval.
- **`.github/workflows/provision-clean-core-demo.yml`:** Strictly `workflow_dispatch` on `main`, GitHub Environment `demo`, concurrency group `casms-demo-ops`, requires exact confirmation `PROVISION_CLEAN_CORE_DEMO` for `init`/`resume`/`stage-candidate`.
- **`.github/workflows/reset-demo-data.yml`:** Strictly `workflow_dispatch` on `main`, GitHub Environment `demo`, concurrency group `casms-demo-ops`, requires exact confirmation `RESET_DEMO_DATA`.
- **Phase Separation Preserved:** Merge code (`PR #143`) -> AWS Owner minimal setup -> Deploy code (`sync-codecommit.yml`) -> Read-only audit & backup-only -> Stage candidate -> Controlled cutover (`reset-demo-data.yml`) -> Online QA. None of these stages are merged into a single automated trigger.

## 2. Proven Existing AWS Capabilities vs Exact Blockers
- **Already Working (DO NOT recreate):** AWS OIDC provider, GitHub Environment `demo`, `CASMS-GitHub-DemoOps-Role`, `CASMS-GitHub-DemoReset-Role`, CodePipeline/CodeDeploy ReadOnly policy (Run `52059361679`, `DENIED: []`), `CASMS-VerifyCleanCoreOnline` (Run `52059351838`, SSM `0c1cb51c-e826-499e-9e75-d8aafb05ae31`).
- **Directly Proven IAM Blockers (NOT data/schema issues):**
  1. Run `52059370597` / Job `160968586619`: `AccessDeniedException` on `ssm:SendCommand` for `arn:aws:ssm:ap-southeast-1:759262713060:document/CASMS-FleetReadOnlyAudit`.
  2. Run `52090612440` / Job `161068288397`: `AccessDeniedException` on `ssm:SendCommand` for `arn:aws:ssm:ap-southeast-1:759262713060:document/CASMS-BackupDemoDbOnly`.
- **No alternative approved workflow path exists** to execute read-only fleet audit or backup-only via SSM without those 2 document ARNs (generic `AWS-RunShellScript` is intentionally forbidden).

## 3. Minimal 3-Step AWS Owner Checklist (Only After PR #143 Is Merged)
1. **Add exactly 2 scoped SSM document ARNs** to existing inline policy `CASMS-DemoOps-SSM-Policy` on `CASMS-GitHub-DemoOps-Role` (matching `infra/aws-ssm/iam-demo-ops-policy.json`, SHA-256 `eba394884ca3d6e8163fddc25bef058348d8c2fbb686b3756a3ec434cfac089d`, scoped strictly to EC2 `i-06e21e7a9772eabe5` — zero `AdministratorAccess`, zero `AWS-RunShellScript`, zero wildcards):
   - `arn:aws:ssm:ap-southeast-1:759262713060:document/CASMS-FleetReadOnlyAudit`
   - `arn:aws:ssm:ap-southeast-1:759262713060:document/CASMS-BackupDemoDbOnly`
2. **Update/Create Scoped Custom SSM Documents from merged `main`** (and set DefaultVersion):
   - `CASMS-ProvisionCleanCoreDemo` (`infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json`, SHA-256 `a2d2667e0ab9a1436eae3e390efd1db9fb7349caeb9c8751e79c634348a7e214`) -> publish new version & set DefaultVersion.
   - `CASMS-ResetDemoData` (`infra/aws-ssm/CASMS-ResetDemoData.json`, SHA-256 `5722f7917d74d1ea8ede05f649360708dd9e65c3c8b345af333695f961da5803`) -> publish new version & set DefaultVersion.
   - `CASMS-FleetReadOnlyAudit` (`infra/aws-ssm/CASMS-FleetReadOnlyAudit.json`, SHA-256 `5c7612f2e6b26e2613063430941d1ee27a049e12fa03dd9b36ba4932b972906d`) -> create/update & set DefaultVersion.
   - `CASMS-BackupDemoDbOnly` (`infra/aws-ssm/CASMS-BackupDemoDbOnly.json`, SHA-256 `59e866306079664b29981ce7dafdb157948518ec796880a578f3af218d59b26f`) -> create/update & set DefaultVersion.
3. **Securely stage official HF03 dump on EC2 (`i-06e21e7a9772eabe5`):**
   - Destination: `/var/lib/casms/baselines/CASMS_DATA03_V47_HF03_FINAL.dump` (`root:ubuntu`, dir `0750`, file `0440`, exact `60,486,333` bytes, SHA-256 `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`). Keep existing `CASMS_DATA02_V43_2_1_FINAL.dump` untouched for legacy rollback. Do NOT use public URLs or commit the dump to Git.
