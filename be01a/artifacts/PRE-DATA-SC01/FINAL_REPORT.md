# CASMS — PRE-DATA GATE V41 CONTINUATION (SC01-F · V42) FINAL REPORT

## 1. Executive Summary & GO / NO-GO Recommendation

- **Backend Pre-Data Gate (V42 + DB-FINAL.2 + SC01-F)**: **GO**
- **WebAdmin Clean Core Targeted Integration (`CASMS_WebAdmin`)**: **GO**
- **Passenger Mobile Client Real View (`CASMS_MobileApp`)**: **CLIENT_INTEGRATION_PENDING** (Backend online passenger 3-layer timeline contract `GET /api/passenger/me/trips/{bookingId}` is **PASS**; `CASMS_MobileApp` has not yet been migrated to Clean Core `/api/passenger/me/trips`).
- **Next Gate**: Ready for PR review/merge and `DATA-01` kickoff upon owner approval. **STOPPED BEFORE `DATA-01`**.

## 2. Frozen Baseline & Verified Final Counts

| Metric | V41 Frozen Checkpoint | V42 Final (SC01-F) | Status |
|---|---:|---:|---|
| Flyway Migrations | `V1–V41` + `B40` | `V1–V42` + `B40` (`V1–V41` & `B40` byte-identical) | **PASS** |
| `casms_core` Base Tables | 99 | **102** (+3: `voyage_timing_incident`, `operational_stop_estimate`, `operational_activity_impact_warning`) | **PASS** |
| Runtime HTTP Operations (OpenAPI & Sequence Parity) | 306 | **313** (+7 SC01-F operations) | **PASS** |
| Fresh `B40 + V41 + V42` Regression (PG 17.12) | 117/117 | **119/119 PASS** (`0` failures, `0` errors) | **PASS** |
| Upgrade `V37 (a6f32909) -> V1..V42` (PG 17.12) | 15/15 | **17/17 PASS** | **PASS** |
| Upgrade `V40 (ddc5ab4c) -> B40 + V41 + V42` (PG 17.12) | 15/15 | **17/17 PASS** | **PASS** |
| Structural Catalog Parity (`B40+V41+V42` vs `V1..V42`) | Verified | **100% IDENTICAL** (`3,043` catalog objects, SHA-256 `C9D27305BD51...`) | **PASS** |
| Populated Restore Drill (`B40+V41+V42` & `V1..V42`) | — | **100% EXACT** (`8,065` rows & `1,247` rows, 0 row diff) | **PASS** |
| Negative DB Guards (`casms_be01a_runtime`) | — | **8/8 PASS** | **PASS** |
| WebAdmin Clean Core Unit Tests / Typecheck / ESLint / Build | — | **35/35 PASS**, `tsc -b` PASS, `eslint --max-warnings 0` PASS, `build:clean-core` PASS | **PASS** |

## 3. Required Acceptance Flags

