# DEPLOY-01E — AWS Required Permissions (Least-Privilege OIDC + SSM)

All AWS access from GitHub Actions MUST use **AWS IAM OIDC Federation** (short-lived STS tokens). Do **NOT** create long-lived IAM User access keys, do **NOT** grant `AdministratorAccess`, and do **NOT** permit `AWS-RunShellScript`.

---

## 1. IAM OIDC Identity Provider (One-Time per AWS Account)

- **Provider URL:** `https://token.actions.githubusercontent.com`
- **Audience:** `sts.amazonaws.com`

---

## 2. IAM Trust Policy (Scoped Strictly to `demo` Environment)

Template: [`infra/aws-ssm/iam-oidc-trust-policy.json`](../../../infra/aws-ssm/iam-oidc-trust-policy.json)

- `token.actions.githubusercontent.com:aud` = `sts.amazonaws.com`
- `token.actions.githubusercontent.com:sub` = `repo:ShiroSs00/CASMS_Backend:environment:demo`

This guarantees that PR branches, forks, and non-`demo` workflows **cannot** assume the role.

---

## 3. Role Separation (Provisioning/Verify vs. Demo Reset)

### Role A — `CASMS-GitHub-DemoOps-Role` (Provisioning & Read-Only Verification)

Policy template: [`infra/aws-ssm/iam-demo-ops-policy.json`](../../../infra/aws-ssm/iam-demo-ops-policy.json)

| Action | Resource Scope | Purpose |
|---|---|---|
| `ssm:SendCommand` | `arn:aws:ec2:ap-southeast-1:<ACCOUNT_ID>:instance/<DEMO_EC2_INSTANCE_ID>` | Single demo EC2 instance only |
| `ssm:SendCommand` | `arn:aws:ssm:ap-southeast-1:<ACCOUNT_ID>:document/CASMS-ProvisionCleanCoreDemo` | Provisioning (`preflight`, `init`, `resume`, `verify`) |
| `ssm:SendCommand` | `arn:aws:ssm:ap-southeast-1:<ACCOUNT_ID>:document/CASMS-VerifyCleanCoreOnline` | Read-only online & DB verification |
| `ssm:GetCommandInvocation`, `ssm:ListCommandInvocations` | `*` | Poll SSM command status & stdout/stderr |

- **Explicitly NOT granted:** `AWS-RunShellScript`, `CASMS-ResetDemoData`, EC2 lifecycle (`ec2:TerminateInstances`, etc.), RDS/S3 write, IAM mutations.

### Role B — `CASMS-GitHub-DemoReset-Role` (Demo Reset Only — Separate Approval)

Policy template: [`infra/aws-ssm/iam-demo-reset-policy.json`](../../../infra/aws-ssm/iam-demo-reset-policy.json)

| Action | Resource Scope | Purpose |
|---|---|---|
| `ssm:SendCommand` | `arn:aws:ec2:ap-southeast-1:<ACCOUNT_ID>:instance/<DEMO_EC2_INSTANCE_ID>` | Single demo EC2 instance only |
| `ssm:SendCommand` | `arn:aws:ssm:ap-southeast-1:<ACCOUNT_ID>:document/CASMS-ResetDemoData` | Demo data reset (`scripts/reset-demo-data.sh`) |
| `ssm:GetCommandInvocation`, `ssm:ListCommandInvocations` | `*` | Poll SSM command status & stdout/stderr |

- **Operational Policy:** Do not configure `AWS_DEMO_RESET_OIDC_ROLE_ARN` in GitHub Environment `demo` until after `BACKEND_ONLINE_GO` is verified and the project owner explicitly approves enabling demo reset.

---

## 4. EC2 Instance Profile Requirements (Demo EC2 `54.254.103.81`)

- Attach AWS managed policy `AmazonSSMManagedInstanceCore` to the demo EC2 instance profile so SSM Agent registers with Systems Manager in `ap-southeast-1`.
- Optional (only if using private S3 staging for the dump): allow `s3:GetObject` strictly on `arn:aws:s3:::<PRIVATE_BUCKET>/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump`.
- Do **NOT** open PostgreSQL port `5432` to the public internet.
