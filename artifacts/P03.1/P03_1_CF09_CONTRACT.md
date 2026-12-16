# P03.1 — CF-09 Coverage Mode & Supply-Interval Contract

## 1. Enum & Default Semantics (`V27` preserved untouched)
- `FULL_VOYAGE` (default when omitted on `POST /api/cruises/{id}/offerings` and for legacy rows migrated by `V27`):
  - Supplier contract (`valid_from..valid_to`) and approved rate (`effective_from..effective_to`) MUST cover the entire cruise date span `[departureDate, returnDate]` in `Asia/Ho_Chi_Minh`.
  - Suitable for continuous onboard services/amenities and backward-compatible legacy drafts.
- `SCHEDULED_WINDOWS`:
  - Supplier contract and approved rate MUST cover each scheduled `offering_window` interval `[startsAt, endsAt)` converted to business dates in `Asia/Ho_Chi_Minh` (`winFrom = startsAt.atZone(VN).toLocalDate()`, `winTo = endsAt.minusNanos(1000).atZone(VN).toLocalDate()`).
  - Midnight boundary: an interval ending exactly at `00:00:00` local time belongs exclusively to the preceding day (`endsAt.minusNanos(1000)`).
  - Allowed in `DRAFT` with 0 windows, but `evaluateReadiness()`, `submit()`, and `approve()` emit `OFFERING_WINDOWS_REQUIRED` blocker until >= 1 valid window exists.
  - Multiple windows are supported; every window must fall within the single approved rate (`1 rate per CruiseOffering`).
- `SHIP_INCLUDED`: requires no supplier contract or rate.
- Rental crew teams (`SHIP_CREW`, `HOUSEKEEPING_CREW`): always require full-voyage contract coverage.

## 2. Tour Eligibility (`GET /api/cruises/{id}/stops/{stopId}/eligible-activities`)
- Backend evaluates exact continuous intersection of:
  `shoreAvailableWindow ∩ singleSupplierAvailabilityWindow ∩ contractValidity ∩ rateValidity ∩ shoreTermsValidity`.
- Never stitches two disjoint supplier availability windows.
- Returns `placementId`, `candidateRateId`, `feasibleIntervalStart`, `feasibleIntervalEnd`, `earliestStartAt`, `latestStartAt`, `slackMinutes`, and structured `issues`.
- FE MUST NOT re-implement eligibility calculations locally; render backend results directly.

## 3. Changing `coverageMode` or `rateId` (`PATCH /api/cruises/{id}/offerings/{offeringId}`)
- Backend re-validates EVERY persisted `offering_window` before committing.
- If any window conflicts with the new rate, mode, or placement, Backend returns `409 Conflict` (`OFFERING_UPDATE_WINDOW_CONFLICT`) listing conflicting window IDs and rolls back atomically.
- On success, Backend atomically reprices all `service_package` rows referencing the offering.

## 4. Legacy & Approved Snapshot Classification (`R07`)
- **Approved / Historical offerings:** `frozen = true`; immutable forever; `coverage_mode` default does not alter frozen snapshots.
- **Draft offerings (explicitly configured):** keep chosen `coverage_mode`.
- **Legacy Draft offerings (backfilled to `FULL_VOYAGE` by `V27`):** operators may review and switch to `SCHEDULED_WINDOWS` via `PATCH /api/cruises/{id}/offerings/{offeringId}` before `submit`. Backfilled default does not claim actual historical supply intervals.
