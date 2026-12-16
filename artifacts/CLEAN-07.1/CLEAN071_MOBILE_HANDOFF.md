# CLEAN-07.1 Passenger Mobile App Handoff

- **No Write Scope Changes:** Passengers remain strictly read-only on operational sync, usage, and attendance.
- **Updated `syncCompleteness` Values (`GET /api/passenger/me/trips/{bookingId}`):**
  - `NOT_STARTED`
  - `IN_PROGRESS_SYNC_INCOMPLETE`
  - `COMPLETED_AWAITING_POS_SYNC`
  - `UNDER_RECONCILIATION`
  - `SYNCHRONIZED_AND_CLOSED`
  - `COMPLETED_SYNC_STATUS_UNKNOWN` (new honest status if a completed cruise has no `cruise_sync_state`)
  - `COMPLETED_VOYAGE` / `COMPLETED_NO_RECORDED_EVENTS` (legacy `LEGACY_PRE_V36` completed cruises)
