# CASMS P04.2 — Trip History Contract (`GET /api/passenger/me/trips`)

- **Auth:** `PASSENGER` only.
- **Query Parameters (all optional, backward compatible with P04.1):**
  - `phase`: `UPCOMING` (`APPROVED`), `IN_PROGRESS` (`IN_PROGRESS`), `COMPLETED` (`COMPLETED`), or `ALL` (default).
  - `from` / `to`: ISO-8601 `Instant` filter on `cruise.departure_at`.
  - `q`: Case-insensitive substring filter on `cruise.title`, `cruise.code`, or `booking.booking_code`.
  - `page` (default `0`, >= 0) & `size` (default `20`, 1..100).
- **Historical Isolation:** Completed cruises remain readable using their frozen cabin, package, entitlement, and `model_version_id` snapshots; later catalog edits never rewrite historical trip history.
