# DEPLOY-01E — Final Report: GitHub Actions Clean Core Provisioning & Online Verification

## 1. Executive Summary

DEPLOY-01E completes all deployment preparation for CASMS Clean Core (`be01a/`) using **GitHub Actions + AWS OIDC + Custom SSM Documents** (zero `.pem`, zero long-lived AWS keys, zero `AWS-RunShellScript`), with a single canonical handoff guide for the AWS Owner: [`AWS_OWNER_ONE_TIME_SETUP.md`](AWS_OWNER_ONE_TIME_SETUP.md).

- **Repository:** `ShiroSs00/CASMS_Backend`
- **Branch / PR:** `feat/github-actions-clean-core-provisioning` (PR `#120`)
- **Scope Lock:** Zero modifications to `be01a/src/`, Flyway `B40..V43`, `scripts/`, `sync-codecommit.yml`, DATA-02, FE, Mobile, or POS.

---

## 2. Final Cutover, Preflight & Legacy Retirement Closure

- **Checkpoint Unification:** Standardized `/var/backups/casms/cutover-checkpoint` across `preserve-legacy-checkpoint.sh`, `provision-clean-core.sh`, `deploy.sh`, `rollback-clean-core.sh`, all 3 Custom SSM Documents, and `AWS_OWNER_ONE_TIME_SETUP.md`. Official script capture only (metadata, immutable `LEGACY_IMAGE_ID`, SHA-256); fresh Clean Core deployment permitted when no Legacy container exists without fabricating a checkpoint.
- **Preflight & Online Verification Hardening:** `CASMS-ProvisionCleanCoreDemo` verifies bundle presence/revision, release manifest, dump existence, `0750`/`0440` permissions, `ubuntu` readability, and exact SHA-256 before `init`/`resume`. `CASMS-VerifyCleanCoreOnline` verifies `module=be01a` provenance, loopback `200`/`401`, Flyway V43, 102 tables, and 186/186 ACL parity.
- **Safe Bundle Sync Without Premature `AfterInstall`:** Documented staging the approved `main` revision, running `preserve-legacy-checkpoint.sh` first, then syncing into `/home/ubuntu/casms` without triggering CodeDeploy `AfterInstall` until `BACKEND_ONLINE_GO = PASS`.
- **Legacy Retirement Plan:** Documented post-cutover retirement steps with strict prohibition against deleting Legacy DB, Docker volume, or checkpoint before `BACKEND_ONLINE_GO = PASS`, cutover evidence, and owner approval.

---

## 3. Acceptance Gate Flags

| Gate Flag | Value | Meaning |
|---|---|---|
| `DEPLOY01E_FINAL_MERGED_READY_FOR_AWS_SETUP` | **READY (pending merge & post-merge CI)** | All workflows, Custom SSM Documents, IAM policies, contract tests, and `AWS_OWNER_ONE_TIME_SETUP.md` verified. |
| `EXISTING_PIPELINE_REUSABLE` | **PARTIAL_APP_DEPLOY_ONLY** | `sync-codecommit.yml` retained manual-only for post-cutover app updates. |
| `AWS_OIDC_CONFIGURATION_REQUIRED` | **REQUIRED** | AWS Owner executes `AWS_OWNER_ONE_TIME_SETUP.md`. |
| `DUMP_STAGING_REQUIRED` | **REQUIRED** | Stage `CASMS_DATA02_V43_2_1_FINAL.dump` (`0750`/`0440`, `root:ubuntu`, exact SHA-256). |
| `AWS_ONLINE_VERIFICATION_PENDING` | **TRUE** | Live AWS OIDC/SSM verification not yet executed. |
| `PUBLIC_API_GO` | **PENDING** | Verified live via `Verify Clean Core Online`. |
| `BACKEND_ONLINE_GO` | **PENDING** | Declared **only** after full API + `module=be01a` provenance + Flyway V43 + 102 tables + 186/186 ACL parity PASS on live AWS. |
