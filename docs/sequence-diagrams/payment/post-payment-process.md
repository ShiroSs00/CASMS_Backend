# POST /payment/process

```mermaid
sequenceDiagram
    title POST /payment/process — PaymentController.createPayment
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as PaymentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /payment/process + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke createPayment(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.createManualPayment()

    Note over Controller,Service: Source branch: for Installment inst : allInstallments
    Note over Controller,Service: Source branch: if !isSandboxCurrentlyAllowed()
    Note over Controller,Service: Source branch: if !targetInstallment.getBooking().getBookingId().equals(booking.getBookingId())
    Note over Controller,Service: Source branch: if "VND".equalsIgnoreCase(currency) && request.getRequestedAmount().stripTrailingZeros().scale() > 0
    Note over Controller,Service: Source branch: if BookingPaymentBalanceHelper.isHoldExpired(booking, Instant.now())
    Note over Controller,Service: Source branch: if allocatedForInst.compareTo(inst.getRequiredAmount()) < 0
    Note over Controller,Service: Source branch: if booking.getBookingStatus() == BookingStatus.Cancelled
    Note over Controller,Service: Source branch: if booking.getCurrency(
    Note over Controller,Service: Source branch: if existing != null
    Note over Controller,Service: Source branch: if existingPayment.isPresent()
    Note over Controller,Service: Source branch: if inst.getStatus() == com.casms.payment.enums.InstallmentStatus.Cancelled
    Note over Controller,Service: Source branch: if installmentMatches && request.getSequenceNo() != null
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
