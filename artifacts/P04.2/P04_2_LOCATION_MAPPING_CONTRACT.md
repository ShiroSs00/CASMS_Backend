# CASMS P04.2 — Service & Activity Location Mapping Contract

- **Onboard Services & Activities (`location_type = 'ONBOARD'`):**
  - Bound at planning time via `cruise_offering.placement_id -> offering_placement.ship_area_id -> ship_area.model_area_id -> ship_model_area.deck_code`.
  - Frozen at `CruisePlanningService.approve()` into `cruise_offering.ship_area_id_snapshot`, `model_area_id_snapshot`, and `deck_code_snapshot` (V34).
  - Historical cruises always map onboard services to the exact deck/area frozen at approval, even if `offering_placement` is later retired or moved.
- **Shore Activities (`location_type = 'ONSHORE'`):**
  - Never placed on ship decks (`deck_code_snapshot = NULL`, `model_area_id_snapshot = NULL`).
  - Rendered exclusively in `ShipMapView.shoreActivities` with `locationSummary` and `scheduledWindows`.
