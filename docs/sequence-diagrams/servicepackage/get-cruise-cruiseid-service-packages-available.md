# GET /cruise/{cruiseId}/service-packages/available

```mermaid
sequenceDiagram
    title GET /cruise/{cruiseId}/service-packages/available — CruiseServiceBundleController.available
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseServiceBundleController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise/{cruiseId}/service-packages/available + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke available(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.listAvailablePublic()

    Note over Controller,Service: Source branch: if rows.isEmpty()) throw new ResourceNotFoundException("Service bundle package", packageId
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```
