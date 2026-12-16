# CASMS CLEAN-06 — Baseline Verification

- **Repository:** `ShiroSs00/CASMS_Backend`
- **Module:** `be01a/` (`com.casms:casms-be01a`, Java 21, Spring Boot 3.3.4, PostgreSQL 17.12)
- **Base `main` SHA:** `57025643d57d9807e5052938c3c6328cf590b332` (CLEAN-05 PR #105)
- **Working Branch:** `clean/06-finance-settlement`
- **Baseline Schema:** Flyway `V1–V30` (`V30` checksum `207159248`), `87` base tables in `casms_core`
- **Baseline Runtime Operations:** `257` HTTP operations (`BE03_OPENAPI.json` `257/257`, `BE02_OPENAPI.json` `61/61`)
- **Baseline Tests:** `96/96` Fresh, `96/96` Upgrade
- **HumanRoles:** `9`
- **Deployment Safety:** `.github/workflows/sync-codecommit.yml` remains manual `workflow_dispatch` only; zero production DB mutation; zero live SePay calls.
