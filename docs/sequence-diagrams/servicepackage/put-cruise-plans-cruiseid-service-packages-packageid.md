# PUT /cruise-plans/{cruiseId}/service-packages/{packageId}

```mermaid
sequenceDiagram
    title PUT /cruise-plans/{cruiseId}/service-packages/{packageId} — CruiseServiceBundleController.update
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseServiceBundleController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruise-plans/{cruiseId}/service-packages/{packageId} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke update(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.update()

    Note over Controller,Service: Source branch: for var comp : components
    Note over Controller,Service: Source branch: for var comp : resolved
    Note over Controller,Service: Source branch: for var item : inputs
    Note over Controller,Service: Source branch: if !java.util.Set.of("ACTIVE", "INACTIVE", "ARCHIVED").contains(norm)
    Note over Controller,Service: Source branch: if !updating && (input.packageCode() == null || input.packageCode().isBlank())
    Note over Controller,Service: Source branch: if actId == null
    Note over Controller,Service: Source branch: if actRows.isEmpty()
    Note over Controller,Service: Source branch: if approved.isEmpty()
    Note over Controller,Service: Source branch: if comp.capacity() == null || comp.capacity() < 1
    Note over Controller,Service: Source branch: if comp.kind() == ComponentKind.ACTIVITY
    Note over Controller,Service: Source branch: if comp.kind() == ComponentKind.SERVICE
    Note over Controller,Service: Source branch: if existing.isEmpty()) throw new ResourceNotFoundException("Service bundle package", packageId
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```
