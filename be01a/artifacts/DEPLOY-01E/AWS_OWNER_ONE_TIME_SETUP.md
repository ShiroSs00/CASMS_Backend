# CASMS Clean Core — AWS Owner One-Time Setup Guide (Single Source of Truth)

> **Purpose:** Enable the CASMS project owner to run Clean Core provisioning, online verification, and demo reset safely from **GitHub Actions** — with **NO `.pem` sharing**, **NO long-lived IAM keys**, **NO `AdministratorAccess`**, and **NO `AWS-RunShellScript`**.

---

## 1. Exact Target & Resource Names

| Resource | Exact Canonical Value |
|---|---|
| **GitHub Repository** | `ShiroSs00/CASMS_Backend` |
| **GitHub Environment** | `demo` |
| **AWS Region** | `ap-southeast-1` |
| **Demo EC2 Public IP** | `54.254.103.81` |
| **Public API Domain** | `https://fcraft.io.vn` |
| **Deployment Directory on EC2** | `/home/ubuntu/casms` |
| **Legacy Backup Directory on EC2** | `/var/backups/casms-legacy` |
| **Official Dump Directory on EC2** | `/var/lib/casms/baselines` (`root:ubuntu`, `0750`) |
| **Official Dump File on EC2** | `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump` (`root:ubuntu`, `0440`) |
| **Official Dump SHA-256** | `73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d` |
| **IAM OIDC Provider** | `https://token.actions.githubusercontent.com` (Audience: `sts.amazonaws.com`) |
| **IAM Role — Provision & Verify** | `CASMS-GitHub-DemoOps-Role` |
| **IAM Role — Demo Reset (Separated)** | `CASMS-GitHub-DemoReset-Role` |
| **Custom SSM Document 1** | `CASMS-ProvisionCleanCoreDemo` (execution timeout `1200s`) |
| **Custom SSM Document 2** | `CASMS-VerifyCleanCoreOnline` (execution timeout `300s`, read-only) |
| **Custom SSM Document 3** | `CASMS-ResetDemoData` (execution timeout `1200s`) |

---

## 2. Step 1 — Verify SSM Agent on Demo EC2 (`54.254.103.81`)

1. Attach AWS managed policy `AmazonSSMManagedInstanceCore` to the demo EC2 instance profile.
2. Confirm SSM Agent is `Online` in `ap-southeast-1`:
   ```bash
   aws ssm describe-instance-information --region ap-southeast-1 \
     --filters Key=InstanceIds,Values=<DEMO_EC2_INSTANCE_ID> \
     --query 'InstanceInformationList[].{Id:InstanceId,Ping:PingStatus}'
   ```
3. Keep PostgreSQL port `5432` closed to the public internet.

---

## 3. Step 2 — Register GitHub OIDC Provider & Least-Privilege IAM Roles

1. **Create OIDC Identity Provider** (skip if `token.actions.githubusercontent.com` already exists):
   ```bash
   aws iam create-open-id-connect-provider \
     --url https://token.actions.githubusercontent.com \
     --client-id-list sts.amazonaws.com
   ```
2. **Prepare JSON templates** from `main` under `infra/aws-ssm/` (replace `<AWS_ACCOUNT_ID>` and `<DEMO_EC2_INSTANCE_ID>`):
   - Trust policy (used by both roles, locked to `repo:ShiroSs00/CASMS_Backend:environment:demo`): `infra/aws-ssm/iam-oidc-trust-policy.json`
   - Provision & Verify inline policy: `infra/aws-ssm/iam-demo-ops-policy.json`
     - Allows `ssm:SendCommand` **ONLY** on `<DEMO_EC2_INSTANCE_ID>` and documents `CASMS-ProvisionCleanCoreDemo` + `CASMS-VerifyCleanCoreOnline`.
     - Allows `ssm:GetCommandInvocation`, `ssm:ListCommandInvocations`.
   - Demo Reset inline policy: `infra/aws-ssm/iam-demo-reset-policy.json`
     - Allows `ssm:SendCommand` **ONLY** on `<DEMO_EC2_INSTANCE_ID>` and document `CASMS-ResetDemoData`.
     - Allows `ssm:GetCommandInvocation`, `ssm:ListCommandInvocations`.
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
   > Neither role has `AWS-RunShellScript`, EC2 write, IAM, RDS, or `AdministratorAccess`.

---

## 4. Step 3 — Register the 3 Custom SSM Documents

Run from a clean checkout of `ShiroSs00/CASMS_Backend` (`main` after PR `#120` merge):

```bash
aws ssm create-document --region ap-southeast-1 --name CASMS-ProvisionCleanCoreDemo --document-type Command --document-format JSON --content file://infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json
aws ssm create-document --region ap-southeast-1 --name CASMS-VerifyCleanCoreOnline  --document-type Command --document-format JSON --content file://infra/aws-ssm/CASMS-VerifyCleanCoreOnline.json
aws ssm create-document --region ap-southeast-1 --name CASMS-ResetDemoData          --document-type Command --document-format JSON --content file://infra/aws-ssm/CASMS-ResetDemoData.json
```

