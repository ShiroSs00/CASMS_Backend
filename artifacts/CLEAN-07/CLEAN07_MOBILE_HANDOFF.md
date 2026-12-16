# CLEAN-07 Passenger Mobile App Handoff

- **No New Write Permissions:** Passengers remain strictly read-only on operational sync, usage, and attendance.
- **Updated Trip Detail (`GET /api/passenger/me/trips/{bookingId}` -> `usageHistory`):**
  - `lastSyncedAt`: Now reflects the latest timestamp across both `service_usage_event.received_at` and `activity_attendance.received_at`.
  - `syncCompleteness`: Now accurately reflects `cruise_sync_state`:
    - `NOT_STARTED`
    - `IN_PROGRESS_SYNC_INCOMPLETE`
    - `COMPLETED_AWAITING_POS_SYNC`
    - `UNDER_RECONCILIATION`
    - `SYNCHRONIZED_AND_CLOSED`
    - `COMPLETED_VOYAGE` / `COMPLETED_NO_RECORDED_EVENTS` (legacy/online-only cruises)
- **UI Guidance:** Show an honest banner when `syncCompleteness` is `COMPLETED_AWAITING_POS_SYNC` or `UNDER_RECONCILIATION` so passengers know onboard usage is still synchronizing.
