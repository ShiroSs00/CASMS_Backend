# CASMS — CodeDeploy Lifecycle Rehearsal Report (`DEPLOY-01C.7`)

Executed in a disposable Linux Docker environment using a genuine CodeDeploy-style bundle directory **with ZERO `.git` directory** (`pom.xml`, `Dockerfile`, `.dockerignore`, `docker-compose.yml`, `appspec.yml`, `.env.example`, `scripts/`, `be01a/pom.xml`, `be01a/src/`):

1. **BeforeInstall (`scripts/preserve-legacy-checkpoint.sh`):** Verified executable bit, captured Legacy container inspect + compose + `.env` + SHA-256 outside bundle dir; verified tamper rejection (`T12`) and safe reuse on retry (`T11`).
2. **Install (bundle copy):** Overwrote working directory `docker-compose.yml` with Clean Core Compose without `.git/`.
3. **AfterInstall (`scripts/deploy.sh`):** Verified `docker compose config --quiet`, BuildKit Docker build (`be01a/` only), truthful provenance (`module=be01a`, `git_commit_sha=bundle-no-git`, `revision_trusted=false`, deterministic `source_digest`), `/usr/bin/curl` (`7.81.0`) availability in `eclipse-temurin:21-jre-jammy`, persistent volume preservation (`T21`), and multi-signal readiness (`T14`).
4. **Nginx Reverse Proxy Integration (`T18`, `T19`, `T20`):** Ran real `nginx:1.27-alpine` proxying `/api/*` to `casms-backend:8080`:
   - `GET /api/public/cruises` → `HTTP 200` JSON (`6276` bytes)
   - `GET /api/auth/me` → `HTTP 401` JSON
5. **Startup Crash & Automatic Recovery (`T15`, `T16`, `T17`):** Verified real startup crash detection, `last-failed-deploy.log` preservation, automatic rollback to healthy Clean Core image, and non-zero exit code.
