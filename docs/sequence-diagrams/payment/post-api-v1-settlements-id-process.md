# POST /api/v1/settlements/{id}/process

```mermaid
sequenceDiagram
    title POST /api/v1/settlements/{id}/process — InternationalCruisePaymentController.processSettlement
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as InternationalCruisePaymentController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /api/v1/settlements/{id}/process + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke processSettlement(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: paymentService.processSettlement()

    Note over Controller,Service: Source branch: for OnboardTransaction tx : postedTxs
    Note over Controller,Service: Source branch: if !principal.hasRole(Role.PASSENGER
    Note over Controller,Service: Source branch: if !principal.hasRole(Role.PASSENGER) || owner == null || owner.getUser(
    Note over Controller,Service: Source branch: if amountToCollect.compareTo(outstanding) < 0 && !Boolean.TRUE.equals(request.allowPartialPayment())
    Note over Controller,Service: Source branch: if amountToCollect.compareTo(outstanding) > 0
    Note over Controller,Service: Source branch: if captureAmt.compareTo(maxAuthorized) > 0
    Note over Controller,Service: Source branch: if existing.isPresent()
    Note over Controller,Service: Source branch: if gwResult.successful()
    Note over Controller,Service: Source branch: if gwResult.successful() && saved.getBooking() != null
    Note over Controller,Service: Source branch: if gwResult.uncertainOrTimeout()
    Note over Controller,Service: Source branch: if members.size() != 1 || members.stream(
    Note over Controller,Service: Source branch: if outstanding.signum() == 0
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: FinalSettlementRepository.findById()
            Service->>Repository: FinalSettlementRepository.save()
            Service->>Repository: OnboardAccountRepository.findByIdForUpdate()
            Service->>Repository: OnboardAccountRepository.save()
            Service->>Repository: PaymentRepository.findById()
            Service->>Repository: PaymentRepository.save()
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
