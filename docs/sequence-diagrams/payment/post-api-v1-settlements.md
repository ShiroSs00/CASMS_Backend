# POST /api/v1/settlements

```mermaid
sequenceDiagram
    title POST /api/v1/settlements — InternationalCruisePaymentController.initiateSettlement
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as InternationalCruisePaymentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /api/v1/settlements + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke initiateSettlement(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: paymentService.initiateSettlement()

    Note over Controller,Service: Source branch: for OnboardTransaction tx : allTxs
    Note over Controller,Service: Source branch: for OnboardTransaction tx : postedTxs
    Note over Controller,Service: Source branch: if !principal.hasRole(Role.PASSENGER
    Note over Controller,Service: Source branch: if !principal.hasRole(Role.PASSENGER) || owner == null || owner.getUser(
    Note over Controller,Service: Source branch: if hasOpenDisputes
    Note over Controller,Service: Source branch: if hasUnsyncedOrConflict
    Note over Controller,Service: Source branch: if members.size() != 1 || members.stream(
    Note over Controller,Service: Source branch: if principal != null && principal.getUserId() != null
    Note over Controller,Service: Source branch: if principal == null || !principal.isEnabled() || !principal.isAccountNonLocked()
    Note over Controller,Service: Source branch: if totals.outstandingBalance().signum() == 0
    Note over Controller,Service: Source branch: if tx.getStatus() == TransactionStatus.POSTED
    Note over Controller,Service: Source branch: if tx.getTransactionType(
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: FinalSettlementRepository.save()
            Service->>Repository: OnboardAccountRepository.findByIdForUpdate()
            Service->>Repository: OnboardAccountRepository.save()
            Service->>Repository: SettlementItemRepository.save()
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
