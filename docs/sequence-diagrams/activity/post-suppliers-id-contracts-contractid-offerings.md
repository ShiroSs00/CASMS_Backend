# POST /suppliers/{id}/contracts/{contractId}/offerings

```mermaid
sequenceDiagram
    title POST /suppliers/{id}/contracts/{contractId}/offerings — SupplierController.createOffering
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as SupplierController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /suppliers/{id}/contracts/{contractId}/offerings + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke createOffering(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: supplierService.createOffering()

    Note over Controller,Service: Source branch: if !"DRAFT".equals(contractStatus(supplierId, contractId, true))
    Note over Controller,Service: Source branch: if java.util.stream.Stream.of(input.serviceId(), input.activityId(), input.excursionId(), input.workforcePosition()
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
