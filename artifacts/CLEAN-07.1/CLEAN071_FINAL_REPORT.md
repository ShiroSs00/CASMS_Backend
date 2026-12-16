# CASMS CLEAN-07.1 Final Hardening & Release Report

## 1. Release Summary
- **Phase:** `CLEAN-07.1` — Offline Integrity, Reconciliation & Release Hardening (R01–R10)
- **Repository:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Base `main` SHA:** `c426f944a66493b4e8b531ce566b100442a196d2`
- **Branch:** `fix/clean07-1-offline-integrity-hardening`
- **Flyway Migration:** `V36__clean07_1_offline_integrity_hardening.sql` (`V36` checksum `85799347`; `V1–V35` unchanged: `V34=-778497501`, `V35=813499695`)
- **Database Schema:** `96` base tables (`+1`: `cruise_sync_audit_event`)
- **HTTP Operations:** `292` (`+2`; 100% OpenAPI & Sequence Diagram parity verified by `PostgresFleetTest`)
- **Local Verification Evidence (PostgreSQL 17.12 disposable):**
  - Fresh `V1–V36`: `110/110 PASS`
  - Upgrade `V35 (c426f944) -> V36 HEAD`: `110/110 PASS`
  - Upgrade `V34 (72c20648) -> V36 HEAD`: `17/17 PASS`
  - Executable JAR (`casms-be01a-0.0.1-SNAPSHOT.jar`): `BUILD SUCCESS`
- **Sanitized CI Test Artifacts:** Uploaded automatically as GitHub Actions artifact `be01a-surefire-reports` by `be01a-clean-core-ci.yml` (local `.log` files are gitignored and not falsely claimed as committed).

## 2. Preserved Unresolved Decisions (Honest Scope Lock)
- `C06-F12_DECISION_REQUIRED`
- `C07_DATA_LOSS_OVERRIDE_DECISION_REQUIRED`
- `P04_2_PROVIDER_CONFIGURATION_REQUIRED`
- `CLEAN07_CLIENT_INTEGRATION_PENDING`
