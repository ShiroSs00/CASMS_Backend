# POST /ships/{shipId}/models/{modelId}/public-release/revoke

```mermaid
sequenceDiagram
    title POST /ships/{shipId}/models/{modelId}/public-release/revoke — ShipModelPublicDisclosureController.revoke
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ShipModelPublicDisclosureController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: POST /ships/{shipId}/models/{modelId}/public-release/revoke + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke revoke(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: disclosure.revoke()

    Note over Controller,Service: Source branch: if actor == null || !actor.isEnabled() || !actor.isAccountNonLocked() || !actor.hasPermission(permission
    Note over Controller,Service: Source branch: if area != null
    Note over Controller,Service: Source branch: if area != null) detail.put("areaId", area.toString()
    Note over Controller,Service: Source branch: if current.getPublicReleaseStatus() != ShipModelPublicReleaseStatus.APPROVED
    Note over Controller,Service: Source branch: if current.getPublicReleaseStatus() == ShipModelPublicReleaseStatus.REVOKED) return describe(current
    Note over Controller,Service: Source branch: if expected != current.getPublicDisclosureRevision()
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: ShipModelRepository.save()
            Repository->>DB: Database operation via repository
            DB-->>Repository: Result / persistence outcome
            Repository-->>Service: Result (caller may be Controller for inline repository use)
        end
        Service-->>Controller: Domain result
        Controller-->>Client: HTTP response (verify DTO and status)
    Note over Service,Client: Source throws AccessDeniedException; HTTP mapping requires exception-handler review
    Note over Service,Client: Source throws BusinessException; HTTP mapping requires exception-handler review
    end
```
