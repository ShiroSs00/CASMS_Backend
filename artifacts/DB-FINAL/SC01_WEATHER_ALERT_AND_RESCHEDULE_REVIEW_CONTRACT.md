# SC-BE08: OPS Weather Alert Inbox & Rescheduling Decision Support Contract

- **Scheduled Monitoring**: `@Scheduled` job (default 3h cadence `10800000ms`, disabled by default `casms.weather.monitor.enabled=false`), single-job concurrency guard, bounded to upcoming non-cancelled/non-completed cruises intersecting `[now - 6h, now + 7d]`, with schedule revision verification before persistence.
- **Durable OPS In-App Inbox (`weather_alert`)**:
  - Strictly `OPERATIONS_MANAGER` only (`403` for PASSENGER, CM, SUPPLIER, etc.).
  - Stable dedup `(cruise_id, dedup_key)`: re-polling the exact same forecast updates `fetched_at` without creating duplicate unread alerts.
  - Material priority escalation or schedule revision change on an `ACKNOWLEDGED` alert reopens it to `REVIEW_REQUIRED` (`material_update_count++`).
  - Screening thresholds classify planning review priority (`INFO`/`LOW`/`MEDIUM`/`HIGH`/`CRITICAL`) only — NEVER declares `SAFE`/`UNSAFE` or replaces maritime authority.
  - Optional OPS email honestly records `NOT_CONFIGURED` until SMTP recipients are provisioned (`OPS_EMAIL_CONFIGURATION_PENDING`).
- **Controlled Rescheduling Preview (`POST /api/cruises/{id}/weather-reschedule-preview`)**:
  - Read-only; NEVER auto-cancels, auto-reschedules, or mutates cruises/bookings/entitlements/financial snapshots.
  - `DRAFT` -> `DRAFT_RESCHEDULE_PREVIEW_READY` with maintenance/team/rate conflicts, `OUTSIDE_HORIZON` caveat, and stale weather review count; commit uses canonical `PUT /api/cruises/{id}/itinerary`.
  - `APPROVED` / `IN_PROGRESS` / open-for-sale / active bookings -> `POST_APPROVAL_RESCHEDULE_DECISION_REQUIRED` (`decisionCode = RESCHEDULE_REVIEW_REQUIRED`, `mutationAllowed = false`) with impacted booking/passenger/entitlement counts.
