# BE-FINAL-01 Legacy Runtime & AWS Deployment Audit (Track K)

## Critical Finding — Current AWS Deployment Target is LEGACY Root Backend (`BEF01-P0-01`)
Inspecting the exact deployment chain in `ShiroSs00/CASMS_Backend`:
1. `.github/workflows/sync-codecommit.yml` (manual `workflow_dispatch` only) pushes `main` to AWS CodeCommit `casms-backend`.
2. `appspec.yml` copies `/` to `/home/ubuntu/casms` and executes `scripts/deploy.sh` as `AfterInstall`.
3. `scripts/deploy.sh` runs `docker compose up -d --build` using root `docker-compose.yml` and root `Dockerfile`.
4. **Root `Dockerfile` (lines 11–14)** executes `COPY pom.xml .` and `COPY src ./src` -> builds the **LEGACY root Maven artifact**, NOT `be01a/`.
5. **Root `docker-compose.yml` (lines 13–21)** injects legacy env vars (`DB_URL`, `JWT_SECRET`, `CASMS_FLYWAY_LOCATIONS=classpath:db/legacy-migration`, hardcoded `SEPAY_ACCOUNT_NUMBER=0901452366`) which `be01a/` does not read.
6. **`scripts/deploy.sh` (lines 40–46)** explicitly rejects any Flyway location other than `classpath:db/legacy-migration` or `classpath:db/migration` (rejecting `be01a`'s `classpath:db/core-migration`).

## Additional Clean Core Deployment Blockers Identified
- **`BEF01-P0-02` (`be01a/src/main/resources/application.yml:34-35`):** `server.address: 127.0.0.1` is hardcoded; inside Docker it must bind `0.0.0.0` (e.g., `${SERVER_ADDRESS:127.0.0.1}`).
- **`BEF01-P0-03` (`IsolatedFlywayConfiguration.java:21-27, 44-45`):** Hard-blocks any non-loopback JDBC URL (rejecting RDS/Prisma/Docker bridge/TLS `?sslmode=verify-full`) and hardcodes exact role names `casms_be01a_runtime` & `casms_be01a_ddl`.
- **`BEF01-P1-02` (`SnapshotSigningKeyProvider.java`):** Requires stable configured Ed25519 keypair in `prod` (fail-closed verified) plus multi-key verification map for safe key rotation.
- **`BEF01-P2-05` / `BEF01-P2-06` (`CoreSecurity.java`):** Hardcoded wildcard CORS `*` and reverse-proxy rate-limiting requirement.

## Conclusion
- **Backend Clean Core Code Readiness:** **HIGH / CONTRACT-FREEZE ELIGIBLE**
- **AWS Production Deployment Readiness:** **BLOCKED (`NO-GO` until dedicated Clean Core cutover PR resolves `BEF01-P0-01`, `BEF01-P0-02`, `BEF01-P0-03`, and `BEF01-P1-02`).**
- Legacy root runtime is intentionally preserved untouched during this audit.
