# CASMS CLEAN-05 — Assignment, Review & Approval Contract (CLEAN05-08)
- Preserves RBAC-R2 role ownership: assigned `CRUISE_MANAGER` owns planning & ASM assignment; `OPERATIONS_MANAGER` reviews, returns with reason, approves (`Maker != Checker`), controls sale state, and assigns `STAFF_MANAGER`.
- Reassignment immediately revokes old actor's mutation rights (verified inside `FOR UPDATE` transaction).
- Append-only `cruise_review_event` preserved; readiness evaluated on both `submit` and `approve`; `publicDisplayEligible`, `sellable`, `transactionReady`, and `departureReady` remain strictly decoupled.
- `POST /api/cruises/{id}/cancel`: assigned `CRUISE_MANAGER` may cancel own `DRAFT`; `OPERATIONS_MANAGER` may cancel non-terminal cruises; active `PENDING_PAYMENT`/`CONFIRMED` bookings block cancellation (`409`).
