# CASMS P04.2 — Passenger Home Contract (`GET /api/passenger/me/home`)

- **Auth:** `PASSENGER` only (`401` anonymous, `403` non-passenger).
- **Semantics:**
  - `currentTrip`: Populated ONLY when the passenger has an active linked trip whose cruise is `IN_PROGRESS` (never `APPROVED`).
  - `currentTripConflict`: `true` if >1 concurrent `IN_PROGRESS` trips exist for the same passenger (earliest departure selected deterministically).
  - `nearestUpcomingTrip`: Nearest future `APPROVED` cruise ordered by `departureAt ASC`.
  - `upcomingTripCount`, `completedTripCount`, `pendingClaimCount`, `managedCompanionCount`, `totalActiveEntitlementCount`, `qrEligibleTripCount`, `bookerOnlyBookingCount`.
- **Privacy:** Zero payment details, zero internal cost, zero other passengers' PII.
