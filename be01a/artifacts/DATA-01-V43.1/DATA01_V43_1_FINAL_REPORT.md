# CASMS DATA-01 V43.1 — Final Release Report (A + B Blocker Closure)

## 1. Release Gate Verdict: **GO FOR MERGE**

All RELEASE-01 through RELEASE-04 verification checks, Option B negative fixture checks (unpatched V43 backup), Option A+B live verification (240/240 readiness, public eligibility matrix, 46/46 G2 HTTP smoke across all 9 HumanRoles + anonymous), 123/123 PG17 BE integration regression suite, clean reproducible PG17 import, and real `pg_dump -Fc` -> `pg_restore` drill for `CASMS_DATA01_V43_1_DEMO.dump` **PASSED**.

---

## 2. Baseline & Scope Lock (RELEASE-01)
- **Repository:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Verified `origin/main` SHA:** `8d37b2505e82df3f14c67a15a7ffcaf0454ca474` (unchanged)
- **Hotfix Branch:** `fix/data01-v43-1-ship-inspection-readiness`
- **Migrations (unchanged, zero V44 added):**
  - `B40__sc01_clean_core_baseline.sql` (`-79344254`)
  - `V41__sc01f_eta_and_actual_itinerary.sql` (`220170717`)
  - `V42__sc01f_hardening_actual_uniqueness_and_buffer_rules.sql` (`1569692058`)
  - `V43__sc01f_r1_approved_snapshot_and_integrity.sql` (`1025518274`)
- **Changed Backend Files (3 files, `+42/-14`):**
  1. `be01a/src/main/java/com/casms/coreiam/CruisePlanningService.java`
  2. `be01a/src/main/java/com/casms/coreiam/TripOperationsService.java`
  3. `be01a/src/main/java/com/casms/coreiam/BookingPaymentService.java`
- **API / Scope Invariants:** `102` base tables, `313` HTTP operations unchanged, zero DTO changes, zero FE/Mobile/CI/CodeCommit/migration/online-DB changes, zero credentials in repo.

---

## 3. Business Lifecycle Verification (RELEASE-02)
Verified all **8 `APPROVED` cruises with `PENDING` `ship_inspection`** (`F2-CR-0221..0225` OPEN, `F2-CR-0233..0235` NOT_OPEN; see `RELEASE02_APPROVED_PENDING_LIFECYCLE.csv`):

| Lifecycle Stage | Backend Rule (Inspection Requirement) | Verified Live Result |
|---|---|---|
| Planning approval | Requires inspection scaffold present (`SHIP_INSPECTION_MISSING` blocks); `PENDING` allowed | `8/8` `planningReady=true`, `approvalReady=true` |
| Public display | Requires `APPROVED` + `approvalReady` (missing scaffold fails closed); `PENDING` allowed | `8/8` `GET /api/public/cruises/{id}` -> `200 OK` |
| Opening sales | Requires `sale_control=OPEN` + sale window + scaffold present; `PENDING` allowed | `5/5` OPEN `sellable=true`; `3/3` NOT_OPEN `sellable=false` |
| Booking quote | Requires `isCruiseSellable()` (includes scaffold existence check); `PENDING` allowed | `5/5` OPEN -> `200 OK`; `3/3` NOT_OPEN -> `409 Conflict` |
| Booking creation | Requires `isCruiseSellable()` + payment infrastructure; `PENDING` allowed | `POST /api/bookings` on `F2-CR-0221` -> `201 Created` (`PENDING_PAYMENT`, `5,289,000 VND`) |
| Payment | Matches active booking `paymentReference`; does not require `READY` inspection | Verified by `BookingPaymentService` rules & `123/123` PG17 integration suite |
| Voyage departure | **Requires `ship_inspection.status = 'READY'`** (`T3_INSPECTION_NOT_READY` or `SHIP_INSPECTION_MISSING`) | `8/8` `departure-readiness` `ready=false` (`T3_INSPECTION_NOT_READY`); `POST /start` -> `422` blocked; `0` fabricated inspection items |

---

## 4. Data Reconciliation Ledger (RELEASE-03)

