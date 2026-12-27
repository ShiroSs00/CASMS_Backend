# DATA-04 HF03 Pre-Cutover — Product Owner & AWS Owner Handoff

- **Local HF03 Release Gate:** **`DATA03_HF03_FINAL_GO = PASS`** (FINAL-00..04 all PASS on real PG 17.12 + real BE V47 JAR).
- **Online Cutover Gate:** **`DATA04_ONLINE_FINAL_GO = PENDING_AWS_AND_PO_APPROVAL`** (zero online mutations performed).

## Required Actions Before Online Cutover
1. **Merge PR #143** after `BE01A Clean Core CI` passes on the HF03 commit.
2. **AWS Owner (1-time, minimal delta only):**
   - Stage `CASMS_DATA03_V47_HF03_FINAL.dump` (`60,486,333` B, SHA-256 `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`) to `/var/lib/casms/baselines/CASMS_DATA03_V47_HF03_FINAL.dump` (`0750/0440 root:ubuntu`).
   - Create/update the 5 Custom SSM Documents from `main` (`CASMS-FleetReadOnlyAudit`, `CASMS-BackupDemoDbOnly`, `CASMS-ResetDemoData`, `CASMS-ProvisionCleanCoreDemo`, `CASMS-VerifyCleanCoreOnline`) and update ONLY `CASMS-DemoOps-SSM-Policy` on `CASMS-GitHub-DemoOps-Role` (keep existing OIDC & CodeDeploy policies untouched; zero `AWS-RunShellScript` or `AdministratorAccess`).
3. **Pre-Cutover Online Backup:** Run `Fleet Demo Audit & Backup Only` (`mode=audit` -> `mode=backup-only`) to archive live `casms_be01a_demo`.
4. **PO Cutover Approval:** Once approved, execute DATA-04D cutover & verify online `54/54` logins, `234/234` readiness, `16` public / `8` sellable, Finance Dashboard, 3D GLB, and `Reset Demo Data`.
