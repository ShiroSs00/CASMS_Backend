# POST /api/v1/transactions/{id}/refund

```mermaid
sequenceDiagram
    title POST /api/v1/transactions/{id}/refund — InternationalCruisePaymentController.refundTransaction
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as InternationalCruisePaymentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /api/v1/transactions/{id}/refund + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke refundTransaction(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: paymentService.refundTransaction()

    Note over Controller,Service: Source branch: if alreadyRefunded.add(refundAmount).compareTo(original.getAmount()) > 0
    Note over Controller,Service: Source branch: if existing.isPresent()
    Note over Controller,Service: Source branch: if original.getTransactionType() != TransactionType.CHARGE || original.getStatus() != TransactionStatus.POSTED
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
