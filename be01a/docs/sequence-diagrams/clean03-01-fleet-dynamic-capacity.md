# CLEAN-03: Fleet Lifecycle, 3D Model Binding, Maintenance Blocks, Dynamic Capacity & Capability Governance

```mermaid
sequenceDiagram
    actor ADMIN
    actor SHIP_MANAGER
    actor CRUISE_MANAGER
    participant FleetApi
    participant CruiseApi
    participant RbacAdminApi
    participant PostgreSQL

    ADMIN->>FleetApi: GET /api/ship-models/{id}
    FleetApi->>PostgreSQL: load model detail + versionCount + mappingCompleteness
    FleetApi-->>ADMIN: 200 ModelDetail

    ADMIN->>FleetApi: POST /api/ship-models/{id}/retire
    FleetApi->>PostgreSQL: guard_model_update (no active ships/cruises)
    FleetApi-->>ADMIN: 200 Model(RETIRED)

    ADMIN->>CruiseApi: PATCH /api/cabin-types/{id}
    CruiseApi->>PostgreSQL: update cabin_type name/status with revision check
    CruiseApi-->>ADMIN: 200 CabinType

    ADMIN->>FleetApi: POST /api/fleet-capabilities/{userId}
    FleetApi->>PostgreSQL: grant_fleet_capability SECURITY DEFINER (ADMIN -> active OPS, no self-grant)
    FleetApi-->>ADMIN: 200 FleetCapabilityGrantView

    ADMIN->>FleetApi: DELETE /api/fleet-capabilities/{userId}/{capability}
    FleetApi->>PostgreSQL: revoke_fleet_capability SECURITY DEFINER
    FleetApi-->>ADMIN: 200 FleetCapabilityGrantView

    SHIP_MANAGER->>CruiseApi: PATCH /api/ships/{shipId}/cabins/{cabinId}
    CruiseApi->>PostgreSQL: guard_ship_cabin (blocks committed cruise / active booking)
    CruiseApi-->>SHIP_MANAGER: 200 ShipCabin + affectedDraftCruiseIds

    SHIP_MANAGER->>FleetApi: GET /api/ships/{id}/areas/{areaId}
    FleetApi->>PostgreSQL: load AreaDetail + geometry + placement/POS counts
    FleetApi-->>SHIP_MANAGER: 200 AreaDetail

    SHIP_MANAGER->>FleetApi: GET /api/ships/{id}/model-binding
    FleetApi->>PostgreSQL: load decks + bound areas + bound cabins + binaryAssetAvailable
    FleetApi-->>SHIP_MANAGER: 200 ShipModelBinding

    SHIP_MANAGER->>FleetApi: POST /api/ships/{id}/maintenance-blocks
    FleetApi->>PostgreSQL: guard_fleet_maintenance_block (advisory lock + committed cruise overlap check)
    FleetApi-->>SHIP_MANAGER: 201 MaintenanceBlock (or 409 affectedCruiseIds)

    SHIP_MANAGER->>FleetApi: GET /api/ships/{id}/maintenance-blocks
    FleetApi-->>SHIP_MANAGER: 200 List<MaintenanceBlock>

    SHIP_MANAGER->>FleetApi: POST /api/ships/{id}/maintenance-blocks/{blockId}/cancel
    FleetApi->>PostgreSQL: transition SCHEDULED -> CANCELLED
    FleetApi-->>SHIP_MANAGER: 200 MaintenanceBlock

    CRUISE_MANAGER->>FleetApi: GET /api/ships/availability?departureAt&returnAt
    FleetApi->>PostgreSQL: compute dynamic capacity (ship, cabins, maintenance, cruises)
    FleetApi-->>CRUISE_MANAGER: 200 List<ShipAvailabilityView>

    CRUISE_MANAGER->>FleetApi: GET /api/ships/{id}/availability?departureAt&returnAt
    FleetApi-->>CRUISE_MANAGER: 200 ShipAvailabilityView
```
