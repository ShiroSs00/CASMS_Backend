# GET /api/supplier/me/cruises/{cruiseId}/service-demand

- Role: `SUPPLIER (own tenant)`
- Summary: Supplier-scoped confirmed offering demand without passenger PII

```mermaid
sequenceDiagram
    participant Client
    participant BookingApi
    participant BookingPaymentService
    participant PostgreSQL
    Client->>BookingApi: GET /api/supplier/me/cruises/{cruiseId}/service-demand
    BookingApi->>BookingPaymentService: supplierDemand()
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
