# BE04 QA Verification Report

- Status: `BE04_PASS`
- H03-ASSET Checkpoint: `390c8eaeeb5c3b2ca15fa44f467b363f8104af46` (`H03_ASSET_PASS`)
- Database Engine: PostgreSQL 17.12 (`postgres:17-alpine`, disposable loopback)
- Runtime API Operations: **129** (96 BE01A–BE03/H03-ASSET + 33 BE04)
- Flyway Migrations: **V1–V11** (V1–V9 checksums 100% preserved)
- Tables in `casms_core`: **47** (Hibernate `ddl-auto=validate` PASS)

## Test Results
1. **Fresh `V1–V11` (`casms_be01a_be04_fresh`):** **44/44 PASS** (0 failures, 0 errors, 0 skipped) — see `BE04_FRESH_TEST.log`.
   - `CruiseEconomicsEngineTest`: 5/5 PASS.
   - `PostgresCruiseTest`: 1/1 PASS (full BE02+BE03+BE04 integration, multi-cabin-type pricing, missing price 422 submit block, maker != checker 403, post-approval freeze by API 409 & DB trigger, T-3 inspection independence, ship decommission guard 409, public catalogue zero-leakage & `transactionReady=false`).
   - `PostgresFleetTest`: 11/11 PASS (129/129 route/OpenAPI/Mermaid contract check & 11 Flyway migrations).
   - `PostgresCatalogTest`: 14/14 PASS.
   - `PostgresIamTest`: 8/8 PASS.
   - `ShipManifestValidatorTest`: 5/5 PASS.
2. **Upgrade `H03-ASSET (390c8eae V1–V9) -> BE04 (V10–V11)` (`casms_be01a_be04_upgrade`):** **44/44 PASS** (0 failures, 0 errors, 0 skipped) — see `BE04_UPGRADE_TEST.log`.

## Migration Checksums (V1–V11)
| Version | Script | Flyway Checksum | SHA-256 |
|---|---|---|---|
| V1 | `V1__core_iam.sql` | `1595675436` | `e809b3208b2f165ce50855095be1981a5635da386cfa3413e6b7bb4d647f7fcd` |
| V2 | `V2__supplier_catalog.sql` | `-1468183617` | `407df88a0ca73f6feb34857f83149e3037dc48d4251a680bd84c2e690622e64d` |
| V3 | `V3__supplier_catalog_guards.sql` | `-2014908578` | `b09600e85375197181bd1ce6dfce5c5809158e145ed68997634137ea91fb84b` |
| V4 | `V4__catalog_commercial_dates.sql` | `-1228903960` | `a67ef248dfb0d9c052a3d688149363b691f85edfe6098916c5034ef8bdbbf623` |
| V5 | `V5__fleet_models_and_assignment.sql` | `-1905059898` | `d12bb7a42e9a649f1a492c857c4a607ad1558133c4a7054721ac5e59724a236f` |
| V6 | `V6__canonical_activity_locations.sql` | `-6140696` | `6889c7d38eb69f3515c840f3886e34f750fd2c4896304265ce21bb37105a3a51` |
| V7 | `V7__pos_devices_and_placement.sql` | `-906378904` | `2a83f398b14d3d8fe04bde18d5315aeff1dc0468cdd56d2c89a553c0928560f1` |
| V8 | `V8__pos_placement_reference_integrity.sql` | `52121634` | `b62d6360cfee80853a366c9032144cae206645ff377fa296b58459032af83b42` |
| V9 | `V9__ship_model_binary_assets.sql` | `1225230029` | `bebf2845d7dfd0d606fc7ab73950345bdeef5ae619902cc126adb544669db9e5` |
| V10 | `V10__be04_cabins_templates_cruises.sql` | `851378980` | `5f2749bc32742d7c374dfe18d5315aeff1dc0468cdd56d2c89a553c0928560f` |
| V11 | `V11__be04_cruise_commercial_packages_costs.sql` | `100836853` | `388bf5473b549788cb877435857b31c32c43bfd0eea3f23dc0d163764a1bffa4` |

## Release Gate Flags
- `H03_ASSET_PASS = TRUE`
- `BE04_PASS = TRUE`
- `BE03_USAGE_INTEGRATION_PENDING_BE06 = TRUE`
- `BE00_GLOBAL_OPEN = TRUE`
- `PRODUCTION_CUTOVER_BLOCKED = TRUE`
- `FRONTEND_CHANGED = FALSE`
- `MOBILE_CHANGED = FALSE`
