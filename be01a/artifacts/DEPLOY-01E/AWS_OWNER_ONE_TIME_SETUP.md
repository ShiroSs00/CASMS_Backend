# CASMS Clean Core — AWS Owner One-Time Setup & Cutover Guide (Single Source of Truth)

> **Purpose:** Complete one-time AWS setup and cutover preparation so the CASMS project owner can provision, verify, and operate Clean Core (`be01a/`) via **GitHub Actions (OIDC + Custom SSM Documents)** — with **NO `.pem` sharing**, **NO long-lived IAM keys**, **NO `AdministratorAccess`**, and **NO `AWS-RunShellScript`**.

---

## 1. Canonical Resource & Path Contract

| Resource | Exact Canonical Value |
|---|---|
| **GitHub Repository** | `ShiroSs00/CASMS_Backend` (branch `main` only) |
| **GitHub Environment** | `demo` (with required reviewers) |
| **AWS Region** | `ap-southeast-1` |
| **Demo EC2 Public IP** | `54.254.103.81` |
| **Public API Domain** | `https://fcraft.io.vn` |
| **Deployment Directory on EC2** | `/home/ubuntu/casms` (`ubuntu:ubuntu`) |
| **Canonical Checkpoint Directory** | `/var/backups/casms/cutover-checkpoint` (`ubuntu:ubuntu`, `0750`) |
| **Legacy Checkpoint Subdirectory** | `/var/backups/casms/cutover-checkpoint/legacy-cutover` *(created ONLY by `scripts/preserve-legacy-checkpoint.sh`)* |
| **Official Dump Directory on EC2** | `/var/lib/casms/baselines` (`root:ubuntu`, `0750`) |
| **Official Dump File on EC2** | `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump` (`root:ubuntu`, `0440`) |
| **Official Dump SHA-256** | `73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d` |
| **Release Manifest in Bundle** | `/home/ubuntu/casms/be01a/artifacts/DATA-02-FINAL/CASMS_DATA02_V43_2_1_FINAL.dump.sha256` |
| **IAM OIDC Provider** | `https://token.actions.githubusercontent.com` (Audience: `sts.amazonaws.com`) |
| **IAM Role — Provision & Verify** | `CASMS-GitHub-DemoOps-Role` → GitHub Secret `AWS_DEMO_PROVISION_ROLE_ARN` |
| **IAM Role — Demo Reset (Separated)** | `CASMS-GitHub-DemoReset-Role` → GitHub Secret `AWS_DEMO_RESET_ROLE_ARN` |
| **Custom SSM Document 1** | `CASMS-ProvisionCleanCoreDemo` (delivery `120s`, execution `1200s`) |
| **Custom SSM Document 2** | `CASMS-VerifyCleanCoreOnline` (delivery `60s`, execution `300s`, read-only) |
| **Custom SSM Document 3** | `CASMS-ResetDemoData` (delivery `120s`, execution `1200s`) |

---

## 2. Step 1 — Verify SSM Agent & Network Security on Demo EC2 (`54.254.103.81`)

1. Attach AWS managed policy `AmazonSSMManagedInstanceCore` to the demo EC2 IAM Instance Profile.
2. Verify SSM Agent is `Online` in `ap-southeast-1`:
   ```bash
   aws ssm describe-instance-information --region ap-southeast-1 \
     --filters Key=InstanceIds,Values=<DEMO_EC2_INSTANCE_ID> \
     --query 'InstanceInformationList[].{Id:InstanceId,Ping:PingStatus}'
   ```
3. Ensure PostgreSQL port `5432` remains closed to the public internet.

---

## 3. Step 2 — Register GitHub OIDC Provider & Separated IAM Roles

1. **Register OIDC Provider** (skip if already exists):
   ```bash
   aws iam create-open-id-connect-provider \
     --url https://token.actions.githubusercontent.com \
     --client-id-list sts.amazonaws.com
   ```
2. **Prepare JSON templates** from `ShiroSs00/CASMS_Backend` (`main`) under `infra/aws-ssm/`, replacing `<AWS_ACCOUNT_ID>` and `<DEMO_EC2_INSTANCE_ID>`:
   - `infra/aws-ssm/iam-oidc-trust-policy.json` — strictly scoped to `repo:ShiroSs00/CASMS_Backend:environment:demo`.
   - `infra/aws-ssm/iam-demo-ops-policy.json` — allows `ssm:SendCommand` ONLY on `<DEMO_EC2_INSTANCE_ID>` + `CASMS-ProvisionCleanCoreDemo` + `CASMS-VerifyCleanCoreOnline`, plus `ssm:GetCommandInvocation` / `ssm:ListCommandInvocations`.
   - `infra/aws-ssm/iam-demo-reset-policy.json` — allows `ssm:SendCommand` ONLY on `<DEMO_EC2_INSTANCE_ID>` + `CASMS-ResetDemoData`, plus `ssm:GetCommandInvocation` / `ssm:ListCommandInvocations`.
