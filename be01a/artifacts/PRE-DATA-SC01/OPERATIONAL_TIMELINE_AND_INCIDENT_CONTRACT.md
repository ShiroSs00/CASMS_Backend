# Operational 3-Layer Port Timeline & Narrow Timing Incident Contract (SC01-F · V42)

## 1. Three Distinct Layers
1. **APPROVED PLAN** (`casms_core.cruise_port`, `cruise.departure_at/return_at`, `offering_window`): 100% immutable after approval.
2. **ESTIMATED** (`casms_core.operational_stop_estimate`): versioned operational ETD/ETA per stop (`is_current = true` partial unique index), recording `source_kind` (`STAFF_REPORTED_ABSOLUTE`, `STAFF_REPORTED_DELTA`, `DOWNSTREAM_PROJECTION`), `applied_delta_minutes`, `base_revision`, `incident_id`, `public_safe_reason`, `internal_note`, `client_request_id`, `recorded_by`, `recorded_at`.
3. **ACTUAL** (`casms_core.actual_stop_event`): append-only factual ATA/ATD/disembark/return events with `client_event_id` idempotency, `event_version`, `is_canonical`, `supersedes_event_id` + `correction_reason` append-only corrections, chronology & future-time (`+5m`) guards, and `exceeds_max_speed_flag` discrepancy flagging (never suppresses truthful factual history).

## 2. Strict Activity Invariant
- No operational endpoint (`POST /timing-incidents`, `PATCH /timing-incidents/{id}`, `POST /operational-estimates/preview`, `POST /operational-estimates`, `POST /stops/{stopId}/actual-events`) may ever mutate `offering_window`, `cruise_offering`, `passenger_entitlement`, or `cruise_port`.
- Forged unknown/activity-mutation fields are rejected with `400 Bad Request` (`@JsonIgnoreProperties(ignoreUnknown = false)`).
- Fixed-time conflicts (e.g., actual arrival `14:10` vs fixed onshore activity `14:00–16:00`) are materialized into `casms_core.operational_activity_impact_warning`, deduplicated per `(offering_window_id, conflict_code)` via `material_hash`, and surfaced to assigned `STAFF_MANAGER`, assigned `ACTIVITY_SERVICE_MANAGER`, and `OPERATIONS_MANAGER`.

## 3. Endpoints
- `GET /api/cruises/{id}/operational-timeline`
- `POST /api/cruises/{id}/timing-incidents`
- `PATCH /api/cruises/{id}/timing-incidents/{incidentId}`
- `POST /api/cruises/{id}/operational-estimates/preview`
- `POST /api/cruises/{id}/operational-estimates`
- `POST /api/cruises/{id}/stops/{stopId}/actual-events` (hardened V42)
