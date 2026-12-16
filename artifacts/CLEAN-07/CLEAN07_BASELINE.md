# CLEAN-07 Baseline Verification

- **Repository:** `ShiroSs00/CASMS_Backend`
- **Module:** `be01a/` (`com.casms:casms-be01a`, Java 21, Spring Boot 3.3.4, PostgreSQL 17.12)
- **Base `origin/main` SHA:** `72c206486162804a5af5fcd964225da99b187f1f` (P04.2 PR #109, CI `49875052626` SUCCESS)
- **Working Branch:** `clean/07-offline-trip-operations`
- **Prior Baseline Metrics:**
  - Flyway migrations: `V1–V34` (`V32=1432703572`, `V33=-1599020085`, `V34=-778497501`)
  - Base tables: `92`
  - Runtime HTTP operations: `281`
  - Regression tests: `106/106` Fresh & `106/106` Upgrade PASS
  - HumanRoles: `9` canonical roles (`ADMIN`, `CRUISE_MANAGER`, `OPERATIONS_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `SHIP_MANAGER`, `STAFF_MANAGER`, `FINANCE_OFFICER`, `SUPPLIER`, `PASSENGER`) + `POS` device principal + `SePay` provider principal + `SYSTEM` actor
- **Post-CLEAN-07 Metrics:**
  - Flyway migrations: `V1–V35` (`V35` checksum `813499695`; `V1–V34` byte-identical & checksum-unchanged)
  - Base tables: `95` (`+3`: `offline_operational_snapshot`, `cruise_sync_state`, `cruise_sync_source`)
  - Runtime HTTP operations: `290` (`+9` CLEAN-07 routes; 100% OpenAPI & sequence-diagram parity)
  - Regression tests: `108/108` Fresh & `108/108` Upgrade (`V34 72c20648 -> V35 HEAD`) PASS
- **Deployment Safety:** `.github/workflows/sync-codecommit.yml` untouched (manual `workflow_dispatch` only); zero production DB access or mutation; zero FE/Mobile/legacy root runtime changes.
