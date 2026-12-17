# SC-BE01: Structured Onboard Service Availability Contract

- **Modes**:
  1. `FIXED_DAILY_WINDOWS`: Requires 1..N valid non-overlapping daily windows (`startTime`, `endTime`, `overnight`, optional `daysOfWeek`).
  2. `UNRESTRICTED_DAILY`: Explicit 24/7 operational availability.
  3. `CRUISE_PROGRAM_DEFINED`: Availability governed by cruise schedule windows.
  4. `UNCONFIGURED`: Honest default for legacy/unconfigured placements (NEVER silently treated as `UNRESTRICTED_DAILY`).
- **Validation (`PlacementAvailabilityValidator.java`)**:
  - Rejects `endTime <= startTime` when `overnight = false` (`422`).
  - Detects overlaps across 7-day cyclic week including overnight spillover (`22:00–01:00 (+1d)`).
  - Exact start/end boundary allowed; crossing disallowed breaks rejected.
- **V37 Compatibility**: Omitting `availabilityMode` on `PATCH /api/ships/{id}/offering-placements/{placementId}` preserves existing configured availability; `operatingConditions` remains readable/writable as explanatory note.
