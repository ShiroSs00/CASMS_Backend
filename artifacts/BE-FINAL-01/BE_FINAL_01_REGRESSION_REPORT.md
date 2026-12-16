# BE-FINAL-01 Regression & CI Evidence Report

- **Audited Git Baseline:** `f586319106011ab23a053463a1dae83b89884501` (zero Java code changes on `audit/be-final-01-integration-readiness`)
- **Fresh Audit-Session PG 17.12 Run (`PostgresFleetTest`):** `11/11 PASS` (V1–V36 Flyway, Hibernate validate, 292/292 OpenAPI & sequence parity, runtime privilege checks)
- **Measured Full Regression on Identical Tree (`f5863191`):**
  - Local Fresh `V1–V36` (PG 17.12): `110/110 PASS`
  - Local Upgrade `V35 (c426f944) -> V36`: `110/110 PASS`
  - Local Upgrade `V34 (72c20648) -> V36`: `17/17 PASS`
  - Executable JAR (`be01a/target/casms-be01a-0.0.1-SNAPSHOT.jar`): `BUILD SUCCESS`
  - Main GitHub Actions PG 17 CI (`49908321677`): `SUCCESS` (`9m22s`, Surefire artifact `be01a-surefire-reports` uploaded)
  - Main GitHub Actions PG 16 CI (`49908321593`): `SUCCESS`
