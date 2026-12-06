# POST /suppliers/{id}/contracts/{contractId}/activate

```mermaid
sequenceDiagram
    title POST /suppliers/{id}/contracts/{contractId}/activate — SupplierController.activateContract
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as SupplierController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /suppliers/{id}/contracts/{contractId}/activate + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke activateContract(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: supplierService.activateContract()

    Note over Controller,Service: Source branch: if !"DRAFT".equals(contract.status())
    Note over Controller,Service: Source branch: if contract.engagementType(
    Note over Controller,Service: Source branch: if signedOn.isAfter(today) || contract.validTo().isBefore(today
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
