# 01 — Live Database Audit (Phase 02)

- **Environment:** GitHub Environment `demo` (`ap-southeast-1`, EC2 `i-06e21e7a9772eabe5`, IAM Role `CASMS-GitHub-DemoOps-Role`, DB `casms_be01a_demo`)
- **Live Verification Run:** `Verify Clean Core Online` Run `51976945603`
- **SSM Command ID:** `eae11190-3f49-40f6-bee4-5afa570019fa` (`CASMS-VerifyCleanCoreOnline`)

## 1. Verified Live Findings

1. **Public HTTPS API (`PUBLIC_API_GO`):** **PASS** (`https://fcraft.io.vn/api/public/cruises` HTTP `200` JSON, `/api/auth/me` HTTP `401`, zero 502/503).
2. **AWS OIDC & SSM Connectivity:** **PASS** — GitHub OIDC assumed `CASMS-GitHub-DemoOps-Role` and executed `CASMS-VerifyCleanCoreOnline` cleanly without re-setting up AWS.
3. **Live `.env` Finding:** Live EC2 `.env` has `COREIAM_SEPAY_ENABLED=true`, which caused the prior `provision-clean-core.sh --mode=verify` to exit before running `verify-clean-core-db.sh`. Fixed in PR #140 (merged to `main` `0770375d`) so read-only `verify`/`preflight` prints `INFO:` and continues DB/ACL verification.
4. **Per-Row Live Fleet SQL Audit Status:** `ACCESS_REQUIRED_SSM_DOCUMENT_REGISTRATION` — `CASMS-GitHub-DemoOps-Role` is intentionally scoped without `AWS-RunShellScript`. Created least-privilege Custom SSM Document `infra/aws-ssm/CASMS-FleetReadOnlyAudit.json` + workflow `.github/workflows/fleet-demo-backup-and-audit.yml` (mode=`audit`) + minimal IAM ARN addition in `infra/aws-ssm/iam-demo-ops-policy.json`.
5. **No Fake Live Parity:** DATA-02 V43.2.1 baseline (`SHA-256 73f78cd1...`) is used ONLY for pre-live object inventory & mapping preparation, NEVER claimed as live post-change parity.
