# P03-02 — ITX-OQ04 Mandatory Template & Version Materialization

## Implementation Summary
- **Cruise Creation (`CruiseDtos.java`, `CruisePlanningService.java`):**
  - Added `templateVersionId` to `CruiseCreate` and `CruiseDetail`.
  - `POST /api/cruises` requires both `templateId` and `templateVersionId` (missing either returns `400`).
  - No auto-pick of latest version; exact `(templateId, templateVersionId)` is passed to `ItineraryService.materializeForNewCruise(...)`.
- **Atomic Materialization (`ItineraryService.java`):**
  - Validates `template` belongs to `templateVersionId`, version status is `ACTIVE`, and template `stops` JSON is non-empty (fails closed with `422` otherwise).
  - Atomically materializes `cruise_port` and `cruise_leg` rows within the cruise creation transaction.
  - Historical cruises are untouched (no synthetic template backfilled).
- **Template Read APIs (`ItineraryApi.java`, `ItineraryService.java`):**
  - `GET /api/cruise-templates/{id}`
  - `GET /api/cruise-templates/{id}/versions`
  - `GET /api/cruise-templates/{id}/versions/{versionId}`
- **Verification:** `PostgresP03CruisePlanningCompletionTest` verifies all 3 read endpoints, `400` when `templateId`/`templateVersionId` omitted, and atomic 2-stop materialization on `POST /api/cruises`. All 11 baseline test suites updated via `P03TestTemplateHelper` and pass `80/80`.
