# GET /cruise-plans/{cruiseId}/supplier-workforce

```mermaid
sequenceDiagram
    title GET /cruise-plans/{cruiseId}/supplier-workforce — CruiseSupplierWorkforceController.summary
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseSupplierWorkforceController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise-plans/{cruiseId}/supplier-workforce + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke summary(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.summary()

    Note over Controller,Service: Source branch: if !canReadSummary(cruiseId, actor)) throw forbidden(
    Note over Controller,Service: Source branch: if Set.of("FINANCE_OFFICER", "SHIP_MANAGER", "OPERATIONS_MANAGER").contains(role)
    Note over Controller,Service: Source branch: if actor == null
    Note over Controller,Service: Source branch: if actor.hasRole(Role.FINANCE_OFFICER
    Note over Controller,Service: Source branch: if actor.hasRole(Role.OPERATIONS_MANAGER
    Note over Controller,Service: Source branch: if actor.hasRole(Role.SHIP_MANAGER
    Note over Controller,Service: Source branch: if handoffs.coordinator(cruiseId, actor)
    Note over Controller,Service: Source branch: if jdbc.queryForList("SELECT cruise_id FROM \"Cruise\" WHERE cruise_id=?", UUID.class, cruiseId).isEmpty()
    Note over Controller,Service: Source branch: if mid != null) membersByAssignment.get(aid).add(mid
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```
