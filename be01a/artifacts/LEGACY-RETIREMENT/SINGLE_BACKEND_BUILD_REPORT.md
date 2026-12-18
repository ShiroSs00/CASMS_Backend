# CASMS — Single Backend Build Report

- **Sole Official Backend Module:** `be01a/` (`com.casms:casms-be01a:0.0.1-SNAPSHOT`)
- **Root Maven Entrypoint (`pom.xml`):** `<packaging>pom</packaging>` aggregator with sole `<module>be01a</module>`.
- **Root Maven Verification (`mvn -B clean package -DskipTests`):**
  - Exit Code: `0`
  - Produced Executable JAR: `be01a/target/casms-be01a-0.0.1-SNAPSHOT.jar`
  - Root `target/` directory created: `False` (zero legacy JAR built)
- **Root Dockerfile Verification (`docker compose build casms-backend`):**
  - Multi-stage Java 21 (`maven:3.9.9-eclipse-temurin-21` -> `eclipse-temurin:21-jre-jammy`, non-root user `casms:10001`).
  - Explicitly asserts `BOOT-INF/classes/db/core-migration/B40__casms_core_baseline.sql` and `V43__sc01f_r1_approved_snapshot_and_integrity.sql` exist in JAR.
  - Explicitly asserts ZERO `BOOT-INF/classes/db/migration/` or `BOOT-INF/classes/db/legacy-migration/` entries in JAR.
  - Embeds `/app/BUILD_PROVENANCE.txt` (`module=be01a`, `java_version=21`, `migration_location=classpath:db/core-migration`).
- **Legacy Runtime Absence Proof:**
  - Root `src/` deleted (`1,464` legacy files removed; `Test-Path src == False`).
  - Legacy CI/import workflows deleted (`.github/workflows/operational-master-data.yml`, `import-historical-operations.yml`).
  - Duplicate `be01a/Dockerfile`, `be01a/docker-compose.yml`, `be01a/.env.example`, `be01a/deploy/` consolidated to root (zero dual-config drift).
  - References from `be01a/` to legacy packages (`com.casms.(?!coreiam)`): `0`.
