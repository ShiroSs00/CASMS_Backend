# Passenger Online Trip Timeline Handoff (SC01-F · V42)

## 1. Authoritative Backend Endpoint
- `GET /api/passenger/me/trips/{bookingId}` (`PASSENGER` role with verified booking/account link scope; other passengers receive `403`/`404`).

## 2. Extended `itinerary[]` Stop Fields (`TripStopSchedule`)
- Immutable Approved Plan: `plannedArrivalAt`, `plannedDepartureAt`, `earliestDisembarkAt`, `allAboardDeadlineAt`
- Operational Estimate Layer: `estimatedArrivalAt`, `estimatedDepartureAt`, `estimateUpdatedAt`, `publicSafeMessage`
- Canonical Actual Layer (beats estimate when recorded): `actualStatus`, `actualArrivedAt`, `actualDepartedAt`
- Effective Display Summary: `effectiveArrivalAt`, `effectiveDepartureAt`, `timingStatus` (`ON_SCHEDULE` | `DELAYED_ESTIMATE` | `ACTUAL_RECORDED` | `ACTUAL_DELAYED`), `delayMinutes`
- **Strict Privacy & Immutability**:
  - `internalNote`, internal incident details, staff actor IDs, and other bookings are NEVER returned.
  - Activity schedules in `entitlements[].scheduledWindows[]` remain strictly at their approved fixed timestamps.

## 3. Client Integration Status
- **Backend**: `ONLINE_PASSENGER_TIMELINE_BE_PASS` (implemented & tested in `PostgresSc01FPlanningAndPortOpsTest`).
- **Mobile App (`CASMS_MobileApp`)**: `PASSENGER_CLIENT_REAL_VIEW_PASS = CLIENT_INTEGRATION_PENDING` — audited `D:\02_Projects\Coding\CASMS_Frontend\CASMS_MobileApp\src` and confirmed Mobile App has not yet been migrated to Clean Core `/api/passenger/me/trips/{bookingId}`. No fake PASS claimed.
