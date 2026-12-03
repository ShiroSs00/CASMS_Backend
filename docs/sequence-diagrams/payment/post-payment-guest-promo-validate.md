# POST /payment/guest/promo/validate

```mermaid
sequenceDiagram
    title POST /payment/guest/promo/validate — GuestPaymentExperienceController.validatePromoCode
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as GuestPaymentExperienceController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /payment/guest/promo/validate + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke validatePromoCode(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: guestPaymentExperienceService.validateAndApplyPromoCode()

    Note over Controller,Service: Source branch: if code.isBlank()
    Note over Controller,Service: Source branch: if discountAmount.compareTo(originalAmount) > 0
    Note over Controller,Service: Source branch: if discountRate.compareTo(BigDecimal.ZERO) > 0
    Note over Controller,Service: Source branch: if maxDiscount != null && discountAmount.compareTo(maxDiscount) > 0
    Note over Controller,Service: Source branch: if originalAmount.compareTo(new BigDecimal("3000000")) < 0
    Note over Controller,Service: Source branch: switch code
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
