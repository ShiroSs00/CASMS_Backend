# SC-01 API & DTO Changelog (V37 -> V40, 292 -> 305 HTTP Operations)

## New Endpoints (+13 Operations)
1. `GET /api/supplier/me/shore-confirmation-cruises` (SC-BE03)
2. `GET /api/cruises/{id}/stops/{stopId}/shore-confirmation-candidates` (SC-BE03)
3. `GET /api/admin/suppliers/lookup` (SC-BE04)
4. `GET /api/ships/{id}/model-cabin-candidates` (SC-BE05)
5. `GET /api/pos-device-types` (SC-BE06)
6. `POST /api/route-legs/estimate` (SC-BE07)
7. `POST /api/ops/weather-monitoring/run` (SC-BE08)
8. `GET /api/ops/weather-bulletins` (SC-BE08)
9. `POST /api/ops/weather-bulletins` (SC-BE08)
10. `POST /api/ops/weather-bulletins/{id}/retract` (SC-BE08)
11. `GET /api/ops/weather-alerts` (SC-BE08)
12. `POST /api/ops/weather-alerts/{id}/acknowledge` (SC-BE08)
13. `POST /api/cruises/{id}/weather-reschedule-preview` (SC-BE08)

## Backward-Compatible DTO Extensions (V37 Consumers Preserved)
- `FleetDtos.OnboardPlacement`, `PlacementPatch`, `Location`, `PlacementDetail`: optional `availabilityMode`, `availabilityTimezone`, `availabilityWindows`, `availabilityNotes`, `availabilitySummary`, `impactedDraftWindows`.
- `FleetDtos.ShipCreate`, `ShipPatch`, `Ship`: optional `cruisingSpeedKnots`, `cruisingSpeedSource`.
