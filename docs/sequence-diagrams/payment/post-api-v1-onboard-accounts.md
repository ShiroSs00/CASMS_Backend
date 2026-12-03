# POST /api/v1/onboard-accounts

```mermaid
sequenceDiagram
    title POST /api/v1/onboard-accounts — InternationalCruisePaymentController.createOnboardAccount
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as InternationalCruisePaymentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /api/v1/onboard-accounts + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke createOnboardAccount(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: paymentService.createOrActivateAccount()

    Note over Controller,Service: Source branch: if account.getActivatedAt() == null
    Note over Controller,Service: Source branch: if account.getStatus() == null
    Note over Controller,Service: Source branch: if activate
    Note over Controller,Service: Source branch: if principal != null && principal.getUser() != null
    Note over Controller,Service: Source branch: if request.baseCurrency() != null && !request.baseCurrency().isBlank(
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruiseRepository.findById()
            Service->>Repository: OnboardAccountMemberRepository.findByOnboardAccount_OnboardAccountId()
            Service->>Repository: OnboardAccountMemberRepository.save()
            Service->>Repository: OnboardAccountRepository.findByCruise_CruiseIdAndPrimaryPassenger_PassengerId()
            Service->>Repository: OnboardAccountRepository.save()
            Service->>Repository: PassengerRepository.findById()
            Service->>Repository: SpendingLimitRepository.save()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
