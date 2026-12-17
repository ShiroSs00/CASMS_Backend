# SC-01 Frontend Integration Handoff (`V40` / 305 HTTP Operations)

- **Contract Status**: `SC01_BACKEND_CONTRACT_READY` | `SC01_FE_INTEGRATION_PENDING`.
- **Backward Compatibility**: All existing V37 FE consumers continue working without breaking changes.
- **Recommended FE Adoption Order**:
  1. **P02 Placement Form (`SC-BE01`)**: Send `availabilityMode`, `availabilityTimezone`, `availabilityWindows`, `availabilityNotes` on `POST/PATCH /api/ships/{id}/offering-placements`; display `availabilitySummary` and `impactedDraftWindows`.
  2. **P03 Supplier & ASM Shore Confirmation (`SC-BE03`)**: Replace manual UUID entry with `GET /api/supplier/me/shore-confirmation-cruises` (Supplier) and `GET /api/cruises/{id}/stops/{stopId}/shore-confirmation-candidates` (ASM/OPS/CM).
  3. **P01 Admin Invite / Role Change (`SC-BE04`)**: Use `GET /api/admin/suppliers/lookup?q=...` dropdown.
  4. **P02 Ship Cabins & POS Devices (`SC-BE05`/`SC-BE06`)**: Populate selectors from `GET /api/ships/{id}/model-cabin-candidates` and `GET /api/pos-device-types`.
  5. **P03 Route Leg Creation (`SC-BE07`)**: Call `POST /api/route-legs/estimate` for planning guidance; display caveats and require explicit OPS confirmation via `POST /api/route-legs`.
  6. **OPS Weather Dashboard (`SC-BE08`)**: Wire `GET /api/ops/weather-alerts`, `POST /api/ops/weather-alerts/{id}/acknowledge`, `POST /api/ops/weather-bulletins`, `POST /api/ops/weather-bulletins/{id}/retract`, `POST /api/ops/weather-monitoring/run`, and `POST /api/cruises/{id}/weather-reschedule-preview`.
