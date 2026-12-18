# CASMS — Single Backend Rollback Runbook

## 1. Application Rollback (EC2 / Docker)
`scripts/deploy.sh` tags the previous working image as `casms-backend:rollback` before building and never runs global `docker image prune` before acceptance.
```bash
cd /home/ubuntu/casms
docker tag casms-backend:rollback casms-backend:latest
docker compose up -d --no-deps --no-build --force-recreate casms-backend
curl -fsS http://127.0.0.1:${CASMS_HOST_PORT:-8080}/api/public/cruises >/dev/null
```

## 2. Git / Repository Rollback
Pre-retirement checkpoint tag created at `4fbeaf939e64c7925c4d7478e00f7bdb5cee5dd0` (`pre-legacy-retirement-checkpoint`). Standard `git revert` of the retirement merge commit restores legacy files if ever required.

## 3. Database Rollback
- Legacy database remains untouched until explicit owner backup and cutover approval.
- For Clean Core PG17 re-restore: stop `casms-backend`, recreate ONLY the dedicated `casms_be01a_*` target DB, and run `CASMS_DB_RESTORE_CONFIRMED=YES scripts/restore-clean-core-db.sh CASMS_DATA02_V43_2_1_FINAL.dump`.
