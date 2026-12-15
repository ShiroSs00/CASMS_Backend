# POST /api/bookings/{id}/cancel

- Role: `PASSENGER (own unpaid) / OPERATIONS_MANAGER (unpaid)`
- Summary: Cancel unpaid booking and release cabin/capacity holds

```mermaid
sequenceDiagram
    participant Client
    participant BookingApi
    participant BookingPaymentService
    participant PostgreSQL
    Client->>BookingApi: POST /api/bookings/{id}/cancel
    BookingApi->>BookingPaymentService: cancelBooking()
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
