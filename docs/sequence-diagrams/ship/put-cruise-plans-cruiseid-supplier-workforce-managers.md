# PUT /cruise-plans/{cruiseId}/supplier-workforce/managers

```mermaid
sequenceDiagram
    title PUT /cruise-plans/{cruiseId}/supplier-workforce/managers — CruiseSupplierWorkforceController.updateManagers
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseSupplierWorkforceController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruise-plans/{cruiseId}/supplier-workforce/managers + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke updateManagers(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.updateManagers()

    Note over Controller,Service: Source branch: if !canReadSummary(cruiseId, actor)) throw forbidden(
    Note over Controller,Service: Source branch: if !handoffs.coordinator(cruiseId, actor)) throw forbidden(
    Note over Controller,Service: Source branch: if Set.of("FINANCE_OFFICER", "SHIP_MANAGER", "OPERATIONS_MANAGER").contains(role)
    Note over Controller,Service: Source branch: if cruiseStaff == null) throw new IllegalStateException("CruiseStaffService unavailable"
    Note over Controller,Service: Source branch: if jdbc.queryForList("SELECT cruise_id FROM \"Cruise\" WHERE cruise_id=?", UUID.class, cruiseId).isEmpty()
    Note over Controller,Service: Source branch: if mid != null) membersByAssignment.get(aid).add(mid
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```
