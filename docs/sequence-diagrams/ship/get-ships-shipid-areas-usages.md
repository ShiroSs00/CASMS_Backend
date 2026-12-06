# GET /ships/{shipId}/areas/usages

```mermaid
sequenceDiagram
    title GET /ships/{shipId}/areas/usages — ShipAreaUsageController.list
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ShipAreaUsageController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /ships/{shipId}/areas/usages + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke list(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Note over Controller: Handler contains inline logic; no application service invocation detected
        Controller->>Repository: ShipModelRepository.existsByShipModelIdAndShip_ShipId()
    Note over Controller,Service: Source branch: if !models.existsByShipModelIdAndShip_ShipId(shipModelId, shipId)
    Note over Controller,Service: Source branch: if shipModelId != null
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
        Controller->>Repository: ShipModelRepository.existsByShipModelIdAndShip_ShipId()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end

        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws ResourceNotFoundException; HTTP mapping requires exception-handler review
    end
```
