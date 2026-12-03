# GET /payment/guest/folio/account

```mermaid
sequenceDiagram
    title GET /payment/guest/folio/account — GuestPaymentExperienceController.discoverAccount
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as GuestPaymentExperienceController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /payment/guest/folio/account + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke discoverAccount(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: guestPaymentExperienceService.discoverAccount()

    Note over Controller,Service: Source branch: if account == null) throw new ResourceNotFoundException("Onboard account not available"
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: FinalSettlementRepository.findFirstByOnboardAccount_OnboardAccountIdOrderByStartedAtDesc()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```
