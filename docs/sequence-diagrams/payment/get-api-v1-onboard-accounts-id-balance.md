# GET /api/v1/onboard-accounts/{id}/balance

```mermaid
sequenceDiagram
    title GET /api/v1/onboard-accounts/{id}/balance — InternationalCruisePaymentController.getOnboardAccountBalance
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as InternationalCruisePaymentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /api/v1/onboard-accounts/{id}/balance + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke getOnboardAccountBalance(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: paymentService.getAccountBalance()

    Note over Controller,Service: Source branch: for OnboardTransaction tx : postedTxs
    Note over Controller,Service: Source branch: if !principal.hasRole(Role.PASSENGER
    Note over Controller,Service: Source branch: if !principal.hasRole(Role.PASSENGER) || owner == null || owner.getUser(
    Note over Controller,Service: Source branch: if members.size() != 1 || members.stream(
    Note over Controller,Service: Source branch: if principal == null || !principal.isEnabled() || !principal.isAccountNonLocked()
    Note over Controller,Service: Source branch: if tx.getTransactionType(
    Note over Controller,Service: Source branch: if tx.getTransactionType() == TransactionType.PAYMENT
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: OnboardAccountRepository.findById()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    end
```
