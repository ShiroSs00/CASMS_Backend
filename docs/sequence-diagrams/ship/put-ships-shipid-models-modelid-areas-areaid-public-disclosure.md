# PUT /ships/{shipId}/models/{modelId}/areas/{areaId}/public-disclosure

```mermaid
sequenceDiagram
    title PUT /ships/{shipId}/models/{modelId}/areas/{areaId}/public-disclosure — ShipModelPublicDisclosureController.area
    actor Client
    participant Security as Spring Security / JWT filters
    participant Controller as ShipModelPublicDisclosureController
    participant Service as Resolved application service
    participant Repository as Repository collaborators
    participant DB as Database

    Client->>Security: PUT /ships/{shipId}/models/{modelId}/areas/{areaId}/public-disclosure + request
    alt Authentication or authorization rejected
        Security-->>Client: 401 / 403
    else Request reaches handler
        Security->>Controller: invoke area(...)
        opt Bean validation when handler parameter has @Valid
            Controller->>Controller: Validate request constraints
        end
        Controller->>Service: disclosure.updateArea()

    Note over Controller,Service: Source branch: for var area : manifest.path("areas")) result.put(area.path("id").asText(), area
    Note over Controller,Service: Source branch: if actor == null || !actor.isEnabled() || !actor.isAccountNonLocked() || !actor.hasPermission(permission
    Note over Controller,Service: Source branch: if area != null
    Note over Controller,Service: Source branch: if area != null) detail.put("areaId", area.toString()
    Note over Controller,Service: Source branch: if expected != current.getPublicDisclosureRevision()
    Note over Controller,Service: Source branch: if label != null && label.length() > 200) throw invalid("PUBLIC_LABEL_INVALID", "Tên công khai tối đa 200 ký tự."
    Note over Controller,Service: Source branch: if visibility == ShipModelPublicVisibility.PUBLIC && !validArea(areaNodes(manifest).get(area.getNodeKey()), manifest)
    Note over Controller,Service: Source branch: if visibility == area.getPublicVisibility() && Objects.equals(normalized, area.getPublicLabel())) return describe(current
    Note over Controller,Service: Source branch: if visibility == null || visibility == ShipModelPublicVisibility.PUBLIC && (label == null || label.isBlank()
        Note over Service,Repository: @Transactional present on traced service method. Static trace covers direct service body and immediate helper branches; deeper call paths may need review.
        opt Repository interactions found in traced handler/service code
            Service->>Repository: ShipModelObjectRepository.save()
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
