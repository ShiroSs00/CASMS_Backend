# BE03 combined core API inventory

| Method | Path | Handler | Scope | Sequence |
|---|---|---|---|---|
| POST | /api/admin/users | CoreApi.invite | ADMIN | [post-api-admin-users.md](post-api-admin-users.md) |
| POST | /api/admin/users/{id}/reset | CoreApi.reset | ADMIN | [post-api-admin-users-id-reset.md](post-api-admin-users-id-reset.md) |
| POST | /api/auth/activate | CoreApi.activate | PUBLIC | [post-api-auth-activate.md](post-api-auth-activate.md) |
| POST | /api/auth/login | CoreApi.login | PUBLIC | [post-api-auth-login.md](post-api-auth-login.md) |
| GET | /api/auth/me | CoreApi.me | AUTHENTICATED | [get-api-auth-me.md](get-api-auth-me.md) |
| POST | /api/auth/register | CoreApi.register | PUBLIC | [post-api-auth-register.md](post-api-auth-register.md) |
| GET | /api/internal/ship-activities | CatalogApi.shipActivities | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, SHIP_MANAGER | [get-api-internal-ship-activities.md](get-api-internal-ship-activities.md) |
| POST | /api/internal/ship-activities | CatalogApi.createShipActivity | ACTIVITY_SERVICE_MANAGER | [post-api-internal-ship-activities.md](post-api-internal-ship-activities.md) |
| PATCH | /api/internal/ship-activities/{id} | CatalogApi.editShipActivity | ACTIVITY_SERVICE_MANAGER | [patch-api-internal-ship-activities-id.md](patch-api-internal-ship-activities-id.md) |
| POST | /api/internal/ship-activities/{id}/activate | CatalogApi.activateShipActivity | ACTIVITY_SERVICE_MANAGER | [post-api-internal-ship-activities-id-activate.md](post-api-internal-ship-activities-id-activate.md) |
| POST | /api/internal/ship-activities/{id}/retire | CatalogApi.retireShipActivity | ACTIVITY_SERVICE_MANAGER | [post-api-internal-ship-activities-id-retire.md](post-api-internal-ship-activities-id-retire.md) |
| GET | /api/supplier/me/contracts | CatalogApi.myContracts | SUPPLIER | [get-api-supplier-me-contracts.md](get-api-supplier-me-contracts.md) |
| GET | /api/supplier/me/contracts/{contractId}/rates | CatalogApi.myRates | SUPPLIER | [get-api-supplier-me-contracts-contractid-rates.md](get-api-supplier-me-contracts-contractid-rates.md) |
| POST | /api/supplier/me/contracts/{contractId}/rates | CatalogApi.proposeRate | SUPPLIER | [post-api-supplier-me-contracts-contractid-rates.md](post-api-supplier-me-contracts-contractid-rates.md) |
| GET | /api/supplier/me/menus | CatalogApi.myMenus | SUPPLIER | [get-api-supplier-me-menus.md](get-api-supplier-me-menus.md) |
| POST | /api/supplier/me/menus | CatalogApi.createMenu | SUPPLIER | [post-api-supplier-me-menus.md](post-api-supplier-me-menus.md) |
| GET | /api/supplier/me/menus/{id} | CatalogApi.myMenu | SUPPLIER | [get-api-supplier-me-menus-id.md](get-api-supplier-me-menus-id.md) |
| PATCH | /api/supplier/me/menus/{id} | CatalogApi.editMenu | SUPPLIER | [patch-api-supplier-me-menus-id.md](patch-api-supplier-me-menus-id.md) |
| PUT | /api/supplier/me/menus/{id}/items | CatalogApi.replaceItems | SUPPLIER | [put-api-supplier-me-menus-id-items.md](put-api-supplier-me-menus-id-items.md) |
| POST | /api/supplier/me/menus/{id}/publish | CatalogApi.publishMenu | SUPPLIER | [post-api-supplier-me-menus-id-publish.md](post-api-supplier-me-menus-id-publish.md) |
| POST | /api/supplier/me/menus/{id}/retire | CatalogApi.retireMenu | SUPPLIER | [post-api-supplier-me-menus-id-retire.md](post-api-supplier-me-menus-id-retire.md) |
| POST | /api/supplier/me/menus/{id}/versions | CatalogApi.newVersion | SUPPLIER | [post-api-supplier-me-menus-id-versions.md](post-api-supplier-me-menus-id-versions.md) |
| GET | /api/supplier/me/offerings | CatalogApi.myOfferings | SUPPLIER | [get-api-supplier-me-offerings.md](get-api-supplier-me-offerings.md) |
| POST | /api/supplier/me/offerings | CatalogApi.createOffering | SUPPLIER | [post-api-supplier-me-offerings.md](post-api-supplier-me-offerings.md) |
| GET | /api/supplier/me/offerings/{id} | CatalogApi.myOffering | SUPPLIER | [get-api-supplier-me-offerings-id.md](get-api-supplier-me-offerings-id.md) |
| PATCH | /api/supplier/me/offerings/{id} | CatalogApi.editOffering | SUPPLIER | [patch-api-supplier-me-offerings-id.md](patch-api-supplier-me-offerings-id.md) |
| POST | /api/supplier/me/offerings/{id}/activate | CatalogApi.activateOffering | SUPPLIER | [post-api-supplier-me-offerings-id-activate.md](post-api-supplier-me-offerings-id-activate.md) |
| POST | /api/supplier/me/offerings/{id}/retire | CatalogApi.retireOffering | SUPPLIER | [post-api-supplier-me-offerings-id-retire.md](post-api-supplier-me-offerings-id-retire.md) |
| GET | /api/supplier/me/products | CatalogApi.myProducts | SUPPLIER | [get-api-supplier-me-products.md](get-api-supplier-me-products.md) |
| POST | /api/supplier/me/products | CatalogApi.createProduct | SUPPLIER | [post-api-supplier-me-products.md](post-api-supplier-me-products.md) |
| GET | /api/supplier/me/products/{id} | CatalogApi.myProduct | SUPPLIER | [get-api-supplier-me-products-id.md](get-api-supplier-me-products-id.md) |
| PATCH | /api/supplier/me/products/{id} | CatalogApi.editProduct | SUPPLIER | [patch-api-supplier-me-products-id.md](patch-api-supplier-me-products-id.md) |
| GET | /api/supplier/me/teams | CatalogApi.myTeams | SUPPLIER | [get-api-supplier-me-teams.md](get-api-supplier-me-teams.md) |
| POST | /api/supplier/me/teams | CatalogApi.proposeMyTeam | SUPPLIER | [post-api-supplier-me-teams.md](post-api-supplier-me-teams.md) |
| GET | /api/suppliers | CatalogApi.suppliers | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, SHIP_MANAGER | [get-api-suppliers.md](get-api-suppliers.md) |
| POST | /api/suppliers | CatalogApi.createSupplier | ACTIVITY_SERVICE_MANAGER | [post-api-suppliers.md](post-api-suppliers.md) |
| GET | /api/suppliers/{id} | CatalogApi.supplier | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, SHIP_MANAGER, SUPPLIER | [get-api-suppliers-id.md](get-api-suppliers-id.md) |
| PATCH | /api/suppliers/{id} | CatalogApi.editSupplier | ACTIVITY_SERVICE_MANAGER | [patch-api-suppliers-id.md](patch-api-suppliers-id.md) |
| POST | /api/suppliers/{id}/activate | CatalogApi.activateSupplier | ACTIVITY_SERVICE_MANAGER | [post-api-suppliers-id-activate.md](post-api-suppliers-id-activate.md) |
| PUT | /api/suppliers/{id}/capabilities | CatalogApi.updateCapabilities | ACTIVITY_SERVICE_MANAGER | [put-api-suppliers-id-capabilities.md](put-api-suppliers-id-capabilities.md) |
| GET | /api/suppliers/{id}/contracts | CatalogApi.internalContracts | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER | [get-api-suppliers-id-contracts.md](get-api-suppliers-id-contracts.md) |
| POST | /api/suppliers/{id}/contracts | CatalogApi.createContract | ACTIVITY_SERVICE_MANAGER | [post-api-suppliers-id-contracts.md](post-api-suppliers-id-contracts.md) |
| PATCH | /api/suppliers/{id}/contracts/{contractId} | CatalogApi.editContract | ACTIVITY_SERVICE_MANAGER | [patch-api-suppliers-id-contracts-contractid.md](patch-api-suppliers-id-contracts-contractid.md) |
| POST | /api/suppliers/{id}/contracts/{contractId}/approve | CatalogApi.approveContract | OPERATIONS_MANAGER | [post-api-suppliers-id-contracts-contractid-approve.md](post-api-suppliers-id-contracts-contractid-approve.md) |
| GET | /api/suppliers/{id}/contracts/{contractId}/rates | CatalogApi.internalRates | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER | [get-api-suppliers-id-contracts-contractid-rates.md](get-api-suppliers-id-contracts-contractid-rates.md) |
| POST | /api/suppliers/{id}/contracts/{contractId}/rates/{rateId}/approve | CatalogApi.approveRate | ACTIVITY_SERVICE_MANAGER | [post-api-suppliers-id-contracts-contractid-rates-rateid-approve.md](post-api-suppliers-id-contracts-contractid-rates-rateid-approve.md) |
| POST | /api/suppliers/{id}/contracts/{contractId}/rates/{rateId}/reject | CatalogApi.rejectRate | ACTIVITY_SERVICE_MANAGER | [post-api-suppliers-id-contracts-contractid-rates-rateid-reject.md](post-api-suppliers-id-contracts-contractid-rates-rateid-reject.md) |
| POST | /api/suppliers/{id}/contracts/{contractId}/rates/{rateId}/retire | CatalogApi.retireRate | ACTIVITY_SERVICE_MANAGER | [post-api-suppliers-id-contracts-contractid-rates-rateid-retire.md](post-api-suppliers-id-contracts-contractid-rates-rateid-retire.md) |
| POST | /api/suppliers/{id}/contracts/{contractId}/submit | CatalogApi.submitContract | ACTIVITY_SERVICE_MANAGER | [post-api-suppliers-id-contracts-contractid-submit.md](post-api-suppliers-id-contracts-contractid-submit.md) |
| POST | /api/suppliers/{id}/contracts/{contractId}/terminate | CatalogApi.terminateContract | OPERATIONS_MANAGER | [post-api-suppliers-id-contracts-contractid-terminate.md](post-api-suppliers-id-contracts-contractid-terminate.md) |
| POST | /api/suppliers/{id}/deactivate | CatalogApi.deactivateSupplier | ACTIVITY_SERVICE_MANAGER | [post-api-suppliers-id-deactivate.md](post-api-suppliers-id-deactivate.md) |
| GET | /api/suppliers/{id}/menus | CatalogApi.internalMenus | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, SHIP_MANAGER | [get-api-suppliers-id-menus.md](get-api-suppliers-id-menus.md) |
| GET | /api/suppliers/{id}/menus/{resourceId} | CatalogApi.internalMenu | ACTIVITY_SERVICE_MANAGER | [get-api-suppliers-id-menus-resourceid.md](get-api-suppliers-id-menus-resourceid.md) |
| GET | /api/suppliers/{id}/offerings | CatalogApi.internalOfferings | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, SHIP_MANAGER | [get-api-suppliers-id-offerings.md](get-api-suppliers-id-offerings.md) |
| GET | /api/suppliers/{id}/offerings/{resourceId} | CatalogApi.internalOffering | ACTIVITY_SERVICE_MANAGER | [get-api-suppliers-id-offerings-resourceid.md](get-api-suppliers-id-offerings-resourceid.md) |
| GET | /api/suppliers/{id}/products | CatalogApi.internalProducts | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, SHIP_MANAGER | [get-api-suppliers-id-products.md](get-api-suppliers-id-products.md) |
| GET | /api/suppliers/{id}/products/{resourceId} | CatalogApi.internalProduct | ACTIVITY_SERVICE_MANAGER | [get-api-suppliers-id-products-resourceid.md](get-api-suppliers-id-products-resourceid.md) |
| GET | /api/suppliers/{id}/teams | CatalogApi.internalTeams | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, SHIP_MANAGER | [get-api-suppliers-id-teams.md](get-api-suppliers-id-teams.md) |
| POST | /api/suppliers/{id}/teams | CatalogApi.proposeTeam | ACTIVITY_SERVICE_MANAGER | [post-api-suppliers-id-teams.md](post-api-suppliers-id-teams.md) |
| POST | /api/suppliers/{id}/teams/{teamId}/approve | CatalogApi.approveTeam | OPERATIONS_MANAGER | [post-api-suppliers-id-teams-teamid-approve.md](post-api-suppliers-id-teams-teamid-approve.md) |
| POST | /api/suppliers/{id}/teams/{teamId}/retire | CatalogApi.retireTeam | OPERATIONS_MANAGER | [post-api-suppliers-id-teams-teamid-retire.md](post-api-suppliers-id-teams-teamid-retire.md) |
| GET | /api/ship-models | FleetApi.models | SHIP_MANAGER assigned model | [be03-get-api-ship-models.md](be03-get-api-ship-models.md) |
| POST | /api/ship-models | FleetApi.provisionModel | FLEET_MODEL_PROVISION | [be03-post-api-ship-models.md](be03-post-api-ship-models.md) |
| POST | /api/ship-models/import-bundle | FleetApi.importModelBundle | FLEET_MODEL_PROVISION (ZIP/GLB binary SHA-256 + scene nodes) | [be03-post-api-ship-models-import-bundle.md](be03-post-api-ship-models-import-bundle.md) |
| GET | /api/ship-models/{id}/versions | FleetApi.modelVersions | SHIP_MANAGER assigned model | [be03-get-api-ship-models-id-versions.md](be03-get-api-ship-models-id-versions.md) |
| POST | /api/ship-models/{id}/versions | FleetApi.newModelVersion | FLEET_MODEL_VERSION | [be03-post-api-ship-models-id-versions.md](be03-post-api-ship-models-id-versions.md) |
| POST | /api/ship-models/{id}/versions/import-bundle | FleetApi.importModelVersionBundle | FLEET_MODEL_VERSION (ZIP/GLB binary SHA-256 + scene nodes) | [be03-post-api-ship-models-id-versions-import-bundle.md](be03-post-api-ship-models-id-versions-import-bundle.md) |
| GET | /api/ship-models/{id}/versions/{versionId} | FleetApi.modelVersion | SHIP_MANAGER assigned model | [be03-get-api-ship-models-id-versions-versionid.md](be03-get-api-ship-models-id-versions-versionid.md) |
| GET | /api/ship-models/{id}/versions/{versionId}/asset | FleetApi.modelVersionAsset | Authenticated revision-scoped binary GLB download | [be03-get-api-ship-models-id-versions-versionid-asset.md](be03-get-api-ship-models-id-versions-versionid-asset.md) |
| GET | /api/ships | FleetApi.ships | Assigned ship for SHIP_MANAGER | [be03-get-api-ships.md](be03-get-api-ships.md) |
| POST | /api/ships | FleetApi.provisionShip | SHIP_PROVISION and SHIP_MANAGER_ASSIGN | [be03-post-api-ships.md](be03-post-api-ships.md) |
| GET | /api/ships/{id} | FleetApi.ship | Assigned ship for SHIP_MANAGER | [be03-get-api-ships-id.md](be03-get-api-ships-id.md) |
| PATCH | /api/ships/{id} | FleetApi.editShip | Operational allowlist on assigned ship | [be03-patch-api-ships-id.md](be03-patch-api-ships-id.md) |
| POST | /api/ships/{id}/manager/reassign | FleetApi.reassignManager | SHIP_MANAGER_REASSIGN | [be03-post-api-ships-id-manager-reassign.md](be03-post-api-ships-id-manager-reassign.md) |
| POST | /api/ships/{id}/decommission | FleetApi.decommission | SHIP_DECOMMISSION | [be03-post-api-ships-id-decommission.md](be03-post-api-ships-id-decommission.md) |
| GET | /api/ships/{id}/manager/history | FleetApi.managerHistory | Assignment history | [be03-get-api-ships-id-manager-history.md](be03-get-api-ships-id-manager-history.md) |
| GET | /api/ships/{id}/decks | FleetApi.decks | Assigned ship for SHIP_MANAGER | [be03-get-api-ships-id-decks.md](be03-get-api-ships-id-decks.md) |
| GET | /api/ships/{id}/areas | FleetApi.areas | Assigned ship for SHIP_MANAGER | [be03-get-api-ships-id-areas.md](be03-get-api-ships-id-areas.md) |
| PATCH | /api/ships/{id}/areas/{areaId} | FleetApi.editArea | Operational allowlist on assigned ship | [be03-patch-api-ships-id-areas-areaid.md](be03-patch-api-ships-id-areas-areaid.md) |
| GET | /api/ports | FleetApi.ports | Master geography | [be03-get-api-ports.md](be03-get-api-ports.md) |
| POST | /api/ports | FleetApi.createPort | Register canonical geography | [be03-post-api-ports.md](be03-post-api-ports.md) |
| GET | /api/ports/{id}/destinations | FleetApi.destinations | Master geography | [be03-get-api-ports-id-destinations.md](be03-get-api-ports-id-destinations.md) |
| POST | /api/ports/{id}/destinations | FleetApi.createDestination | Register canonical geography | [be03-post-api-ports-id-destinations.md](be03-post-api-ports-id-destinations.md) |
| GET | /api/supplier/me/offerings/{id}/shore-location | FleetApi.shoreLocation | Current supplier binding | [be03-get-api-supplier-me-offerings-id-shore-location.md](be03-get-api-supplier-me-offerings-id-shore-location.md) |
| PUT | /api/supplier/me/offerings/{id}/shore-location | FleetApi.putShoreLocation | Current supplier binding | [be03-put-api-supplier-me-offerings-id-shore-location.md](be03-put-api-supplier-me-offerings-id-shore-location.md) |
| GET | /api/ships/{id}/offering-placements | FleetApi.onboardPlacements | Assigned ship for SHIP_MANAGER | [be03-get-api-ships-id-offering-placements.md](be03-get-api-ships-id-offering-placements.md) |
| POST | /api/ships/{id}/offering-placements | FleetApi.placeOnboard | Exact offering, model, ship and area | [be03-post-api-ships-id-offering-placements.md](be03-post-api-ships-id-offering-placements.md) |
| GET | /api/ships/{id}/pos-devices | FleetApi.devices | Assigned ship for SHIP_MANAGER | [be03-get-api-ships-id-pos-devices.md](be03-get-api-ships-id-pos-devices.md) |
| POST | /api/ships/{id}/pos-devices | FleetApi.registerDevice | Current assigned ship | [be03-post-api-ships-id-pos-devices.md](be03-post-api-ships-id-pos-devices.md) |
| GET | /api/ships/{id}/pos-devices/{deviceId} | FleetApi.device | Assigned ship for SHIP_MANAGER | [be03-get-api-ships-id-pos-devices-deviceid.md](be03-get-api-ships-id-pos-devices-deviceid.md) |
| PATCH | /api/ships/{id}/pos-devices/{deviceId} | FleetApi.changeDeviceStatus | Current assigned ship | [be03-patch-api-ships-id-pos-devices-deviceid.md](be03-patch-api-ships-id-pos-devices-deviceid.md) |
| GET | /api/ships/{id}/pos-devices/{deviceId}/placements | FleetApi.positionHistory | Assigned ship for SHIP_MANAGER | [be03-get-api-ships-id-pos-devices-deviceid-placements.md](be03-get-api-ships-id-pos-devices-deviceid-placements.md) |
| POST | /api/ships/{id}/pos-devices/{deviceId}/placements | FleetApi.moveDevice | Current assigned ship | [be03-post-api-ships-id-pos-devices-deviceid-placements.md](be03-post-api-ships-id-pos-devices-deviceid-placements.md) |
| GET | /api/ships/{id}/pos-placements/{placementId} | FleetApi.placement | Assigned ship immutable placement lookup | [be03-get-api-ships-id-pos-placements-placementid.md](be03-get-api-ships-id-pos-placements-placementid.md) |
| GET | /api/supplier/me/dashboard | FleetApi.supplierDashboard | Current supplier binding | [be03-get-api-supplier-me-dashboard.md](be03-get-api-supplier-me-dashboard.md) |
| GET | /api/internal/supplier-dashboards | FleetApi.supplierDashboards | Aggregate only | [be03-get-api-internal-supplier-dashboards.md](be03-get-api-internal-supplier-dashboards.md) |
