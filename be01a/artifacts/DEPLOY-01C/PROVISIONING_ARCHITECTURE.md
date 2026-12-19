# CASMS — DEPLOY-01C Provisioning Architecture

## 1. Authoritative Single-Host Docker-Local Topology
- **Services:** `casms-db` (`postgres:17-alpine`, private `casms-net`, volume `casms_pg17_data`, zero public port) + `casms-backend` (`be01a/` Java 21 non-root `casms:10001`, bound strictly to `127.0.0.1:${CASMS_HOST_PORT:-8080}:8080`).
- **Canonical JDBC URL:** `jdbc:postgresql://casms-db:5432/casms_be01a_*` (external/remote PostgreSQL topologies are explicitly rejected before any mutation by `provision-clean-core.sh` and `deploy.sh`).
- **Legacy Preservation:** Legacy database is never auto-migrated or dropped; Legacy container/Compose/`.env` are captured outside `/home/ubuntu/casms` (`/var/backups/casms/cutover-checkpoint/legacy-cutover/`) by `BeforeInstall`.

## 2. Separation of Concerns
1. **Provisioning (`scripts/provision-clean-core.sh`):** Explicit one-time operator step (`preflight` → `init` or `resume` → `verify`). Generates protected `.env` (`chmod 600`, in-memory `openssl` CSPRNG + Ed25519 keygen), initializes PG17, restores official `CASMS_DATA02_V43_2_1_FINAL.dump` ONLY into genuinely empty DB, preserves existing valid Clean Core DBs, fails closed on partial/corrupt DBs.
2. **Application Deployment (`scripts/deploy.sh` via CodeDeploy `AfterInstall`):** Never auto-restores/seeds DB, enforces DB gate, verifies image provenance, switches `casms-backend`, verifies readiness, auto-recovers previous healthy Clean Core image on `clean_core_update` failure.
3. **Demo Reset (`scripts/reset-demo-data.sh`):** Shares `casms-ops.lock` with `deploy.sh` and `provision-clean-core.sh`.
