# Online Read-Only Verification Evidence (`HF03-PRE-03`)

All checks below were strictly read-only against the live AWS demo environment (`ap-southeast-1`, EC2 `i-06e21e7a9772eabe5`, `https://fcraft.io.vn`). Zero mutations were performed on the online database, containers, or CodeCommit.

| Check | GitHub Actions Run / Job | Outcome | Proven Details |
|---|---|---|---|
| `Verify Clean Core Online` (`include_ssm_check=true`) | Run `52059351838` (SSM `0c1cb51c-e826-499e-9e75-d8aafb05ae31`) | **PASS** | `https://fcraft.io.vn/api/public/cruises` HTTP 200 JSON; `/api/auth/me` HTTP 401; Clean Core `be01a` running on PG17 V47 (`casms_be01a_demo`) |
| `Diagnose AWS Deployment` | Run `52059361679` | **PASS** | `DENIED: []`; CodePipeline & CodeDeploy read-only introspection succeeded |
| `Fleet Demo Audit & Backup Only` (`mode=audit`) | Run `52059370597` / Job `160968586619` | **ACCESS_DENIED (Proven)** | `AccessDeniedException` on `ssm:SendCommand` for `arn:aws:ssm:ap-southeast-1:759262713060:document/CASMS-FleetReadOnlyAudit` |
| `Fleet Demo Audit & Backup Only` (`mode=backup-only`) | Run `52090612440` / Job `161068288397` | **ACCESS_DENIED (Proven)** | `AccessDeniedException` on `ssm:SendCommand` for `arn:aws:ssm:ap-southeast-1:759262713060:document/CASMS-BackupDemoDbOnly` |
