# POST /api/v1/payments/capture

```mermaid
sequenceDiagram
    title POST /api/v1/payments/capture — InternationalCruisePaymentController.capturePayment
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as InternationalCruisePaymentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /api/v1/payments/capture + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke capturePayment(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: paymentService.capturePayment()

    Note over Controller,Service: Source branch: if !allowed
    Note over Controller,Service: Source branch: if captureAmt.compareTo(maxAuthorized) > 0
    Note over Controller,Service: Source branch: if gwResult.successful()
    Note over Controller,Service: Source branch: if gwResult.successful() && saved.getBooking() != null
    Note over Controller,Service: Source branch: if payment.getBooking() != null
    Note over Controller,Service: Source branch: if payment.getStatus() != PaymentStatus.Authorized
    Note over Controller,Service: Source branch: if payment.getStatus() == PaymentStatus.Captured || payment.getStatus() == PaymentStatus.Confirmed
    Note over Controller,Service: Source branch: if paymentGateway == null || !paymentGateway.isAvailable()
    Note over Controller,Service: Source branch: if peek.getBooking() != null && peek.getBooking().getBookingId() != null
    Note over Controller,Service: Source branch: if principal == null || !principal.isEnabled() || !principal.isAccountNonLocked(
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: PaymentRepository.findForBooking()
            Service->>Repository: PaymentRepository.save()
            Service->>Repository: RefundRepository.findForBooking()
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
