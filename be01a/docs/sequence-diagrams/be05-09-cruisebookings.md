# GET /api/internal/cruises/{id}/bookings

- Role: `OPERATIONS_MANAGER / ACTIVITY_SERVICE_MANAGER / SHIP_MANAGER (own ship)`
- Summary: List all bookings for a cruise

```mermaid
sequenceDiagram
    participant Client
    participant BookingApi
    participant BookingPaymentService
    participant PostgreSQL
    Client->>BookingApi: GET /api/internal/cruises/{id}/bookings
    BookingApi->>BookingPaymentService: cruiseBookings()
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
