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
| PATCH | /api/supplier/me/contracts/{contractId}/rates/{rateId} | CatalogApi.editMyRate | SUPPLIER | [patch-api-supplier-me-contracts-contractid-rates-rateid.md](patch-api-supplier-me-contracts-contractid-rates-rateid.md) |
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
| GET | /api/ships/{id}/offering-placement-candidates | FleetApi.onboardPlacementCandidates | ASM onboard placement candidate selector | [be03-get-api-ships-id-offering-placement-candidates.md](be03-get-api-ships-id-offering-placement-candidates.md) |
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
| GET | /api/cabin-types | OPERATIONS_MANAGER / SHIP_MANAGER / CRUISE_MANAGER | [be04-01-listcabintypes.md](be04-01-listcabintypes.md) |
| POST | /api/cabin-types | OPERATIONS_MANAGER | [be04-02-createcabintype.md](be04-02-createcabintype.md) |
| GET | /api/ships/{shipId}/cabins | OPERATIONS_MANAGER / SHIP_MANAGER / CRUISE_MANAGER | [be04-03-listshipcabins.md](be04-03-listshipcabins.md) |
| POST | /api/ships/{shipId}/cabins | OPERATIONS_MANAGER | [be04-04-createshipcabin.md](be04-04-createshipcabin.md) |
| GET | /api/regulations | OPERATIONS_MANAGER / SHIP_MANAGER / CRUISE_MANAGER | [be04-05-listregulations.md](be04-05-listregulations.md) |
| POST | /api/regulations | OPERATIONS_MANAGER | [be04-06-createregulation.md](be04-06-createregulation.md) |
| GET | /api/cruise-templates | OPERATIONS_MANAGER / CRUISE_MANAGER | [be04-07-listtemplates.md](be04-07-listtemplates.md) |
| POST | /api/cruise-templates | CRUISE_MANAGER | [be04-08-createtemplate.md](be04-08-createtemplate.md) |
| GET | /api/cruises | OPERATIONS_MANAGER / SHIP_MANAGER / CRUISE_MANAGER | [be04-09-listcruises.md](be04-09-listcruises.md) |
| GET | /api/cruises/summary | OPERATIONS_MANAGER / SHIP_MANAGER / CRUISE_MANAGER / ASM / STAFF_MANAGER / FINANCE_OFFICER | [be03-get-api-cruises-summary.md](be03-get-api-cruises-summary.md) |
| POST | /api/cruises | OPERATIONS_MANAGER | [be04-10-createcruise.md](be04-10-createcruise.md) |
| GET | /api/cruises/{id} | OPERATIONS_MANAGER / SHIP_MANAGER / CRUISE_MANAGER | [be04-11-getcruise.md](be04-11-getcruise.md) |
| PUT | /api/cruises/{id}/ports | OPERATIONS_MANAGER | [be04-12-putports.md](be04-12-putports.md) |
| PUT | /api/cruises/{id}/cabin-prices | OPERATIONS_MANAGER | [be04-13-putcabinprice.md](be04-13-putcabinprice.md) |
| GET | /api/cruises/{id}/cabins | OPERATIONS_MANAGER / SHIP_MANAGER / CRUISE_MANAGER | [be04-14-listcruisecabins.md](be04-14-listcruisecabins.md) |
| PUT | /api/cruises/{id}/manager | OPERATIONS_MANAGER (CM/STAFF_MANAGER), CRUISE_MANAGER (ASM) — returns `managerUsername` | [be04-15-assignmanager.md](be04-15-assignmanager.md) |
| PUT | /api/cruises/{id}/teams | OPERATIONS_MANAGER | [be04-16-assignteam.md](be04-16-assignteam.md) |
| PUT | /api/cruises/{id}/teams/batch | OPERATIONS_MANAGER | [be04-16-assignteam.md](be04-16-assignteam.md) |
| POST | /api/cruises/{id}/offerings | OPERATIONS_MANAGER | [be04-17-addoffering.md](be04-17-addoffering.md) |
| POST | /api/cruises/{id}/offerings/{offeringId}/windows | OPERATIONS_MANAGER | [be04-18-addofferingwindow.md](be04-18-addofferingwindow.md) |
| POST | /api/cruises/{id}/packages | OPERATIONS_MANAGER | [be04-19-createpackage.md](be04-19-createpackage.md) |
| POST | /api/cruises/{id}/costs | OPERATIONS_MANAGER | [be04-20-addoperationcost.md](be04-20-addoperationcost.md) |
| GET | /api/cruises/{id}/inspection | OPERATIONS_MANAGER / SHIP_MANAGER / CRUISE_MANAGER | [be04-21-getinspection.md](be04-21-getinspection.md) |
| PUT | /api/cruises/{id}/inspection/items | SHIP_MANAGER / OPERATIONS_MANAGER | [be04-22-upsertinspectionitem.md](be04-22-upsertinspectionitem.md) |
| GET | /api/cruises/{id}/readiness | OPERATIONS_MANAGER / SHIP_MANAGER / CRUISE_MANAGER | [be04-23-readiness.md](be04-23-readiness.md) |
| POST | /api/cruises/{id}/submit | OPERATIONS_MANAGER | [be04-24-submit.md](be04-24-submit.md) |
| POST | /api/cruises/{id}/approve | OPERATIONS_MANAGER (distinct checker) | [be04-25-approve.md](be04-25-approve.md) |
| POST | /api/cruises/{id}/reject | OPERATIONS_MANAGER | [be04-26-reject.md](be04-26-reject.md) |
| POST | /api/cruises/{id}/cancel | OPERATIONS_MANAGER | [be04-27-cancel.md](be04-27-cancel.md) |
| POST | /api/cruises/{id}/sale/open | OPERATIONS_MANAGER | [be04-28-opensale.md](be04-28-opensale.md) |
| POST | /api/cruises/{id}/sale/suspend | OPERATIONS_MANAGER | [be04-29-suspendsale.md](be04-29-suspendsale.md) |
| POST | /api/cruises/{id}/sale/close | OPERATIONS_MANAGER | [be04-30-closesale.md](be04-30-closesale.md) |
| POST | /api/cruises/{id}/economics | OPERATIONS_MANAGER / CRUISE_MANAGER | [be04-31-economics.md](be04-31-economics.md) |
| GET | /api/public/cruises | PUBLIC (anonymous + authenticated) | [be04-32-publiccruises.md](be04-32-publiccruises.md) |
| GET | /api/public/cruises/{id} | PUBLIC (anonymous + authenticated) | [be04-33-publiccruise.md](be04-33-publiccruise.md) |
| POST | /api/public/cruises/{id}/quote | PUBLIC (anonymous + authenticated) | [be05-01-quote.md](be05-01-quote.md) |
| POST | /api/bookings | PASSENGER | [be05-02-createbooking.md](be05-02-createbooking.md) |
| GET | /api/bookings/me | PASSENGER | [be05-03-mybookings.md](be05-03-mybookings.md) |
| GET | /api/bookings/{id} | PASSENGER (own) / OPERATIONS_MANAGER / ACTIVITY_SERVICE_MANAGER / SHIP_MANAGER (own ship) | [be05-04-getbooking.md](be05-04-getbooking.md) |
| POST | /api/bookings/{id}/cancel | PASSENGER (own unpaid) / OPERATIONS_MANAGER (unpaid) | [be05-05-cancelbooking.md](be05-05-cancelbooking.md) |
| GET | /api/bookings/{id}/entitlements | PASSENGER (own) / OPERATIONS_MANAGER / ACTIVITY_SERVICE_MANAGER | [be05-06-bookingentitlements.md](be05-06-bookingentitlements.md) |
| POST | /api/payments/sepay/webhook | SEPAY_WEBHOOK (Apikey) | [be05-07-sepaywebhook.md](be05-07-sepaywebhook.md) |
| POST | /api/internal/bookings/expire-holds | OPERATIONS_MANAGER | [be05-08-expireholds.md](be05-08-expireholds.md) |
| GET | /api/internal/cruises/{id}/bookings | OPERATIONS_MANAGER / ACTIVITY_SERVICE_MANAGER / SHIP_MANAGER (own ship) | [be05-09-cruisebookings.md](be05-09-cruisebookings.md) |
| GET | /api/internal/cruises/{id}/finance-summary | OPERATIONS_MANAGER / ACTIVITY_SERVICE_MANAGER | [be05-10-financesummary.md](be05-10-financesummary.md) |
| GET | /api/internal/payment-reconciliations | OPERATIONS_MANAGER | [be05-11-reconciliations.md](be05-11-reconciliations.md) |
| GET | /api/supplier/me/cruises/{cruiseId}/service-demand | SUPPLIER (own tenant) | [be05-12-supplierdemand.md](be05-12-supplierdemand.md) |
| GET | /api/ports/{id} | Get maritime port metadata and coordinates | [itx-01-getport.md](itx-01-getport.md) |
| PATCH | /api/ports/{id} | Update maritime port coordinates, kind, status and provenance | [itx-02-patchport.md](itx-02-patchport.md) |
| GET | /api/route-legs | List directional versioned route legs | [itx-03-listroutelegs.md](itx-03-listroutelegs.md) |
| POST | /api/route-legs | Create directional versioned route leg with provenance | [itx-04-createrouteleg.md](itx-04-createrouteleg.md) |
| POST | /api/route-legs/{id}/retire | Retire route leg version | [itx-05-retirerouteleg.md](itx-05-retirerouteleg.md) |
| POST | /api/cruise-templates/{id}/versions | Create immutable cruise template version with stops and legs (CRUISE_MANAGER only; rejects RETIRED template) | [itx-06-createtemplateversion.md](itx-06-createtemplateversion.md) |
| POST | /api/cruise-templates/{id}/materialize-preview | Preview materialized timeline from template, ship and departure | [itx-07-materializetemplatepreview.md](itx-07-materializetemplatepreview.md) |
| GET | /api/cruises/{id}/itinerary | Get cruise stops, legs and feasibility evaluation | [itx-08-cruiseitinerary.md](itx-08-cruiseitinerary.md) |
| POST | /api/cruises/{id}/itinerary/insert-stop-preview | Preview inserting stop B between A and C with KEEP and SHIFT options | [itx-09-insertstoppreview.md](itx-09-insertstoppreview.md) |
| POST | /api/cruises/{id}/itinerary/preview | Read-only itinerary impact preview with before/after diff | [itx-10-previewitinerary.md](itx-10-previewitinerary.md) |
| PUT | /api/cruises/{id}/itinerary | Atomically commit itinerary changes preserving stable stop IDs | [itx-11-commititinerary.md](itx-11-commititinerary.md) |
| PUT | /api/supplier/me/offerings/{offeringId}/shore-terms | Upsert supplier shore tour duration basis, transfer and availability | [itx-12-upsertshoreterms.md](itx-12-upsertshoreterms.md) |
| GET | /api/cruises/{id}/stops/{stopId}/eligible-activities | List eligible and rejected shore tours for stop with reasons | [itx-13-eligibleactivities.md](itx-13-eligibleactivities.md) |
| POST | /api/cruises/{id}/offering-window-preview | Read-only offering window feasibility and area conflict preview | [itx-14-previewofferingwindow.md](itx-14-previewofferingwindow.md) |
| GET | /api/cruises/{id}/weather-references | List weather references for cruise | [itx-15-weatherreferences.md](itx-15-weatherreferences.md) |
| POST | /api/cruises/{id}/weather-references/refresh | Refresh weather references from provider adapter | [itx-16-refreshweatherreferences.md](itx-16-refreshweatherreferences.md) |
| GET | /api/cruises/{id}/weather-reviews | List human weather impact reviews | [itx-17-weatherreviews.md](itx-17-weatherreviews.md) |
| POST | /api/cruises/{id}/weather-reviews | Record human weather impact review decision | [itx-18-createweatherreview.md](itx-18-createweatherreview.md) |
| GET | /api/inspection-checklist-templates | List versioned T-3 inspection checklist templates | [itx-19-listchecklisttemplates.md](itx-19-listchecklisttemplates.md) |
| POST | /api/inspection-checklist-templates | Create versioned T-3 inspection checklist template | [itx-20-createchecklisttemplate.md](itx-20-createchecklisttemplate.md) |
| PUT | /api/admin/users/{id}/role | RbacAdminApi.changeRole | ADMIN | [rbac-01-change-role.md](rbac-01-change-role.md) |
| GET | /api/cruises/{id}/assignments | CruiseApi.listAssignments | OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, FINANCE_OFFICER | [rbac-02-cruise-assignments.md](rbac-02-cruise-assignments.md) |
| GET | /api/cruises/{id}/departure-readiness | Evaluate cruise departure readiness | [be06-01-departurereadiness.md](be06-01-departurereadiness.md) |
| POST | /api/cruises/{id}/start | Start cruise (APPROVED -> IN_PROGRESS) | [be06-02-startcruise.md](be06-02-startcruise.md) |
| POST | /api/cruises/{id}/complete | Complete cruise (IN_PROGRESS -> COMPLETED) | [be06-03-completecruise.md](be06-03-completecruise.md) |
| POST | /api/cruises/{id}/passengers/{passengerId}/check-in | Check in confirmed booking passenger | [be06-04-checkin.md](be06-04-checkin.md) |
| POST | /api/bookings/{id}/passengers/{passengerId}/qr | Issue or rotate per-passenger opaque QR credential | [be06-05-issueqr.md](be06-05-issueqr.md) |
| POST | /api/bookings/{id}/passengers/{passengerId}/qr/revoke | Revoke passenger QR credential | [be06-06-revokeqr.md](be06-06-revokeqr.md) |
| POST | /api/ships/{shipId}/pos-devices/{deviceId}/credentials | Provision or rotate POS device credential | [be06-07-provisiondevicecredential.md](be06-07-provisiondevicecredential.md) |
| POST | /api/ships/{shipId}/pos-devices/{deviceId}/credentials/revoke | Revoke POS device credential | [be06-08-revokedevicecredential.md](be06-08-revokedevicecredential.md) |
| POST | /api/pos/service-usage | Record POS service usage event with historical placement ref | [be06-09-recordserviceusage.md](be06-09-recordserviceusage.md) |
| POST | /api/pos/service-usage/{usageId}/reverse | Record append-only service usage reversal | [be06-10-reverseserviceusage.md](be06-10-reverseserviceusage.md) |
| POST | /api/cruises/{id}/attendance | Record onboard or onshore activity attendance | [be06-11-recordattendance.md](be06-11-recordattendance.md) |
| POST | /api/offline/sessions | Create scoped offline sync session | [be06-12-createofflinesession.md](be06-12-createofflinesession.md) |
| POST | /api/offline/sync-batch | Synchronize offline event batch idempotently | [be06-13-syncofflinebatch.md](be06-13-syncofflinebatch.md) |
| PUT | /api/cruises/{id}/costs/{costId}/actual | Update operational actual cost without mutating estimate | [be06-14-updateactualcost.md](be06-14-updateactualcost.md) |
| GET | /api/cruises/{id}/usage-metrics | Get service usage utilization and financial snapshot metrics | [be06-15-usagemetrics.md](be06-15-usagemetrics.md) |
| GET | /api/cruises/{id}/settlement-handoff | Get BE07 settlement handoff summary | [be06-16-settlementhandoff.md](be06-16-settlementhandoff.md) |
| POST | /api/cruises/{id}/stops/{stopId}/actual-events | Record actual stop arrival/disembark/return/departure event (assigned STAFF_MANAGER only; stop-type sequence enforced) | [be06-17-recordactualstopevent.md](be06-17-recordactualstopevent.md) |
| GET | /api/cruises/{id}/actual-itinerary | List actual stop events for cruise | [be06-18-actualitinerary.md](be06-18-actualitinerary.md) |
| GET | /api/ships/{shipId}/pos-devices/{deviceId}/offering-scope | Get authorized offering scope assigned to POS device | [be06-19-setdeviceofferingscope.md](be06-19-setdeviceofferingscope.md) |
| PUT | /api/ships/{shipId}/pos-devices/{deviceId}/offering-scope | Assign authorized offering scope to POS device | [be06-19-setdeviceofferingscope.md](be06-19-setdeviceofferingscope.md) |
| POST | /api/cruises/{cruiseId}/costs/{costId}/submit-actual | ReportingSettlementApi.submitActualCost | OPERATIONS_MANAGER | [be07-01-submit-actual-cost.md](be07-01-submit-actual-cost.md) |
| POST | /api/cruises/{cruiseId}/costs/{costId}/verify | ReportingSettlementApi.verifyActualCost | FINANCE_OFFICER | [be07-02-verify-actual-cost.md](be07-02-verify-actual-cost.md) |
| POST | /api/cruises/{cruiseId}/costs/{costId}/return | ReportingSettlementApi.returnActualCost | FINANCE_OFFICER | [be07-03-return-actual-cost.md](be07-03-return-actual-cost.md) |
| POST | /api/internal/finance/cruises/{cruiseId}/settlements/generate | ReportingSettlementApi.generateSettlements | FINANCE_OFFICER | [be07-04-generate-settlements.md](be07-04-generate-settlements.md) |
| GET | /api/internal/finance/settlements | ReportingSettlementApi.listSettlements | FINANCE_OFFICER, OPERATIONS_MANAGER, SUPPLIER | [be07-05-list-settlements.md](be07-05-list-settlements.md) |
| GET | /api/internal/finance/settlements/{id} | ReportingSettlementApi.getSettlement | FINANCE_OFFICER, OPERATIONS_MANAGER, SUPPLIER | [be07-06-get-settlement.md](be07-06-get-settlement.md) |
| POST | /api/internal/finance/settlements/{id}/finalize | ReportingSettlementApi.finalizeSettlement | FINANCE_OFFICER | [be07-07-finalize-settlement.md](be07-07-finalize-settlement.md) |
| POST | /api/internal/finance/settlements/{id}/payments | ReportingSettlementApi.recordSettlementPayment | FINANCE_OFFICER | [be07-08-record-settlement-payment.md](be07-08-record-settlement-payment.md) |
| POST | /api/internal/finance/settlements/{id}/adjustments | ReportingSettlementApi.addSettlementAdjustment | FINANCE_OFFICER | [be07-09-add-settlement-adjustment.md](be07-09-add-settlement-adjustment.md) |
| GET | /api/internal/finance/dashboard | ReportingSettlementApi.financeDashboard | FINANCE_OFFICER | [be07-10-finance-dashboard.md](be07-10-finance-dashboard.md) |
| GET | /api/internal/finance/suppliers/{supplierId}/statement | ReportingSettlementApi.supplierStatement | FINANCE_OFFICER, SUPPLIER | [be07-11-supplier-statement.md](be07-11-supplier-statement.md) |
| GET | /api/internal/finance/supplier-payables | ReportingSettlementApi.supplierPayables | FINANCE_OFFICER | [be07-12-supplier-payables.md](be07-12-supplier-payables.md) |
| GET | /api/internal/suppliers/{supplierId}/dashboard | ReportingSettlementApi.asmSupplierDashboard | ACTIVITY_SERVICE_MANAGER | [be07-13-asm-supplier-dashboard.md](be07-13-asm-supplier-dashboard.md) |
| GET | /api/supplier/me/analytics | ReportingSettlementApi.ownSupplierAnalytics | SUPPLIER | [be07-14-supplier-me-analytics.md](be07-14-supplier-me-analytics.md) |
| GET | /api/dashboards/cruise-manager | ReportingSettlementApi.cruiseManagerDashboard | CRUISE_MANAGER | [be07-15-cruise-manager-dashboard.md](be07-15-cruise-manager-dashboard.md) |
| GET | /api/dashboards/operations | ReportingSettlementApi.operationsDashboard | OPERATIONS_MANAGER | [be07-16-operations-dashboard.md](be07-16-operations-dashboard.md) |
| GET | /api/dashboards/ship-manager | ReportingSettlementApi.shipManagerDashboard | SHIP_MANAGER | [be07-17-ship-manager-dashboard.md](be07-17-ship-manager-dashboard.md) |
| GET | /api/dashboards/staff-manager | ReportingSettlementApi.staffManagerDashboard | STAFF_MANAGER | [be07-18-staff-manager-dashboard.md](be07-18-staff-manager-dashboard.md) |
| GET | /api/dashboards/admin | ReportingSettlementApi.adminDashboard | ADMIN | [be07-19-admin-dashboard.md](be07-19-admin-dashboard.md) |
| GET | /api/passenger/me/workspace | ReportingSettlementApi.passengerWorkspace | PASSENGER | [be07-20-passenger-workspace.md](be07-20-passenger-workspace.md) |
| GET | /api/admin/users | RbacAdminApi.listUsers | ADMIN | [clean01-01-list-users.md](clean01-01-list-users.md) |
| POST | /api/admin/users/{id}/disable | RbacAdminApi.disableUser | ADMIN | [clean01-02-disable-user.md](clean01-02-disable-user.md) |
| POST | /api/admin/users/{id}/enable | RbacAdminApi.enableUser | ADMIN | [clean01-03-enable-user.md](clean01-03-enable-user.md) |
| GET | /api/assignments/candidates | RbacAdminApi.assignmentCandidates | CRUISE_MANAGER (ASM), OPERATIONS_MANAGER (CM/SM/STAFF) | [rbac-r2-01-assignment-candidates.md](rbac-r2-01-assignment-candidates.md) |
| GET | /api/ship-models/{id} | FleetApi.modelDetail | ADMIN, OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER (scoped), STAFF_MANAGER | [clean03-01-fleet-dynamic-capacity.md](clean03-01-fleet-dynamic-capacity.md) |
| POST | /api/ship-models/{id}/retire | FleetApi.retireModel | ADMIN | [clean03-01-fleet-dynamic-capacity.md](clean03-01-fleet-dynamic-capacity.md) |
| GET | /api/ships/availability | FleetApi.shipsAvailability | CRUISE_MANAGER, OPERATIONS_MANAGER, SHIP_MANAGER (own) | [clean03-01-fleet-dynamic-capacity.md](clean03-01-fleet-dynamic-capacity.md) |
| GET | /api/ships/{id}/availability | FleetApi.shipAvailability | OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER (own), STAFF_MANAGER (assigned), FINANCE_OFFICER | [clean03-01-fleet-dynamic-capacity.md](clean03-01-fleet-dynamic-capacity.md) |
| GET | /api/ships/{id}/model-binding | FleetApi.shipModelBinding | OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER (own), STAFF_MANAGER (assigned), FINANCE_OFFICER | [clean03-01-fleet-dynamic-capacity.md](clean03-01-fleet-dynamic-capacity.md) |
| GET | /api/ships/{id}/maintenance-blocks | FleetApi.maintenanceBlocks | OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER (own), STAFF_MANAGER (assigned), FINANCE_OFFICER | [clean03-01-fleet-dynamic-capacity.md](clean03-01-fleet-dynamic-capacity.md) |
| POST | /api/ships/{id}/maintenance-blocks | FleetApi.createMaintenanceBlock | SHIP_MANAGER (assigned) | [clean03-01-fleet-dynamic-capacity.md](clean03-01-fleet-dynamic-capacity.md) |
| POST | /api/ships/{id}/maintenance-blocks/{blockId}/cancel | FleetApi.cancelMaintenanceBlock | SHIP_MANAGER (assigned) | [clean03-01-fleet-dynamic-capacity.md](clean03-01-fleet-dynamic-capacity.md) |
| GET | /api/ships/{id}/areas/{areaId} | FleetApi.areaDetail | OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER (own), STAFF_MANAGER (assigned), FINANCE_OFFICER | [clean03-01-fleet-dynamic-capacity.md](clean03-01-fleet-dynamic-capacity.md) |
| PATCH | /api/cabin-types/{id} | CruiseApi.updateCabinType | ADMIN | [clean03-01-fleet-dynamic-capacity.md](clean03-01-fleet-dynamic-capacity.md) |
| PATCH | /api/ships/{shipId}/cabins/{cabinId} | CruiseApi.updateShipCabin | SHIP_MANAGER (assigned) | [clean03-01-fleet-dynamic-capacity.md](clean03-01-fleet-dynamic-capacity.md) |
| POST | /api/fleet-capabilities/{userId} | FleetApi.grantFleetCapability | ADMIN | [clean03-01-fleet-dynamic-capacity.md](clean03-01-fleet-dynamic-capacity.md) |
| DELETE | /api/fleet-capabilities/{userId}/{capability} | FleetApi.revokeFleetCapability | ADMIN | [clean03-01-fleet-dynamic-capacity.md](clean03-01-fleet-dynamic-capacity.md) |
| GET | /api/cruise-templates/{id} | ItineraryApi.getTemplate | OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| GET | /api/cruise-templates/{id}/versions | ItineraryApi.listTemplateVersions | OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| GET | /api/cruise-templates/{id}/versions/{versionId} | ItineraryApi.getTemplateVersion | OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| GET | /api/offerings/{offeringId}/shore-terms | ItineraryApi.getShoreTerms | OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, SUPPLIER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| GET | /api/cruises/{id}/offerings | CruiseApi.listOfferings | OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, FINANCE_OFFICER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| GET | /api/cruises/{id}/offerings/{offeringId} | CruiseApi.getOffering | OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, FINANCE_OFFICER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| PATCH | /api/cruises/{id}/offerings/{offeringId} | CruiseApi.updateOffering | CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| DELETE | /api/cruises/{id}/offerings/{offeringId} | CruiseApi.deleteOffering | CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| GET | /api/cruises/{id}/windows | CruiseApi.listWindows | OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, FINANCE_OFFICER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| PATCH | /api/cruises/{id}/windows/{windowId} | CruiseApi.updateOfferingWindow | CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| DELETE | /api/cruises/{id}/windows/{windowId} | CruiseApi.deleteOfferingWindow | CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| GET | /api/cruises/{id}/packages | CruiseApi.listPackages | OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, FINANCE_OFFICER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| GET | /api/cruises/{id}/packages/{packageId} | CruiseApi.getPackage | OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, FINANCE_OFFICER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| PATCH | /api/cruises/{id}/packages/{packageId} | CruiseApi.updatePackage | CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| DELETE | /api/cruises/{id}/packages/{packageId} | CruiseApi.deletePackage | CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| GET | /api/cruises/{id}/costs | CruiseApi.listCosts | OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, FINANCE_OFFICER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| GET | /api/cruises/{id}/costs/{costId} | CruiseApi.getCost | OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, FINANCE_OFFICER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| PATCH | /api/cruises/{id}/costs/{costId} | CruiseApi.updateOperationCost | CRUISE_MANAGER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| DELETE | /api/cruises/{id}/costs/{costId} | CruiseApi.deleteOperationCost | CRUISE_MANAGER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |
| GET | /api/cruises/{id}/review-history | CruiseApi.reviewHistory | OPERATIONS_MANAGER, CRUISE_MANAGER, ACTIVITY_SERVICE_MANAGER, SHIP_MANAGER, STAFF_MANAGER, FINANCE_OFFICER | [p03-01-cruise-planning-completion.md](p03-01-cruise-planning-completion.md) |

