# POST /api/v1/transactions/{id}/void

```mermaid
sequenceDiagram
    title POST /api/v1/transactions/{id}/void — InternationalCruisePaymentController.voidTransaction
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as InternationalCruisePaymentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /api/v1/transactions/{id}/void + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke voidTransaction(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: paymentService.voidTransaction()

    Note over Controller,Service: Source branch: if account.getStatus() == OnboardAccountStatus.CLOSED
    Note over Controller,Service: Source branch: if existing.isPresent()
    Note over Controller,Service: Source branch: if original.getStatus() != TransactionStatus.POSTED && original.getStatus() != TransactionStatus.PENDING
    Note over Controller,Service: Source branch: if original.getStatus() == TransactionStatus.VOIDED
    Note over Controller,Service: Source branch: if principal != null && principal.getUser() != null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: OnboardAccountRepository.findByIdForUpdate()
            Service->>Repository: OnboardTransactionRepository.findById()
            Service->>Repository: OnboardTransactionRepository.findByIdempotencyKey()
            Service->>Repository: OnboardTransactionRepository.save()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
