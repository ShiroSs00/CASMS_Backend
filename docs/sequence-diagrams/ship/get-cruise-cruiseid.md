# GET /cruise/{cruiseId}

```mermaid
sequenceDiagram
    title GET /cruise/{cruiseId} — CruiseController.detail
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise/{cruiseId} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke detail(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.detail()
        Controller->>Service: service.getPublicSellability()
        Controller->>Service: service.requireBookingAgentAssignment()

    Note over Controller,Service: Source branch: for CabinType type : CabinType.values()
    Note over Controller,Service: Source branch: for CruiseTourPackage ctp : ctpList
    Note over Controller,Service: Source branch: if !currentCommercialEligibility
    Note over Controller,Service: Source branch: if !hasCruiseRead || saleState != null
    Note over Controller,Service: Source branch: if !hasInventory || totalAvailableCabinCapacity == 0
    Note over Controller,Service: Source branch: if (!hasCruiseRead || bookingOnly(auth) || saleState != null
    Note over Controller,Service: Source branch: if CruisePlanOperationsAccess.financeOnly(auth)
    Note over Controller,Service: Source branch: if bookingAgentId != null) service.requireBookingAgentAssignment(cruiseId, bookingAgentId
    Note over Controller,Service: Source branch: if cabinOnly && shipId!=null
    Note over Controller,Service: Source branch: if cruise.getCompletionActor() != null
    Note over Controller,Service: Source branch: if cruise.getDepartureActor() != null
    Note over Controller,Service: Source branch: if cruise.getDeparturePort() != null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    end
```