### CLEAN-04 — Activity, Placement & Trip-Specific Shore Confirmation (7 operations, total 246)
| Method | Path | Sequence Diagram |
|---|---|---|
| GET | /api/internal/ship-activities/{id} | [clean04-01](clean04-01-placement-and-shore-confirmation.md) |
| GET | /api/ships/{id}/offering-placements/{placementId} | [clean04-01](clean04-01-placement-and-shore-confirmation.md) |
| PATCH | /api/ships/{id}/offering-placements/{placementId} | [clean04-01](clean04-01-placement-and-shore-confirmation.md) |
| POST | /api/ships/{id}/offering-placements/{placementId}/retire | [clean04-01](clean04-01-placement-and-shore-confirmation.md) |
| DELETE | /api/ships/{id}/offering-placements/{placementId} | [clean04-01](clean04-01-placement-and-shore-confirmation.md) |
| GET | /api/cruises/{id}/shore-confirmations | [clean04-01](clean04-01-placement-and-shore-confirmation.md) |
| POST | /api/cruises/{id}/shore-confirmations | [clean04-01](clean04-01-placement-and-shore-confirmation.md) |

### CLEAN-05 — Cruise Management, Precondition Integrity & Lifecycle (11 operations, total 257)
| Method | Path | Sequence Diagram |
|---|---|---|
| POST | /api/cruises/{id}/shore-confirmations/{confirmationId}/revoke | [clean05-01](clean05-01-cruise-management-and-lifecycle.md) |
| PATCH | /api/cruise-templates/{id} | [clean05-01](clean05-01-cruise-management-and-lifecycle.md) |
| POST | /api/cruise-templates/{id}/retire | [clean05-01](clean05-01-cruise-management-and-lifecycle.md) |
| POST | /api/cruise-templates/{id}/versions/{versionId}/retire | [clean05-01](clean05-01-cruise-management-and-lifecycle.md) |
| PATCH | /api/cruises/{id} | [clean05-01](clean05-01-cruise-management-and-lifecycle.md) |
| POST | /api/cruises/{id}/ship-replacement/preview | [clean05-01](clean05-01-cruise-management-and-lifecycle.md) |
| POST | /api/cruises/{id}/ship-replacement | [clean05-01](clean05-01-cruise-management-and-lifecycle.md) |
| POST | /api/cruises/{id}/cabins/reconcile | [clean05-01](clean05-01-cruise-management-and-lifecycle.md) |
| DELETE | /api/cruises/{id}/cabin-prices/{cabinTypeId} | [clean05-01](clean05-01-cruise-management-and-lifecycle.md) |
| DELETE | /api/cruises/{id}/teams/{teamRole} | [clean05-01](clean05-01-cruise-management-and-lifecycle.md) |
| GET | /api/cruises/{id}/regulations | [clean05-01](clean05-01-cruise-management-and-lifecycle.md) |

