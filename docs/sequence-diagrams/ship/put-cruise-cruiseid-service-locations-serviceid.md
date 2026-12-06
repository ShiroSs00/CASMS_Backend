# PUT /cruise/{cruiseId}/service-locations/{serviceId}

```mermaid
sequenceDiagram
    title PUT /cruise/{cruiseId}/service-locations/{serviceId} — CruiseServiceLocationController.edit
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseServiceLocationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /cruise/{cruiseId}/service-locations/{serviceId} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke edit(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.edit()

    Note over Controller,Service: Source branch: if !asm(actor)) throw forbidden(
    Note over Controller,Service: Source branch: if !handoffs.mayConfigurePrograms(cruiseId, actor)) throw forbidden(
    Note over Controller,Service: Source branch: if !serviceValid || !deckValid
    Note over Controller,Service: Source branch: if changed != 1
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
