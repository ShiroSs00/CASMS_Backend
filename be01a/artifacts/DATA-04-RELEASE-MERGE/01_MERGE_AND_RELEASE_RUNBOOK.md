# PR #143 Merge-Ready Status & GitHub Actions Release Runbook

## 1. PR #143 Merge-Ready Gate
- **PR:** https://github.com/ShiroSs00/CASMS_Backend/pull/143 (`feat/data04-v47-cutover-and-reset-baseline`, `OPEN` — awaiting Product Owner merge approval).
- **Zero auto-merge, zero online mutations, zero CodeCommit sync executed.**

## 2. Exact AWS Owner Blocker (Proven AccessDenied — No AWS Rebuild, No AdminAccess)
Existing OIDC, GitHub Environment `demo`, `CASMS-GitHub-DemoOps-Role`, `CASMS-GitHub-DemoReset-Role`, CodePipeline/CodeDeploy ReadOnly, and `CASMS-VerifyCleanCoreOnline` are already working.

Only the following **3 minimal owner actions** block live GitHub Actions execution (apply after PR #143 is merged):
1. **Add 2 scoped SSM document ARNs** to existing `CASMS-DemoOps-SSM-Policy` on `CASMS-GitHub-DemoOps-Role` (matching `infra/aws-ssm/iam-demo-ops-policy.json`, SHA-256 `eba394884ca3d6e8163fddc25bef058348d8c2fbb686b3756a3ec434cfac089d`, scoped to EC2 `i-06e21e7a9772eabe5`):
   - `arn:aws:ssm:ap-southeast-1:759262713060:document/CASMS-FleetReadOnlyAudit` (denied in Run `52059370597` / Job `160968586619`)
   - `arn:aws:ssm:ap-southeast-1:759262713060:document/CASMS-BackupDemoDbOnly` (denied in Run `52090612440` / Job `161068288397`)
2. **Update/Create DefaultVersion of the 4 Scoped SSM Documents from merged `main`:**
   - `CASMS-FleetReadOnlyAudit` (SHA-256 `9331af73905653504bc15b4012956fbf9a58e58594e7aca24ae16bf73f8103c2`)
   - `CASMS-BackupDemoDbOnly` (SHA-256 `de593e51449f0072e655d282a9ff06a71859e8c151f160ee1c87e69eec0f555e`)
   - `CASMS-ProvisionCleanCoreDemo` (SHA-256 `a2d2667e0ab9a1436eae3e390efd1db9fb7349caeb9c8751e79c634348a7e214`)
   - `CASMS-ResetDemoData` (SHA-256 `5722f7917d74d1ea8ede05f649360708dd9e65c3c8b345af333695f961da5803`)
3. **Stage Official HF03 Dump on EC2 (`i-06e21e7a9772eabe5`):**
   - Path: `/var/lib/casms/baselines/CASMS_DATA03_V47_HF03_FINAL.dump` (`root:ubuntu`, dir `0750`, file `0440`, `60,486,333` B, SHA-256 `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`). Preserve `CASMS_DATA02_V43_2_1_FINAL.dump` as legacy rollback fallback.

## 3. Ordered GitHub Actions Release Sequence (After Merge Approval & Owner Handoff)
1. **Merge PR #143 -> `main`** & verify post-merge CI GREEN.
2. **Read-Only Audit:** Dispatch `Verify Clean Core Online` (`include_ssm_check=true`) & `Fleet Demo Audit & Backup Only` (`mode=audit`).
3. **Backup & Restore Proof:** Dispatch `Fleet Demo Audit & Backup Only` (`mode=backup-only`) and verify backup SHA-256 + disposable restore proof.
4. **Sync CodeCommit:** Manually dispatch `Sync main to AWS CodeCommit` (`sync-codecommit.yml` on `main`).
5. **Stage HF03 Candidate:** Dispatch `Provision Clean Core Demo` (`mode=stage-candidate`, `PROVISION_CLEAN_CORE_DEMO`) without touching active DB.
6. **Wait for Explicit Cutover Approval.**
7. **Reset & Online Acceptance:** Dispatch `Reset Demo Data` (`RESET_DEMO_DATA`), execute mandatory Auth/RBAC/Finance/3D smoke across roles (`ONLINE_ACCEPTANCE_STATUS=PASS`), and verify rollback readiness.