### CLEAN-06 — Finance, Cost Queue, Bank Transactions & Settlement Readiness (6 operations, total 263)
| Method | Path | Sequence Diagram |
|---|---|---|
| GET | /api/cruises/{cruiseId}/costs/{costId}/history | [clean06-01](clean06-01-finance-cost-reconciliation-settlement.md) |
| GET | /api/internal/finance/costs | [clean06-01](clean06-01-finance-cost-reconciliation-settlement.md) |
| GET | /api/internal/finance/cruises/{cruiseId}/settlement-readiness | [clean06-01](clean06-01-finance-cost-reconciliation-settlement.md) |
| GET | /api/internal/finance/bank-transactions | [clean06-01](clean06-01-finance-cost-reconciliation-settlement.md) |
| GET | /api/internal/finance/bank-transactions/{id} | [clean06-01](clean06-01-finance-cost-reconciliation-settlement.md) |
| GET | /api/internal/finance/reconciliations | [clean06-01](clean06-01-finance-cost-reconciliation-settlement.md) |
| GET | /api/internal/finance/reconciliations/{id} | [clean06-01](clean06-01-finance-cost-reconciliation-settlement.md) |
| POST | /api/internal/finance/reconciliations/{id}/resolve | [clean06-01](clean06-01-finance-cost-reconciliation-settlement.md) |

