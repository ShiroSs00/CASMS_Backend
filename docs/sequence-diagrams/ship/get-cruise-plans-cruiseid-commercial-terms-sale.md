# GET /cruise-plans/{cruiseId}/commercial-terms/sale

```mermaid
sequenceDiagram
    title GET /cruise-plans/{cruiseId}/commercial-terms/sale — CruiseMainflowController.saleTerms
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseMainflowController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise-plans/{cruiseId}/commercial-terms/sale + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke saleTerms(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: saleTerms.read()

    Note over Controller,Service: Source branch: if !Boolean.TRUE.equals(jdbc.queryForObject(PACKAGE_MANAGED_SQL, Boolean.class, id))
    Note over Controller,Service: Source branch: if useFrozen(id,row)
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
