# DEPLOY-01E — Existing Access Audit

- **Repository:** `ShiroSs00/CASMS_Backend`
- **Base `main` SHA:** `2c2a10a77555b9c2f70250640f931bed5edf2421` (PR `#119` merged, post-merge CI `50472702194` PASS)
- **Branch:** `feat/github-actions-clean-core-provisioning`
- **Runtime:** Clean Core `be01a/` (PostgreSQL 17, Flyway `B40 + V41..V43`, 102 tables, 313 HTTP operations, 9 HumanRoles)
- **Target AWS Region:** `ap-southeast-1` | **Demo EC2 Public IP:** `54.254.103.81` | **Public API:** `https://fcraft.io.vn`

---

## 1. GitHub Repository Secrets, Variables & Environments (Metadata Only)

No secret values were read or printed. Metadata was audited directly via GitHub API (`gh api`).

| Category | Observed Entries | Assessment |
|---|---|---|
| **Repository Secrets** | `CASMS_DB_BOOTSTRAP_KEY`, `CODECOMMIT_PASSWORD`, `CODECOMMIT_USERNAME` | **Zero AWS OIDC / IAM / SSM credentials exist.** Only Git HTTPS credentials for CodeCommit push exist. |
| **Repository Variables** | `CASMS_CORS_ALLOWED_ORIGINS`, `CASMS_DB_PROVIDER` | No `AWS_REGION`, `AWS_DEMO_EC2_INSTANCE_ID`, `AWS_OIDC_ROLE_ARN`, or SSM document variables configured. |
| **GitHub Environments** | `copilot` | **`demo` environment does NOT exist yet.** Required for `provision-clean-core-demo.yml`, `reset-demo-data.yml`, and optional SSM job in `verify-clean-core-online.yml`. |
| **Self-Hosted Runners** | HTTP 403 / none registered | Standard GitHub-hosted `ubuntu-latest` runners must be used with AWS OIDC short-lived tokens. |

---

## 2. Existing Workflows Audit

| Workflow | Trigger | Current Capability | Gap / Action |
|---|---|---|---|
| `.github/workflows/be01a-clean-core-ci.yml` | `push`, `pull_request` | Builds & verifies `be01a/`, PG17/PG16, Flyway, OpenAPI parity, deployment syntax checks | Keep unchanged. |
| `.github/workflows/sync-codecommit.yml` | `workflow_dispatch` (`main` only) | Pushes `origin/main` to AWS CodeCommit via `CODECOMMIT_USERNAME`/`CODECOMMIT_PASSWORD` HTTPS Git credentials | Keep manual-only; cannot control interactive provisioning modes or query EC2/CodeDeploy logs. |
| `.github/workflows/reset-demo-data.yml` | `workflow_dispatch` (`main` only, `demo` env) | Previously invoked generic `AWS-RunShellScript` via SSM | **Upgraded in DEPLOY-01E** to invoke dedicated custom SSM Document `CASMS-ResetDemoData` (zero `AWS-RunShellScript`). |

---

## 3. Existing CodeCommit / CodeDeploy Pipeline Evaluation (DEPLOY-01E.2)

- **Classification:** `EXISTING_PIPELINE_REUSABLE = PARTIAL_APP_DEPLOY_ONLY`
- **Why CodeDeploy alone is NOT sufficient for first-time provisioning:**
  1. `sync-codecommit.yml` only executes `git push` over HTTPS to CodeCommit `casms-backend`. It has **no AWS API permissions** (`codedeploy:GetDeployment`, `ssm:SendCommand`, `ec2:DescribeInstances`) and cannot observe deployment status or logs.
  2. `appspec.yml` runs `BeforeInstall` (`scripts/preserve-legacy-checkpoint.sh`) and `AfterInstall` (`scripts/deploy.sh`). On first-time cutover, `scripts/deploy.sh` intentionally **fails closed** when Clean Core `.env` or DATA-02 V43.2.1 DB baseline is not yet provisioned — preventing destructive overwrite of Legacy state.
  3. First-time provisioning (`preflight` → `init`/`resume` → `verify`) requires explicit operator mode selection, `PROVISION_CLEAN_CORE_DEMO` confirmation, staged dump SHA-256 verification, and non-destructive Legacy preservation before `scripts/deploy.sh` can succeed.
- **Canonical Architecture Decision:**
  - Keep **CodeCommit → CodeDeploy** strictly for manual-triggered code delivery (`sync-codecommit.yml`) once Clean Core is provisioned.
  - Use **GitHub Actions + AWS OIDC + Dedicated Custom SSM Documents** for provisioning (`CASMS-ProvisionCleanCoreDemo`), online verification (`CASMS-VerifyCleanCoreOnline`), and demo reset (`CASMS-ResetDemoData`).

---

## 4. Exact Access Gaps (`ACCESS_REQUIRED`)

| Gap ID | Missing Prerequisite | Owner |
|---|---|---|
| `GAP-01` | GitHub Environment `demo` with required reviewers + environment variables (`AWS_REGION`, `AWS_OIDC_ROLE_ARN`, `AWS_DEMO_EC2_INSTANCE_ID`, optional `AWS_DEMO_RESET_OIDC_ROLE_ARN`) | Repo Owner (after AWS Owner supplies Role ARN & Instance ID) |
| `GAP-02` | AWS IAM OIDC Identity Provider (`token.actions.githubusercontent.com`) + least-privilege IAM Role(s) trusting `repo:ShiroSs00/CASMS_Backend:environment:demo` | AWS Owner |
| `GAP-03` | Three Custom AWS SSM Documents (`CASMS-ProvisionCleanCoreDemo`, `CASMS-VerifyCleanCoreOnline`, `CASMS-ResetDemoData`) + SSM Agent online on demo EC2 (`54.254.103.81`) | AWS Owner |
| `GAP-04` | Official dump `CASMS_DATA02_V43_2_1_FINAL.dump` (SHA-256 `73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d`) staged privately at `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump` (or private S3 bucket) | AWS Owner |
