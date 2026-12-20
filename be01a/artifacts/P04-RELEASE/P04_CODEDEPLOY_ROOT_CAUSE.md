# P04-R05B — CodeDeploy Failure & Legacy Compose Drift Audit

## 1. Access Scope (Read-Only Verification)
- Current GitHub Actions OIDC role (`CASMS-GitHub-DemoOps-Role`, environment `demo`) is strictly scoped to:
  - `ssm:SendCommand` on `CASMS-ProvisionCleanCoreDemo` and `CASMS-VerifyCleanCoreOnline` for `i-06e21e7a9772eabe5`.
  - `ssm:GetCommandInvocation` / `ssm:ListCommandInvocations`.
- **Not granted (per least-privilege policy):** `codedeploy:*`, `codepipeline:*`, `AWS-RunShellScript`, EC2 SSH.
- Per P04-R05B guardrails, **no IAM escalation** was attempted and **no root cause is claimed as confirmed** without AWS CodeDeploy lifecycle logs.

## 2. Verified Timeline & Observed Facts
| Timestamp (UTC) | Run / Command | Verified Observation |
|---|---|---|
| `2026-12-20T10:20:32Z` | `Verify Clean Core Online` (`50612619400`, SSM `d88202e2-8bd4-4b27-b8da-ba07f1b23c3f`) | **PASS.** `/home/ubuntu/casms/docker-compose.yml` was Clean Core (`services.casms-backend`), `module=be01a`, `source_digest=4d3b963a2af5bd977c020159558aef217e3486bd91eb576abab38b526505f428`, `build_timestamp=2026-12-19T13:22:17Z`, PG 17.12, Flyway `B40+V41..V43`, 102 tables, 186/186 ACL parity. |
| `2026-12-20T10:21:46Z` | `Sync main to AWS CodeCommit` (`50612754062`) | **SUCCESS.** Pushed `cfc19c40838368605ee4794d008feb4078ab9638` to `casms-backend` CodeCommit (`main`). |
| `2026-12-20T10:25:38Z` | `Verify Clean Core Online` (`50613137235`, SSM `5f6f2d44-e880-4a32-b7e5-85510a23bf13`) | **FAIL at SSM.** `docker compose` on EC2 `/home/ubuntu/casms` failed interpolating Legacy Compose service `services.backend` (`DB_PASSWORD`, `DB_URL`, `DB_USERNAME`, `JWT_SECRET` missing). Public HTTPS (`GET /api/public/cruises` -> 200, `GET /api/auth/me` -> 401) remained healthy. |
| `2026-12-20T11:39:49Z` | `Diagnose AWS Deployment` (`50620272537`, SSM `166dd8b5-0d1c-4e23-b56c-b50c1b7ffe20`) | **Empirically proved IAM gap + live EC2 state:** `sts:GetCallerIdentity` GRANTED (`759262713060`); `codepipeline:ListPipelines` and `codedeploy:ListApplications` **ACCESS_DENIED**. SSM confirmed container is still Clean Core `be01a` (`source_digest=4d3b963a...`, `2026-12-19T13:22:17Z`, `LOCAL_PUBLIC_CRUISES=200`, `LOCAL_AUTH_ME=401`), host RAM `908MB total / 260MB avail`, and `/home/ubuntu/casms/docker-compose.yml` still references Legacy `services.backend`. |

## 3. Repository-Side Deployment Contract Audit (`cfc19c40`)
Audited all repository deployment files at `cfc19c40838368605ee4794d008feb4078ab9638`:
- `appspec.yml`: Copies `/` to `/home/ubuntu/casms`; runs `BeforeInstall: scripts/preserve-legacy-checkpoint.sh` (300s, `ubuntu`) and `AfterInstall: scripts/deploy.sh` (900s, `ubuntu`). Does **not** declare `file_exists_behavior` (defaults to CodeDeploy's `DISALLOW` unless overridden at deployment creation).
- `docker-compose.yml`: Single Clean Core stack (`name: casms-backend`, services `casms-db` and `casms-backend`). Contains **zero** references to `services.backend`, `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, or `JWT_SECRET`.
- `scripts/preserve-legacy-checkpoint.sh`: Detects `EXISTING_IS_CLEAN_CORE="true"` when running `casms-backend` has `/app/BUILD_PROVENANCE.txt` (`module=be01a`) and exits `0` cleanly.
- `scripts/deploy.sh`: Builds Clean Core image before stopping running container, checks provenance, validates DB gate, and swaps `casms-backend`.
- `scripts/rollback-clean-core.sh`: Separates `--mode=initial-cutover`, `--mode=app-update`, and `--mode=db-recovery`.
- **Bundle Safety Audit (`git ls-files`):** Zero `.env`, zero plaintext secrets/keys/dumps tracked in repository; `/var/backups/casms/cutover-checkpoint` and Docker volume `casms_pg17_data` are outside bundle paths.

## 4. Leading Hypothesis (UNCONFIRMED — Pending AWS Logs)
- Because Clean Core was previously provisioned on EC2 outside CodeDeploy (DEPLOY-03E), the CodeDeploy deployment group's `last successful revision` is likely still Legacy (`77950733`, which defines `services.backend` with `DB_PASSWORD`, `DB_URL`, `DB_USERNAME`, `JWT_SECRET`).
- When CodeCommit sync `50612754062` triggered CodePipeline -> CodeDeploy for `cfc19c40`, CodeDeploy likely failed during `Install` (file-exists conflict under `/home/ubuntu/casms` because `file_exists_behavior` defaulted to `DISALLOW`) or `AfterInstall`, and **AWS CodeDeploy automatic rollback** re-installed the previous successful Legacy bundle into `/home/ubuntu/casms`, overwriting `docker-compose.yml` while leaving the live Clean Core `casms-backend` and `casms-db` containers running.
- **No blind fix applied:** Per P04-R05B (B3), `appspec.yml` and `deploy.sh` are NOT modified until AWS Owner provides the sanitized CodePipeline/CodeDeploy lifecycle logs listed in `P04_AWS_REQUIRED_ACTIONS.md`.