### P04 — WebBooking Public Catalog & Available Cabins (1 operation, total 264)
| Method | Path | Sequence Diagram |
|---|---|---|
| GET | /api/public/cruises/{id}/available-cabins | [p04-01](p04-01-webbooking-public-catalog-checkout-qr.md) |

### P04.1 — Passenger Phone Identity, Provisioning, Linking & Recovery (12 operations, total 276)
| Method | Path | Sequence Diagram |
|---|---|---|
| POST | /api/auth/register-phone | [p04_1-01](p04_1-01-passenger-identity-provisioning-recovery.md) |
| POST | /api/auth/activate-passenger | [p04_1-01](p04_1-01-passenger-identity-provisioning-recovery.md) |
| POST | /api/auth/forgot-password | [p04_1-01](p04_1-01-passenger-identity-provisioning-recovery.md) |
| POST | /api/auth/reset-password | [p04_1-01](p04_1-01-passenger-identity-provisioning-recovery.md) |
| POST | /api/auth/change-password | [p04_1-01](p04_1-01-passenger-identity-provisioning-recovery.md) |
| GET | /api/passenger/me/profile | [p04_1-01](p04_1-01-passenger-identity-provisioning-recovery.md) |
| PATCH | /api/passenger/me/profile | [p04_1-01](p04_1-01-passenger-identity-provisioning-recovery.md) |
| GET | /api/passenger/me/trips | [p04_1-01](p04_1-01-passenger-identity-provisioning-recovery.md) |
| POST | /api/passenger/me/claims/request | [p04_1-01](p04_1-01-passenger-identity-provisioning-recovery.md) |
| POST | /api/passenger/me/claims/verify | [p04_1-01](p04_1-01-passenger-identity-provisioning-recovery.md) |
| GET | /api/bookings/{id}/provisioning-status | [p04_1-01](p04_1-01-passenger-identity-provisioning-recovery.md) |
| POST | /api/internal/bookings/{id}/provisioning/retry | [p04_1-01](p04_1-01-passenger-identity-provisioning-recovery.md) |

