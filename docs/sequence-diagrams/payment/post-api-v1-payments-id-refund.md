# POST /api/v1/payments/{id}/refund

```mermaid
sequenceDiagram
    title POST /api/v1/payments/{id}/refund — InternationalCruisePaymentController.refundPayment
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as InternationalCruisePaymentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /api/v1/payments/{id}/refund + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke refundPayment(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: paymentService.refundGatewayPayment()

    Note over Controller,Service: Source branch: if !gwResult.successful()
    Note over Controller,Service: Source branch: if "SUCCESS".equals(attempt.getStatus())) return toGatewayPaymentResponse(payment
    Note over Controller,Service: Source branch: if gwResult.successful() && saved.getBooking() != null
    Note over Controller,Service: Source branch: if newRefundedTotal.compareTo(captured) >= 0
    Note over Controller,Service: Source branch: if payment.getStatus(
    Note over Controller,Service: Source branch: if paymentGateway == null || !paymentGateway.isAvailable()
    Note over Controller,Service: Source branch: if peek.getBooking() != null && peek.getBooking().getBookingId() != null
    Note over Controller,Service: Source branch: if prior.isPresent()
    Note over Controller,Service: Source branch: if refundAmt.compareTo(attempt.getAmount()) != 0
    Note over Controller,Service: Source branch: if refundAmt.compareTo(remaining) > 0
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: PaymentAttemptRepository.findFirstByPayment_PaymentIdAndOperationAndIdempotencyKeyOrderByAttemptNoDesc()
            Service->>Repository: PaymentRepository.save()
            Service->>Repository: RefundRepository.findByOriginalPayment_PaymentIdOrderByRequestedAtDesc()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
