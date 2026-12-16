# P04 — API Changelog (`263 -> 264` Runtime HTTP Operations)

## 1. Added Endpoint (+1)
| Method | Path | Auth | Purpose |
|---|---|---|---|
| `GET` | `/api/public/cruises/{id}/available-cabins` | Anonymous (`permitAll`) | Read-only list of currently available approved cabins (`cruiseCabinId`, price, occupancy) with optional `cabinTypeId` & `requestedOccupancy` filters |

## 2. Backward-Compatible Enhancements to Existing Endpoints
- `GET /api/public/cruises`:
  - Added optional query params: `q`, `departureFrom`, `departureTo`, `minDays`, `maxDays`, `originPortCode`, `destinationPortCode`, `country`, `minPriceVnd`, `maxPriceVnd`, `saleState`, `passengers`, `sort`, `page`, `size`.
  - Fixed `startingRoomPriceVnd` to consider only currently available cabins; aligned `sellable`/`SOLD_OUT` with `remainingPassengerCapacity`.
  - Added additive fields to `PublicCruiseSummary`: `durationDays`, `originPortCode`, `originPortName`, `shipName`, `availableCabins`, `remainingPassengerCapacity`, `startingPackagePriceVnd`, `minimumEstimatedBookingPriceVnd`, `publicDisplayEligible`.
- `GET /api/public/cruises/{id}`:
  - Added `PublicPackage.benefits[]` (`P04-DEP-01`, read strictly from frozen `V32` snapshots), `shipIncludedBenefits[]`, `regulations[]`, `shipSummary`, `durationDays`, `remainingPassengerCapacity`, `publicDisplayEligible`, and `PublicPortCall.portName`/`earliestDisembarkAt`/`allAboardDeadlineAt`.
- `POST /api/bookings`:
  - Added `Idempotency-Key` to CORS `allowedHeaders`.
  - Added per-`(actor, key)` advisory lock for concurrent same-key replay safety and included passenger identity in `request_fingerprint`.
- `GET /api/bookings/me` & `GET /api/passenger/me/workspace`:
  - Added optional filters (`bookingStatus`, `paymentStatus`, `cruisePhase`, `q`, `page`, `size`).
  - Added additive fields: `cruiseCode`, `cruiseTitle`, `cruiseStatus`, `departureAt`, `returnAt`, `shipName`, `paidAmountVnd`, `activeEntitlementCount`, `qrIssuanceAvailable`, `allowedActions`, `holdExpiresAt`.
- **Zero breaking changes** to existing FE, Mobile, POS, or offline contracts.
