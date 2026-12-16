# CLEAN-07.1 Source Inventory & Bidirectional Manifest Reconciliation Contract (R01 & R02)

## 1. Expected Source Inventory Freezing (R01)
- On `POST /api/cruises/{id}/start`, `OfflineSyncService.freezeExpectedSourcesOnDeparture()` freezes every `ACTIVE` POS device on the cruise's ship that has an active `pos_placement` serving at least one `ONBOARD` offering of the cruise into `cruise_sync_source` with `origin_kind = 'PREPARATION_FROZEN'` and `source_status = 'EXPECTED'`.
- If a voyage legitimately has zero expected capture sources, `OPERATIONS_MANAGER` must explicitly call `POST /api/cruises/{id}/sync/confirm-zero-sources` with a mandatory `note`, transitioning `source_inventory_status` to `VERIFIED_ZERO_SOURCES` (logged to `cruise_sync_audit_event`).
- Missing `cruise_sync_state` rows are **never** interpreted as closed synchronization (`MISSING_SYNC_STATE` blocks both `closeCruiseSync` and Finance settlement).

## 2. Exact Bidirectional Manifest Reconciliation (R02)
- **Endpoint:** `POST /api/offline/sources/acknowledge`
- **Bounds & Validation:** `0 <= declaredEventCount <= 5000`, `declaredEventIds.size() == declaredEventCount`, zero `null` elements, zero duplicate IDs (`400 Bad Request`).
- **Server Event Set:** Exact union of `client_event_id` in `offline_event_inbox` and canonical `service_usage_event` (for `DEVICE`) / `activity_attendance` (for `HUMAN`) for `(cruiseId, source)`.
- **Bidirectional Equality:**
  - Any declared ID missing on server -> `409 Conflict` (`MANIFEST_MISSING_EVENTS`).
  - Any server ID omitted from manifest (including declaring `0` events after uploading events) -> `409 Conflict` (`MANIFEST_OMITTED_SERVER_EVENTS`).
  - Any unresolved `NEEDS_REVIEW` event for that source -> `409 Conflict` (`SOURCE_HAS_UNRESOLVED_REVIEWS`).
- **Stale Manifest Invalidation:** If any new online or offline event arrives for a `RECONCILED` source prior to closure, `source_status` automatically transitions back to `UPLOADING` (`acknowledged_at = NULL`, `SOURCE_INVALIDATED` audit event).
- **Post-Closure Retries:** Identical manifest retry after `CLOSED` returns `200 OK` idempotently; any new event or altered manifest returns `409 Conflict`.
