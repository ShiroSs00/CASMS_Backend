# P04-01 — WebBooking Public Catalog, Package Benefit Projection, Cabin Availability, Checkout, SePay & Shared QR

```mermaid
sequenceDiagram
    actor Guest as Anonymous / Passenger
    participant API as CruiseApi / BookingApi / TripOperationsApi
    participant Svc as CruisePlanningService / BookingPaymentService / TripOperationsService
    participant DB as PostgreSQL (casms_core V32)
    participant SePay as SePay Webhook

    Guest->>API: GET /api/public/cruises?q=&departureFrom=&departureTo=&passengers=&sort=
    API->>Svc: publicCruises(...)
    Svc->>DB: Read APPROVED cruises + available cabins + remaining passenger capacity
    DB-->>Svc: Approved snapshots only (no DRAFT, no internal financials)
    Svc-->>Guest: List<PublicCruiseSummary>

    Guest->>API: GET /api/public/cruises/{id}
    API->>Svc: publicCruiseDetail(id)
    Svc->>DB: Read frozen cruise_offering benefit snapshots + offering_window + cruise_regulation
    Svc-->>Guest: PublicCruiseDetail (packages[].benefits, shipIncludedBenefits, regulations)

    Guest->>API: GET /api/public/cruises/{id}/available-cabins?cabinTypeId=&requestedOccupancy=
    API->>Svc: publicAvailableCabins(id, cabinTypeId, requestedOccupancy)
    Svc->>DB: Read unheld/unconfirmed cruise_cabin rows (read-only)
    Svc-->>Guest: PublicAvailableCabinsResponse

    Guest->>API: POST /api/public/cruises/{id}/quote
    API->>Svc: quote(id, QuoteRequest)
    Svc-->>Guest: QuoteResponse (RoomTotal + PackageTotal, zero hold)

    Guest->>API: POST /api/bookings (Bearer PASSENGER + Idempotency-Key)
    API->>Svc: createBooking(actor, req, idempotencyKey)
    Svc->>DB: pg_advisory_xact_lock(idem) -> pg_advisory_xact_lock(cruise) -> FOR UPDATE cabins -> INSERT booking + snapshots + payment_instruction
    Svc-->>Guest: 201 BookingDetail (PENDING_PAYMENT, allowedActions=[PAY,CANCEL])

    SePay->>API: POST /api/payments/sepay/webhook (Authorization: Apikey)
    API->>Svc: handleSepayWebhook(auth, payload)
    Svc->>DB: Verify exact VND + INSERT verified_bank_transaction + CONFIRMED + issueEntitlementsIdempotently()
    Svc-->>SePay: 200 MATCHED_CONFIRMED

    Guest->>API: GET /api/bookings/{id}/entitlements
    API->>Svc: listBookingEntitlements(actor, id)
    Svc-->>Guest: List<EntitlementView> (SERVICE_PACKAGE + SHIP_INCLUDED)

    Guest->>API: POST /api/bookings/{id}/passengers/{passengerId}/qr
    API->>Svc: issuePassengerQr(actor, id, passengerId)
    Svc->>DB: Rotate prior ACTIVE QR -> INSERT SHA-256 hashed passenger_qr_credential
    Svc-->>Guest: 201 QrIssueResponse (opaque QR token)
```
