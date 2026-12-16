# BE-FINAL-01 Main Business Flow Audit (Tracks A–H)

## Track A — IAM & Security
- **9 Canonical HumanRoles** verified in `HumanRole.java` & `V19`/`V22`: `ADMIN`, `CRUISE_MANAGER`, `OPERATIONS_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `SHIP_MANAGER`, `STAFF_MANAGER`, `FINANCE_OFFICER`, `SUPPLIER`, `PASSENGER`. Zero legacy HR/BOOKING_AGENT/ONBOARD_STAFF roles.
- **Account Lifecycle:** Invite/activation, deactivation with active-session revocation, password change/recovery, single-role enforcement, and assignment transfer verified in `AccountService.java` + `PostgresClean01IamRbacTest`.
- **Passenger Identity (P04.1/P04.2):** Normalized phone identity (`one account per phone`), automatic post-payment provisioning, existing account reuse without password reset, managed companions/children under booker, and `FAIL_CLOSED` SMTP notification transport verified.
- **Security Findings:** Wildcard CORS (`BEF01-P2-05`), reverse-proxy rate-limiting dependency (`BEF01-P2-06`), single-key Ed25519 rotation gap (`BEF01-P1-02`).

## Track B — Supplier, Service & Activity
- Canonical 2 `SupplierKind` (`SERVICE_ACTIVITY`, `CREW`), 5 capabilities, 2 fixed rental teams (`SHIP_CREW`, `HOUSEKEEPING_CREW`), zero individual supplier employee roster or payroll.
- Contract/rate/menu/product ownership, approval immutability, dependency guards (`V23`/`V24`), and supplier dashboard isolation verified in `PostgresClean02SupplierCatalogTest`.

## Track C — Ship, Model, Area & POS
- `ADMIN` technical ship-model/3D bundle import; `SHIP_MANAGER` self-provision & ship-scoped cabin/area/POS/maintenance management (`RBAC-R2`, `CLEAN-03`).
- Hard ship capacity, cabin inventory protection, overlapping cruise conflict guard, passenger-safe 3D asset governance, and POS placement/credential/scope isolation verified in `PostgresFleetTest` & `PostgresClean03FleetDynamicCapacityTest`.
- Residual finding: `FleetDevices.java` uses DB `now()` rather than `BookingClock` for `pos_placement` timestamps (`BEF01-P2-02`).

## Track D — Cruise Planning & Approval
- Complete 15-stage planning studio (`P03`/`P03.1`/`CLEAN-04`/`CLEAN-05`): itinerary legs, port sequences, shore activity feasibility, dynamic capacity, automatic server-derived economics (`CruiseEconomicsEngine`), mandatory `If-Match` revision guards, approval freezing, and sale open/close verified.

## Track E — Public Booking & Payment
- Public catalog -> detail -> quote -> cabin lock -> booking -> SePay webhook (fail-closed outside test profile) -> confirmed snapshots -> exact-once entitlements & passenger provisioning verified in `PostgresBookingPaymentTest` & `PostgresP04WebBookingTest`.
- `C06-F12_DECISION_REQUIRED` preserved honestly (no outbound refund disbursement invented).

## Track F — Passenger Mobile Contract
- Complete read-only passenger workspace (`GET /api/passenger/me/*`): profile, upcoming/current/completed trips, personal itinerary, entitlements, managed companions, personal QR, ship map, passenger-safe 3D asset, usage/attendance history, and accurate `syncCompleteness`. Zero companion QR or supplier cost leakage.

## Track G — Trip Operations & Offline Integration
- End-to-end 19-stage operational & offline sync lifecycle verified in `PostgresTripOperationsTest`, `PostgresClean07OfflineOperationsTest`, and `PostgresClean071OfflineIntegrityHardeningTest`.
- Mandatory residual review uncovered 4 minor/moderate residual items (`BEF01-P1-02` key rotation, `BEF01-P2-01` V35 upgrade default, `BEF01-P2-02` FleetDevices clock, `BEF01-P2-03` snapshot menu live fallback, `BEF01-P2-04` confirmZeroSources on CLOSED cruise). None corrupt data or break primary business flows on greenfield deployment, and all have 1-to-15-line surgical fixes documented in `BE_FINAL_01_REMEDIATION_PLAN.md`.

## Track H — Finance & Reporting
- Verified strict separation of Booking Value, Verified Cash Receipts, Supplier Obligations (Commercial vs Crew), Verified Operational Costs, Estimated Profit, and Realized Profit (`NULL` when incomplete).
- Consistent `cruise FOR UPDATE` locking across settlement generation, finalization, and offline sync closure/reopen; post-finalization immutability verified in `PostgresClean06FinanceSettlementTest` & `PostgresClean071OfflineIntegrityHardeningTest`.
