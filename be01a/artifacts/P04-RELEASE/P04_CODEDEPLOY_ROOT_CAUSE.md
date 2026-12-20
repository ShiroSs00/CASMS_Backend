# P04-R05E — Confirmed CodeDeploy Root Cause & Resolution

## 1. Confirmed Root Causes (Empirically Proven via `Diagnose AWS Deployment`)
1. **Primary Root Cause — Case A (`Install` file-exists conflict, Deployment `d-3YVRXKKYM`, Run `50621868854`):**
   - `casms-backend-pipeline` execution `7d52364e-6a18-4d07-a4a9-6122b8ae0ed7` (`cfc19c40`) succeeded through `BeforeInstall`, then failed at `Install` (`FileExists=DISALLOW`):
     `The deployment failed because a specified file already exists at this location: /home/ubuntu/casms/.github/workflows/reset-demo-data.yml`.
   - **Secondary Effect (Legacy Compose Drift):** Upon `Deploy` stage failure, CodePipeline automatically triggered a stage rollback execution (`bf721794-fd69-4c64-a768-eddbb85f88ee`, `d-8TW7JHKYM`) using the last succeeded Legacy revision (`77950733`), overwriting `/home/ubuntu/casms/docker-compose.yml` with Legacy `services.backend`.
   - **Fix (PR #127, `0f084683`):** Added top-level `file_exists_behavior: OVERWRITE` in `appspec.yml` (verified against `aws-codedeploy-agent` `ApplicationSpecification#initialize`). Audited bundle: zero `.env`, zero secrets/dumps; `/var/backups/casms/cutover-checkpoint` and `casms_pg17_data` untouched.
2. **Secondary Root Cause — Case C (`AfterInstall` pruned containerd image, Deployments `d-OF8TJQMYM` & `d-1NJ3UHMYM`, Runs `50625459091` & `50628491833`):**
   - After PR #127 fixed `Install`, `d-OF8TJQMYM` passed Docker build, provenance, and all 8/8 DB Gate checks, then failed on `docker tag $EXISTING_IMAGE_ID casms-backend:rollback` (`No such image`) because the prior running container `99f19996b9ff` had already lost its base containerd content digest (`sha256:60584ea8...`).
   - **Fix (PR #128 `ebbbcb1d` + PR #129 `5c5802f6`):** Pin healthy running Clean Core image as `casms-backend:rollback` **before** `docker compose build`, with `docker commit` fallback and graceful warning when a previously pruned container's content layers are absent from containerd.

## 2. Verified Resolution (`5112df06c380e0bd82d2001b7f451c7612d1cee8`)
- **CodePipeline Execution:** `23ad6182-b6f4-4dcc-a691-6459a6932507` — **Succeeded**
- **CodeDeploy Deployment:** `d-UGUW1VNYM` — **Succeeded**
- **CodeDeploy `LastSuccessful`:** Updated from Legacy `d-LJ2OH4LSM` to Clean Core **`d-UGUW1VNYM`** (eliminates future AWS rollback to Legacy `77950733`).
- **Gate:** `P04_CODEDEPLOY_ROOT_CAUSE_VERIFIED = PASS`, `P04_CLEAN_CORE_ROLLBACK_SAFE = PASS`.
