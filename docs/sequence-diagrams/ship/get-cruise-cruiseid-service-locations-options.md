# GET /cruise/{cruiseId}/service-locations/options

```mermaid
sequenceDiagram
    title GET /cruise/{cruiseId}/service-locations/options — CruiseServiceLocationController.options
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruiseServiceLocationController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise/{cruiseId}/service-locations/options + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke options(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.serviceOptions()

    Note over Controller,Service: Source branch: if !asm(actor) || !handoffs.mayConfigurePrograms(cruiseId, actor)) throw forbidden(
    Note over Controller,Service: Source branch: if page < 0 || size < 1 || size > 50 || page > Integer.MAX_VALUE / size
    Note over Controller,Service: Source branch: if search.length() > 200) throw conflict("INVALID_SEARCH", "Từ khóa tối đa 200 ký tự."
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)

    end
```
