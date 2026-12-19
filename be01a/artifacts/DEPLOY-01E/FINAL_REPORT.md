# DEPLOY-01E — Final Report: GitHub Actions Clean Core Provisioning & Online Verification

## 1. Executive Summary

DEPLOY-01E establishes a hardened, least-privilege **GitHub Actions + AWS OIDC + Custom SSM Documents** control plane for provisioning, verifying, and resetting the CASMS Clean Core (`be01a/`) demo environment — with zero `.pem` SSH keys, zero long-lived AWS credentials, and zero `AWS-RunShellScript`.

- **Repository:** `ShiroSs00/CASMS_Backend`
- **Base `main` SHA:** `2c2a10a77555b9c2f70250640f931bed5edf2421` (PR `#119` merged, post-merge CI `50472702194` PASS)
- **Branch / PR:** `feat/github-actions-clean-core-provisioning` (PR `#120`)
- **Scope Lock:** Zero modifications to `be01a/src/`, Flyway `B40..V43`, `scripts/`, `sync-codecommit.yml`, DATA-02, FE, Mobile, or POS.

---

## 2. Final Hardening Summary (Pre-Handoff Closure)

1. **Unified GitHub Environment `demo` Contract:**
   - Variables: `AWS_REGION`, `DEMO_EC2_INSTANCE_ID`
   - Secrets: `AWS_DEMO_PROVISION_ROLE_ARN`, `AWS_DEMO_RESET_ROLE_ARN`
   - 100% consistent across all 3 workflows and all 8 DEPLOY-01E documents.
2. **Hardened Custom SSM Documents (`infra/aws-ssm/`):**
   - Explicit Bash guard (`#!/usr/bin/env bash` + `if [ -z "${BASH_VERSION:-}" ]; then exec /usr/bin/env bash "$0" "$@"; fi` + `set -euo pipefail`) in all 3 documents; verified with `bash -n`.
   - Zero `AWS-RunShellScript`, zero unsafe `{{...}}` template collisions, zero secret printing.
   - Pre-execution bundle check + strict dump permission guard (`0750` dir, `0440` file).
3. **Aligned Timeouts & Command ID Traceability:**
   - `Provision Clean Core Demo` & `Reset Demo Data`: delivery `120s` + SSM execution `1200s` (`1320s`) < poll window `1350s` (`135 x 10s`) < job timeout `30m` (`1800s`).
   - `Verify Clean Core Online` (SSM job): delivery `60s` + SSM execution `300s` (`360s`) < poll window `420s` (`42 x 10s`) < job timeout `15m` (`900s`).
   - Every SSM execution logs `CommandId` to stdout and `$GITHUB_STEP_SUMMARY`.
4. **Bundle Sync & Legacy Checkpoint Order:**
   - Documented mandatory Legacy checkpoint preservation BEFORE syncing the latest Clean Core bundle to `/home/ubuntu/casms`, with strict prohibition against running deployment before provisioning prerequisites pass.
5. **Strict Dump Permissions (`0750` / `0440`):**
   - `/var/lib/casms/baselines` = `0750` (`root:ubuntu`), `CASMS_DATA02_V43_2_1_FINAL.dump` = `0440` (`root:ubuntu`), zero world-read, SHA-256 `73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d`.
6. **Separated Online Acceptance Flags (`verify-clean-core-online.yml`):**
   - `PUBLIC_API_GO`: public HTTPS API (`https://fcraft.io.vn/api/public/cruises` 200 JSON + `/api/auth/me` 401 JSON).
   - `AWS_ONLINE_VERIFICATION_PENDING`: emitted whenever SSM/AWS verification is skipped or AWS access is missing.
   - `BACKEND_ONLINE_GO`: `PASS` **only** when BOTH `PUBLIC_API_GO == PASS` AND read-only SSM runtime/provenance/DB verification == `PASS`.
7. **Single AWS Owner Handoff Guide:**
   - [AWS_OWNER_ONE_TIME_SETUP.md](AWS_OWNER_ONE_TIME_SETUP.md) consolidated as the single self-contained guide for the AWS Owner.

---

## 3. Acceptance Gate Flags

| Gate Flag | Value | Meaning |
|---|---|---|
| `DEPLOY01E_READY_FOR_MERGE` | **PASS** | All workflows, Custom SSM Documents, IAM policies, contract tests, docs, and PR `#120` CI verified. |
| `GITHUB_PROVISIONING_WORKFLOW_READY` | **PASS** | Ready for merge into `main`. |
| `EXISTING_PIPELINE_REUSABLE` | **PARTIAL_APP_DEPLOY_ONLY** | `sync-codecommit.yml` only pushes Git HTTPS; retained manual-only for post-cutover app updates. |
| `AWS_OIDC_CONFIGURATION_REQUIRED` | **REQUIRED** | AWS Owner executes `AWS_OWNER_ONE_TIME_SETUP.md` once. |
| `DUMP_STAGING_REQUIRED` | **REQUIRED** | Stage `CASMS_DATA02_V43_2_1_FINAL.dump` (`0750`/`0440`, exact SHA-256). |
| `AWS_ONLINE_VERIFICATION_PENDING` | **TRUE** | Live EC2/SSM verification not yet executed due to missing AWS OIDC setup. |
| `PUBLIC_API_GO` | **PENDING** | Verified live via `Verify Clean Core Online` after provisioning. |
| `BACKEND_ONLINE_GO` | **PENDING** | Declared **only** after full public HTTPS + SSM runtime/provenance/DB gate PASS on live AWS. |
