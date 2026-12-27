# CASMS DATA-03 V47 HF01 — Import, Restore & Runtime Verification Report

- **Date (ICT):** 2026-12-27
- **Repository / Module:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Verified `main` SHA:** `a0853a2f11a6b82d37d25e0d972638b83435e05a`
- **Input Bundle:** `CASMS_DATA03_V47_NATIVE_SQL_HF01.zip` (`54,573,784` bytes)
- **Input Bundle SHA-256:** `c82a0a198d895f9918529769113d2ef47a4a7ab4422bc213edb5163e6fe2195c`
- **Overall Release Gate:** **`NO-GO / HOLD_PENDING_HF02`** (`DATA03_PG17_IMPORT_PASS = PASS`, `DATA03_RESTORE_PASS = PASS`, **`DATA03_RUNTIME_PASS = FAIL`**)

---

## 1. Gate Summary

| Gate | Status | Evidence |
| --- | --- | --- |
| Package Manifest (`SHA256SUMS.txt`) | **PASS** | `103/103` files verified; `BHAYA_SOUL` & `CAPELLA_CRUISE` GLB SHA-256 PASS |
| Real Flyway `B40 + V41..V47` (PG 17.12) | **PASS** | `8/8` exact checksums matching `FLYWAY_CONTRACT.csv`; `107` base tables |
| Verbatim `IMPORT_DATA03_V47.psql` | **PASS** | Exit code `0` (single transaction, 3m38s); `107` tables (`95` populated, `12` empty), `196,107` pristine rows, `234` voyages |
| Official DB & ACL Gate (`verify-clean-core-db.sh --require-version=47`) | **PASS** | `197/197` exact ACL/ownership parity, `0` superuser `SECURITY DEFINER`, `0` legacy `public.*` objects |
| Ed25519 Historical Review Signatures | **PASS** | `ED25519_HISTORICAL_REVIEW_SNAPSHOT_VERIFY=9/9` |
| GLB Binary Assets (DB & HTTP) | **PASS** | `BHAYA_SOUL` (`45,200,260` B, `aa2c006b...`) & `CAPELLA_CRUISE` (`8,359,532` B, `6a042ceb...`) byte-identical |
| UI Display-Name Audit | **PASS** | `0` forbidden `demo/mock/fake/synthetic/test` markers across ships, models, suppliers, offerings, packages, ports, destinations, cabin types, model areas, cruises, and non-passenger accounts |
| Pristine Dump & Restore Drill (`DATA03_RESTORE_PASS`) | **PASS** | `CASMS_DATA03_V47_HF01_FINAL.dump` (`60,397,496` B, SHA-256 `fd9f79c3c6401a4143852a94d6b424e0e890b7d9d67ad0a7e8df841caecf4102`) restored cleanly to `casms_be01a_data03_restore_drill`: `107` tables, `196,107` rows, `197/197` ACL, exact financial parity |
| Runtime Verification (`DATA03_RUNTIME_PASS`) | **FAIL** | `verify_runtime.py` failed at line 42: `GET /api/public/cruises` returns `[]` due to `LEG_TIME_INSUFFICIENT` blockers on all `234/234` cruises |

---

## 2. Financial & Data Parity (Pristine & Restored DB)

- **Completed Voyages (`204`):** `3,459` confirmed bookings
  - Gross revenue: **`39,822,357,000 VND`**
  - Room revenue: **`33,700,432,000 VND`**
  - Package revenue: **`6,121,925,000 VND`**
- **All Confirmed Bookings (`3,571` via Finance Dashboard HTTP 200):**
  - `paidPassengers`: `6,895`, `soldCabins`: `3,571`
  - `verifiedReceiptsVnd`: `41,384,206,000` (`unmatchedReceiptsVnd`: `0`)
  - `roomRevenueVnd`: `35,058,791,000`, `packageGrossVnd`: `6,325,415,000`, `companyCommissionVnd`: `1,235,598,500`, `companyRevenueVnd`: `36,294,389,500`
  - `commercialSupplierPayableVnd`: `5,089,816,500`, `crewSupplierPayableVnd`: `6,517,400,000`
