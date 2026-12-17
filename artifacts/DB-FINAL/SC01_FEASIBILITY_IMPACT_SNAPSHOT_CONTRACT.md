# SC-BE02: Feasibility, Change Impact, Locking & Approval Freeze Contract

- **Single Canonical Validator**: `ItineraryService.validateOfferingWindowRules()` validates every preview, create, update, readiness, submit, and approve check against `offering_placement` structured availability.
- **FULL_VOYAGE vs SCHEDULED_WINDOWS**: `FULL_VOYAGE` commercial rate coverage does NOT imply 24/7 physical service hours; structured placement availability is snapshotted onto `cruise_offering.availability_*_snapshot` at `approveCruise()`.
- **Change Impact**: Modifying a placement (e.g., `17:00–21:00` -> `20:00–22:00`) returns `impactedDraftWindows` (flagging draft window `18:00–19:30`), never silently deletes/moves windows, and blocks `PENDING_APPROVAL` / `APPROVED` committed placements (`409`).
- **Canonical Lock Order**: `cruise FOR UPDATE` -> `offering_placement FOR UPDATE` prevents concurrent condition update / approval races.
- **Approval Freeze**: `approveCruise()` locks `offering_placement` and writes `availability_mode_snapshot`, `availability_timezone_snapshot`, `availability_windows_snapshot`, and `availability_summary_snapshot` BEFORE setting `frozen = true`.