### P04.2 — Passenger Home, Scoped Trip Detail, Ship Map, 3D Asset & Activation Resend (5 operations, total 281)
| Method | Path | Sequence Diagram |
|---|---|---|
| POST | /api/auth/activate-passenger/resend | [p04_2-01](p04_2-01-passenger-workspace-ship-map-usage.md) |
| GET | /api/passenger/me/home | [p04_2-01](p04_2-01-passenger-workspace-ship-map-usage.md) |
| GET | /api/passenger/me/trips/{bookingId} | [p04_2-01](p04_2-01-passenger-workspace-ship-map-usage.md) |
| GET | /api/passenger/me/trips/{bookingId}/ship-map | [p04_2-01](p04_2-01-passenger-workspace-ship-map-usage.md) |
| GET | /api/passenger/me/trips/{bookingId}/ship-map/asset | [p04_2-01](p04_2-01-passenger-workspace-ship-map-usage.md) |

### CLEAN-07 — Offline Operational Snapshot, Post-Voyage Sync, Review & Data Closure (9 operations, total 290)
| Method | Path | Sequence Diagram |
|---|---|---|
| GET | /api/offline/snapshots/public-key | [clean07-01](clean07-01-offline-ops-sync-closure.md) |
| GET | /api/offline/snapshots/current | [clean07-01](clean07-01-offline-ops-sync-closure.md) |
| POST | /api/offline/sources/acknowledge | [clean07-01](clean07-01-offline-ops-sync-closure.md) |
| GET | /api/cruises/{id}/sync-status | [clean07-01](clean07-01-offline-ops-sync-closure.md) |
| POST | /api/cruises/{id}/sync/confirm-zero-sources | [clean07-01](clean07-01-offline-ops-sync-closure.md) |
| POST | /api/cruises/{id}/sync/sources/{sourceId}/diagnostic | [clean07-01](clean07-01-offline-ops-sync-closure.md) |
| GET | /api/cruises/{id}/offline-reviews | [clean07-01](clean07-01-offline-ops-sync-closure.md) |
| GET | /api/cruises/{id}/offline-reviews/{reviewId} | [clean07-01](clean07-01-offline-ops-sync-closure.md) |
| POST | /api/cruises/{id}/offline-reviews/{reviewId}/resolve | [clean07-01](clean07-01-offline-ops-sync-closure.md) |
| POST | /api/cruises/{id}/sync/close | [clean07-01](clean07-01-offline-ops-sync-closure.md) |
| POST | /api/cruises/{id}/sync/reopen | [clean07-01](clean07-01-offline-ops-sync-closure.md) |
| GET | /api/supplier/me/shore-confirmation-cruises | SC-BE03: Supplier-scoped cruise discovery | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| GET | /api/cruises/{id}/stops/{stopId}/shore-confirmation-candidates | SC-BE03: Non-circular shore confirmation candidates | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| GET | /api/admin/suppliers/lookup | SC-BE04: Minimal ADMIN supplier lookup | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| GET | /api/ships/{id}/model-cabin-candidates | SC-BE05: Model cabin candidates | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| GET | /api/pos-device-types | SC-BE06: POS device type reference vocabulary | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| POST | /api/ops/weather-monitoring/run | SC-BE08: OPS bounded horizon weather monitoring sweep | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| GET | /api/ops/weather-bulletins | SC-BE08: List official weather bulletins (OPS) | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| POST | /api/ops/weather-bulletins | SC-BE08: Record official weather bulletin manual ingestion (OPS) | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| POST | /api/ops/weather-bulletins/{id}/retract | SC-BE08: Retract official weather bulletin (OPS) | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| GET | /api/ops/weather-alerts | SC-BE08: Paginated OPS weather alert inbox | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| POST | /api/ops/weather-alerts/{id}/acknowledge | SC-BE08: Acknowledge OPS weather alert | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| POST | /api/cruises/{id}/weather-reschedule-preview | SC-BE08: Read-only OPS weather rescheduling preview | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| GET | /api/ops/weather-alerts/{id}/history | SC01-C: Append-only weather alert lifecycle history (OPS) | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| POST | /api/ops/weather-alerts/{id}/review | SC01-C: Record substantive OPS review decision on weather alert | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |

