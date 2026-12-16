# CASMS CLEAN-05 — Baseline Verification

- **Repository:** `ShiroSs00/CASMS_Backend`
- **Module:** `be01a/` (`com.casms:casms-be01a`, Java 21, Spring Boot 3.3.4, PostgreSQL 17.12)
- **Base `main` SHA:** `77f7557785c318854edf8bbe1368066bf832211b` (CLEAN-04 PR #104)
- **Working Branch:** `clean/05-cruise-management-lifecycle`
- **Baseline Schema:** Flyway `V1–V29` (`V29` checksum `-911092722`), `87` base tables in `casms_core`
- **Baseline Runtime Operations:** `246` HTTP operations (`BE03_OPENAPI.json` `246/246`, `BE02_OPENAPI.json` `61/61`)
- **Baseline Tests:** `90/90` Fresh, `90/90` Upgrade
- **HumanRoles:** `9` (`ADMIN`, `CRUISE_MANAGER`, `OPERATIONS_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `SHIP_MANAGER`, `STAFF_MANAGER`, `FINANCE_OFFICER`, `SUPPLIER`, `PASSENGER`)
- **Deployment Safety:** `.github/workflows/sync-codecommit.yml` remains manual `workflow_dispatch` only; zero production DB mutation.
