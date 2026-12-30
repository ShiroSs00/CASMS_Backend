# Core API inventory

Scope: isolated core. Route evidence is compared with Spring HandlerMapping in PostgreSQL tests. The legacy root inventory is independent.

| Method | Route | Handler | Roles | Body | Service | Success | Sequence |
|---|---|---|---|---|---|---:|---|
| POST | /api/admin/users | CoreApi.invite | ADMIN | InviteAccount | AccountService.invite | 201 | [post-api-admin-users.md](post-api-admin-users.md) |
| POST | /api/admin/users/{id}/reset | CoreApi.reset | ADMIN | - | AccountService.reset | 200 | [post-api-admin-users-id-reset.md](post-api-admin-users-id-reset.md) |
| POST | /api/auth/activate | CoreApi.activate | PUBLIC | Activation | AccountService.activate | 204 | [post-api-auth-activate.md](post-api-auth-activate.md) |
| POST | /api/auth/login | CoreApi.login | PUBLIC | Credentials | AccountService.login | 200 | [post-api-auth-login.md](post-api-auth-login.md) |
| GET | /api/auth/me | CoreApi.me | AUTHENTICATED | - | CoreSecurity principal | 200 | [get-api-auth-me.md](get-api-auth-me.md) |
| POST | /api/auth/register | CoreApi.register | PUBLIC | Registration | AccountService.register | 201 | [post-api-auth-register.md](post-api-auth-register.md) |
| GET | /api/internal/ship-activities | CatalogApi.shipActivities | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, SHIP_MANAGER | - | SupplierContent.shipActivities | 200 | [get-api-internal-ship-activities.md](get-api-internal-ship-activities.md) |
| POST | /api/internal/ship-activities | CatalogApi.createShipActivity | ACTIVITY_SERVICE_MANAGER | Offering | SupplierContent.createOffering | 201 | [post-api-internal-ship-activities.md](post-api-internal-ship-activities.md) |
| PATCH | /api/internal/ship-activities/{id} | CatalogApi.editShipActivity | ACTIVITY_SERVICE_MANAGER | OfferingEdit | SupplierContent.editOffering | 200 | [patch-api-internal-ship-activities-id.md](patch-api-internal-ship-activities-id.md) |
| POST | /api/internal/ship-activities/{id}/activate | CatalogApi.activateShipActivity | ACTIVITY_SERVICE_MANAGER | Revision | SupplierContent.offeringTransition | 200 | [post-api-internal-ship-activities-id-activate.md](post-api-internal-ship-activities-id-activate.md) |
| POST | /api/internal/ship-activities/{id}/retire | CatalogApi.retireShipActivity | ACTIVITY_SERVICE_MANAGER | Revision | SupplierContent.offeringTransition | 200 | [post-api-internal-ship-activities-id-retire.md](post-api-internal-ship-activities-id-retire.md) |
| GET | /api/supplier/me/contracts | CatalogApi.myContracts | SUPPLIER | - | CommercialCatalog.contracts | 200 | [get-api-supplier-me-contracts.md](get-api-supplier-me-contracts.md) |
| GET | /api/supplier/me/contracts/{contractId}/rates | CatalogApi.myRates | SUPPLIER | - | CommercialCatalog.rates | 200 | [get-api-supplier-me-contracts-contractid-rates.md](get-api-supplier-me-contracts-contractid-rates.md) |
| POST | /api/supplier/me/contracts/{contractId}/rates | CatalogApi.proposeRate | SUPPLIER | Rate | CommercialCatalog.proposeRate | 201 | [post-api-supplier-me-contracts-contractid-rates.md](post-api-supplier-me-contracts-contractid-rates.md) |
| PATCH | /api/supplier/me/contracts/{contractId}/rates/{rateId} | CatalogApi.editMyRate | SUPPLIER | [patch-api-supplier-me-contracts-contractid-rates-rateid.md](patch-api-supplier-me-contracts-contractid-rates-rateid.md) |
| GET | /api/supplier/me/menus | CatalogApi.myMenus | SUPPLIER | - | SupplierContent.list | 200 | [get-api-supplier-me-menus.md](get-api-supplier-me-menus.md) |
| POST | /api/supplier/me/menus | CatalogApi.createMenu | SUPPLIER | Menu | SupplierContent.createMenu | 201 | [post-api-supplier-me-menus.md](post-api-supplier-me-menus.md) |
| GET | /api/supplier/me/menus/{id} | CatalogApi.myMenu | SUPPLIER | - | SupplierContent.read | 200 | [get-api-supplier-me-menus-id.md](get-api-supplier-me-menus-id.md) |
| PATCH | /api/supplier/me/menus/{id} | CatalogApi.editMenu | SUPPLIER | MenuEdit | SupplierContent.editMenu | 200 | [patch-api-supplier-me-menus-id.md](patch-api-supplier-me-menus-id.md) |
| PUT | /api/supplier/me/menus/{id}/items | CatalogApi.replaceItems | SUPPLIER | Items | SupplierContent.items | 200 | [put-api-supplier-me-menus-id-items.md](put-api-supplier-me-menus-id-items.md) |
| POST | /api/supplier/me/menus/{id}/publish | CatalogApi.publishMenu | SUPPLIER | Revision | SupplierContent.menuTransition | 200 | [post-api-supplier-me-menus-id-publish.md](post-api-supplier-me-menus-id-publish.md) |
| POST | /api/supplier/me/menus/{id}/retire | CatalogApi.retireMenu | SUPPLIER | Revision | SupplierContent.menuTransition | 200 | [post-api-supplier-me-menus-id-retire.md](post-api-supplier-me-menus-id-retire.md) |
| POST | /api/supplier/me/menus/{id}/versions | CatalogApi.newVersion | SUPPLIER | Revision | SupplierContent.version | 201 | [post-api-supplier-me-menus-id-versions.md](post-api-supplier-me-menus-id-versions.md) |
| GET | /api/supplier/me/offerings | CatalogApi.myOfferings | SUPPLIER | - | SupplierContent.list | 200 | [get-api-supplier-me-offerings.md](get-api-supplier-me-offerings.md) |
| POST | /api/supplier/me/offerings | CatalogApi.createOffering | SUPPLIER | Offering | SupplierContent.createOffering | 201 | [post-api-supplier-me-offerings.md](post-api-supplier-me-offerings.md) |
| GET | /api/supplier/me/offerings/{id} | CatalogApi.myOffering | SUPPLIER | - | SupplierContent.read | 200 | [get-api-supplier-me-offerings-id.md](get-api-supplier-me-offerings-id.md) |
| PATCH | /api/supplier/me/offerings/{id} | CatalogApi.editOffering | SUPPLIER | OfferingEdit | SupplierContent.editOffering | 200 | [patch-api-supplier-me-offerings-id.md](patch-api-supplier-me-offerings-id.md) |
| POST | /api/supplier/me/offerings/{id}/activate | CatalogApi.activateOffering | SUPPLIER | Revision | SupplierContent.offeringTransition | 200 | [post-api-supplier-me-offerings-id-activate.md](post-api-supplier-me-offerings-id-activate.md) |
| POST | /api/supplier/me/offerings/{id}/retire | CatalogApi.retireOffering | SUPPLIER | Revision | SupplierContent.offeringTransition | 200 | [post-api-supplier-me-offerings-id-retire.md](post-api-supplier-me-offerings-id-retire.md) |
| GET | /api/supplier/me/products | CatalogApi.myProducts | SUPPLIER | - | SupplierContent.list | 200 | [get-api-supplier-me-products.md](get-api-supplier-me-products.md) |
| POST | /api/supplier/me/products | CatalogApi.createProduct | SUPPLIER | Product | SupplierContent.createProduct | 201 | [post-api-supplier-me-products.md](post-api-supplier-me-products.md) |
| GET | /api/supplier/me/products/{id} | CatalogApi.myProduct | SUPPLIER | - | SupplierContent.read | 200 | [get-api-supplier-me-products-id.md](get-api-supplier-me-products-id.md) |
| PATCH | /api/supplier/me/products/{id} | CatalogApi.editProduct | SUPPLIER | ProductEdit | SupplierContent.editProduct | 200 | [patch-api-supplier-me-products-id.md](patch-api-supplier-me-products-id.md) |
| GET | /api/supplier/me/teams | CatalogApi.myTeams | SUPPLIER | - | CommercialCatalog.teams | 200 | [get-api-supplier-me-teams.md](get-api-supplier-me-teams.md) |
| POST | /api/supplier/me/teams | CatalogApi.proposeMyTeam | SUPPLIER | Team | CommercialCatalog.proposeTeam | 201 | [post-api-supplier-me-teams.md](post-api-supplier-me-teams.md) |
| GET | /api/suppliers | CatalogApi.suppliers | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, SHIP_MANAGER | - | SupplierCatalog.list | 200 | [get-api-suppliers.md](get-api-suppliers.md) |
| POST | /api/suppliers | CatalogApi.createSupplier | ACTIVITY_SERVICE_MANAGER | Profile | SupplierCatalog.create | 201 | [post-api-suppliers.md](post-api-suppliers.md) |
| GET | /api/suppliers/{id} | CatalogApi.supplier | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, SHIP_MANAGER, SUPPLIER | - | SupplierCatalog.read | 200 | [get-api-suppliers-id.md](get-api-suppliers-id.md) |
| PATCH | /api/suppliers/{id} | CatalogApi.editSupplier | ACTIVITY_SERVICE_MANAGER | ProfileEdit | SupplierCatalog.edit | 200 | [patch-api-suppliers-id.md](patch-api-suppliers-id.md) |
| POST | /api/suppliers/{id}/activate | CatalogApi.activateSupplier | ACTIVITY_SERVICE_MANAGER | Revision | SupplierCatalog.transition | 200 | [post-api-suppliers-id-activate.md](post-api-suppliers-id-activate.md) |
| PUT | /api/suppliers/{id}/capabilities | CatalogApi.updateCapabilities | ACTIVITY_SERVICE_MANAGER | Capabilities | SupplierCatalog.capabilities | 200 | [put-api-suppliers-id-capabilities.md](put-api-suppliers-id-capabilities.md) |
| GET | /api/suppliers/{id}/contracts | CatalogApi.internalContracts | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER | - | CommercialCatalog.contracts | 200 | [get-api-suppliers-id-contracts.md](get-api-suppliers-id-contracts.md) |
| POST | /api/suppliers/{id}/contracts | CatalogApi.createContract | ACTIVITY_SERVICE_MANAGER | Contract | CommercialCatalog.createContract | 201 | [post-api-suppliers-id-contracts.md](post-api-suppliers-id-contracts.md) |
| PATCH | /api/suppliers/{id}/contracts/{contractId} | CatalogApi.editContract | ACTIVITY_SERVICE_MANAGER | ContractEdit | CommercialCatalog.editContract | 200 | [patch-api-suppliers-id-contracts-contractid.md](patch-api-suppliers-id-contracts-contractid.md) |
| POST | /api/suppliers/{id}/contracts/{contractId}/approve | CatalogApi.approveContract | OPERATIONS_MANAGER | Revision | CommercialCatalog.contractTransition | 200 | [post-api-suppliers-id-contracts-contractid-approve.md](post-api-suppliers-id-contracts-contractid-approve.md) |
| GET | /api/suppliers/{id}/contracts/{contractId}/rates | CatalogApi.internalRates | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER | - | CommercialCatalog.rates | 200 | [get-api-suppliers-id-contracts-contractid-rates.md](get-api-suppliers-id-contracts-contractid-rates.md) |
| POST | /api/suppliers/{id}/contracts/{contractId}/rates/{rateId}/approve | CatalogApi.approveRate | ACTIVITY_SERVICE_MANAGER | Revision | CommercialCatalog.rateTransition | 200 | [post-api-suppliers-id-contracts-contractid-rates-rateid-approve.md](post-api-suppliers-id-contracts-contractid-rates-rateid-approve.md) |
| POST | /api/suppliers/{id}/contracts/{contractId}/rates/{rateId}/reject | CatalogApi.rejectRate | ACTIVITY_SERVICE_MANAGER | Revision | CommercialCatalog.rateTransition | 200 | [post-api-suppliers-id-contracts-contractid-rates-rateid-reject.md](post-api-suppliers-id-contracts-contractid-rates-rateid-reject.md) |
| POST | /api/suppliers/{id}/contracts/{contractId}/rates/{rateId}/retire | CatalogApi.retireRate | ACTIVITY_SERVICE_MANAGER | Revision | CommercialCatalog.rateTransition | 200 | [post-api-suppliers-id-contracts-contractid-rates-rateid-retire.md](post-api-suppliers-id-contracts-contractid-rates-rateid-retire.md) |
| POST | /api/suppliers/{id}/contracts/{contractId}/submit | CatalogApi.submitContract | ACTIVITY_SERVICE_MANAGER | Revision | CommercialCatalog.contractTransition | 200 | [post-api-suppliers-id-contracts-contractid-submit.md](post-api-suppliers-id-contracts-contractid-submit.md) |
| POST | /api/suppliers/{id}/contracts/{contractId}/terminate | CatalogApi.terminateContract | OPERATIONS_MANAGER | Revision | CommercialCatalog.contractTransition | 200 | [post-api-suppliers-id-contracts-contractid-terminate.md](post-api-suppliers-id-contracts-contractid-terminate.md) |
| POST | /api/suppliers/{id}/deactivate | CatalogApi.deactivateSupplier | ACTIVITY_SERVICE_MANAGER | Revision | SupplierCatalog.transition | 200 | [post-api-suppliers-id-deactivate.md](post-api-suppliers-id-deactivate.md) |
| GET | /api/suppliers/{id}/menus | CatalogApi.internalMenus | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, SHIP_MANAGER | - | SupplierContent.list | 200 | [get-api-suppliers-id-menus.md](get-api-suppliers-id-menus.md) |
| GET | /api/suppliers/{id}/menus/{resourceId} | CatalogApi.internalMenu | ACTIVITY_SERVICE_MANAGER | - | SupplierContent.readInternal | 200 | [get-api-suppliers-id-menus-resourceid.md](get-api-suppliers-id-menus-resourceid.md) |
| GET | /api/suppliers/{id}/offerings | CatalogApi.internalOfferings | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, SHIP_MANAGER | - | SupplierContent.list | 200 | [get-api-suppliers-id-offerings.md](get-api-suppliers-id-offerings.md) |
| GET | /api/suppliers/{id}/offerings/{resourceId} | CatalogApi.internalOffering | ACTIVITY_SERVICE_MANAGER | - | SupplierContent.readInternal | 200 | [get-api-suppliers-id-offerings-resourceid.md](get-api-suppliers-id-offerings-resourceid.md) |
| GET | /api/suppliers/{id}/products | CatalogApi.internalProducts | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, SHIP_MANAGER | - | SupplierContent.list | 200 | [get-api-suppliers-id-products.md](get-api-suppliers-id-products.md) |
| GET | /api/suppliers/{id}/products/{resourceId} | CatalogApi.internalProduct | ACTIVITY_SERVICE_MANAGER | - | SupplierContent.readInternal | 200 | [get-api-suppliers-id-products-resourceid.md](get-api-suppliers-id-products-resourceid.md) |
| GET | /api/suppliers/{id}/teams | CatalogApi.internalTeams | ACTIVITY_SERVICE_MANAGER, OPERATIONS_MANAGER, SHIP_MANAGER | - | CommercialCatalog.teams | 200 | [get-api-suppliers-id-teams.md](get-api-suppliers-id-teams.md) |
| POST | /api/suppliers/{id}/teams | CatalogApi.proposeTeam | ACTIVITY_SERVICE_MANAGER | Team | CommercialCatalog.proposeTeam | 201 | [post-api-suppliers-id-teams.md](post-api-suppliers-id-teams.md) |
| POST | /api/suppliers/{id}/teams/{teamId}/approve | CatalogApi.approveTeam | OPERATIONS_MANAGER | Revision | CommercialCatalog.teamTransition | 200 | [post-api-suppliers-id-teams-teamid-approve.md](post-api-suppliers-id-teams-teamid-approve.md) |
| POST | /api/suppliers/{id}/teams/{teamId}/retire | CatalogApi.retireTeam | OPERATIONS_MANAGER | Revision | CommercialCatalog.teamTransition | 200 | [post-api-suppliers-id-teams-teamid-retire.md](post-api-suppliers-id-teams-teamid-retire.md) |

BE02-CLOSE documents the inclusive Vietnam calendar, supplier ownership and the planning-list/detail distinction. OpenAPI and the Spring runtime mapping test enforce the same route set.
