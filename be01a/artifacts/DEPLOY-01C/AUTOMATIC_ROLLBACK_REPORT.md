# CASMS — Automatic Rollback Report (`DEPLOY-01C.6`)

- **Mechanism:** On `clean_core_update` readiness failure (container crash, fatal Hibernate/Flyway log, or bounded readiness timeout), `scripts/deploy.sh`:
  1. Captures diagnostic tail logs to `${CHECKPOINT_DIR}/last-failed-deploy.log` (`chmod 600`).
  2. Never writes `clean-core-active.marker` for the failed image.
  3. Automatically invokes `scripts/rollback-clean-core.sh --mode=app-update`, restoring the exact previous healthy immutable Clean Core Image ID (`last-clean-core-image-id.txt`) with database 100% untouched.
  4. Verifies recovery readiness (`Started CoreIamApplication` + `GET /api/public/cruises` `200`).
  5. Exits non-zero truthfully so CodeDeploy/operators know the deployment failed.
- **Initial Cutover Policy:** On `initial_cutover` failure, Legacy is **never** re-enabled silently; the verified emergency rollback checkpoint is retained for explicitly authorized rollback (`rollback-clean-core.sh --mode=initial-cutover`).
- **Verification Evidence (`T15`, `T16`, `T17`, `R11-01`):**
  - Startup crash (`T15`–`T17`): Simulated a Clean Core image (`c01-bad`) crashing on startup (`Application run failed`). `deploy.sh` diagnosed the crash, left `clean-core-active.marker` pointing to healthy `c01-v2`, automatically restored `c01-v2` (`HTTP 200`), left the database untouched, and exited non-zero (`PASS`).
  - `docker compose up` failure (`R11-01`): Simulated a Clean Core image (`reg-compose-fail`) with a non-existent binary entrypoint causing `docker compose up` itself to exit non-zero. `deploy.sh` captured `COMPOSE_UP_RC`, preserved the verified-healthy previous checkpoint (`reg-v1`, verified via live `/api/public/cruises` probe), automatically restored `reg-v1` (`HTTP 200`), left the database untouched, and exited non-zero (`PASS`).
