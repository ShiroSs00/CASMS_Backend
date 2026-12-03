# POST /charge-disputes/{disputeId}/resolve

```mermaid
sequenceDiagram
    title POST /charge-disputes/{disputeId}/resolve — ChargeDisputeController.resolveDispute
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ChargeDisputeController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /charge-disputes/{disputeId}/resolve + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke resolveDispute(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: disputeService.resolveDispute()

    Note over Controller,Service: Source branch: if auth != null && auth.getPrincipal() instanceof CasmsPrincipal principal
    Note over Controller,Service: Source branch: if dispute.getStatus(
    Note over Controller,Service: Source branch: if originalCharge.getTransaction() != null
    Note over Controller,Service: Source branch: if request.getApprovedAmount() != null
    Note over Controller,Service: Source branch: if request.getApprovedAmount().compareTo(BigDecimal.ZERO) < 0
    Note over Controller,Service: Source branch: if request.getApprovedAmount().compareTo(dispute.getDisputedAmount()) > 0
    Note over Controller,Service: Source branch: if request.getResolutionType(
    Note over Controller,Service: Source branch: if staffUserId != null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: ChargeDisputeRepository.save()
            Service->>Repository: OnboardTransactionRepository.save()
            Service->>Repository: UserRepository.findById()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
