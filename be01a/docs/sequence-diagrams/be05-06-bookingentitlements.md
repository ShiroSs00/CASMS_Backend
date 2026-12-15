# GET /api/bookings/{id}/entitlements

- Role: `PASSENGER (own) / OPERATIONS_MANAGER / ACTIVITY_SERVICE_MANAGER`
- Summary: List passenger entitlements (SERVICE_PACKAGE + SHIP_INCLUDED)

```mermaid
sequenceDiagram
    participant Client
    participant BookingApi
    participant BookingPaymentService
    participant PostgreSQL
    Client->>BookingApi: GET /api/bookings/{id}/entitlements
    BookingApi->>BookingPaymentService: bookingEntitlements()
    alt Valid authorization & transactional invariants
        BookingPaymentService->>PostgreSQL: Lock / query / persist BE05 tables
        PostgreSQL-->>BookingPaymentService: Result
        BookingPaymentService-->>BookingApi: Typed DTO
        BookingApi-->>Client: 2xx JSON
    else Violation (400/401/403/404/409/422)
        BookingPaymentService-->>BookingApi: Error
        BookingApi-->>Client: Error JSON
    end
```