3. **Create both IAM Roles:**
   ```bash
   aws iam create-role --role-name CASMS-GitHub-DemoOps-Role \
     --assume-role-policy-document file://iam-oidc-trust-policy.resolved.json
   aws iam put-role-policy --role-name CASMS-GitHub-DemoOps-Role \
     --policy-name CASMS-DemoOps-SSM-Policy \
     --policy-document file://iam-demo-ops-policy.resolved.json

   aws iam create-role --role-name CASMS-GitHub-DemoReset-Role \
     --assume-role-policy-document file://iam-oidc-trust-policy.resolved.json
   aws iam put-role-policy --role-name CASMS-GitHub-DemoReset-Role \
     --policy-name CASMS-DemoReset-SSM-Policy \
     --policy-document file://iam-demo-reset-policy.resolved.json
   ```

---

## 4. Step 3 — Register the 3 Custom SSM Documents

From a clean checkout of `ShiroSs00/CASMS_Backend` (`main` after PR `#120` merge):

```bash
aws ssm create-document --region ap-southeast-1 --name CASMS-ProvisionCleanCoreDemo --document-type Command --document-format JSON --content file://infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json
aws ssm create-document --region ap-southeast-1 --name CASMS-VerifyCleanCoreOnline  --document-type Command --document-format JSON --content file://infra/aws-ssm/CASMS-VerifyCleanCoreOnline.json
aws ssm create-document --region ap-southeast-1 --name CASMS-ResetDemoData          --document-type Command --document-format JSON --content file://infra/aws-ssm/CASMS-ResetDemoData.json
```

---

## 5. Step 4 — Stage Official Dump (`0750` / `0440`) & Canonical Checkpoint Directory

On Demo EC2 (`54.254.103.81`):

```bash
# 1. Create canonical checkpoint directory (shared by preserve-legacy-checkpoint.sh, provision-clean-core.sh, deploy.sh, rollback-clean-core.sh)
sudo mkdir -p /var/backups/casms/cutover-checkpoint
sudo chown ubuntu:ubuntu /var/backups/casms/cutover-checkpoint
sudo chmod 0750 /var/backups/casms/cutover-checkpoint

# 2. Stage official DATA-02 V43.2.1 dump privately (NEVER commit to Git or public URL)
sudo mkdir -p /var/lib/casms/baselines
sudo chown root:ubuntu /var/lib/casms/baselines
sudo chmod 0750 /var/lib/casms/baselines

# Copy CASMS_DATA02_V43_2_1_FINAL.dump into /var/lib/casms/baselines/
sudo chown root:ubuntu /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump
sudo chmod 0440 /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump

# 3. Verify exact SHA-256, permissions, and ubuntu read access
echo "73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d  /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump" | sha256sum -c -
stat -c '%a %U:%G %n' /var/lib/casms/baselines /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump
sudo -u ubuntu test -r /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump && echo "UBUNTU_DUMP_READ_OK"
```

---

## 6. Step 5 — Official Legacy Checkpoint Capture & Bundle Sync (Without Premature `AfterInstall`)

> **Rules:**
> - **NEVER** treat a manual `cp -a` copy of `docker-compose.yml`/`.env` as a valid checkpoint.
> - **NEVER** trigger `Sync main to AWS CodeCommit` (CodeDeploy `AfterInstall`) before provisioning prerequisites pass.
> - **NEVER** run Legacy and Clean Core backends in parallel, and **NEVER** auto-reactivate Legacy.

1. **Stage the approved `main` bundle into a temporary directory first** (do NOT overwrite `/home/ubuntu/casms` yet):
   ```bash
   APPROVED_SHA="<MERGED_MAIN_SHA_AFTER_PR_120>"
   sudo -u ubuntu mkdir -p /tmp/casms-bundle-stage
   # Export/extract approved main revision tarball into /tmp/casms-bundle-stage
   # Record exact bundle revision for preflight verification:
   echo "${APPROVED_SHA}" | sudo -u ubuntu tee /tmp/casms-bundle-stage/BUNDLE_REVISION.txt >/dev/null
   ```
2. **Run the official checkpoint script BEFORE overwriting `/home/ubuntu/casms`**:
   ```bash
   sudo -u ubuntu env CASMS_APP_DIR=/home/ubuntu/casms CASMS_CHECKPOINT_DIR=/var/backups/casms/cutover-checkpoint \
     bash /tmp/casms-bundle-stage/scripts/preserve-legacy-checkpoint.sh
   ```
   - **If Legacy `casms-backend` container exists:** creates verified `/var/backups/casms/cutover-checkpoint/legacy-cutover/` containing `metadata.env`, immutable `LEGACY_IMAGE_ID`, `LEGACY_COMPOSE_SHA256`, `LEGACY_ENV_SHA256`, and tags `casms-backend:legacy-cutover-checkpoint`.
   - **If EC2 has NO `casms-backend` container:** prints `No existing 'casms-backend' container found; nothing to preserve.` and exits `0` — fresh Clean Core deployment proceeds cleanly without creating a fake Legacy checkpoint.
   - **If `casms-backend` is already Clean Core (`module=be01a`):** skips Legacy capture and exits `0`.
