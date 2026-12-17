# SC-BE07: Maritime Route Distance & Travel-Time Estimation Contract

- **Endpoint**: `POST /api/route-legs/estimate` (Read-Only; `OPERATIONS_MANAGER`, `CRUISE_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `SHIP_MANAGER`).
- **Ship Planning Speed**: Optional `ship.cruising_speed_knots` (`0 < knots <= 60`) + `cruising_speed_source` (planning speed only, never a safe speed recommendation).
- **Canonical Formula**: `estimatedSailingMinutes = ceil(distanceNauticalMiles / cruisingSpeedKnots * 60)` using `BigDecimal` (`RoundingMode.CEILING`). `planningBufferMinutes` is kept separate; `earliestPlanningArrivalAt = departureAt + estimatedSailingMinutes + planningBufferMinutes`.
- **Distance Priority & Caveats**:
  1. Applicable confirmed `route_leg_version.distance_nautical_miles` (`CONFIRMED_ROUTE_LEG`)
  2. Operator-supplied sourced distance (`OPERATOR_SUPPLIED_DISTANCE`)
  3. Port coordinate Haversine great-circle distance, explicitly tagged `GEOGRAPHIC_LOWER_BOUND_REFERENCE_ONLY` (NEVER confirmed sailing distance, NEVER feeds approval).
- **Authority Isolation**: Estimates are always non-authoritative (`ESTIMATED_NOT_CONFIRMED` or `CONFIRMED_AVAILABLE_ESTIMATE_SUPPLEMENTAL`). Estimates NEVER auto-create/confirm `route_leg_version` or satisfy `ROUTE_NOT_CONFIRMED`.
- **Pending Provider Flag**: `MARITIME_ROUTE_PROVIDER_CONFIGURATION_REQUIRED`.
