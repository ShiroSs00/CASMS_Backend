# POST /charge-disputes

```mermaid
sequenceDiagram
    title POST /charge-disputes — ChargeDisputeController.createDispute
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ChargeDisputeController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /charge-disputes + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke createDispute(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: disputeService.createDispute()

    Note over Controller,Service: Source branch: if charge.getTransaction(
    Note over Controller,Service: Source branch: if hasActiveDispute
    Note over Controller,Service: Source branch: if request.getDisputedAmount(
    Note over Controller,Service: Source branch: if request.getDisputedAmount().compareTo(charge.getNetAmount()) > 0
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: ChargeDisputeRepository.findByCharge_ChargeIdOrderByReportedAtDesc()
            Service->>Repository: ChargeDisputeRepository.save()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
