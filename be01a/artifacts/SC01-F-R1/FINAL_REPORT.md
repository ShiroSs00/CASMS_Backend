# CASMS — SC01-F-R1 · BACKEND ONLY · PRE-DATA-01 FINAL REPORT

## Final Verdict

**`SC01-F-R1 SOURCE ACCEPTED — FE CONTRACT READY (NOT IMPLEMENTED) — DATA01 READY FOR REVALIDATION (NOT IMPORTED)`**

---

## 1. Baseline, Git Safety & Scope

- **Repository**: `ShiroSs00/CASMS_Backend`, Clean Core module `be01a/`
- **Verified `origin/main` Baseline**: `61a065a70d635ea91ce370cecd294a2370797a55` (PR #114)
- **Working Branch**: `fix/sc01f-r1-planning-hardening` (local only — **NOT pushed, NOT merged, NOT deployed**)
- **Scope Lock Verified**: Zero changes to `CASMS_WebAdmin`, Public Web, Mobile, legacy root runtime, `sync-codecommit.yml`, `V1..V42`, `B40`, `artifacts/PRE-DATA-SC01/`, or DATA-01 SQL files.

### Changed Files
- `be01a/src/main/resources/db/core-migration/V43__sc01f_r1_approved_snapshot_and_integrity.sql` (new additive migration, checksum `1025518274`)
- `be01a/src/main/java/com/casms/coreiam/ItinerarySchemaMappings.java`
- `be01a/src/main/java/com/casms/coreiam/ItineraryDtos.java`
- `be01a/src/main/java/com/casms/coreiam/ItineraryFeasibilityEngine.java`
- `be01a/src/main/java/com/casms/coreiam/ItineraryService.java`
- `be01a/src/main/java/com/casms/coreiam/FleetShips.java`
- `be01a/src/test/java/com/casms/coreiam/PostgresSc01FR1HardeningTest.java` (new, 4 integration tests)
- `be01a/src/test/java/com/casms/coreiam/PostgresFleetTest.java` (V43 lineage assertion)
- `be01a/src/test/java/com/casms/coreiam/PostgresSc01AndDbFinalTest.java` (synthetic `cruisingSpeedSource` on `shipNoMax`)
- `.github/workflows/be01a-clean-core-ci.yml` (label updated to `B40 + V41..V43`)
- `be01a/artifacts/SC01-F-R1/*` (12 deliverable files)

---

## 2. Findings → Root Cause → Fix → Verified Tests

1. **BE-F01 (P0 — Approved Snapshot Parity)**:
   - *Fix*: Added `V43` columns (`buffer_classification_snapshot`, `optional_reserve_minutes_snapshot`, `ship_cruising_speed_knots_snapshot`, `ship_cruising_speed_source_snapshot`) on `cruise_leg`, froze `buffer_classification`/`optional_reserve_minutes` on `CONFIRMED` `route_leg_version` via `guard_route_leg_version_integrity()`, updated `ItineraryService.snapshotApprovedItinerary()` and `evaluatePersistedLegs()` (with safe legacy pre-V43 fallback from immutable `route_leg_version` only, never live ship speed).
   - *Test*: `PostgresSc01FR1HardeningTest.r1_01_approvedSnapshotParityPostApprovalIsolationAndLegacyCompatibility` (**PASS**).
2. **BE-F02 (P1 — Insert-Stop Preview/Commit Parity)**:
   - *Fix*: Extracted `ItineraryFeasibilityEngine.canonicalMinimumMinutes()`, passed verified ship speeds into `evaluateInsertStop()` and both `evaluateLeg(..., true)` calls, and added shifted-date downstream leg route validation (`ROUTE_EXPIRED_AFTER_SHIFT`) in `ItineraryService.previewInsertStop()`.
   - *Test*: `PostgresSc01FR1HardeningTest.r1_02_insertStopCanonicalPhysicalMinimumAndOvernightShiftParity` (**PASS**).
3. **BE-F03 (P1 — Draft Preview Contract & Access)**:
   - *Fix*: Fixed `cruise_manager` SQL (`manager_user_id`, `active = true`) + non-DRAFT ship mismatch check (`409`); removed `+365 days` sentinel completely; `evaluateLeg()` handles `plannedArrivalAt == null` with `UNKNOWN` + `ARRIVAL_TIME_NOT_SELECTED` and `null` `allocatedSailingMinutes`/`slackMinutes`/`requiredAverageSpeedKnots`; added `ACTIVE`/`WAYPOINT` port eligibility (`STOP_NOT_ELIGIBLE`) and duplicate/non-adjacent leg pin rejection (`400`).
   - *Test*: `PostgresSc01FR1HardeningTest.r1_03_draftPreviewIncompleteInputPortEligibilityDuplicatePinsAndRbac` (**PASS**).
4. **BE-F04 (P1 — Cruising Speed Provenance)**:
   - *Fix*: Unified `FleetShips.validateSpeedCoherence(cruising, cruisingSource, max, maxSource)` across `create`, `edit`, and `updatePlanningSpeed`; preserved omitted fields on PATCH while requiring fresh source on speed change; `ItineraryFeasibilityEngine.evaluateLeg()` requires non-blank `cruisingSpeedSource` for `recommendedArrivalAt`.
   - *Test*: `PostgresSc01FR1HardeningTest.r1_04_and_r1_05_provenanceNumericBoundsConcurrencyAndRouteImmutability` (**PASS**).
5. **BE-F05 (P2 — Numeric Bounds & Route Concurrency)**:
   - *Fix*: Enforced `scale <= 2` on speeds/distances and safe upper bounds (`confirmedTravelMinutes <= 525_600`, checked `ceilMinutes` & `Math.addExact`); added per-scope `pg_advisory_xact_lock` in `createRouteLeg()`; hardened `findBestRoute()` with deterministic priority + fail-closed `LIMIT 2` tie check.
   - *Test*: `PostgresSc01FR1HardeningTest.r1_04_and_r1_05_provenanceNumericBoundsConcurrencyAndRouteImmutability` (**PASS**).

---

## 3. Decision Log (`D01–D06`)

Documented in `DECISION_REGISTER.md` (all 6 implemented using Section 0.1 technical defaults; no formal PO sign-off assumed; zero hard gates weakened).

---

## 4. Acceptance Matrix (`30/30 PASS`)

Full 30-row traceability in `ACCEPTANCE_MATRIX.csv` (**R1-AC01..R1-AC30: 30/30 PASS**, `0` FAIL, `0` BLOCKED, `0` NOT RUN).

---

## 5. PG17.12 Verification, Upgrades, Restore & Negative Guards

| Check | Result | Evidence |
|---|---|---|
| Fresh `B40 + V41..V43` Full Regression | **123/123 PASS** (`0` failures, `0` errors) | `FRESH_PG17_TEST.log` |
| Executable JAR Build (`mvn -B package -DskipTests`) | **BUILD SUCCESS** | `JAR_BUILD.log` |
| Populated Upgrade `V42 (61a065a7) -> V43` | **21/21 PASS** (zero ID/timestamp/booking changes) | `UPGRADE_TEST.log` |
| Full Versioned Upgrade `V37 (a6f32909) -> V1..V43` | **12/12 PASS** (incl. Flyway V43 & OpenAPI 313/313) | `REGRESSION_TEST.log` |
| Structural Catalog Parity (`B40+V41..V43` vs `V1..V43`) | **100% IDENTICAL** (`3,050` objects, SHA `DBB3FCB6...`) | `SCHEMA_DELTA.md` |
| Populated Restore Drill (Both Lineages) | **100% EXACT** (`8,151` rows & `895` rows) | `RESTORE_COMPARISON.md` |
| Negative DB Guards (`casms_be01a_runtime`) | **7/7 PASS** | `NEGATIVE_GUARDS.csv` |
| Immutable Checksums (`B40`/`V41`/`V42`/`V43`) | `-79344254` / `220170717` / `1569692058` / `1025518274` | `MIGRATION_CHECKSUMS.csv` |

---

## 6. FE & DATA-01 Handoff

- **FE Contract Delta**: `API_CONTRACT_DELTA.md` (includes actual JSON response example for `POST /api/itinerary/legs/preview` with unselected `arrivalAt`).
- **DATA-01 Compatibility Gate**: `DATA01_SCHEMA_DELTA.md` + `DATA01_COMPATIBILITY_MATRIX.csv` (`READY_FOR_DATA01_REVALIDATION`).

---

## 7. Next Steps (Stopped Per Boundaries)

1. Owner reviews local branch `fix/sc01f-r1-planning-hardening` and authorizes commit/push/PR/merge into `ShiroSs00/CASMS_Backend`.
2. Hand off `DATA01_SCHEMA_DELTA.md` & `DATA01_COMPATIBILITY_MATRIX.csv` to update F1–F3 manifests/seeds on V43 before generating F4.
3. Hand off `API_CONTRACT_DELTA.md` to FE team for WebAdmin alignment (not implemented in this BE-only batch).
