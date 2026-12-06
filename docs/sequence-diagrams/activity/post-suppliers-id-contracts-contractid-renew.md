# POST /suppliers/{id}/contracts/{contractId}/renew

```mermaid
sequenceDiagram
    title POST /suppliers/{id}/contracts/{contractId}/renew — SupplierController.renewContract
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as SupplierController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /suppliers/{id}/contracts/{contractId}/renew + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke renewContract(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: supplierService.renewContract()

    Note over Controller,Service: Source branch: if !List.of("ACTIVE","EXPIRED").contains(prior.status())
    Note over Controller,Service: Source branch: if !Objects.equals(latest, prior.version())
    Note over Controller,Service: Source branch: if !input.validFrom().isAfter(prior.validTo()) || input.validTo().isBefore(input.validFrom())
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