| PATCH | /api/ships/{id}/planning-speed | SC01-F: OPS sourced nominal cruising speed governance | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| POST | /api/itinerary/legs/preview | SC01-F: Read-only pre-save & draft earliest/recommended arrival preview | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| GET | /api/cruises/{id}/operational-timeline | SC01-F: 3-layer approved/estimated/actual port timeline & activity warnings | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| POST | /api/cruises/{id}/timing-incidents | SC01-F: Record voyage timing incident (assigned STAFF_MANAGER only) | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| PATCH | /api/cruises/{id}/timing-incidents/{incidentId} | SC01-F: Update or resolve voyage timing incident (assigned STAFF_MANAGER only) | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| POST | /api/cruises/{id}/operational-estimates/preview | SC01-F: Read-only ETD/ETA projection & activity impact preview (assigned STAFF_MANAGER only; requires open sync) | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |
| POST | /api/cruises/{id}/operational-estimates | SC01-F: Staff-confirmed ETD/ETA commit (assigned STAFF_MANAGER only; strict activity immutability) | [SC01](SC01_STRUCTURED_CONDITIONS_AND_DISCOVERY.md) |

### FLEET-STANDARD-01 — Model Cabin Profiles & Versioned Ship Model Cutover (6 operations, total 321)
| Method | Path | Sequence Diagram |
|---|---|---|
| GET | /api/ship-models/{id}/versions/{versionId}/cabin-profiles | [fleet-standard-01](fleet-standard-01.md) |
| PUT | /api/ship-models/{id}/versions/{versionId}/cabin-profiles | [fleet-standard-01](fleet-standard-01.md) |
| POST | /api/ship-models/{id}/versions/{versionId}/standard-eligibility | [fleet-standard-01](fleet-standard-01.md) |
| GET | /api/ships/{id}/model-bindings | [fleet-standard-01](fleet-standard-01.md) |
| POST | /api/ships/{id}/model-cutover/dry-run | [fleet-standard-01](fleet-standard-01.md) |
| POST | /api/ships/{id}/model-cutover/apply | [fleet-standard-01](fleet-standard-01.md) |
| POST | /api/itinerary/route-network/preview | Read-only maritime route network preview | [itx-21-routenetworkpreview.md](itx-21-routenetworkpreview.md) |
| GET | /api/itinerary/route-network/provenance-audit | Read-only legacy route provenance audit | [itx-22-routenetworkprovenanceaudit.md](itx-22-routenetworkprovenanceaudit.md) |
