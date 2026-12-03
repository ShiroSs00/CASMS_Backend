# GET /api/v1/payments/{id}/status

```mermaid
sequenceDiagram
    title GET /api/v1/payments/{id}/status — InternationalCruisePaymentController.getPaymentStatus
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as InternationalCruisePaymentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /api/v1/payments/{id}/status + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke getPaymentStatus(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: paymentService.queryAndSyncPaymentStatus()

    Note over Controller,Service: Source branch: if "AUTHORIZED".equals(gwStatus.gatewayStatus())
    Note over Controller,Service: Source branch: if "CAPTURED".equals(gwStatus.gatewayStatus())
    Note over Controller,Service: Source branch: if gwStatus.successful()
    Note over Controller,Service: Source branch: if payment.getBooking(
    Note over Controller,Service: Source branch: if payment.getOnboardAccount() != null
    Note over Controller,Service: Source branch: if payment.getProcessorReference() != null && payment.getStatus() == PaymentStatus.Pending
    Note over Controller,Service: Source branch: if principal == null
    Note over Controller,Service: Source branch: if principal.hasPermission(Permission.PAYMENT_READ
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: PaymentRepository.findByIdForUpdate()
            Service->>Repository: PaymentRepository.save()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    end
```
