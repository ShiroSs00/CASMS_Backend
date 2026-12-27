# Minimal AWS Owner Handoff — Exact Remaining Steps Before DATA-03 HF03 Cutover (`HF03-PRE-03`)

Existing AWS OIDC provider, GitHub Environment `demo`, IAM roles (`CASMS-GitHub-DemoOps-Role`, `CASMS-GitHub-DemoReset-Role`), CodePipeline/CodeDeploy ReadOnly policy, and `CASMS-VerifyCleanCoreOnline` are **ALREADY WORKING** — do **NOT** re-run initial AWS setup or recreate IAM roles.

Only the following **3 targeted actions** are needed from the AWS Owner (after PR #143 is reviewed and merged to `main`):

## 1. Stage the Official DATA-03 HF03 Dump on EC2 (`i-06e21e7a9772eabe5`)
Follow `APPROVED_STAGE_TRANSFER.md` to place `CASMS_DATA03_V47_HF03_FINAL.dump` at `/var/lib/casms/baselines/CASMS_DATA03_V47_HF03_FINAL.dump` (`0440 root:ubuntu`, dir `0750 root:ubuntu`, SHA-256 `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`). Keep existing `CASMS_DATA02_V43_2_1_FINAL.dump` untouched as fallback.

## 2. Update/Create Custom SSM Documents from Merged `main` (`infra/aws-ssm/*.json`)
- Update `CASMS-ProvisionCleanCoreDemo` (publish new version and set as DefaultVersion — adds `stage-candidate` mode and HF03 manifest, removes hardcoded `--db-name` override).
- Update `CASMS-ResetDemoData` (publish new version and set as DefaultVersion — points to HF03 manifest and hardened `reset-demo-data.sh`).
- Create/update `CASMS-FleetReadOnlyAudit` and `CASMS-BackupDemoDbOnly` (never use generic `AWS-RunShellScript`).

## 3. Add Exactly 2 SSM Document ARNs to `CASMS-DemoOps-SSM-Policy` on `CASMS-GitHub-DemoOps-Role`
Directly proven missing by live GitHub Actions runs (`52059370597` and `52090612440`):
- `arn:aws:ssm:ap-southeast-1:759262713060:document/CASMS-FleetReadOnlyAudit`
- `arn:aws:ssm:ap-southeast-1:759262713060:document/CASMS-BackupDemoDbOnly`

Do **NOT** grant `AdministratorAccess`, do **NOT** grant `AWS-RunShellScript`, and do **NOT** switch online JDBC or reset the database manually. Once these 3 steps are done, GitHub Actions workflows can run backup-only, `stage-candidate`, and controlled cutover end-to-end.
