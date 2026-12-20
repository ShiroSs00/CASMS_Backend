# P04-R05B (B4) — Clean Core Rollback Safety & CodeDeploy Alignment

## 1. Separation of Three Rollback Mechanisms
1. **Initial Cutover Rollback (`scripts/rollback-clean-core.sh --mode=initial-cutover`):**
   - Only for first-time cutover from Legacy to Clean Core.
   - Restores preserved Legacy image ID, Legacy Compose, and Legacy `.env` from `/var/backups/casms/cutover-checkpoint/legacy-cutover`.
   - **Post-cutover rule:** Once Clean Core is active and verified, routine updates MUST NEVER invoke `--mode=initial-cutover` or boot Legacy as a rollback target.
2. **Clean Core Application Update Rollback (`scripts/rollback-clean-core.sh --mode=app-update`):**
   - Restores the previous immutable Clean Core (`module=be01a`) Docker image ID from `${CHECKPOINT_DIR}/last-clean-core-image-id.txt`.
   - Uses Clean Core `docker-compose.yml` and Clean Core `.env`.
   - **Never** modifies PostgreSQL volume `casms_pg17_data`, **never** rolls back database schema/data to Legacy, and **never** deletes historical `/var/backups/casms/cutover-checkpoint`.
3. **AWS CodeDeploy Automatic Rollback:**
   - AWS CodeDeploy automatically redeploys its **last successful deployment revision** when a new deployment fails.
   - **Structural Hazard Identified:** Because Clean Core was initially brought online via SSM/manual provisioning rather than a succeeded CodeDeploy deployment, CodeDeploy's `last successful revision` can remain pointed at a historical Legacy revision (`77950733`). Any subsequent failed CodeDeploy deployment can therefore trigger AWS automatic rollback to Legacy bundle files, overwriting `/home/ubuntu/casms/docker-compose.yml`.

## 2. Sustainable Remediation Strategy (Pending B1 Log Confirmation)
- **Do NOT disable AWS CodeDeploy automatic rollback** to hide failures.
- **Do NOT inject Legacy variables (`DB_URL`, `DB_PASSWORD`, `DB_USERNAME`, `JWT_SECRET`)** into Clean Core `.env`.
- **Sustainable Fix Sequence:**
  1. Confirm the exact failed lifecycle event from AWS CodeDeploy logs (`P04_AWS_REQUIRED_ACTIONS.md`).
  2. Apply the targeted fix (e.g., `file_exists_behavior: OVERWRITE` only if `Install` failed due to file-exists conflict, or script fix if `AfterInstall` failed).
  3. Complete one clean, verified **Clean Core CodeDeploy deployment (`status = SUCCEEDED`)** on `main` so AWS CodeDeploy advances its `last successful revision` to Clean Core (`be01a`). From that point forward, any future AWS automatic rollback will roll back to the previous **Clean Core** revision, never Legacy.
