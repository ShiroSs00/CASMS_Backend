# POST /api/internal/bookings/expire-holds

- Role: `OPERATIONS_MANAGER`
- Summary: Idempotently expire overdue unpaid booking holds and release inventory

```mermaid
sequenceDiagram
    participant Client
    participant BookingApi
    participant BookingPaymentService
    participant PostgreSQL
    Client->>BookingApi: POST /api/internal/bookings/expire-holds
    BookingApi->>BookingPaymentService: expireHolds()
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
