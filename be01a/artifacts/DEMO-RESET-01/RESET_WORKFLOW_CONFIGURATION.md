# CASMS — Reset Demo Data Workflow Configuration (`ACCESS_REQUIRED`)

## 1. Current Repository Access Audit (`RESET-01`)
- Existing `sync-codecommit.yml` only holds CodeCommit HTTPS Git credentials (`CODECOMMIT_USERNAME`, `CODECOMMIT_PASSWORD`) and cannot execute commands on EC2 or access PostgreSQL.
- Existing GitHub Environments: `copilot` only (`demo` environment does not exist yet).
- **Status:** `ACCESS_REQUIRED` — Project Owner must complete the one-time least-privilege setup below before invoking **Reset Demo Data** on `main`. Never expose PostgreSQL publicly or grant broad AWS IAM admin permissions.

## 2. GitHub Environment `demo` Setup
In GitHub → `ShiroSs00/CASMS_Backend` → **Settings → Environments → New environment → `demo`**:
1. **Deployment branches and tags:** Selected branches → `main` only.
2. **Protection rules:** Enable **Required reviewers** (add project owner).
3. **Environment Secrets:**
   - `AWS_DEMO_RESET_ROLE_ARN`: ARN of the least-privilege AWS IAM OIDC role below.
4. **Environment Variables:**
   - `AWS_REGION`: `ap-southeast-1`
   - `DEMO_EC2_INSTANCE_ID`: Exact EC2 instance ID of the demo host (`i-...`).
   - `DEMO_BASELINE_DUMP_PATH`: `/var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump`

## 3. Least-Privilege AWS IAM OIDC Role Policy
Trust policy scoped strictly to `repo:ShiroSs00/CASMS_Backend:environment:demo`:
```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Principal": { "Federated": "arn:aws:iam::<ACCOUNT_ID>:oidc-provider/token.actions.githubusercontent.com" },
      "Action": "sts:AssumeRoleWithWebIdentity",
      "Condition": {
        "StringEquals": {
          "token.actions.githubusercontent.com:aud": "sts.amazonaws.com",
          "token.actions.githubusercontent.com:sub": "repo:ShiroSs00/CASMS_Backend:environment:demo"
        }
      }
    }
  ]
}
```
Permissions policy (strictly limited to SSM execution on the single demo EC2 instance):
```json
{
  "Version": "2012-10-17",
  "Statement": [
    {
      "Effect": "Allow",
      "Action": "ssm:SendCommand",
      "Resource": [
        "arn:aws:ec2:ap-southeast-1:<ACCOUNT_ID>:instance/<DEMO_EC2_INSTANCE_ID>",
        "arn:aws:ssm:ap-southeast-1::document/AWS-RunShellScript"
      ]
    },
    {
      "Effect": "Allow",
      "Action": "ssm:GetCommandInvocation",
      "Resource": "*"
    }
  ]
}
```

## 4. EC2 Demo Host Baseline Dump Staging (Outside Git & Outside `/home/ubuntu/casms`)
```bash
sudo mkdir -p /var/lib/casms/baselines
sudo chown root:ubuntu /var/lib/casms/baselines
sudo chmod 0750 /var/lib/casms/baselines
# Copy approved CASMS_DATA02_V43_2_1_FINAL.dump to /var/lib/casms/baselines/
sudo chmod 0440 /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump
sha256sum /var/lib/casms/baselines/CASMS_DATA02_V43_2_1_FINAL.dump
# Must equal: 73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d
```
