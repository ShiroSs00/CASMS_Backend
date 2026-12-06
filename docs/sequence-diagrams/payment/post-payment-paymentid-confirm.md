# POST /payment/{paymentId}/confirm

```mermaid
sequenceDiagram
    title POST /payment/{paymentId}/confirm — PaymentController.confirmPayment
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as PaymentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /payment/{paymentId}/confirm + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke confirmPayment(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.confirmManualPayment()

    Note over Controller,Service: Source branch: if !amountMatches || !refMatches
    Note over Controller,Service: Source branch: if !isSandboxCurrentlyAllowed()
    Note over Controller,Service: Source branch: if BookingPaymentBalanceHelper.isHoldExpired(authoritativeBooking, Instant.now())
    Note over Controller,Service: Source branch: if authoritativeBooking != null
    Note over Controller,Service: Source branch: if authoritativeBooking != null && authoritativeBooking.getAgreedFareAmount() != null
    Note over Controller,Service: Source branch: if authoritativeBooking.getBookingStatus() == BookingStatus.Cancelled
    Note over Controller,Service: Source branch: if confirmedAmount.compareTo(remainingBalance) > 0
    Note over Controller,Service: Source branch: if lockedBooking == null && actualBookingId != null && preBookingId != null
    Note over Controller,Service: Source branch: if method == PaymentMethod.Cash
    Note over Controller,Service: Source branch: if method == PaymentMethod.GatewaySandbox
    Note over Controller,Service: Source branch: if payment.getCurrency(
    Note over Controller,Service: Source branch: if payment.getOperationType() != PaymentOperationType.Collect
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