3. **Sync the approved bundle into `/home/ubuntu/casms`** (without running `scripts/deploy.sh` yet):
   ```bash
   sudo -u ubuntu rsync -a --delete --exclude '.env' /tmp/casms-bundle-stage/ /home/ubuntu/casms/
   sudo -u ubuntu chmod +x /home/ubuntu/casms/scripts/*.sh
   rm -rf /tmp/casms-bundle-stage
   ```

---

## 7. Step 6 — Configure GitHub Environment `demo` (Repo Owner)

AWS Owner returns ONLY the non-secret Instance ID and Role ARNs. Repo Owner creates GitHub Environment **`demo`** (branch restriction: **`main` only**, required reviewers enabled) and sets:

| Environment | Kind | Exact Name | Value |
|---|---|---|---|
| `demo` | **Variable** | `AWS_REGION` | `ap-southeast-1` |
| `demo` | **Variable** | `DEMO_EC2_INSTANCE_ID` | `i-xxxxxxxxxxxxxxxxx` |
| `demo` | **Secret** | `AWS_DEMO_PROVISION_ROLE_ARN` | `arn:aws:iam::<AWS_ACCOUNT_ID>:role/CASMS-GitHub-DemoOps-Role` |
| `demo` | **Secret** | `AWS_DEMO_RESET_ROLE_ARN` | `arn:aws:iam::<AWS_ACCOUNT_ID>:role/CASMS-GitHub-DemoReset-Role` *(enable only after `BACKEND_ONLINE_GO` & reset approval)* |

---

## 8. Step 7 — Canonical Workflow Execution Order & Gate Definitions

Run strictly in this order on branch **`main`**:

1. **`Provision Clean Core Demo`** → `mode = preflight` *(read-only: verifies bundle revision, release manifest, dump `0750`/`0440` + `ubuntu` read + SHA-256, checkpoint state, PostgreSQL state)*.
2. **`Provision Clean Core Demo`** → `mode = init` (or `resume` on retry) + `confirmation = PROVISION_CLEAN_CORE_DEMO` *(verifies/preserves Legacy checkpoint if present, restores DATA-02 V43.2.1 into `casms_be01a_demo`, verifies Flyway V43 + 102 tables + 186/186 ACL parity, starts Clean Core single runtime)*.
3. **`Provision Clean Core Demo`** → `mode = verify` *(read-only post-provision check)*.
4. **`Verify Clean Core Online`** → `include_ssm_check = true`:
   - **CI PASS** = GitHub build/test green only (does NOT prove AWS runtime).
   - **Provisioning PASS** = `Provision Clean Core Demo` (`init`/`verify`) green.
   - **`PUBLIC_API_GO`** = `https://fcraft.io.vn/api/public/cruises` (`200` JSON) + `/api/auth/me` (`401` JSON) green.
   - **`AWS_ONLINE_VERIFICATION_PENDING`** = emitted whenever SSM verification is skipped or AWS access is missing.
   - **`BACKEND_ONLINE_GO`** = `PASS` **only** when BOTH `PUBLIC_API_GO == PASS` AND `CASMS-VerifyCleanCoreOnline` PASS (confirming `module=be01a` provenance, Flyway V43, 102 tables, 186/186 ACL parity, loopback `200`/`401`).
5. **Post-`BACKEND_ONLINE_GO` Operations Only:**
   - Future Clean Core releases: **`Sync main to AWS CodeCommit`** (manual `workflow_dispatch`).
   - Post-FE test cycle reset: **`Reset Demo Data`** (`confirmation = RESET_DEMO_DATA`, separated `AWS_DEMO_RESET_ROLE_ARN`).

---

## 9. Post-Cutover Legacy Retirement Plan (Do NOT Execute Before Approval)

After **`BACKEND_ONLINE_GO = PASS`** AND manual FE Flows 1–4 pass AND the project owner gives explicit written sign-off:

1. **Optional Offline Archive (Before Any Deletion):**
   - Export an offline backup of Legacy PostgreSQL DB and `/var/backups/casms/cutover-checkpoint/legacy-cutover` to encrypted private archive storage (if audit retention is desired).
2. **Retire Legacy Artifacts on EC2 (Manual Approved Step Only):**
   - Remove unused Legacy Docker image tag (`casms-backend:legacy-cutover-checkpoint` and orphaned Legacy image ID).
   - Remove `/var/backups/casms/cutover-checkpoint/legacy-cutover` after rollback window closes.
   - Retire Legacy PostgreSQL database / unused Legacy Docker volume only after confirming zero active connections and Clean Core `casms_be01a_demo` is healthy.
3. **Hard Prohibition:** **NEVER** delete the Legacy database, Docker volume, or `/var/backups/casms/cutover-checkpoint/legacy-cutover` on EC2 before `BACKEND_ONLINE_GO = PASS`, cutover verification evidence, and explicit owner approval.
