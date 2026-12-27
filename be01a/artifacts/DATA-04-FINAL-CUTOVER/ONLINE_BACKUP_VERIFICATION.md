# DATA-04A — Online Backup Verification Status

- **Status:** **`ACCESS_REQUIRED` (Strictly Scoped SSM Registration Pending)**
- **Evidence:** GitHub Actions Run `52059370597` (`Fleet Demo Audit & Backup Only`, `mode=audit`) authenticated cleanly via OIDC to `CASMS-GitHub-DemoOps-Role`, and returned:
  `AccessDeniedException: User ... CASMS-GitHub-DemoOps-Role is not authorized to perform: ssm:SendCommand on resource: arn:aws:ssm:ap-southeast-1:759262713060:document/CASMS-FleetReadOnlyAudit`
- **Existing Permissions Preserved (Do NOT Re-Setup):**
  - GitHub OIDC provider & Trust Policy on `CASMS-GitHub-DemoOps-Role` — **ALREADY ACTIVE**
  - `CASMS-Demo-CodePipeline-CodeDeploy-ReadOnly` inline policy — **ALREADY ACTIVE (`DENIED: []`)**
  - `CASMS-VerifyCleanCoreOnline` & `CASMS-ProvisionCleanCoreDemo` SSM permissions — **ALREADY ACTIVE**
- **Exact Missing Permission Only:**
  1. Create/update Custom SSM Documents `CASMS-FleetReadOnlyAudit` and `CASMS-BackupDemoDbOnly` (and update `CASMS-ResetDemoData`, `CASMS-ProvisionCleanCoreDemo`, `CASMS-VerifyCleanCoreOnline` to DATA-03 HF02 baseline after DATA-04B PR merges).
  2. Update `CASMS-DemoOps-SSM-Policy` on `CASMS-GitHub-DemoOps-Role` to include ONLY those 2 document ARNs per `infra/aws-ssm/iam-demo-ops-policy.json` (zero `AWS-RunShellScript`, zero `AdministratorAccess`).
- **Next Action Once Granted:** Execute `Fleet Demo Audit & Backup Only` (`mode=audit` → `mode=backup-only`) to record live `BACKUP_SHA256`, path, `pg_restore` disposable verification, and live DB counts prior to cutover.
