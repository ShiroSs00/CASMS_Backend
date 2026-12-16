# CLEAN-07 Late Sync & Offline Review Resolution Contract

- **Endpoints:**
  - `GET /api/cruises/{cruiseId}/offline-reviews` (`OPERATIONS_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `STAFF_MANAGER`, `FINANCE_OFFICER` read-only)
  - `GET /api/cruises/{cruiseId}/offline-reviews/{reviewId}`
  - `POST /api/cruises/{cruiseId}/offline-reviews/{reviewId}/resolve` (`OPERATIONS_MANAGER`, `ACTIVITY_SERVICE_MANAGER` for service/activity, `STAFF_MANAGER` for check-in/attendance)
- **Actions:**
  - `REJECT_CLOSE`: Marks `resolution_status = 'REJECTED_CLOSED'` with mandatory audit `note`, `resolved_by`, `resolved_at`.
  - `APPROVE_REPROCESS`: Re-materializes event from sanitized `normalized_payload` into canonical domain table (`service_usage_event` / `activity_attendance` / `check_in_record`), marks `APPROVED_REPROCESSED`, and records `domain_entity_id`.
- **Safety Guards:**
  - Legacy V34 rows (`is_legacy_v34 = true`, no `normalized_payload`) CANNOT be `APPROVE_REPROCESS`ed (`409 Conflict`).
  - Resolution is BLOCKED (`409 Conflict`) if any `supplier_settlement` for the cruise is already `FINALIZED` or `PAID`.
  - Review responses NEVER contain raw QR tokens.