| Acceptance Flag | Result | Evidence |
|---|---|---|
| `V41_CHECKPOINT_PRESERVED_PASS` | **PASS** | `B40` (`-79344254`), `V41` (`220170717`), `V1..V40` checksums 100% unchanged; V41 logs preserved. |
| `V42_MIGRATION_AND_LINEAGE_PASS` | **PASS** | `V42` (`1569692058`) applied cleanly on Fresh `B40+V41+V42`, `V37->V42`, and `V40->V42`; Hibernate `ddl-auto: validate` PASS. |
| `OPS_PLANNING_SPEED_GOVERNANCE_PASS` | **PASS** | `PATCH /api/ships/{id}/planning-speed` allows `OPERATIONS_MANAGER` only, enforces `cruisingSpeedKnots <= maxSpeedKnots`, denies `STAFF_MANAGER` (`403`), enforced at SQL layer in `guard_ship()`. |
| `CM_DRAFT_LEG_PREVIEW_ETA_PASS` | **PASS** | `POST /api/itinerary/legs/preview` works pre-save, separates `MANDATORY` vs `OPTIONAL` buffers with zero double-counting, enforces `LEG_MAX_SPEED_EXCEEDED`, emits non-blocking `ARRIVAL_EARLIER_THAN_RECOMMENDED` & `SHIP_CRUISING_SPEED_UNCONFIGURED`. |
| `STAFF_PORT_OPS_3LAYER_PASS` | **PASS** | `GET /operational-timeline`, `POST/PATCH /timing-incidents` (incl. `delayKnown=false`), `POST /operational-estimates/preview`, `POST /operational-estimates`, hardened append-only `POST /stops/{stopId}/actual-events` (idempotency, v1->v2 supersession, future-time `422`). |
| `STRICT_ACTIVITY_IMMUTABILITY_PASS` | **PASS** | Zero mutations to `offering_window`, `cruise_port`, `cruise_offering`, `passenger_entitlement`; forged `shiftActivities` rejected (`400`); deduplicated `operational_activity_impact_warning` exposed to assigned `STAFF_MANAGER` and `ACTIVITY_SERVICE_MANAGER`. |
| `ONLINE_PASSENGER_TIMELINE_BE_PASS` | **PASS** | `GET /api/passenger/me/trips/{bookingId}` exposes 3-layer planned/estimated/actual timing & `publicSafeMessage`, strips `internalNote` & actor IDs, isolates other passengers (`403`/`404`). |
| `PASSENGER_CLIENT_REAL_VIEW_PASS` | **CLIENT_INTEGRATION_PENDING** | `CASMS_MobileApp` does not yet consume Clean Core `/api/passenger/me/trips`; documented in `PASSENGER_TRIP_TIMELINE_HANDOFF.md`. |
| `WEBADMIN_LIVE_E2E_UI_PASS` | **PASS** | Verified live on `http://127.0.0.1:5174` against BE JAR `127.0.0.1:8080`: `/ops/fleet` (`12 kn`/`15 kn` + OPS planning-speed button) and `/staff` (3-layer Approved/Estimated/Actual timeline, `PORT_RESTRICTION` incident, fixed-time activity warning banner) with zero 4xx/5xx/console errors. |
| `DB_FINAL_2_RESTORE_AND_GUARDS_PASS` | **PASS** | 100% catalog equivalence (`3,043` objects), 100% populated restore row-count match on both lineages, 8/8 negative DB guards PASS. |
| `NO_PRODUCTION_OR_DATA01_MUTATION_PASS` | **PASS** | Zero production DB access, zero AWS CodeCommit sync triggers, stopped cleanly before `DATA-01`. |

## 4. Artifact Index (`be01a/artifacts/PRE-DATA-SC01/`)

- `V41_BASELINE_EVIDENCE.md`
- `DELTA_SCOPE_AND_CONFLICT_MATRIX.md`
- `ETA_REFERENCE_AND_BUFFER_CONTRACT.md`
- `OPERATIONAL_TIMELINE_AND_INCIDENT_CONTRACT.md`
- `ROLE_PERMISSION_MATRIX.csv`
- `PASSENGER_TRIP_TIMELINE_HANDOFF.md`
- `DB_FINAL_SCHEMA_MATRIX.csv`
- `MIGRATION_CHECKSUMS.csv`
- `RESTORE_COMPARISON.md`
- `DB_NEGATIVE_GUARDS.csv`
- `E2E_FLOW_MATRIX.csv`
- `DECISION_REGISTER.md`
- `BE_FRESH_B40_V41_TESTS.log` / `BE_UPGRADE_V37_TO_V41_TESTS.log` / `BE_UPGRADE_V40_TO_V41_TESTS.log` (preserved V41 logs)
- `BE_FRESH_B40_V42_TESTS.log` / `BE_UPGRADE_V37_TO_V42_TESTS.log` / `BE_UPGRADE_V40_TO_V42_TESTS.log` (final V42 logs)
- `E2E_LIVE_REPLAY.log` / `FE_CHECKS.log`
- `FINAL_REPORT.md`
