# GET /ships/{shipId}/cruise-package-cabin-mapping

```mermaid
sequenceDiagram
    title GET /ships/{shipId}/cruise-package-cabin-mapping — CruisePackageCabinMappingController.view
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruisePackageCabinMappingController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /ships/{shipId}/cruise-package-cabin-mapping + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke view(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.requireVisibleShip()
        Controller->>Service: service.view()

    Note over Controller,Service: Source branch: for var cabin : cabins
    Note over Controller,Service: Source branch: for var category : shipCategories
    Note over Controller,Service: Source branch: if !(restricted ? ships.isManagedBy(shipId, actor.getUserId()) : ships.existsById(shipId))
    Note over Controller,Service: Source branch: if !ships.existsById(shipId))throw error("SHIP_NOT_FOUND","Không tìm thấy tàu cần đối chiếu cabin theo gói."
    Note over Controller,Service: Source branch: if category.cabinType() == null
    Note over Controller,Service: Source branch: if category.cabinType().name().equals(cabin.get("cabin_type")
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: ShipRepository.existsById()
            Service->>Repository: ShipRepository.isManagedBy()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws IllegalStateException; HTTP mapping requires exception-handler review
    end
```
