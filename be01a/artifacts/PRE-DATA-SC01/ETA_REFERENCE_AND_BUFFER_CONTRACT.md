# ETA Reference, Maximum-Speed Guard & Buffer Contract (SC01-F · V42)

## 1. Authoritative Calculation (`ItineraryFeasibilityEngine.evaluateLeg`)
All calculations use exact `BigDecimal` arithmetic and round UP (`RoundingMode.CEILING`) only at output minute precision:
- `D` = confirmed directional distance in nautical miles (`route_leg_version.distance_nautical_miles`)
- `Vmax` = verified vessel maximum speed in knots (`ship.max_speed_knots` + `max_speed_source`)
- `Vref` = sourced vessel normal planning speed in knots (`ship.cruising_speed_knots` + `cruising_speed_source`), with `Vref <= Vmax`
- `mandatoryBufferMinutes` = `planning_buffer_minutes` when `buffer_classification = 'MANDATORY'`, else `0`
- `optionalReserveMinutes` = (`planning_buffer_minutes` when `buffer_classification = 'OPTIONAL'`, else `0`) + `optional_reserve_minutes`
- **Zero double-counting**: each buffer/reserve allowance is counted exactly once.

Formulas:
- `physicalMinutes = ceil(60 * D / Vmax)`
- `minimumTravelMinutes = max(physicalMinutes, confirmedMinimumSailingMinutes) + mandatoryBufferMinutes`
- `normalMinutes = ceil(60 * D / Vref)` (null when `Vref` is unconfigured)
- `recommendedTravelMinutes = max(minimumTravelMinutes, normalMinutes + mandatoryBufferMinutes + optionalReserveMinutes)` (null when `Vref` is unconfigured)
- `earliestArrivalAt = departureAt + minimumTravelMinutes`
- `recommendedArrivalAt = departureAt + recommendedTravelMinutes`

## 2. Verification Fixtures (Test Fixtures Only — Never Defaults)
Given `D = 60 NM`, `Vmax = 15 kn`, `Vref = 12 kn`, `departureAt = 08:00`, `confirmedTravelMinutes <= 240`:
1. **Optional-reserve policy** (`bufferClassification = OPTIONAL`, `planningBufferMinutes = 30`, `optionalReserveMinutes = 0`):
   - `earliestArrivalAt = 12:00` (`240m`), `recommendedArrivalAt = 13:30` (`330m`).
   - `11:59` -> **BLOCKED** (`LEG_MAX_SPEED_EXCEEDED` / `LEG_TIME_INSUFFICIENT`).
   - `12:00` / `12:30` -> **FEASIBLE** with non-blocking hint `ARRIVAL_EARLIER_THAN_RECOMMENDED`.
   - `13:30` / `14:00` -> **FEASIBLE** (manual selection preserved verbatim).
2. **Mandatory-buffer policy** (`bufferClassification = MANDATORY`, `planningBufferMinutes = 30`, `optionalReserveMinutes = 0`):
   - `earliestArrivalAt = 12:30` (`270m`), `recommendedArrivalAt = 13:30` (`330m`).
   - `12:00` -> **BLOCKED** (`LEG_MAX_SPEED_EXCEEDED` / `LEG_TIME_INSUFFICIENT`).
3. **Missing `Vref`**: returns verified `earliestArrivalAt`, `recommendedArrivalAt = null`, non-blocking `SHIP_CRUISING_SPEED_UNCONFIGURED`.

## 3. Endpoints
- `PATCH /api/ships/{id}/planning-speed` (`OPERATIONS_MANAGER` only): updates `cruisingSpeedKnots`, `cruisingSpeedSource`, `reason` with optimistic `revision`.
- `POST /api/itinerary/legs/preview` (`CRUISE_MANAGER`, `OPERATIONS_MANAGER`; `STAFF_MANAGER` denied `403`): read-only pre-save & draft leg preview without requiring a persisted cruise ID.
