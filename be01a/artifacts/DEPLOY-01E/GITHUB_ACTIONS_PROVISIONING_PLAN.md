# DEPLOY-01E — GitHub Actions Provisioning & Verification Plan

## 1. Architecture Overview

No `.pem` SSH keys, no long-lived `AWS_ACCESS_KEY_ID`/`AWS_SECRET_ACCESS_KEY` secrets, and no generic `AWS-RunShellScript` commands are used.

```text
Project Owner (GitHub UI)
  │
  ├─► 1. Provision Clean Core Demo (.github/workflows/provision-clean-core-demo.yml)
  │       • workflow_dispatch, main only, environment: demo
  │       • Concurrency group: casms-demo-ops (shared lock with reset)
  │       • Modes: preflight | init | resume | verify
  │       • Mutating modes (init, resume) require confirmation == PROVISION_CLEAN_CORE_DEMO
  │       • GitHub OIDC short-lived STS token ──► AWS SSM SendCommand
  │       • Document: CASMS-ProvisionCleanCoreDemo (refuses AWS-RunShellScript)
  │       • Executes: /home/ubuntu/casms/scripts/provision-clean-core.sh
  │
  ├─► 2. Sync main to AWS CodeCommit (.github/workflows/sync-codecommit.yml)
  │       • workflow_dispatch, main only (manual-only, unchanged)
  │       • Delivers latest Clean Core bundle to CodeCommit / CodeDeploy
  │
  ├─► 3. Verify Clean Core Online (.github/workflows/verify-clean-core-online.yml)
  │       • workflow_dispatch (usable immediately with ZERO AWS secrets)
  │       • Job 1 (Public HTTPS):
  │           - GET https://fcraft.io.vn/api/public/cruises  ──► HTTP 200 + valid JSON
  │           - GET https://fcraft.io.vn/api/auth/me         ──► HTTP 401 + JSON
  │           - Informational checks on WebBooking & WebAdmin
  │       • Job 2 (Optional Deep EC2 Verify via OIDC + CASMS-VerifyCleanCoreOnline):
  │           - Runs scripts/provision-clean-core.sh --mode=verify (read-only)
  │
  └─► 4. Reset Demo Data (.github/workflows/reset-demo-data.yml)
          • workflow_dispatch, main only, environment: demo
          • Confirmation == RESET_DEMO_DATA
          • Concurrency group: casms-demo-ops (prevents collision with provisioning)
          • Upgraded from AWS-RunShellScript ──► Custom SSM Document: CASMS-ResetDemoData
          • Separated IAM Role/Policy (iam-demo-reset-policy.json)
```

---

## 2. Step-by-Step Operator Sequence (After PR Merge + One-Time AWS Setup)

1. **Merge PR** into `main` and confirm post-merge `BE01A Clean Core CI` is GREEN.
2. **AWS Owner** completes `AWS_OWNER_ONE_TIME_SETUP.md` (OIDC provider, IAM roles, 3 Custom SSM Documents, dump staged at `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump`).
3. **Repo Owner** creates GitHub Environment `demo` with required reviewers and sets environment variables:
   - `AWS_REGION=ap-southeast-1`
   - `AWS_OIDC_ROLE_ARN=<provisioning-role-arn>`
   - `AWS_DEMO_EC2_INSTANCE_ID=<demo-instance-id>`
   - `AWS_DEMO_RESET_OIDC_ROLE_ARN=<reset-role-arn>` (optional; only when demo reset is approved)
4. **Sync latest bundle** (if `/home/ubuntu/casms/scripts/provision-clean-core.sh` on EC2 is not yet at `2c2a10a7+`): run `Sync main to AWS CodeCommit` once, or let AWS Owner stage the release bundle on EC2 first.
5. **Run `Provision Clean Core Demo` with `mode=preflight`**:
   - Read-only check of Legacy checkpoint readiness, PostgreSQL 17 state, `.env`, and staged dump SHA-256.
6. **Run `Provision Clean Core Demo` with `mode=init`** (or `mode=resume` if retrying) and `confirmation=PROVISION_CLEAN_CORE_DEMO`:
   - Preserves Legacy checkpoint, verifies demo DB regex (`^casms_core_demo(_[a-z0-9_]+)?$`), restores DATA-02 V43.2.1 dump, verifies 102 tables + Flyway `B40..V43` + 186/186 ACL parity, starts Clean Core container.
7. **Run `Provision Clean Core Demo` with `mode=verify`** (read-only).
8. **Run `Verify Clean Core Online`** (`run_ec2_deep_verify=true`):
   - Confirms `https://fcraft.io.vn/api/public/cruises` returns HTTP 200 JSON, `/api/auth/me` returns HTTP 401 JSON, zero 502/503, and 102-table DB + ACL parity.
9. Declare `BACKEND_ONLINE_GO` ONLY after Step 8 passes on live AWS runtime.

---

## 3. Fail-Closed Safety Guarantees

- **Zero secret leaks:** Workflows only validate non-empty config presence and never echo secrets or `.env` contents.
- **Zero arbitrary shell execution:** Both `provision-clean-core-demo.yml` and `reset-demo-data.yml` explicitly forbid `AWS-RunShellScript` at workflow validation time AND via IAM policy (`Resource` restricted to specific Custom SSM Document ARNs).
- **Production DB protection:** `provision-clean-core.sh` enforces demo DB naming regex (`R09`) and preserves existing PostgreSQL volumes/credentials (`R10`); `CASMS-ProvisionCleanCoreDemo` hardcodes `CASMS_PROVISION_TARGET_ENV=demo` and `CASMS_APP_DIR=/home/ubuntu/casms`.
- **Single-flight locking:** `concurrency: group: casms-demo-ops, cancel-in-progress: false` ensures provisioning and demo reset can never execute concurrently.
