# POST /cruise/{cruiseId}/service-locations

```mermaid
sequenceDiagram
    title POST /cruise/{cruiseId}/service-locations — CruiseServiceLocationController.propose
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseServiceLocationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /cruise/{cruiseId}/service-locations + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke propose(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.propose()

    Note over Controller,Service: Source branch: if !asm(actor)) throw forbidden(
    Note over Controller,Service: Source branch: if !handoffs.mayConfigurePrograms(cruiseId, actor)) throw forbidden(
    Note over Controller,Service: Source branch: if !validService || !validDeck
    Note over Controller,Service: Source branch: if changed == 0) throw conflict("SERVICE_LOCATION_ALREADY_SENT", "Dịch vụ này đã có đề nghị bố trí."
    Note over Controller,Service: Source branch: if cruise.getStatus() != CruiseStatus.DRAFT || cruise.getShip() == null
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
