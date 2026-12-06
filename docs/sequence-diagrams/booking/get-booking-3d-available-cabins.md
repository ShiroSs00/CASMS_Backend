# GET /booking/3d-available-cabins

```mermaid
sequenceDiagram
    title GET /booking/3d-available-cabins — BookingController.getThreeDimensionalAvailableCabins
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as BookingController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /booking/3d-available-cabins + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke getThreeDimensionalAvailableCabins(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: bookingService.getThreeDimensionalAvailableCabins()
        Controller->>Service: bookingService.requireAssignedCruise()

    Note over Controller,Service: Source branch: for Cabin cabin : cabins
    Note over Controller,Service: Source branch: if approvedRoomRate != null
    Note over Controller,Service: Source branch: if cabin.getCapacity() != null && cabin.getCapacity() > 20
    Note over Controller,Service: Source branch: if cabin.getModelWidth(
    Note over Controller,Service: Source branch: if currentOccupied>0 && "CABIN_ONLY".equals(cruise.getSaleScope()
    Note over Controller,Service: Source branch: if includeModelPlacement
    Note over Controller,Service: Source branch: if mapping != null
    Note over Controller,Service: Source branch: if model != null) res.setModelId(model.getShipModelId()
    Note over Controller,Service: Source branch: if principal != null) bookingService.requireAssignedCruise(cruiseId, principal
    Note over Controller,Service: Source branch: if remaining > 0 && (minCapacity == null || remaining >= minCapacity)
    Note over Controller,Service: Source branch: if rx != null || ry != null || rz != null
    Note over Controller,Service: Source branch: if x != null || y != null || z != null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