- **Supplier Settlements:** **`913`** (`844` `PAID` + `69` `FINALIZED`, total `payable_amount_vnd = 9,772,904,500`).
- **Post-Boot Hold Expiry Delta:** On real wall-clock boot (`2026-12-27T03:35Z`), the 2 active holds expired (`booking_status = EXPIRED` increased to `58`), adding `+2` `booking_status_event` rows (`196,107 -> 196,109`).

---

## 3. Runtime Verification Details & Exact Blocker for HF02

### Passed Runtime Checks
- `casms-be01a-0.0.1-SNAPSHOT.jar` booted cleanly with `COREIAM_SEPAY_ENABLED=false`, `COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED`, `CASMS_WEATHER_MONITOR_ENABLED=false`.
- **`LOGIN_API_PASS`:** `54/54` logins across all `9` roles + `/api/auth/me` unauthenticated `401` + all role dashboards `200` + RBAC `403` isolation.
- **`PASSENGER_ROLE_IMMUTABLE`:** `PUT /api/admin/users/{id}/role` rejected with HTTP `409 Conflict` (`code: PASSENGER_ROLE_IMMUTABLE`).
- **3D Ship Model Binary Assets:** `GET /api/ship-models/{id}/versions/{vid}/asset` returned HTTP `200` with exact byte-for-byte GLB SHA-256 for both `BHAYA_SOUL` and `CAPELLA_CRUISE`.
- **Object Scoping:** `SHIP_MANAGER` (`sm-01`) scoped to `1` assigned ship via `GET /api/ships`.
- **Readiness Endpoint:** `234/234` cruises returned HTTP `200`, `0` `SHIP_INSPECTION_MISSING` blockers.

### Blocking Defect (`DATA03_RUNTIME_PASS = FAIL`)
- **Symptom:** `GET /api/public/cruises` returns `[]` (`AssertionError: No public voyages; check actual clock and readiness` in `verify_runtime.py` line 42).
- **Root Cause (`468` `LEG_TIME_INSUFFICIENT` blockers = `2` per cruise across all `234` cruises):**
  - Example (`OV-2701-0211`, cruise window `2027-01-08T05:00:00Z..2027-01-10T06:30:00Z`):
    - First `cruise_port` stop: `arrivalAt/departureAt = 2027-01-08T03:00:00Z..2027-01-08T05:00:00Z` (**2 hours before `cruise.departure_at`**).
    - Last `cruise_port` stop: `arrivalAt/departureAt = 2027-01-10T06:30:00Z..2027-01-10T07:15:00Z` (**45 minutes after `cruise.return_at`**).
  - `CruisePlanningService` requires every `cruise_port` stop's `[arrival_at, departure_at]` to fall strictly inside `[cruise.departure_at, cruise.return_at]`. Because all 234 cruises violate this on stops #1 and #last, `planningReady`, `approvalReady`, `publicDisplayEligible`, and `sellable` all evaluate to `false`.
- **Required Fix from Dataset Author (HF02):**
  - Clamp/align embarkation stop #1 `arrival_at >= cruise.departure_at` and disembarkation last stop `departure_at <= cruise.return_at` (or extend `cruise.departure_at`/`return_at` to encompass embarkation/disembarkation stop windows) across `F2_STOP.csv` / `F2_NATIVE.sql` (and any approved snapshot/window consistency checks), then re-deliver HF02 for full `DATA03_RUNTIME_PASS = PASS`.

---

## 4. Private Local Artifacts (Outside Git — Never Committed)

- **Pristine Dump (HF01 — DO NOT deploy online until HF02 passes runtime):** `C:\Users\DELL\Downloads\CASMS_DATA03_V47_HF01_FINAL.dump` (SHA-256: `fd9f79c3c6401a4143852a94d6b424e0e890b7d9d67ad0a7e8df841caecf4102`)
- **Private Local Accounts TXT (54 accounts, 9 roles):** `C:\Users\DELL\Downloads\CASMS_DATA03_V47_HF01_PRIVATE_ACCOUNTS.txt`
- **Online DB & Reset Baseline:** Untouched (`DATA-02` preserved; zero AWS/CodeCommit/reset actions taken).
