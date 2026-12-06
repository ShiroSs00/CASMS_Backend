# GET /cruise-work/{cruiseId}/program-context

```mermaid
sequenceDiagram
    title GET /cruise-work/{cruiseId}/program-context — CruiseWorkHandoffController.programContext
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseWorkHandoffController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise-work/{cruiseId}/program-context + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke programContext(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.programContext()

    Note over Controller,Service: Source branch: if !asm(actor)
    Note over Controller,Service: Source branch: if packageCoverage != null
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
