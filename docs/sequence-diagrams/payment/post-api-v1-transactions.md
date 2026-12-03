# POST /api/v1/transactions

```mermaid
sequenceDiagram
    title POST /api/v1/transactions — InternationalCruisePaymentController.recordTransaction
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as InternationalCruisePaymentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /api/v1/transactions + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke recordTransaction(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: paymentService.recordTransaction()

    Note over Controller,Service: Source branch: for OnboardTransaction tx : postedTxs
    Note over Controller,Service: Source branch: if !account.getOnboardAccountId().equals(prior.getOnboardAccount().getOnboardAccountId()
    Note over Controller,Service: Source branch: if !allowed
    Note over Controller,Service: Source branch: if !baseCurrency.equalsIgnoreCase(request.currency().trim())
    Note over Controller,Service: Source branch: if Boolean.TRUE.equals(request.staffLimitOverrideApproved())
    Note over Controller,Service: Source branch: if account.getStatus() != OnboardAccountStatus.ACTIVE
    Note over Controller,Service: Source branch: if amount.compareTo(totals.availableLimit()) > 0
    Note over Controller,Service: Source branch: if existingTx.isPresent()
    Note over Controller,Service: Source branch: if principal != null && principal.getUser() != null
    Note over Controller,Service: Source branch: if principal == null || !principal.isEnabled() || !principal.isAccountNonLocked(
    Note over Controller,Service: Source branch: if tx.getTransactionType(
    Note over Controller,Service: Source branch: if tx.getTransactionType() == TransactionType.PAYMENT
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: OnboardAccountRepository.findByIdForUpdate()
            Service->>Repository: OnboardAccountRepository.save()
            Service->>Repository: OnboardTransactionRepository.findByIdempotencyKey()
            Service->>Repository: OnboardTransactionRepository.save()
            Service->>Repository: PassengerRepository.findById()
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
