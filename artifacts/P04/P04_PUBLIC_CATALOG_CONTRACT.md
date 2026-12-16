# P04 — Public Cruise Catalog Contract

## 1. Endpoint
`GET /api/public/cruises` (Anonymous `permitAll`, returns `List<PublicCruiseSummary>` for full backward compatibility).

## 2. Optional Query Parameters
- `q`: case-insensitive keyword matching `code`, `title`, `shipName`, or port `code`/`name`.
- `departureFrom`, `departureTo`: inclusive `Asia/Ho_Chi_Minh` calendar dates (`departureFrom > departureTo` -> `400`).
- `minDays`, `maxDays`: voyage duration days (`minDays > maxDays` -> `400`).
- `originPortCode`: matches first port call (`seq = 1`).
- `destinationPortCode`: matches any port call in `cruise_port`.
- `country`: 2-letter ISO `scope_country`.
- `minPriceVnd`, `maxPriceVnd`: filtered against **available** room price (`startingRoomPriceVnd`).
- `saleState`: `NOT_OPEN` | `OPEN` | `SUSPENDED` | `CLOSED` | `SOLD_OUT`.
- `passengers`: requested party size (`<= 0` -> `400`); filters cruises where `remainingPassengerCapacity >= passengers` and available cabin seats `>= passengers`.
- `sort`: `DEPARTURE_ASC` (default), `DEPARTURE_DESC`, `PRICE_ASC`, `PRICE_DESC`, `DURATION_ASC` (unsupported -> `400`).
- `page`, `size`: optional stable pagination (`page >= 0`, `1 <= size <= 100`).

## 3. Publication & Pricing Semantics
- Only `APPROVED` cruises with `publicDisplayEligible = true` appear (never `DRAFT` or unapproved; T-3 inspection / Staff Manager assignment / weather forecast never hide sellable cruises).
- `startingRoomPriceVnd` is strictly the minimum approved room price among **currently available** cabins (`availableCabins > 0`), or `null` when `SOLD_OUT`.
- `startingPackagePriceVnd` is the minimum `ACTIVE` package unit price per passenger.
- `minimumEstimatedBookingPriceVnd` = `startingRoomPriceVnd + startingPackagePriceVnd` (clearly distinct from room-only price).
- `sellable` requires `rd.sellable() && availableCabins > 0 && remainingPassengerCapacity > 0`.
- `transactionReady` reflects real SePay payment infrastructure readiness (never faked `true`).
