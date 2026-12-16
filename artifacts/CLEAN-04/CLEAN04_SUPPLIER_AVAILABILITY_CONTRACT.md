# CLEAN04-06 — Supplier Availability & Trip-Specific Shore Confirmation Contract (`D04`, `V29`)

## 1. Separation of Concerns
- **Master Offering Terms (`shore_offering_terms`):** duration basis (`TOTAL_INCLUSIVE` / `COMPONENT_BASED`), transfer/activity/buffer minutes, general `availability_windows_json`, `effective_from`/`effective_to`, `confirmed_capacity`.
- **Trip-Specific Confirmation (`casms_core.shore_trip_confirmation` in `V29`):** scoped strictly to `(cruise_id, cruise_port_id, offering_id, confirmed_starts_at, confirmed_ends_at)` with `confirmed_capacity`, `status` (`CONFIRMED`/`REVOKED`), `source_reference`, `confirmed_by`, `confirmed_at`.
- **Approved Cruise Snapshot:** frozen at cruise approval; later supplier term updates cannot mutate already-approved cruise entitlements or paid bookings.

## 2. Endpoints & Validation
- `GET /api/cruises/{id}/shore-confirmations`: readable by OPS, assigned CM/ASM, and owning SUPPLIER (tenant-filtered).
- `POST /api/cruises/{id}/shore-confirmations`: writable by owning `SUPPLIER` (tenant-verified; `403` for other suppliers) or assigned `ACTIVITY_SERVICE_MANAGER`.
- `ItineraryService.validateOfferingWindowRules()` accepts a shore window when either general `availability_windows_json` covers it, `trip_specific_confirmed = true` (HITX-05 compatibility), OR an exact `CONFIRMED` `shore_trip_confirmation` matches `(cruise_id, cruise_port_id, offering_id)` covering `[startsAt, endsAt)` with `confirmed_capacity >= capacity`. A confirmation on a different cruise, stop, or interval does NOT satisfy validation (`422`).
