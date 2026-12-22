# P02 & P02-C01 Regression Verification

All P02 (PR #131) and P02-C01 (PR #132) contracts are preserved intact without re-implementation:

1. **P02-BE-01 (`GET /api/suppliers?q=...`):** Searches `name` and `code` (now also Vietnamese accent-insensitive via `CatalogStore.pageOrdered()`), preserves role projections (`PROFILE` vs `BASIC`), `SHIP_MANAGER` `CREW`-only scope, literal `%`/`_` escaping, and stable pagination (`PostgresP02WebAdminHandoffTest.be01_suppliersSearchByCodeAndName_T01ToT05`).
2. **P02-BE-02 (`GET /api/ports?q=...` & `GET /api/ports/{id}/destinations?q=...`):** Ports search `name` and `code`; destinations intentionally retain `name`-only search per P02 T10 regression contract (`PostgresP02WebAdminHandoffTest.be02_portsSearchByCodeAndName_T06ToT10`), while gaining Vietnamese accent-insensitive matching on `name`.
3. **P02-BE-03 (`GET /api/supplier/me/menus` & `/api/suppliers/{id}/menus`):** Preserves `item_count` and `enabled_item_count` in summary list without embedding `items[]` (`PostgresP02WebAdminHandoffTest.be03_supplierMenuItemCountAndEnabledCount_T11ToT15`).
4. **P02-BE-04 (`GET /api/ships/{id}/offering-placement-candidates`):** Preserves ASM-only candidate selector, active ship/model-version/area checks, `SHIP_INCLUDED` + active `SERVICE_ACTIVITY` filtering, and pagination (`PostgresP02WebAdminHandoffTest.be04_offeringPlacementCandidates_T16ToT21`).
5. **P02-C01 (Placement Metadata):** Preserves C01 placement metadata enrichment (`PostgresP02C01PlacementMetadataTest`).
6. **IAM-R01 (PR #130 V44):** Preserves `PASSENGER_ROLE_IMMUTABLE` (HTTP 409) and DB trigger `trg_app_user_passenger_role_immutable` (`PostgresIamR01PassengerRoleImmutabilityTest`).
