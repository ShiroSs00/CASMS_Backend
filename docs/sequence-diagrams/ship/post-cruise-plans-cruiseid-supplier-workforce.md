# POST /cruise-plans/{cruiseId}/supplier-workforce

```mermaid
sequenceDiagram
    title POST /cruise-plans/{cruiseId}/supplier-workforce — CruiseSupplierWorkforceController.select
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseSupplierWorkforceController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruise-plans/{cruiseId}/supplier-workforce + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke select(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.select()

    Note over Controller,Service: Source branch: for UUID member : ordered
    Note over Controller,Service: Source branch: if !handoffs.coordinator(cruise,actor)) throw forbidden(
    Note over Controller,Service: Source branch: if !matching
    Note over Controller,Service: Source branch: if duty==Duty.CAPTAIN && members.size()!=1
    Note over Controller,Service: Source branch: if e.getMostSpecificCause() instanceof java.sql.SQLException sql && "23P01".equals(sql.getSQLState())
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
