# PUT /suppliers/{id}/contracts/{contractId}/offerings/{offeringId}/stations/{shipId}

```mermaid
sequenceDiagram
    title PUT /suppliers/{id}/contracts/{contractId}/offerings/{offeringId}/stations/{shipId} — SupplierController.saveStation
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as SupplierController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /suppliers/{id}/contracts/{contractId}/offerings/{offeringId}/stations/{shipId} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke saveStation(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: supplierService.saveStation()

    Note over Controller,Service: Source branch: if !"ACTIVE".equals(current.status()
    Note over Controller,Service: Source branch: if changed != 1) throw supplyConflict("STALE_REVISION", "Tải lại station trước khi lưu."
    Note over Controller,Service: Source branch: if input.expectedRevision() == 0
    Note over Controller,Service: Source branch: if supplier.getStatus() == SupplierStatus.ACTIVE
    Note over Controller,Service: Source branch: if supplierRepository.existsBySupplierNameIgnoreCaseAndSupplierIdNot(name, supplierId)
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
