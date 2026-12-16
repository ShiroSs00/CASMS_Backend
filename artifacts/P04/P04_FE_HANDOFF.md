# CASMS P04 — WebBooking Frontend Integration Handoff

## 1. Authoritative OpenAPI Spec
- Spec file: `artifacts/P04/P04_OPENAPI.json` (mirror of `be01a/docs/BE03_OPENAPI.json`, **`264`** runtime HTTP operations).
- CORS `allowedHeaders`: `Authorization`, `Content-Type`, `If-Match`, `Idempotency-Key`, `Accept`, `X-Requested-With`.
- All currency values are exact integer **VND** (`currency: "VND"`). Full payment only (no deposits/installments).

## 2. End-to-End Checkout Sample Requests & Responses

### Step 1 — Browse Public Catalog
`GET /api/public/cruises?country=VN&passengers=5&saleState=OPEN&sort=PRICE_ASC&page=0&size=10`
```json
[
  {
    "id": "11111111-1111-1111-1111-111111111111",
    "code": "P04C-AB12CD34",
    "title": "Ha Long Heritage Voyage",
    "departureAt": "2027-07-10T02:00:00Z",
    "returnAt": "2027-07-11T04:00:00Z",
    "saleState": "OPEN",
    "sellable": true,
    "transactionReady": true,
    "startingRoomPriceVnd": 2000000,
    "durationDays": 2,
    "originPortCode": "P4-HALONG",
    "originPortName": "Ha Long Bay Port",
    "shipName": "Ship P04 Aurora",
    "availableCabins": 4,
    "remainingPassengerCapacity": 10,
    "startingPackagePriceVnd": 1900000,
    "minimumEstimatedBookingPriceVnd": 3900000,
    "publicDisplayEligible": true
  }
]
```

### Step 2 — Cruise Detail & Package Benefits (`P04-DEP-01`)
`GET /api/public/cruises/{id}`
- Render `packages[].benefits[]` grouped by `benefitCategory` (`ONBOARD_SERVICE`, `ONBOARD_ACTIVITY`, `SHORE_ACTIVITY`).
- Render `shipIncludedBenefits[]` separately as complimentary cruise amenities (never add to commercial package price).
- Render `regulations[]`, `shipSummary`, and `itinerary[]` (with `portName`).

### Step 3 — Available Cabins
`GET /api/public/cruises/{id}/available-cabins?cabinTypeId={dlxTypeId}&requestedOccupancy=3`
```json
{
  "cruiseId": "11111111-1111-1111-1111-111111111111",
  "saleState": "OPEN",
  "sellable": true,
  "transactionReady": true,
  "remainingPassengerCapacity": 10,
  "eligibilityNote": "Final eligibility including shared package and offering capacity is validated at quote and booking creation.",
  "cabins": [
    {
      "cruiseCabinId": "22222222-2222-2222-2222-222222222222",
      "cabinTypeId": "33333333-3333-3333-3333-333333333333",
      "cabinTypeCode": "DLX",
      "cabinTypeName": "Deluxe",
      "cabinCode": "D201",
      "minOccupancy": 1,
      "maxOccupancy": 3,
      "approvedRoomPriceVnd": 4200000,
      "available": true
    }
  ]
}
```

### Step 4 — Server-Side Quote (No Hold)
`POST /api/public/cruises/{id}/quote`
```json
{
  "servicePackageId": "44444444-4444-4444-4444-444444444444",
  "rooms": [
    { "cruiseCabinId": "std-cabin-1-uuid", "passengerCount": 2 },
    { "cruiseCabinId": "dlx-cabin-1-uuid", "passengerCount": 3 }
  ]
}
```
Response (`200`): `roomTotalVnd = 6200000`, `packageUnitPriceVnd = 1900000`, `packageTotalVnd = 9500000`, `totalAmountVnd = 15700000`, `currency = "VND"`.

### Step 5 — Create Booking (Authenticated `PASSENGER` + `Idempotency-Key`)
`POST /api/bookings`
Headers: `Authorization: Bearer <jwt>`, `Idempotency-Key: <stable-uuid-per-checkout-attempt>`
```json
{
  "cruiseId": "11111111-1111-1111-1111-111111111111",
  "servicePackageId": "44444444-4444-4444-4444-444444444444",
  "rooms": [
    {
      "cruiseCabinId": "std-cabin-1-uuid",
      "passengers": [
        { "fullName": "Le An", "dateOfBirth": "1995-05-15", "nationality": "VN" },
        { "fullName": "Le Binh", "dateOfBirth": "1996-03-10", "nationality": "VN" }
      ]
    }
  ]
}
```
Response (`201`): `bookingStatus = "PENDING_PAYMENT"`, `paymentStatus = "UNPAID"`, `paymentInstruction.qrUrl`, `holdExpiresAt`, `allowedActions = ["PAY", "CANCEL"]`, `qrIssuanceAvailable = false`.

### Step 6 — Poll Status, Entitlements & Shared QR
- Poll `GET /api/bookings/{id}` until `bookingStatus === "CONFIRMED"` and `paymentStatus === "PAID"` (`allowedActions = ["VIEW_ENTITLEMENTS", "ISSUE_QR"]`, `qrIssuanceAvailable = true`).
- Load entitlements: `GET /api/bookings/{id}/entitlements`.
- Issue passenger QR (only on explicit user action, never auto-call on page mount): `POST /api/bookings/{id}/passengers/{passengerId}/qr`.
- List history: `GET /api/bookings/me?bookingStatus=CONFIRMED&cruisePhase=UPCOMING&page=0&size=10`.
- Unpaid cancellation only: `POST /api/bookings/{id}/cancel` with `{ "revision": <n>, "reason": "..." }`.
