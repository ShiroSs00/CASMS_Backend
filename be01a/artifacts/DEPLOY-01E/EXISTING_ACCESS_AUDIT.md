# DEPLOY-01E — Existing Access Audit

- **Repository:** `ShiroSs00/CASMS_Backend`
- **Base `main` SHA:** `2c2a10a77555b9c2f70250640f931bed5edf2421` (PR `#119` merged, post-merge CI `50472702194` PASS)
- **Branch / PR:** `feat/github-actions-clean-core-provisioning` (PR `#120`)
- **Runtime:** Clean Core `be01a/` (PostgreSQL 17, Flyway `B40 + V41..V43`, 102 tables, 313 HTTP operations, 9 HumanRoles)
- **Target AWS Region:** `ap-southeast-1` | **Demo EC2 Public IP:** `54.254.103.81` | **Public API:** `https://fcraft.io.vn`

---

## 1. GitHub Repository Secrets, Variables & Environments (Metadata Only)

No secret values were read or printed. Metadata was audited directly via GitHub API (`gh api`).

| Category | Observed Entries | Assessment |
|---|---|---|
| **Repository Secrets** | `CASMS_DB_BOOTSTRAP_KEY`, `CODECOMMIT_PASSWORD`, `CODECOMMIT_USERNAME` | **Zero AWS OIDC / IAM / SSM credentials exist.** Only Git HTTPS credentials for CodeCommit push exist. |
| **Repository Variables** | `CASMS_CORS_ALLOWED_ORIGINS`, `CASMS_DB_PROVIDER` | No `AWS_REGION` or `DEMO_EC2_INSTANCE_ID` configured. |
| **GitHub Environments** | `copilot` | **`demo` environment does NOT exist yet.** Required for `provision-clean-core-demo.yml`, `reset-demo-data.yml`, and optional SSM verification in `verify-clean-core-online.yml`. |
| **Self-Hosted Runners** | HTTP 403 / none registered | Standard GitHub-hosted `ubuntu-latest` runners must be used with AWS OIDC short-lived tokens. |

---

## 2. Existing Workflows Audit

| Workflow | Trigger | Current Capability | Gap / Action |
|---|---|---|---|
| `.github/workflows/be01a-clean-core-ci.yml` | `push`, `pull_request` | Builds & verifies `be01a/`, PG17/PG16, Flyway, OpenAPI parity, deployment syntax checks | Keep unchanged. |
| `.github/workflows/sync-codecommit.yml` | `workflow_dispatch` (`main` only) | Pushes `origin/main` to AWS CodeCommit via `CODECOMMIT_USERNAME`/`CODECOMMIT_PASSWORD` HTTPS Git credentials | Keep manual-only; used strictly for bundle delivery once provisioning prerequisites are ready. |
| `.github/workflows/reset-demo-data.yml` | `workflow_dispatch` (`main` only, `demo` env) | Previously invoked generic `AWS-RunShellScript` via SSM | **Upgraded in DEPLOY-01E** to invoke dedicated custom SSM Document `CASMS-ResetDemoData` with `secrets.AWS_DEMO_RESET_ROLE_ARN` (zero `AWS-RunShellScript`). |

---

## 3. Existing CodeCommit / CodeDeploy Pipeline Evaluation

- **Classification:** `EXISTING_PIPELINE_REUSABLE = PARTIAL_APP_DEPLOY_ONLY`
- **Why CodeDeploy alone is NOT sufficient for first-time provisioning:**
  1. `sync-codecommit.yml` only executes `git push` over HTTPS to CodeCommit `casms-backend`. It has **no AWS API permissions** (`codedeploy:GetDeployment`, `ssm:SendCommand`, `ec2:DescribeInstances`) and cannot observe deployment status or EC2 logs.
  2. `appspec.yml` runs `BeforeInstall` (`scripts/preserve-legacy-checkpoint.sh`) and `AfterInstall` (`scripts/deploy.sh`). On first-time cutover, `scripts/deploy.sh` intentionally **fails closed** when Clean Core `.env` or DATA-02 V43.2.1 DB baseline is not yet provisioned — preventing destructive overwrite of Legacy state.
  3. First-time provisioning requires explicit mode selection (`preflight` → `init`/`resume` → `verify`), exact `PROVISION_CLEAN_CORE_DEMO` confirmation, staged dump permission (`0750`/`0440`) & SHA-256 verification, and non-destructive Legacy checkpoint preservation.

---

## 4. Exact Access Gaps (`ACCESS_REQUIRED`)

| Gap ID | Missing Prerequisite | Owner |
|---|---|---|
| `GAP-01` | GitHub Environment `demo` with required reviewers, Variables (`AWS_REGION`, `DEMO_EC2_INSTANCE_ID`), and Secrets (`AWS_DEMO_PROVISION_ROLE_ARN`, `AWS_DEMO_RESET_ROLE_ARN`) | Repo Owner (after AWS Owner provides Role ARNs & Instance ID) |
| `GAP-02` | AWS IAM OIDC Identity Provider (`token.actions.githubusercontent.com`) + two separated least-privilege IAM Roles (`CASMS-GitHub-DemoOps-Role`, `CASMS-GitHub-DemoReset-Role`) trusting `repo:ShiroSs00/CASMS_Backend:environment:demo` | AWS Owner |
| `GAP-03` | Three Custom AWS SSM Documents (`CASMS-ProvisionCleanCoreDemo`, `CASMS-VerifyCleanCoreOnline`, `CASMS-ResetDemoData`) + SSM Agent `Online` on demo EC2 (`54.254.103.81`) | AWS Owner |
| `GAP-04` | Official dump `CASMS_DATA02_V43_2_1_FINAL.dump` (SHA-256 `73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d`) staged privately at `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump` with dir `0750` and file `0440` (`root:ubuntu`) | AWS Owner |
