# PATCH /api/supplier/me/contracts/{contractId}/rates/{rateId}

```mermaid
sequenceDiagram
    actor Client
    participant Auth as CoreSecurity and JWT
    participant API as CatalogApi
    participant Svc as CommercialCatalog.editRate
    participant Store as CatalogStore and JdbcTemplate
    participant DB as PostgreSQL casms_core
    Client->>Auth: PATCH /api/supplier/me/contracts/{contractId}/rates/{rateId}
    Auth->>DB: Load identity, role, version and supplier binding
    alt Missing or stale session
        Auth-->>Client: 401
    else Current principal
        Auth->>API: Invoke editMyRate
        API->>Svc: Principal, rateId and RateEdit payload with revision
        Note over Svc,DB: Transaction with IAM write lock and offering advisory lock
        Svc->>Store: Check SUPPLIER ownership, ACTIVE contract/offering, capability & revision
        alt Forbidden role or unknown scoped object
            Store-->>Client: 403 or 404
        else Authorized
            alt Unreferenced DIRECT rate
                Svc->>DB: Update rate in-place if no overlap with active APPROVED rates
                DB-->>API: 200 (edit_mode=IN_PLACE)
            else Referenced or LEGACY_APPROVAL rate
                Svc->>DB: Preserve old rate immutable; create bounded future DIRECT successor if non-overlapping
                DB-->>API: 200 (edit_mode=SUCCESSOR_CREATED) or 409 RATE_EDIT_CONFLICT
            end
        end
    end
```
