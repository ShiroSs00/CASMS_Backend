# AWS Cutover Execution Sequence & Minimal Owner Checklist

## 1. Exact Required AWS Permissions Still Missing (Do NOT Rebuild AWS or Grant AdminAccess)
Existing OIDC, GitHub Environment `demo`, `CASMS-GitHub-DemoOps-Role`, `CASMS-GitHub-DemoReset-Role`, CodePipeline/CodeDeploy ReadOnly, and `CASMS-VerifyCleanCoreOnline` are already working.

Directly proven missing via GitHub Actions:
- Run `52059370597` / Job `160968586619`: `AccessDeniedException` on `ssm:SendCommand` for `arn:aws:ssm:ap-southeast-1:759262713060:document/CASMS-FleetReadOnlyAudit`.
- Run `52090612440` / Job `161068288397`: `AccessDeniedException` on `ssm:SendCommand` for `arn:aws:ssm:ap-southeast-1:759262713060:document/CASMS-BackupDemoDbOnly`.

### Minimal 3-Step AWS Owner Checklist (Run Only After PR #143 Is Merged)
1. **Add 2 scoped SSM document ARNs** to `CASMS-DemoOps-SSM-Policy` on `CASMS-GitHub-DemoOps-Role` (matching `infra/aws-ssm/iam-demo-ops-policy.json`, scoped to EC2 `i-06e21e7a9772eabe5`; zero `AdminAccess`, zero `AWS-RunShellScript`):
   - `arn:aws:ssm:ap-southeast-1:759262713060:document/CASMS-FleetReadOnlyAudit`
   - `arn:aws:ssm:ap-southeast-1:759262713060:document/CASMS-BackupDemoDbOnly`
2. **Publish/Update DefaultVersion of Scoped SSM Documents from merged `main`:**
   - `CASMS-ProvisionCleanCoreDemo` (`infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json`)
   - `CASMS-ResetDemoData` (`infra/aws-ssm/CASMS-ResetDemoData.json`)
   - `CASMS-FleetReadOnlyAudit` (`infra/aws-ssm/CASMS-FleetReadOnlyAudit.json`)
   - `CASMS-BackupDemoDbOnly` (`infra/aws-ssm/CASMS-BackupDemoDbOnly.json`)
3. **Stage Official HF03 Dump on EC2 (`i-06e21e7a9772eabe5`):**
   - Path: `/var/lib/casms/baselines/CASMS_DATA03_V47_HF03_FINAL.dump` (`root:ubuntu`, dir `0750`, file `0440`, `60,486,333` B, SHA-256 `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`). Preserve existing `CASMS_DATA02_V43_2_1_FINAL.dump` for legacy rollback.

## 2. Mandatory Ordered Cutover Sequence (Strictly After Approval)
1. **Merge PR #143 -> `main`** & verify post-merge CI GREEN.
2. **AWS Owner completes the 3-step checklist above.**
3. **Read-Only Online Verification:** Dispatch `Verify Clean Core Online` (`include_ssm_check=true`) & `Fleet Demo Audit & Backup Only` (`mode=audit`).
4. **Live Backup & Restore Proof (BEFORE CodeCommit Sync!):** Dispatch `Fleet Demo Audit & Backup Only` (`mode=backup-only`) and verify backup SHA-256 + disposable restore proof.
5. **Code Deployment:** Manually dispatch `Sync main to AWS CodeCommit` (`sync-codecommit.yml` on `main`, manual `workflow_dispatch` only — does not mutate DB).
6. **Candidate Staging:** Dispatch `Provision Clean Core Demo` (`mode=stage-candidate`, `PROVISION_CLEAN_CORE_DEMO`) to verify HF03 restore + 197/197 ACL on EC2 without touching active DB.
7. **Controlled Cutover / Reset (requires separate approval):** Dispatch `Reset Demo Data` (`RESET_DEMO_DATA`).
8. **Post-Cutover Smoke & Rollback Verification:** Run role-based BE/FE smoke (including PR #144/#145 dashboard/finance endpoints), confirm rollback readiness (previous DB & pinned image retained), and decide keep vs rollback.