| Stage / Event | Table(s) Changed | Row Delta | Cumulative Total |
|---|---|---:|---:|
| Original DATA-01 V43 static import (`F1 -> F4`) | 98/102 tables populated (`booking_audit_log = 6,079`) | `+170,391` | `170,391` |
| V43.1 inspection delta (`CASMS_DATA01_V43_1_INSPECTION_DELTA.sql`, pristine) | `ship_inspection` (`220 -> 240`), `ship_inspection_item` (`1,760 -> 1,920`) | `+180` (`+20`, `+160`) | `170,571` |
| Runtime hold-expiry scheduler on BE boot past anchor (`2026-12-18 00:00+07`) | `booking_audit_log` (`6,079 -> 6,085`, `event_type = BOOKING_EXPIRED`) | `+6` | `170,577` |
| Repeat `POST /api/internal/bookings/expire-holds` | None (`expiredCount = 0`) | `+0` | `170,577` |

**Exact 6 Expired Holds Reconciled (all scheduled `2026-12-17 17:06..17:11 UTC` = `2026-12-18 00:06..00:11 UTC+07`):**
1. `BK-AB8FA6812E18` (`PENDING_PAYMENT -> EXPIRED`, `UNPAID`, `booking_room`: `HELD -> RELEASED`, `+1 BOOKING_EXPIRED` audit row)
2. `BK-FA73C836E28A` (`PENDING_PAYMENT -> EXPIRED`, `EXCEPTION`, `booking_room`: `HELD -> RELEASED`, `+1 BOOKING_EXPIRED` audit row)
3. `BK-B466A698BCC7` (`PENDING_PAYMENT -> EXPIRED`, `UNPAID`, `booking_room`: `HELD -> RELEASED`, `+1 BOOKING_EXPIRED` audit row)
4. `BK-E7362EA034D3` (`PENDING_PAYMENT -> EXPIRED`, `EXCEPTION`, `booking_room`: `HELD -> RELEASED`, `+1 BOOKING_EXPIRED` audit row)
5. `BK-72F784045C92` (`PENDING_PAYMENT -> EXPIRED`, `UNPAID`, `booking_room`: `HELD -> RELEASED`, `+1 BOOKING_EXPIRED` audit row)
6. `BK-694AAB39D2FE` (`PENDING_PAYMENT -> EXPIRED`, `EXCEPTION`, `booking_room`: `HELD -> RELEASED`, `+1 BOOKING_EXPIRED` audit row)

---

## 5. Reproducible Clean Import & Verification Summary (RELEASE-04)
- **Clean Fresh PG17.12 Import:** Real Flyway `B40 + V41..V43` (`102` tables) -> `IMPORT_DATA01_V43.psql` (`170,391`) -> pristine `CASMS_DATA01_V43_1_INSPECTION_DELTA.sql` (`170,571`, `102/102` exact vs `V43_1_EXPECTED_TABLE_COUNTS.csv`).
- **Financial & Snapshot Invariants:** Gross `26,685,493,000`, Room `21,949,543,000`, Package `4,735,950,000`, Commission `989,116,000`, Commercial Payable `3,746,834,000`, `696` approved V43 leg snapshots populated, `220 READY` + `20 PENDING` inspections, all DB guards (`route_imm`, `leg_frozen`, `repeat_patch_blocked`, `runtime_ddl_blocked`) **PASS**.
- **Option B Unpatched Negative Fixture (`NEGATIVE_FIXTURE_B_UNPATCHED.csv`):** `GET /api/cruises` `200` (`240` rows, `20` `SHIP_INSPECTION_MISSING`), `GET /api/public/cruises` `200` (skips corrupt, zero leak), `GET /inspection` `409` vs nonexistent `404`, `departure-readiness` `SHIP_INSPECTION_MISSING`, `0` auto-create on GET.
- **Patched A+B Live Runtime:** `240/240` readiness `HTTP 200` (`0` `SHIP_INSPECTION_MISSING`), `9` public `APPROVED` (`6` `OPEN` sellable + `3` `NOT_OPEN`), `46/46` G2 HTTP smoke PASS across all 9 HumanRoles + anonymous.
- **Full BE Regression Suite:** `mvn test` on fresh PG17.12 -> **`Tests run: 123, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`)**.
- **Backup & Restore Drill (outside repo):** `CASMS_DATA01_V43_1_DEMO.dump` (`15,284,349` bytes, SHA-256 `0af89ec9ff715991308f2c0fce4ff6060ba23d350dcfb166a845db952c6743cc`; original `CASMS_DATA01_V43_DEMO.dump` preserved untouched) restored cleanly (`exit=0`, `102/102` parity, BE JAR boot + `GET /api/public/cruises` `200` with `9` cruises).
