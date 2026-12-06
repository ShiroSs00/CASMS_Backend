# DELETE /cruise/{cruiseId}/cruise-package-addons/{offerId}

```mermaid
sequenceDiagram
    title DELETE /cruise/{cruiseId}/cruise-package-addons/{offerId} — CruisePackageAddonController.remove
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as CruisePackageAddonController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: DELETE /cruise/{cruiseId}/cruise-package-addons/{offerId} + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke remove(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: service.remove()

    Note over Controller,Service: Source branch: if !handoffs.mayConfigurePrograms(cruiseId, actor)
    Note over Controller,Service: Source branch: if auth==null||!(auth.getPrincipal() instanceof CasmsPrincipal actor)||!actor.hasRole(Role.ACTIVITY_SERVICE_MANAGER
    Note over Controller,Service: Source branch: if expectedRevision != offer.getRevision()
    Note over Controller,Service: Source branch: if offer == null || !cruiseId.equals(offer.getCruiseId())
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: CruisePackageRepository.find()
            Service->>Repository: CruisePackageRepository.flush()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    end
```
