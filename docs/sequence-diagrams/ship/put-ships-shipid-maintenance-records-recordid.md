# PUT /ships/{shipId}/maintenance-records/{recordId}

```mermaid
sequenceDiagram
    title PUT /ships/{shipId}/maintenance-records/{recordId} — ShipOperationalRecordController.record
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ShipOperationalRecordController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /ships/{shipId}/maintenance-records/{recordId} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke record(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.record()

    Note over Controller,Service: Source branch: if !request.equals(data)) throw conflict(
    Note over Controller,Service: Source branch: if actor == null || !ships.isManagedBy(shipId, actor)
    Note over Controller,Service: Source branch: if records.isEmpty()) throw conflict(
    Note over Controller,Service: Source branch: if request.documentReferences().stream().map(String::toLowerCase).distinct().count(
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: ShipRepository.findByIdForUpdate()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
