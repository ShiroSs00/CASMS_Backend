# CASMS P04 — Baseline Verification

- **Repository**: `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Base `main` SHA**: `27f9c046c8d85ba5ecb577c3c194e67874af74e4` (CLEAN-06 PR #106)
- **Working Branch**: `feature/p04-webbooking-independent`
- **Java / Spring Boot / PostgreSQL**: Java 21, Spring Boot 3.3.4, PostgreSQL 17.12
- **Prior Migration Lineage**: `V1–V31` (`V31` checksum `1254601291`, zero modifications to `V1–V31`)
- **Prior Base Tables (`casms_core`)**: `87`
- **Prior Runtime HTTP Operations**: `263`
- **Prior Regression Baseline**: `100/100` Fresh & `100/100` Upgrade
- **Canonical HumanRoles**: `9` (`ADMIN`, `CRUISE_MANAGER`, `OPERATIONS_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `SHIP_MANAGER`, `STAFF_MANAGER`, `FINANCE_OFFICER`, `SUPPLIER`, `PASSENGER`)
- **Preserved Scope Freeze**:
  - `CF-10`, `CF-11`, `CF-12`, `CF-13`: `UNDECIDED` (all existing Mobile, POS, offline inbox/sync, service usage, activity attendance, passenger check-in, entitlement, and QR consumers preserved 100% untouched).
  - `C06-F12`: `DECISION_REQUIRED` (no automated refund, outbound payout, paid-booking cancellation, or paid reschedule).
  - `sync-codecommit.yml`: manual `workflow_dispatch` only.
