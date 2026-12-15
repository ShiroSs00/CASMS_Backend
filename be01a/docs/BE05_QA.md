# BE04-HARDENING (H04) + BE05 QA Verification Report

- H04 Checkpoint SHA: `d398722e8744ac790e10af8a5428556d176e839d` (`H04_PASS = TRUE`)
- Database Engine: PostgreSQL 17.12 (`postgres:17-alpine`, disposable loopback)
- Runtime API Operations: **141** (129 BE01A–H04 + 12 BE05)
- Flyway Migrations: **V1–V13** (V1–V11 checksums 100% preserved)
- Tables in `casms_core`: **58** (47 BE01A–H04 + 11 BE05, Hibernate `ddl-auto=validate` PASS)

## Execution Matrix
1. **H04 Fresh `V1–V12`:** **46/46 PASS** (`H04_FRESH_TEST.log`)
2. **H04 Upgrade `BE04 (d5f459b2 V1–V11) -> V12`:** **46/46 PASS** (`H04_UPGRADE_TEST.log`)
3. **BE05 Fresh `V1–V13`:** **50/50 PASS** (`BE05_FRESH_TEST.log`)
4. **BE05 Upgrade from H04 (`d398722e V1–V12 -> V13`):** **50/50 PASS** (`BE05_UPGRADE_FROM_H04_TEST.log`)
5. **BE05 Upgrade from BE04 (`d5f459b2 V1–V11 -> V12–V13`):** **50/50 PASS** (`BE05_UPGRADE_FROM_BE04_TEST.log`)

## Migration Integrity Table (Git Blob SHA-256 & Flyway Checksum, V1–V13)
Note (H04-05): `V5–V8` are stored as LF in Git blobs; Windows `core.autocrlf=true` checks them out as CRLF on disk, which changes raw disk SHA-256 while Git blobs and Flyway CRC32 checksums (EOL-normalized) remain 100% unchanged.

| Version | Script | Flyway Checksum | Git Blob SHA-256 (64 hex) |
|---|---|---|---|
| V1 | `V1__core_iam.sql` | `1595675436` | `e809b3208b2f165ce50855095be1981a5635da386cfa3413e6b7bb4d647f7fcd` |
| V2 | `V2__supplier_catalog.sql` | `-1468183617` | `407df88a0ca73f6feb34857f83149e3037dc48d4251a680bd84c2e690622e64d` |
| V3 | `V3__supplier_catalog_guards.sql` | `-2014908578` | `b09600e85375197181bd1ce6dfce5c5809158e145ed68997634137ea91fb84b` |
| V4 | `V4__catalog_commercial_dates.sql` | `-1228903960` | `a67ef248dfb0d9c052a3d688149363b691f85edfe6098916c5034ef8bdbbf623` |
| V5 | `V5__fleet_models_and_assignment.sql` | `-1905059898` | `c6e21b236b88550f76d24d2fc3dfb976dec935fec5b81c0b31365b7e07031d97` |
| V6 | `V6__canonical_activity_locations.sql` | `-6140696` | `1c88cc996c72c8ee1a011603dfdbe564d8906f47317035b87e8cce1078269b56` |
| V7 | `V7__pos_devices_and_placement.sql` | `-906378904` | `5dfba528c3836f116183213f66c61d092d0c3b026ec4205ca8e0691f37177a04` |
| V8 | `V8__pos_placement_reference_integrity.sql` | `52121634` | `91c143e925e4d8a35f79b82b889acc114c1717ae8d6308983d575a6035f356b3` |
| V9 | `V9__ship_model_binary_assets.sql` | `1225230029` | `bebf2845d7dfd0d606fc7ab73950345bdeef5ae619902cc126adb544669db9e5` |
| V10 | `V10__be04_cabins_templates_cruises.sql` | `851378980` | `5f2749bc32742d7c374dfe18d5315aeff1dc0468cdd56d2c89a553c0928560f1` |
| V11 | `V11__be04_cruise_commercial_packages_costs.sql` | `100836853` | `388bf5473b549788cb877435857b31c32c43bfd0eea3f23dc0d163764a1bffa4` |
| V12 | `V12__be04_hardening_integrity_and_freeze.sql` | `1455923010` | `5958d70d5560112f633a0201d6d266f30e835b298f4f6257e4ef514ee73eb2d5` |
| V13 | `V13__be05_booking_payment_entitlement.sql` | `-1519531406` | `57c41c77518de6131f0ab123004529f1977f39b35adcbe7d698974ae2e1f401a` |

## Release Gate Status Flags
- `H04_PASS = TRUE`
- `BE05_BOOKING_PAYMENT_PASS = TRUE`
- `REFUND_POLICY_PENDING = TRUE`
- `BE06_USAGE_INTEGRATION_PENDING = TRUE`
- `BE00_GLOBAL_OPEN = TRUE`
- `PRODUCTION_CUTOVER_BLOCKED = TRUE`
- `FRONTEND_CHANGED = FALSE`
- `MOBILE_CHANGED = FALSE`
