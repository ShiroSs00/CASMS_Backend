# DEPLOY-01E — AWS Owner One-Time Setup Guide (Least-Privilege OIDC + Custom SSM)

> **Purpose:** Allow the CASMS project owner to run Clean Core provisioning, online verification, and demo reset safely from **GitHub Actions** — with **NO `.pem` sharing**, **NO long-lived IAM keys**, **NO `AdministratorAccess`**, and **NO `AWS-RunShellScript`**.

- **Target AWS Region:** `ap-southeast-1`
- **Target EC2 Instance:** Demo EC2 (`54.254.103.81`)
- **Repository:** `ShiroSs00/CASMS_Backend` (GitHub Environment: `demo`)
- **Official Dump:** `CASMS_DATA02_V43_2_1_FINAL.dump` (SHA-256: `73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d`)

---

## Step 1 — Ensure SSM Agent Is Online on Demo EC2 (`54.254.103.81`)

1. Attach AWS managed policy `AmazonSSMManagedInstanceCore` to the demo EC2's IAM Instance Profile.
2. Verify instance appears as `Online` in Systems Manager Fleet Manager:
   ```bash
   aws ssm describe-instance-information --region ap-southeast-1 \
     --filters Key=InstanceIds,Values=<DEMO_EC2_INSTANCE_ID> \
     --query 'InstanceInformationList[].{Id:InstanceId,Ping:PingStatus}'
   ```

## Step 2 — Register GitHub OIDC Identity Provider (Skip if Already Exists)

```bash
aws iam create-open-id-connect-provider \
  --url https://token.actions.githubusercontent.com \
  --client-id-list sts.amazonaws.com
```

## Step 3 — Create the 3 Custom SSM Documents

From a clean checkout of `ShiroSs00/CASMS_Backend` (`main` after DEPLOY-01E PR merge):

```bash
aws ssm create-document --region ap-southeast-1 --name CASMS-ProvisionCleanCoreDemo --document-type Command --document-format JSON --content file://infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json
aws ssm create-document --region ap-southeast-1 --name CASMS-VerifyCleanCoreOnline  --document-type Command --document-format JSON --content file://infra/aws-ssm/CASMS-VerifyCleanCoreOnline.json
aws ssm create-document --region ap-southeast-1 --name CASMS-ResetDemoData          --document-type Command --document-format JSON --content file://infra/aws-ssm/CASMS-ResetDemoData.json
```

## Step 4 — Create Least-Privilege IAM OIDC Roles

Replace `<AWS_ACCOUNT_ID>` and `<DEMO_EC2_INSTANCE_ID>` in copies of the JSON templates under `infra/aws-ssm/`:

1. **Provisioning & Verification Role (`CASMS-GitHub-DemoOps-Role`):**
   - Trust policy: `infra/aws-ssm/iam-oidc-trust-policy.json`
   - Inline permissions: `infra/aws-ssm/iam-demo-ops-policy.json` (ONLY `CASMS-ProvisionCleanCoreDemo` + `CASMS-VerifyCleanCoreOnline` on `<DEMO_EC2_INSTANCE_ID>`).
2. **Optional Demo Reset Role (`CASMS-GitHub-DemoReset-Role`):**
   - Trust policy: `infra/aws-ssm/iam-oidc-trust-policy.json`
   - Inline permissions: `infra/aws-ssm/iam-demo-reset-policy.json` (ONLY `CASMS-ResetDemoData` on `<DEMO_EC2_INSTANCE_ID>`).

## Step 5 — Stage Official Dump on EC2 (Private)

Place `CASMS_DATA02_V43_2_1_FINAL.dump` at `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump` and verify:

```bash
sudo mkdir -p /var/lib/casms/baselines
sudo chown root:root /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump
sudo chmod 644 /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump
echo "73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d  /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump" | sha256sum -c -
```

## Step 6 — Return Non-Secret Identifiers to Repo Owner

Send ONLY these 3–4 non-secret values (no keys, no `.pem`) so the Repo Owner can configure GitHub Environment `demo`:

| GitHub `demo` Environment Variable | Value |
|---|---|
| `AWS_REGION` | `ap-southeast-1` |
| `AWS_DEMO_EC2_INSTANCE_ID` | `<DEMO_EC2_INSTANCE_ID>` |
| `AWS_OIDC_ROLE_ARN` | `arn:aws:iam::<AWS_ACCOUNT_ID>:role/CASMS-GitHub-DemoOps-Role` |
| `AWS_DEMO_RESET_OIDC_ROLE_ARN` *(optional, enable later)* | `arn:aws:iam::<AWS_ACCOUNT_ID>:role/CASMS-GitHub-DemoReset-Role` |
