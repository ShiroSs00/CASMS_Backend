# POST /api/v1/payments/authorize

```mermaid
sequenceDiagram
    title POST /api/v1/payments/authorize — InternationalCruisePaymentController.authorizePayment
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as InternationalCruisePaymentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /api/v1/payments/authorize + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke authorizePayment(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: paymentService.authorizePayment()

    Note over Controller,Service: Source branch: if !"ACTIVE".equalsIgnoreCase(pm.getStatus())
    Note over Controller,Service: Source branch: if account != null && account.getPrimaryPassenger() != null
    Note over Controller,Service: Source branch: if account == null && booking == null
    Note over Controller,Service: Source branch: if accountId != null
    Note over Controller,Service: Source branch: if bookingId != null
    Note over Controller,Service: Source branch: if defaultPm.isPresent()
    Note over Controller,Service: Source branch: if existing.isPresent()
    Note over Controller,Service: Source branch: if gwResult.successful()
    Note over Controller,Service: Source branch: if gwResult.uncertainOrTimeout()
    Note over Controller,Service: Source branch: if rawToken != null && !rawToken.isBlank()
    Note over Controller,Service: Source branch: if registeredPaymentMethodId != null
    Note over Controller,Service: Source branch: if target.account() != null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: OnboardAccountRepository.save()
            Service->>Repository: PaymentRepository.findByIdempotencyKey()
            Service->>Repository: PaymentRepository.save()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