---

## 5. Step 4 — Stage Official Dump with Strict Permissions (`0750` / `0440`)

On Demo EC2 (`54.254.103.81`):

```bash
sudo mkdir -p /var/lib/casms/baselines
sudo chown root:ubuntu /var/lib/casms/baselines
sudo chmod 0750 /var/lib/casms/baselines

# Transfer CASMS_DATA02_V43_2_1_FINAL.dump privately (never via Git or public URL)
sudo chown root:ubuntu /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump
sudo chmod 0440 /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump

echo "73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d  /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump" | sha256sum -c -
stat -c '%a %U:%G %n' /var/lib/casms/baselines /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump
# Must print:
# 750 root:ubuntu /var/lib/casms/baselines
# 440 root:ubuntu /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump
```

---

## 6. Step 5 — Preserve Legacy Checkpoint & Sync Latest Bundle Before Provisioning

> **CRITICAL:** Do **NOT** overwrite `/home/ubuntu/casms` before backing up Legacy files, and do **NOT** run `scripts/deploy.sh` or trigger CodeDeploy until Step 4 (dump) and Step 6 (GitHub Environment `demo`) are complete.

1. **Preserve existing Legacy checkpoint on EC2** (if `/home/ubuntu/casms` currently holds Legacy files):
   ```bash
   sudo mkdir -p /var/backups/casms-legacy/manual-pre-cutover
   sudo cp -a /home/ubuntu/casms/docker-compose.yml /var/backups/casms-legacy/manual-pre-cutover/ 2>/dev/null || true
   sudo cp -a /home/ubuntu/casms/.env /var/backups/casms-legacy/manual-pre-cutover/ 2>/dev/null || true
   docker ps -a --format '{{.ID}} {{.Names}} {{.Image}} {{.Status}}' | sudo tee /var/backups/casms-legacy/manual-pre-cutover/containers.txt >/dev/null
   ```
2. **Sync the latest Clean Core release bundle** (`main` commit after PR `#120` merge) into `/home/ubuntu/casms` so `/home/ubuntu/casms/scripts/provision-clean-core.sh`, `preserve-legacy-checkpoint.sh`, `restore-clean-core-db.sh`, `verify-clean-core-db.sh`, `deploy.sh`, and `reset-demo-data.sh` are present on disk.
   - Ensure `chmod +x /home/ubuntu/casms/scripts/*.sh` and ownership `ubuntu:ubuntu`.
   - Do **NOT** start `scripts/deploy.sh` manually here — provisioning will validate & deploy in the exact guarded order.

---

## 7. Step 6 — GitHub Environment `demo` Configuration (Repo Owner)

AWS Owner returns ONLY the non-secret Instance ID and Role ARNs. Repo Owner creates GitHub Environment **`demo`** (with required reviewers) and configures:

| GitHub Environment `demo` | Kind | Exact Name | Value |
|---|---|---|---|
| `demo` | **Variable** | `AWS_REGION` | `ap-southeast-1` |
| `demo` | **Variable** | `DEMO_EC2_INSTANCE_ID` | `i-xxxxxxxxxxxxxxxxx` |
| `demo` | **Secret** | `AWS_DEMO_PROVISION_ROLE_ARN` | `arn:aws:iam::<AWS_ACCOUNT_ID>:role/CASMS-GitHub-DemoOps-Role` |
| `demo` | **Secret** | `AWS_DEMO_RESET_ROLE_ARN` | `arn:aws:iam::<AWS_ACCOUNT_ID>:role/CASMS-GitHub-DemoReset-Role` *(add only when demo reset is approved)* |

---

## 8. Step 7 — Canonical Workflow Execution Order (Repo Owner in GitHub Actions)

Run strictly in this order on branch **`main`**:

1. **`Provision Clean Core Demo`** → `mode = preflight` *(read-only: verifies bundle, dump `0750`/`0440` + SHA-256, PG17 state, `.env` safety)*.
2. **`Provision Clean Core Demo`** → `mode = init` (or `resume` if retrying) + `confirmation = PROVISION_CLEAN_CORE_DEMO` *(preserves Legacy checkpoint, restores DATA-02 V43.2.1 into `casms_be01a_demo`, verifies 102 tables + Flyway `B40..V43` + 186/186 ACL parity, starts Clean Core)*.
3. **`Provision Clean Core Demo`** → `mode = verify` *(read-only post-provision check)*.
4. **`Verify Clean Core Online`** → `include_ssm_check = true`:
   - Verifies public HTTPS (`PUBLIC_API_GO`) AND read-only EC2 container / `BUILD_PROVENANCE.txt` / loopback API / DB gate (`CASMS-VerifyCleanCoreOnline`).
   - Only when BOTH pass does the workflow emit **`BACKEND_ONLINE_GO = PASS`**.
5. *(After `BACKEND_ONLINE_GO = PASS` only)*:
   - Future code updates: **`Sync main to AWS CodeCommit`** (manual `workflow_dispatch`).
   - Post-FE test cycle reset: **`Reset Demo Data`** (`confirmation = RESET_DEMO_DATA`).
