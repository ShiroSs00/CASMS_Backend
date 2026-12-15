# GET /api/internal/cruises/{id}/finance-summary

- Role: `OPERATIONS_MANAGER / ACTIVITY_SERVICE_MANAGER`
- Summary: Confirmed booking receipts, room revenue, commission, supplier payable and reconciliation summary

```mermaid
sequenceDiagram
    participant Client
    participant BookingApi
    participant BookingPaymentService
    participant PostgreSQL
    Client->>BookingApi: GET /api/internal/cruises/{id}/finance-summary
    BookingApi->>BookingPaymentService: financeSummary()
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
