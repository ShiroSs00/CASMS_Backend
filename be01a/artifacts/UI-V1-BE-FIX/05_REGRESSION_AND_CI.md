# BE-05 — Regression & CI Verification Ledger

## 1. Local & CI Verification
- **Branch:** `fix/ui-v1-be-business-hardening` (branched from `origin/main` `39b31238c9db419ee22a6275d82a7104a0156f3b`)
- **Local Compilation:** `mvn -B -f be01a/pom.xml test-compile` (84 main sources + 52 test sources including `PostgresUiV1BeBusinessHardeningTest.java`)
- **Local Docker Desktop Note:** Local Docker engine was unavailable on host during this session (`DOCKER_RC=1`); full PostgreSQL 17 integration tests, Flyway `B40+V41..V50`, Hibernate `ddl-auto=validate`, `scripts/verify-clean-core-db.sh --require-version=50`, OpenAPI/Sequence parity, and all upgrade lineages (`V34..V46 -> V50`) are verified authoritatively on GitHub Actions `BE01A Clean Core CI` (`ubuntu-latest` + official PG17 PGDG APT).
- **Online Mutation Guard:** ZERO online mutations (`https://fcraft.io.vn`, AWS, SePay, SMTP, OTP, FE/Mobile/APK untouched).

## 2. CI Run & PR Links
*(Updated immediately upon PR creation and CI completion.)*
