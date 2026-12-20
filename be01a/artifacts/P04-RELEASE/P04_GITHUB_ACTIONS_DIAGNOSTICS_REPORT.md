# P04-R05E — GitHub Actions AWS Deployment Diagnostics Report

## 1. Execution History
| Run ID | Main SHA | Outcome | Key Evidence |
|---|---|---|---|
| `50620272537` | `d1ffe6ce` | IAM Gap Proven | `sts:GetCallerIdentity` GRANTED; `codepipeline:ListPipelines` & `codedeploy:ListApplications` ACCESS_DENIED. Generated minimal read-only policy `P04_AWS_DIAGNOSTICS_PERMISSION_REQUIRED.json` (attached by AWS Owner to `CASMS-GitHub-DemoOps-Role`). |
| `50621868854` | `d1ffe6ce` | **Case A Confirmed** | 12/12 read-only actions GRANTED (`DENIED: []`). Proved `d-3YVRXKKYM` (`cfc19c40`) failed in `Install` (`FileExists=DISALLOW` on `.github/workflows/reset-demo-data.yml`), followed by CodePipeline stage rollback `bf721794` (`d-8TW7JHKYM`, Legacy `77950733`). |
| `50625459091` | `c546e7ea` | **Case C Confirmed** | PR #127 (`appspec.yml` `file_exists_behavior: OVERWRITE`) fixed `Install`, Docker build, provenance & 8/8 DB Gate in `d-OF8TJQMYM`; failed in `AfterInstall` (`scripts/deploy.sh` `docker tag` on already-pruned image `sha256:d177c81d...`). |
| `50628491833` | `bab4ca28` | **Pruned Digest Confirmed** | PR #128 pinned rollback before build; `d-1NJ3UHMYM` proved container `99f19996b9ff` had lost base content digest `sha256:60584ea8...` in containerd (`docker commit` failed under `set -e`). |
| `50632362161` | `5112df06` | **FULL SUCCESS** | PR #129 (`scripts/deploy.sh` pruned-image guard) -> Pipeline `23ad6182-b6f4-4dcc-a691-6459a6932507` **Succeeded**, CodeDeploy **`d-UGUW1VNYM`** **Succeeded**, `LastSuccessful` updated to **`d-UGUW1VNYM`**, SSM `694f8791-0249-4ed5-8f93-3be5b99b5b10` **Success**, `SOURCE_DIGEST` exact match (`4088909066e440b9c2c18e073def5934e8ddba90d353df8157659699f30cffdd`). |
