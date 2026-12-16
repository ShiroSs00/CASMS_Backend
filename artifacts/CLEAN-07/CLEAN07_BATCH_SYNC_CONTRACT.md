# CLEAN-07 Batch Sync Contract

- **Endpoint:** `POST /api/offline/sync-batches`
- **Accepted Voyage States:** `IN_PROGRESS` and `COMPLETED` (within `uploadValidUntil` grace period).
- **Per-Event Isolation:** Each event runs inside its own JDBC `SAVEPOINT`. A failing/rejected/review event rolls back only its own savepoint; valid events in the same batch commit durably.
- **Per-Event Outcomes:**
  - `ACCEPTED`: Validated & materialized into `service_usage_event`, `activity_attendance`, or `check_in_record` (linked via `domain_entity_id` and `snapshot_id`).
  - `DUPLICATE_IGNORED`: Exact idempotent replay from same source.
  - `NEEDS_REVIEW`: Post-window occurrence, post-grace upload, or `QR_REVOKED_BEFORE_OCCURRENCE` — persisted in `offline_event_inbox` with sanitized `normalized_payload` and `resolution_status = 'OPEN'`.
  - `REJECTED`: Invalid RBAC, invalid quantity/product, unknown QR, `IDEMPOTENCY_PAYLOAD_CONFLICT`, or `CROSS_SOURCE_REPLAY_REJECTED`.
