# DATA-04 HF03 Pre-Cutover — Online Backup & Restore Status

- **Live Online Backup Status:** **`BLOCKED (ACCESS_REQUIRED)`** — `Fleet Demo Audit & Backup Only` Run `52059370597` returned `AccessDeniedException` on `ssm:SendCommand` for `arn:aws:ssm:ap-southeast-1:759262713060:document/CASMS-FleetReadOnlyAudit` (and `CASMS-BackupDemoDbOnly`) on `CASMS-GitHub-DemoOps-Role`.
- **Existing AWS Permissions Intact (Do NOT Re-Setup):** OIDC trust policy, `CASMS-Demo-CodePipeline-CodeDeploy-ReadOnly`, `CASMS-VerifyCleanCoreOnline`, `CASMS-ProvisionCleanCoreDemo`.
- **Local HF03 Pristine Dump & Restore Drill:** **PASS** (`CASMS_DATA03_V47_HF03_FINAL.dump`, `60,486,333` B, SHA-256 `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`, restored cleanly to `casms_be01a_data03_hf03_restore`: `107` tables, `196,105` rows, `197/197` ACL, `9/9` Ed25519, `2/2` GLB, exact finance).
