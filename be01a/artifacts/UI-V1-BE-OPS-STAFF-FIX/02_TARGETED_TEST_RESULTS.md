# CASMS — Targeted PostgreSQL 17 Test Results (`02_TARGETED_TEST_RESULTS`)

## 1. New Dedicated Integration Test Suite

- **File:** `be01a/src/test/java/com/casms/coreiam/PostgresUiV1BeOpsStaffFixTest.java`
- **Database:** Fresh disposable Docker PostgreSQL `17.12` (`postgres:17-alpine`), Flyway `B40 + V41..V52` applied cleanly, Hibernate schema validation PASS.
- **Test Methods (2/2 PASS):**
  1. `be01_cruiseTemplateMutationsRestrictedToCruiseManagerAndRetiredTemplateBlocksNewVersion` — PASS
     - Verified `OPERATIONS_MANAGER` receives `403` on all 5 template write endpoints (`POST`, `PATCH`, `retire`, `POST /versions`, `versions/{id}/retire`).
     - Verified `CRUISE_MANAGER` succeeds on all 5 template write endpoints.
     - Verified `OPERATIONS_MANAGER` retains read + `materialize-preview` + Ports/Route Legs/Regulations/T-3 Checklist Template write permissions.
     - Verified creating a new version on a `RETIRED` template returns `409 CONFLICT`.
  2. `be02_be03_be04_portOpsStaffOnly_stopTypeSequences_andAssignmentUsernameHandoff` — PASS
     - Verified `OPERATIONS_MANAGER` receives `403` on all 5 port-ops write endpoints (`actual-events`, `timing-incidents` POST/PATCH, `operational-estimates/preview`, `operational-estimates`).
     - Verified unassigned `STAFF_MANAGER` receives `403`, actively assigned `STAFF_MANAGER` succeeds (`201`/`200`), and `OPERATIONS_MANAGER` retains read access (`GET /operational-timeline`, `GET /actual-itinerary`).
     - Verified BE-03 3-stop sequence: Departure (`seq=1`) allows `ACTUAL_DEPARTURE` without `ACTUAL_ARRIVAL`; Intermediate (`seq=2`) blocks out-of-order events (`422`) and passes `ARRIVAL -> DISEMBARK -> RETURN -> DEPARTURE` + v2 append-only correction; Final (`seq=3`) allows `ACTUAL_ARRIVAL`, blocks `ACTUAL_DEPARTURE` (`422`), and keeps cruise `IN_PROGRESS`.
     - Verified BE-04: `PUT /manager` & `GET /assignments` return `managerUsername` (no PII/secrets), reject wrong-role & `DISABLED` users (`409`), enforce 1 active assignment per role, and handoff immediately revokes `staff1` (`403`) while granting `staff2` (`201`).

## 2. Existing Regression Suites Verified on PostgreSQL 17

Updated 6 existing test fixtures where `ops` previously created cruise templates for test setup (`PostgresClean04ActivityServiceTest`, `PostgresCruiseTest`, `PostgresItineraryFeasibilityTest`, `PostgresOpsSupplierR2HardeningTest`, `PostgresP031ResidualHardeningTest`, `PostgresP03CruisePlanningCompletionTest`) to use `cm` (`CRUISE_MANAGER`).

| Test Class | Result |
| :--- | :--- |
| `PostgresUiV1BeOpsStaffFixTest` | **2/2 PASS** |
| `BeHandoffG1G6_20261230UnitTest` (incl. Weather) | **7/7 PASS** |
| `PostgresSc01AndDbFinalTest` (incl. Weather & DB guards) | **PASS** |
| `PostgresSc01FPlanningAndPortOpsTest` | **PASS** |
| `PostgresTripOperationsTest` | **PASS** |
| `PostgresP03CruisePlanningCompletionTest` | **PASS** |
| `PostgresP031ResidualHardeningTest` | **PASS** |
| `PostgresClean04ActivityServiceTest` | **PASS** |
| `PostgresClean05CruiseLifecycleTest` | **PASS** |
| `PostgresCruiseTest` | **PASS** |
| `PostgresItineraryFeasibilityTest` | **PASS** |
| `PostgresOpsSupplierR2HardeningTest` | **PASS** |
| **Total Local PG17 Targeted Run** | **42/42 PASS (0 failures, 0 errors)** |
