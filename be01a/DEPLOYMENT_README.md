# CASMS Backend (Clean Core `be01a`) — Single Official Deployment Guide

Legacy root runtime has been retired. `be01a/` is the sole official Backend module, built and deployed exclusively through the repository root entrypoints:
- `pom.xml` (aggregator pointing solely to `be01a`)
- `Dockerfile` (multi-stage Java 21 non-root build of `be01a/`)
- `docker-compose.yml` (`casms-backend` on `127.0.0.1:8080` + private `casms-db` PostgreSQL 17)
- `.env.example` (authoritative Clean Core environment contract)
- `appspec.yml` + `scripts/deploy.sh` (AWS CodeDeploy entrypoint; pre-builds image, keeps `casms-backend:rollback`, never auto-seeds DB)
- `scripts/restore-clean-core-db.sh` (explicit confirmed standalone DB restore)
- `scripts/verify-clean-core-db.sh` (PG17 / role separation / zero-legacy verification)
- `scripts/nginx-rate-limit.conf` (reverse proxy routing to `127.0.0.1:8080`)

Copy `.env.example` to `.env`, populate fresh secrets and an Ed25519 signing keypair (never commit `.env`), and run `docker compose up -d --build` (or `scripts/deploy.sh` on EC2).
