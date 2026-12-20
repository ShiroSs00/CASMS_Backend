# P04-R05E — GitHub Actions AWS Deployment Diagnostics Report

## 1. Execution Metadata
- **Workflow:** `Diagnose AWS Deployment` (`.github/workflows/diagnose-aws-deployment.yml`, merged via PR #125)
- **Main SHA Tested:** `d1ffe6cef47ecb3d0e67e9613091d1181e4c6efb`
- **PR #125 CI Run:** `50619113452` (`BE01A Clean Core CI`, SUCCESS)
- **Diagnostics Run ID:** `50620272537` — https://github.com/ShiroSs00/CASMS_Backend/actions/runs/50620272537
- **GitHub Environment:** `demo` (`ap-southeast-1`, `i-06e21e7a9772eabe5`)
- **Assumed OIDC Role:** `arn:aws:sts::759262713060:assumed-role/CASMS-GitHub-DemoOps-Role/casms-demo-diagnose-50620272537`

## 2. Verified Permissions & Empirical `AccessDenied` Results
| Check | Action | Result | Details |
|---|---|---|---|
| STS Identity | `sts:GetCallerIdentity` | **GRANTED** | Account `759262713060`, Role `CASMS-GitHub-DemoOps-Role` |
| CodePipeline Read | `codepipeline:ListPipelines` | **ACCESS_DENIED** | `not authorized to perform: codepipeline:ListPipelines on resource: arn:aws:codepipeline:ap-southeast-1:759262713060:*` |
| CodeDeploy Read | `codedeploy:ListApplications` | **ACCESS_DENIED** | `not authorized to perform: codedeploy:ListApplications on resource: arn:aws:codedeploy:ap-southeast-1:759262713060:application:*` |
| Custom SSM Read-Only | `ssm:SendCommand` (`CASMS-VerifyCleanCoreOnline`) | **GRANTED** | CommandId `166dd8b5-0d1c-4e23-b56c-b50c1b7ffe20` executed cleanly |

## 3. Sanitized SSM Evidence (`166dd8b5-0d1c-4e23-b56c-b50c1b7ffe20`)
- **Running Container Provenance:**
  - `module=be01a`
  - `source_digest=4d3b963a2af5bd977c020159558aef217e3486bd91eb576abab38b526505f428`
  - `build_timestamp=2026-12-19T13:22:17Z`
- **Loopback API Checks:**
  - `LOCAL_PUBLIC_CRUISES=200`
  - `LOCAL_AUTH_ME=401`
- **EC2 Host Resources Observed:**
  - `disk (6896MB free) & memory (908MB total, 260MB avail)` *(important: ~1GB RAM host; must check CodeDeploy logs for both `Install` file-exists conflict AND potential `AfterInstall` Docker build OOM/timeout)*
- **Exact Sanitized STDERR (Legacy Compose Drift):**
  ```text
  error while interpolating services.backend.environment.DB_PASSWORD: required variable DB_PASSWORD is missing a value: DB_PASSWORD is required
  error while interpolating services.backend.environment.DB_URL: required variable DB_URL is missing a value: DB_URL is required
  error while interpolating services.backend.environment.DB_USERNAME: required variable DB_USERNAME is missing a value: DB_USERNAME is required
  error while interpolating services.backend.environment.JWT_SECRET: required variable JWT_SECRET is missing a value: JWT_SECRET is required
  ```

## 4. Single One-Time AWS Owner Action Required
Attach the minimal read-only inline policy `be01a/artifacts/P04-RELEASE/P04_AWS_DIAGNOSTICS_PERMISSION_REQUIRED.json` to existing IAM Role **`CASMS-GitHub-DemoOps-Role`** (Account `759262713060`):

```bash
aws iam put-role-policy \
  --role-name CASMS-GitHub-DemoOps-Role \
  --policy-name CASMS-Demo-CodePipeline-CodeDeploy-ReadOnly \
  --policy-document file://be01a/artifacts/P04-RELEASE/P04_AWS_DIAGNOSTICS_PERMISSION_REQUIRED.json
```

- **Zero wildcards in Action**, **zero write permissions**, **zero IAM/SSM/`AWS-RunShellScript` escalation**.
- Once attached, re-running `Diagnose AWS Deployment` from GitHub Actions will autonomously retrieve the CodePipeline execution ID, CodeDeploy failed deployment ID, lifecycle event, error message, rollback deployment ID, and last successful revision — **no manual log collection needed from AWS Owner**.
