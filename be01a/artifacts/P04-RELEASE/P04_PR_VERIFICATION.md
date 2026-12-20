# P04 PR #123 Verification & Residual Test Review (R01.1 – R01.3)

## R01.1 — PR Scope & Integrity Check
- **PR:** `ShiroSs00/CASMS_Backend#123` (`fix/p04-be-webbooking-hardening` -> `main`)
- **Base `origin/main` at verification:** `32eaa1f5f93b6f98ad351d28d5c5e26c29150d29` (no newer commits on `main`, `MERGEABLE`, zero conflicts).
- **Changed file count:** Exact **10 files** (7 main Java, 2 test Java, 1 contract doc `be01a/docs/P04_BE_WEBBOOKING_HANDOFF.md`).
- **Schema / Routes / Infra diff:** Zero Flyway changes, zero schema changes, zero deployment/workflow changes, zero HTTP route changes (313 HTTP operations preserved).

## R01.2 — Residual Test Review (`webhookLockAcrossDeadlineCancelVsExpiryAndQrAccessMatrix`)
Audit of `be01a/src/test/java/com/casms/coreiam/PostgresBookingPaymentTest.java` identified four residual hardening points at `757ff6fe`:
1. **Sleep-based synchronization:** Relied on `Thread.sleep(350)` instead of proving PostgreSQL row-lock contention before advancing the clock.
2. **Unsafe lock cleanup:** `releaseLock.countDown()` and `holderFuture` wait were not wrapped in `try / finally` with bounded timeouts.
3. **Missing post-expiry/post-cancel DB consistency checks:** Did not explicitly assert `booking_room.allocation_status = 'RELEASED'`, `passenger_entitlement = 0`, and `payment_instruction.status = 'EXPIRED'`.
4. **Unused test identity & SQL fixture distinction:** Unused `linkedPax` variable; SQL fixture `UPDATE casms_core.booking_passenger_account_link SET link_status = 'ACTIVE'` needed explicit distinction from the real OTP claim flow.

### Remediation Applied (`1d8748f8d175dbab1de3b65663ff0c8bb602100c`)
- Captured `holderPid = SELECT pg_backend_pid()` inside the lock-holder transaction and polled `SELECT count(*) FROM pg_stat_activity WHERE pid <> ? AND ? = ANY(pg_blocking_pids(pid))` as the runtime role (`jdbc`) with a 10s bound before advancing `clock.setFixed(lockDeadline)`.
- Wrapped lock release and `holderFuture.get(15, SECONDS)` / `webhookFuture.get(15, SECONDS)` in `try / finally`.
- Added explicit SQL consistency assertions for `booking_room` (`RELEASED`), `passenger_entitlement` (`0`), and `payment_instruction` (`EXPIRED`) after both lock-expiry and pre-deadline cancellation.
- Removed unused `linkedPax` and documented that the `ACTIVE` link update is a regression fixture distinct from real SMS/OTP claim E2E.
- **PR CI Verification:** Run `50610121635` — **SUCCESS** (`11m53s`, 129/129 Fresh + Full Upgrade Matrix).

## R01.3 — Merge & Post-Merge Main CI
- Merged PR #123 into `main` -> official commit `cfc19c40838368605ee4794d008feb4078ab9638`.
- **Post-Merge Main CI:** Run `50611354319` (`BE01A Clean Core CI`) — **SUCCESS** (`12m26s`, 129/129 tests + Upgrade `V40/V37/V36/V35/V34` + single-backend + deployment checks).
- **Gate:** `P04_R01_MAIN_CI_PASS = PASS`.
