# P04 — Public Cabin Availability Contract (`P04-F02`)

## 1. Endpoint
`GET /api/public/cruises/{id}/available-cabins?cabinTypeId=&requestedOccupancy=`
- Anonymous `permitAll` in `CoreSecurity.java`.
- Strictly `@Transactional(readOnly = true)` — performs zero database writes and never mutates holds.

## 2. Response Structure (`PublicAvailableCabinsResponse`)
- `cruiseId`, `saleState`, `sellable`, `transactionReady`, `remainingPassengerCapacity`
- `eligibilityNote`: `"Final eligibility including shared package and offering capacity is validated at quote and booking creation."`
- `cabins[]`:
  - `cruiseCabinId` (directly usable in `POST /api/public/cruises/{id}/quote` and `POST /api/bookings`)
  - `cabinTypeId`, `cabinTypeCode`, `cabinTypeName`
  - `cabinCode`, `minOccupancy`, `maxOccupancy`
  - `approvedRoomPriceVnd`, `available` (`true`)

## 3. Guards
- Returns `404` for `DRAFT` or non-`publicDisplayEligible` cruises.
- Returns `400` if `requestedOccupancy <= 0`.
- Reads ONLY approved `cruise_cabin` inventory excluding `HELD` and `CONFIRMED` `booking_room` allocations.
- Exposes zero booking IDs, hold expiry timestamps, or passenger PII.
