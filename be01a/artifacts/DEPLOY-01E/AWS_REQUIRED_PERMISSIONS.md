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

PR branches, forks, and non-`demo` workflows **cannot** assume either role.

---

## 3. Role Separation (Provisioning/Verify vs. Demo Reset)

### Role A — `CASMS-GitHub-DemoOps-Role` → GitHub Secret `AWS_DEMO_PROVISION_ROLE_ARN`

Policy template: [`infra/aws-ssm/iam-demo-ops-policy.json`](../../../infra/aws-ssm/iam-demo-ops-policy.json)

| Action | Resource Scope | Purpose |
|---|---|---|
| `ssm:SendCommand` | `arn:aws:ec2:ap-southeast-1:<AWS_ACCOUNT_ID>:instance/<DEMO_EC2_INSTANCE_ID>` | Single demo EC2 instance only |
| `ssm:SendCommand` | `arn:aws:ssm:ap-southeast-1:<AWS_ACCOUNT_ID>:document/CASMS-ProvisionCleanCoreDemo` | Provisioning (`preflight`, `init`, `resume`, `verify`) |
| `ssm:SendCommand` | `arn:aws:ssm:ap-southeast-1:<AWS_ACCOUNT_ID>:document/CASMS-VerifyCleanCoreOnline` | Read-only runtime, provenance & DB verification |
| `ssm:GetCommandInvocation`, `ssm:ListCommandInvocations` | `*` | Poll SSM command status & sanitized stdout/stderr |

### Role B — `CASMS-GitHub-DemoReset-Role` → GitHub Secret `AWS_DEMO_RESET_ROLE_ARN`

Policy template: [`infra/aws-ssm/iam-demo-reset-policy.json`](../../../infra/aws-ssm/iam-demo-reset-policy.json)

| Action | Resource Scope | Purpose |
|---|---|---|
| `ssm:SendCommand` | `arn:aws:ec2:ap-southeast-1:<AWS_ACCOUNT_ID>:instance/<DEMO_EC2_INSTANCE_ID>` | Single demo EC2 instance only |
| `ssm:SendCommand` | `arn:aws:ssm:ap-southeast-1:<AWS_ACCOUNT_ID>:document/CASMS-ResetDemoData` | Demo database reset (`scripts/reset-demo-data.sh`) |
| `ssm:GetCommandInvocation`, `ssm:ListCommandInvocations` | `*` | Poll SSM command status & sanitized stdout/stderr |

- **Explicitly DENIED / NOT granted on both roles:** `AWS-RunShellScript`, EC2 lifecycle mutations, IAM changes, RDS/S3 writes.

---

## 4. EC2 Instance Profile Requirements (Demo EC2 `54.254.103.81`)

- Attach AWS managed policy `AmazonSSMManagedInstanceCore` to the demo EC2 instance profile so SSM Agent registers as `Online` in `ap-southeast-1`.
- Optional (only if staging dump via private S3): `s3:GetObject` strictly on `arn:aws:s3:::<PRIVATE_BUCKET>/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump`.
- Do **NOT** open PostgreSQL port `5432` to the public internet.
