# POST /api/payments/sepay/webhook

- Role: `SEPAY_WEBHOOK (Apikey)`
- Summary: Ingest SePay bank transfer webhook (Authorization: Apikey)

```mermaid
sequenceDiagram
    participant Client
    participant BookingApi
    participant BookingPaymentService
    participant PostgreSQL
    Client->>BookingApi: POST /api/payments/sepay/webhook
    BookingApi->>BookingPaymentService: sepayWebhook()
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
