# DEPLOY-01E — Final Report: GitHub Actions Clean Core Provisioning & Online Verification

## 1. Executive Summary

DEPLOY-01E establishes a complete, least-privilege **GitHub Actions + AWS OIDC + Custom SSM Documents** control plane for provisioning, verifying, and resetting the CASMS Clean Core (`be01a/`) demo environment — without requiring SSH `.pem` keys, long-lived AWS credentials, or generic `AWS-RunShellScript`.

- **Repository:** `ShiroSs00/CASMS_Backend`
- **Base `main` SHA:** `2c2a10a77555b9c2f70250640f931bed5edf2421` (PR `#119` merged, post-merge CI `50472702194` PASS)
- **Branch:** `feat/github-actions-clean-core-provisioning`
- **Business Logic / Flyway / Scripts Diff:** `0` files modified (`be01a/src/`, `B40..V43`, `scripts/`, `sync-codecommit.yml` untouched)

---

## 2. Delivered Artifacts & Infrastructure Files

### GitHub Actions Workflows (`.github/workflows/`)
- `provision-clean-core-demo.yml` — Manual (`workflow_dispatch`, `main`, `environment: demo`) provisioning workflow supporting `preflight | init | resume | verify`, mandatory `PROVISION_CLEAN_CORE_DEMO` confirmation for mutating modes, shared `casms-demo-ops` concurrency lock, OIDC auth, and custom SSM Document `CASMS-ProvisionCleanCoreDemo`.
- `verify-clean-core-online.yml` — Manual (`workflow_dispatch`) online verifier with Job 1 (zero-secret public HTTPS contract check on `https://fcraft.io.vn/api/public/cruises` HTTP 200 JSON + `/api/auth/me` HTTP 401 JSON + WebBooking/WebAdmin informational probes) and optional Job 2 (OIDC + read-only `CASMS-VerifyCleanCoreOnline`).
- `reset-demo-data.yml` — Upgraded from generic `AWS-RunShellScript` to dedicated custom SSM Document `CASMS-ResetDemoData` with separated IAM role (`AWS_DEMO_RESET_OIDC_ROLE_ARN`) and shared `casms-demo-ops` concurrency lock.

### AWS Custom SSM Documents & IAM Templates (`infra/aws-ssm/`)
- `CASMS-ProvisionCleanCoreDemo.json`
- `CASMS-VerifyCleanCoreOnline.json`
- `CASMS-ResetDemoData.json`
- `iam-oidc-trust-policy.json`
- `iam-demo-ops-policy.json`
- `iam-demo-reset-policy.json`

### Documentation & Audit Package (`be01a/artifacts/DEPLOY-01E/`)
- `EXISTING_ACCESS_AUDIT.md`
- `GITHUB_ACTIONS_PROVISIONING_PLAN.md`
- `AWS_REQUIRED_PERMISSIONS.md`
- `SSM_DOCUMENT_CONFIGURATION.md`
- `SAFE_DUMP_STAGING.md`
- `WORKFLOW_ACCEPTANCE_MATRIX.csv`
- `AWS_OWNER_ONE_TIME_SETUP.md`
- `FINAL_REPORT.md`

---

## 3. Local Verification Results

- **YAML Syntax Validation:** `5/5` workflow files PASS (`yaml.safe_load`).
- **JSON Syntax Validation:** `6/6` SSM/IAM templates PASS (`json.load`).
- **No Arbitrary Shell Guard:** `0` occurrences of `--document-name AWS-RunShellScript`.
- **Deployment Script Syntax (`REG-SYNTAX`):** PASS (`sh -n`, `bash -n`, `docker compose --env-file .env.example config --quiet`).
- **Credential Leak Scan:** `CREDENTIAL_LEAKS=0`.
- **Clean Core Scope Lock:** `git diff --name-only -- be01a/src` empty.

---

## 4. Acceptance Gate Flags

| Gate Flag | Value | Notes |
|---|---|---|
| `GITHUB_PROVISIONING_WORKFLOW_READY` | **PASS** | Workflows, Custom SSM Documents, IAM policies, and runbooks verified locally and ready for PR review. |
| `EXISTING_PIPELINE_REUSABLE` | **PARTIAL_APP_DEPLOY_ONLY** | `sync-codecommit.yml` only pushes Git over HTTPS; cannot orchestrate first-time provisioning or return EC2 logs. |
| `AWS_OIDC_CONFIGURATION_REQUIRED` | **REQUIRED** | AWS Owner must register OIDC provider, 2 least-privilege IAM roles, and 3 Custom SSM Documents (`AWS_OWNER_ONE_TIME_SETUP.md`). |
| `DUMP_STAGING_REQUIRED` | **REQUIRED** | `CASMS_DATA02_V43_2_1_FINAL.dump` (SHA-256 `73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d`) must be staged privately at `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump`. |
| `AWS_ACCESS_REQUIRED` | **TRUE** | Zero AWS OIDC/IAM/SSM credentials exist in repository; GitHub Environment `demo` not yet created. |
| `BACKEND_ONLINE_GO` | **PENDING** | Will only be declared after PR merge, AWS one-time setup, `Provision Clean Core Demo`, and `Verify Clean Core Online` PASS on live `https://fcraft.io.vn`. |
