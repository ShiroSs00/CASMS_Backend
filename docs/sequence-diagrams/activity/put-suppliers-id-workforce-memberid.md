# PUT /suppliers/{id}/workforce/{memberId}

```mermaid
sequenceDiagram
    title PUT /suppliers/{id}/workforce/{memberId} — SupplierController.updateRosterMember
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as SupplierController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /suppliers/{id}/workforce/{memberId} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke updateRosterMember(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: supplierService.updateRosterMember()

    Note over Controller,Service: Source branch: if !current.memberCode().equals(input.memberCode().strip())
    Note over Controller,Service: Source branch: if (input.credentialReference() != null && !hasReference
    Note over Controller,Service: Source branch: if input.expectedRevision() != current.revision()
    Note over Controller,Service: Source branch: if input.status(
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
