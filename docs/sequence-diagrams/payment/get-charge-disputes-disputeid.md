# GET /charge-disputes/{disputeId}

```mermaid
sequenceDiagram
    title GET /charge-disputes/{disputeId} — ChargeDisputeController.getDispute
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ChargeDisputeController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /charge-disputes/{disputeId} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke getDispute(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: disputeService.getDispute()


        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
