# PUT /cruise-plans/{cruiseId}/cabin-rate-proposals/{cabinType}

```mermaid
sequenceDiagram
    title PUT /cruise-plans/{cruiseId}/cabin-rate-proposals/{cabinType} — CabinRateProposalController.save
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CabinRateProposalController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruise-plans/{cruiseId}/cabin-rate-proposals/{cabinType} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke save(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: handoffs.canChange()
        Controller->>Service: handoffs.coordinator()

    Note over Controller,Service: Source branch: if !handoffs.coordinator(cruiseId,actor) || !handoffs.canChange(cruiseId)
    Note over Controller,Service: Source branch: if input.enteredRoomAmountVnd().compareTo(proposal.proposedRoomAmountVnd()
    Note over Controller,Service: Source branch: if proposal.proposedRoomAmountVnd()==null) throw invalid("CABIN_RATE_BASIS_MISSING","Thiếu số đêm hoặc giá tham chiếu."
    Note over Controller,Service: Source branch: if proposal.revision()!=input.expectedRevision()
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
