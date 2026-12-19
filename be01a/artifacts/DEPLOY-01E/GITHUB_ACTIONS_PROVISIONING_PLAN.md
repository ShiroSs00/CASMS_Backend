# DEPLOY-01E — GitHub Actions Provisioning & Verification Plan

> **Note:** For the complete, single-source-of-truth AWS Owner runbook (including OIDC/IAM setup, dump `0750`/`0440` staging, official checkpoint capture, bundle sync, and post-cutover Legacy retirement), see [`AWS_OWNER_ONE_TIME_SETUP.md`](AWS_OWNER_ONE_TIME_SETUP.md).

## 1. Canonical GitHub Environment Configuration (`demo`)

All workflows (`provision-clean-core-demo.yml`, `verify-clean-core-online.yml`, `reset-demo-data.yml`) are restricted to branch `main` and GitHub Environment `demo`:

| Scope | Key Name | Kind | Used By |
|---|---|---|---|
| Environment `demo` | `AWS_REGION` | Variable | Provision, Verify (SSM), Reset |
| Environment `demo` | `DEMO_EC2_INSTANCE_ID` | Variable | Provision, Verify (SSM), Reset |
| Environment `demo` | `AWS_DEMO_PROVISION_ROLE_ARN` | Secret | Provision, Verify (SSM) |
| Environment `demo` | `AWS_DEMO_RESET_ROLE_ARN` | Secret | Reset (separate IAM role & approval) |

## 2. Aligned Timeout & Polling Matrix

Every workflow guarantees `delivery_timeout + execution_timeout < polling_window < job_timeout` and logs `SSM CommandId` to stdout and `$GITHUB_STEP_SUMMARY`:

| Workflow | Custom SSM Document | Delivery Timeout | SSM Execution Timeout | Poll Window | Job Timeout |
|---|---|---|---|---|---|
| `provision-clean-core-demo.yml` | `CASMS-ProvisionCleanCoreDemo` | `120s` | `1200s` | `1350s` (`135 x 10s`) | `30m` (`1800s`) |
| `reset-demo-data.yml` | `CASMS-ResetDemoData` | `120s` | `1200s` | `1350s` (`135 x 10s`) | `30m` (`1800s`) |
| `verify-clean-core-online.yml` | `CASMS-VerifyCleanCoreOnline` | `60s` | `300s` | `420s` (`42 x 10s`) | `15m` (`900s`) |

## 3. Canonical Checkpoint & Cutover Rules

- **Single Checkpoint Path:** `/var/backups/casms/cutover-checkpoint` (shared identically by `preserve-legacy-checkpoint.sh`, `provision-clean-core.sh`, `deploy.sh`, `rollback-clean-core.sh`, and all 3 Custom SSM Documents).
- **Official Checkpoint Script Only:** Always run `scripts/preserve-legacy-checkpoint.sh` before syncing `/home/ubuntu/casms`. Manual `cp -a` copies are never valid checkpoints.
- **Fresh Clean Core Allowed:** If no Legacy `casms-backend` container exists on EC2, `preserve-legacy-checkpoint.sh` exits `0` without fabricating a Legacy checkpoint.
- **Single Runtime Only:** Never run Legacy and Clean Core backends in parallel, never auto-reactivate Legacy, and never trigger CodeDeploy `AfterInstall` before provisioning prerequisites pass.
- **Gate Separation:** Distinguish `CI PASS` (GitHub build), `Provisioning PASS` (`Provision Clean Core Demo`), `PUBLIC_API_GO` (public HTTPS 200/401), `AWS_ONLINE_VERIFICATION_PENDING` (SSM skipped/blocked), and `BACKEND_ONLINE_GO` (full API + `module=be01a` provenance + Flyway V43 + 102 tables + 186/186 ACL parity).
