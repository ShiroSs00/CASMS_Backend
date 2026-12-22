# OPS Existing Feature Audit (BE-O02)

| Domain | Endpoints / Services | Status | Notes |
|---|---|---|---|
| Fleet Models & Versions | `GET/POST /api/ship-models`, `import-bundle`, `versions` | EXISTING_CONTRACT_VERIFIED | GLB SHA-256 + scene nodes + area templates intact; `GET /api/ship-models` now gains accent-insensitive `q` |
| Ships & Areas | `GET/POST/PATCH /api/ships`, `manager/reassign`, `decommission`, `decks`, `areas` | ENHANCED_IN_R2 | `GET /api/ships` now searches `code` + `name` (accent-insensitive) |
| Ports & Destinations | `GET/POST /api/ports`, `/api/ports/{id}/destinations` | PRESERVED_AND_ENHANCED | Ports search `name` + `code`; destinations keep P02 T10 `name`-only + accent-insensitive |
| Cruise Planning & List | `GET /api/cruises`, `GET /api/cruises/summary`, `POST /api/cruises`, itinerary, packages, teams, cabin prices, readiness, submit/approve | ENHANCED_IN_R2 | Added constant 2-query `GET /api/cruises/summary`; legacy `GET /api/cruises` preserved |
| Ship Inspection Readiness | `TripOperationsService` + `CruisePlanningService` | EXISTING_CONTRACT_VERIFIED | V43.1 fail-closed inspection guards preserved |
| OPS Dashboard | `GET /api/dashboards/operations` | EXISTING_CONTRACT_VERIFIED | No regressions |
