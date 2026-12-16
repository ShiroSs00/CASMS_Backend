# CASMS P04.2 — Service Usage & Activity Attendance History Contract

- **Service Usage (`service_usage_event`):**
  - Strictly filters `u.booking_passenger_id = :myPaxId AND u.reversed = false`.
  - Reversed usage events are NEVER counted in `validUsageCount` or shown as valid consumption.
  - Exposes ONLY `usageEventId`, `cruiseOfferingId`, `offeringName`, `occurredAt`, `receivedAt`, `syncStatus`, `locationSummary`.
- **Activity Attendance (`activity_attendance`):**
  - Filters `a.booking_passenger_id = :myPaxId`.
  - Exposes `attendanceId`, `cruiseOfferingId`, `offeringName`, `offeringWindowId`, `locationContext`, `attendanceStatus`, `occurredAt`.
- **Honest Sync Completeness (`syncCompleteness`):**
  - Explicitly distinguishes `COMPLETE` (completed cruise with all synced events) vs `LIVE_SYNCING` (`IN_PROGRESS` cruise where offline POS devices may still have pending unsynced events) vs `NOT_STARTED` (`APPROVED` cruise).
