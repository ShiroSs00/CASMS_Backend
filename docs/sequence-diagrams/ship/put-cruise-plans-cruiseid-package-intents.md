# PUT /cruise-plans/{cruiseId}/package-intents

```mermaid
sequenceDiagram
    title PUT /cruise-plans/{cruiseId}/package-intents — CruiseMainflowController.savePackageIntents
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseMainflowController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruise-plans/{cruiseId}/package-intents + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke savePackageIntents(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: selections.saveIntents()

    Note over Controller,Service: Source branch: for UUID templateVersionId : uniqueIds
    Note over Controller,Service: Source branch: if !Boolean.TRUE.equals(valid)
    Note over Controller,Service: Source branch: if currentRev != input.expectedRevision()
    Note over Controller,Service: Source branch: if shipId == null
    Note over Controller,Service: Source branch: if shipRows.isEmpty()
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
