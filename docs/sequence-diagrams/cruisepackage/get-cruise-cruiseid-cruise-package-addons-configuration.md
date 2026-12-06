# GET /cruise/{cruiseId}/cruise-package-addons/configuration

```mermaid
sequenceDiagram
    title GET /cruise/{cruiseId}/cruise-package-addons/configuration — CruisePackageAddonController.configuration
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruisePackageAddonController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: GET /cruise/{cruiseId}/cruise-package-addons/configuration + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke configuration(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.configuration()

    Note over Controller,Service: Source branch: for var source : sources
    Note over Controller,Service: Source branch: if !existing.setMaxResults(1).getResultList().isEmpty()
    Note over Controller,Service: Source branch: if !resource.containsKey("can_buy_pre_cruise")) return List.of(Stage.values()
    Note over Controller,Service: Source branch: if Boolean.TRUE.equals(resource.get("can_buy_onboard"))) stages.add(Stage.ONBOARD
    Note over Controller,Service: Source branch: if Boolean.TRUE.equals(resource.get("can_buy_pre_cruise"))
    Note over Controller,Service: Source branch: if auth==null||!(auth.getPrincipal() instanceof CasmsPrincipal actor)||!actor.hasRole(Role.ACTIVITY_SERVICE_MANAGER
    Note over Controller,Service: Source branch: if publishedOnly) existing.setParameter("currentOffer", currentOffer
    Note over Controller,Service: Source branch: if row.get("cutoff_limit")==null
    Note over Controller,Service: Source branch: if rows.isEmpty()) throw error("CRUISE_NOT_FOUND", "Không tìm thấy chuyến khởi hành."
    Note over Controller,Service: Source branch: if rows.size()!=1
    Note over Controller,Service: Source branch: if shipId != null
    Note over Controller,Service: Source branch: if type==CruisePackageContracts.ResourceType.SERVICE&&(row.get("unit_code")==null||row.get("unit_code").toString().isBlank())
        Note over Service,Repository: No @Transactional found on traced service method; repository calls may still join an outer transaction. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        Note over Controller,Repository: No direct repository interaction found in traced method body
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    end
```
