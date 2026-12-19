# DEPLOY-01E — GitHub Actions Provisioning & Verification Plan

## 1. Canonical GitHub Environment Configuration (`demo`)

All workflows (`provision-clean-core-demo.yml`, `verify-clean-core-online.yml`, `reset-demo-data.yml`) use the exact same GitHub Environment contract:

| Scope | Key Name | Kind | Used By |
|---|---|---|---|
| Environment `demo` | `AWS_REGION` | Variable | Provision, Verify (SSM), Reset |
| Environment `demo` | `DEMO_EC2_INSTANCE_ID` | Variable | Provision, Verify (SSM), Reset |
| Environment `demo` | `AWS_DEMO_PROVISION_ROLE_ARN` | Secret | Provision, Verify (SSM) |
| Environment `demo` | `AWS_DEMO_RESET_ROLE_ARN` | Secret | Reset (separate approval) |

No `.pem` SSH keys, no long-lived `AWS_ACCESS_KEY_ID`/`AWS_SECRET_ACCESS_KEY`, and no `AWS-RunShellScript`.

---

## 2. Aligned Timeout & Polling Matrix

Every workflow guarantees `delivery_timeout + execution_timeout < polling_window < job_timeout`, preventing premature workflow exit while SSM is still provisioning or resetting. All workflows log `SSM CommandId` to both stdout and `$GITHUB_STEP_SUMMARY`.

| Workflow | Custom SSM Document | Delivery Timeout (`--timeout-seconds`) | SSM Execution Timeout (`timeoutSeconds`) | Workflow Poll Window | Job `timeout-minutes` |
|---|---|---|---|---|---|
| `provision-clean-core-demo.yml` | `CASMS-ProvisionCleanCoreDemo` | `120s` | `1200s` | `1350s` (`135 x 10s`) | `30m` (`1800s`) |
| `reset-demo-data.yml` | `CASMS-ResetDemoData` | `120s` | `1200s` | `1350s` (`135 x 10s`) | `30m` (`1800s`) |
| `verify-clean-core-online.yml` (SSM job) | `CASMS-VerifyCleanCoreOnline` | `60s` | `300s` | `420s` (`42 x 10s`) | `15m` (`900s`) |

---

## 3. Mandatory Bundle Sync & Legacy Checkpoint Sequence Before Provisioning

**Do NOT trigger deployment or CodeDeploy while provisioning prerequisites (dump, permissions, OIDC/SSM, Legacy checkpoint) are not ready.**

1. **Merge PR `#120`** into `main` and confirm post-merge `BE01A Clean Core CI` is GREEN.
2. **AWS Owner One-Time Setup** (`AWS_OWNER_ONE_TIME_SETUP.md`):
   - Register GitHub OIDC provider, 2 least-privilege IAM Roles, and 3 Custom SSM Documents.
   - Stage `CASMS_DATA02_V43_2_1_FINAL.dump` at `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump` with dir `0750` and file `0440` (`root:ubuntu`) and verify SHA-256.
   - **Preserve Legacy Checkpoint FIRST** on EC2 before syncing/overwriting `/home/ubuntu/casms` (back up existing Legacy `docker-compose.yml`, `.env`, and running container IDs into `/var/backups/casms-legacy/`).
   - **Sync Latest Clean Core Bundle** (`main` commit after PR `#120` merge) into `/home/ubuntu/casms` (scripts + `docker-compose.yml` + `be01a/`). Do **NOT** execute `scripts/deploy.sh` or start deployment until provisioning `preflight` succeeds.
3. **Repo Owner Configures GitHub Environment `demo`**:
   - Add required reviewers.
   - Set Variables: `AWS_REGION=ap-southeast-1`, `DEMO_EC2_INSTANCE_ID=<i-...>`.
   - Set Secrets: `AWS_DEMO_PROVISION_ROLE_ARN=<arn:...>`. (Leave `AWS_DEMO_RESET_ROLE_ARN` unset until after `BACKEND_ONLINE_GO` if deferring reset enablement.)
4. **Run `Provision Clean Core Demo` (`mode=preflight`)** — read-only verification of bundle scripts, Legacy checkpoint readiness, dump permissions (`0750`/`0440`), SHA-256, and PostgreSQL state.
5. **Run `Provision Clean Core Demo` (`mode=init`, or `mode=resume` on retry)** with exact confirmation `PROVISION_CLEAN_CORE_DEMO` — preserves Legacy checkpoint, verifies demo DB regex (`R09`) & existing volume/credentials (`R10`), restores DATA-02 V43.2.1, verifies 102 tables + Flyway `B40..V43` + 186/186 ACL parity, and deploys Clean Core.
6. **Run `Provision Clean Core Demo` (`mode=verify`)** — read-only post-provision check.
7. **Run `Verify Clean Core Online` (`include_ssm_check=true`)**:
   - Job 1 checks `https://fcraft.io.vn/api/public/cruises` (`200` JSON) and `/api/auth/me` (`401` JSON) → sets `PUBLIC_API_GO`.
   - Job 2 runs read-only `CASMS-VerifyCleanCoreOnline` (containers, `/app/BUILD_PROVENANCE.txt`, loopback API, DB/ACL gate).
   - Job 3 (`evaluate-online-gate`) emits `BACKEND_ONLINE_GO = PASS` **only** when BOTH `PUBLIC_API_GO == PASS` AND SSM verification == `PASS`. If SSM is skipped or AWS access is missing, it emits `AWS_ONLINE_VERIFICATION_PENDING` and `BACKEND_ONLINE_GO = PENDING`.
8. **Future Code Updates Only (After `BACKEND_ONLINE_GO = PASS`):**
   - Use `Sync main to AWS CodeCommit` (`workflow_dispatch`, manual-only) for subsequent Clean Core releases.
