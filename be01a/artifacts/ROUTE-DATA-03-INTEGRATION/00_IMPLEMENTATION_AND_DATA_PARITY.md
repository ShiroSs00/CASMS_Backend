# 00 — ROUTE-DATA-03 Implementation & Data Parity

- **Repository:** `ShiroSs00/CASMS_Backend` (`feat/route-data-02`, PR #168)
- **Previous PR #168 HEAD:** `020dcbb92c9b2f155a8d001f384234883008983b` (CI Run `53309531781` SUCCESS)
- **Canonical Reference Dataset:** `CASMS_ROUTE_DATA_REFERENCE_20270102.zip` (`SHA-256: 7a7270c65a4eba3600579981265555fe418e665c8486c5abbfd3c4c9fab52c14`), **29/29** `SHA256SUMS.txt` verified (`ok=29, bad=0`).
- **Source Version:** `OSM-VN-bbb05050d16ee708-WATERGRID-V2` (OSM Vietnam PBF Geofabrik replication 5018, `2027-01-01T21:22:00Z`, PBF SHA-256 `bbb05050d16ee7089fcc69a3f4e7b6259644da50eee3460f4d464d236d50f617`, **ODbL 1.0**, `© OpenStreetMap contributors; extract by Geofabrik`). Zero ODM commercial-restricted records included.

## 1. Data Parity & SQLite Verification
- `CASMS_ROUTE_REFERENCE.sqlite3` integrity & FK checks: `PRAGMA integrity_check = ok`, `PRAGMA foreign_key_check = []`.
- Exact table parity: `manifest=1`, `port_snapshot=30` (`28 ACTIVE`, `2 RETIRED`), `registry_snapshot=323`, `historical_leg_snapshot=605`, `port_crosswalk=30`, `port_approach=28`, `route_candidate=174`, `route_geometry=104`.
- **174 Directed Pair Breakdown (100% accounting):**
  - `WATER_GEOMETRY_ESTIMATE`: **104** (77 new without legacy; 104/104 1:1 with GeoJSON LineStrings; 48 coarse delta ≤ 10%, 4 > 10%, 52 `COARSER_GRID_NO_PATH`)
  - `NO_WATER_GRAPH_PATH`: **42** (all in NORTH cluster; null distance, empty geometry)
  - `ENDPOINT_SNAP_TOO_FAR`: **14** (4 ports > 500 m snap gate: `QN-SK` 1114.10 m, `PQ-AT` 539.95 m, `PQ-BV` 1241.76 m, `CD-CT` 549.06 m; null distance)
  - `RESTRICTED_PASSENGER_ENDPOINT`: **14** (`NT-MUN`, `PQ-GG`; null distance)
  - `verified_maritime_distance_count = 0`, `approved_for_navigation_count = 0`, `eligible_for_auto_confirmation = false` for all 174 rows.
- **Bundled Immutable Classpath Resources (153 KB total, SHA-256 verified fail-closed at boot):**
  - `be01a/src/main/resources/route-reference/OSM-VN-bbb05050d16ee708-WATERGRID-V2/ROUTE_CANDIDATE_MATRIX_174.csv` (`e5486da2177918f42715810fb311bf888f4a8041b8a0c91f9633b801ff16a825`)
  - `be01a/src/main/resources/route-reference/OSM-VN-bbb05050d16ee708-WATERGRID-V2/ROUTE_CANDIDATE_GEOMETRIES.geojson` (`a53b315383e9db72284cedc7ece2166f54dc9afcc816df3914c82ec0527e29d6`)
  - `be01a/src/main/resources/route-reference/OSM-VN-bbb05050d16ee708-WATERGRID-V2/ROUTE_BUILD_SUMMARY.json` (`f03026cf7b351146b4d1f43f681288df47086fdbd7f7e2572ef5d6c2219b5f7c`)
  - `SHA256SUMS.txt` + `ATTRIBUTION_ODBL_1_0.txt`

## 2. Backend Changes, Schema/ACL/API Impact & Rollback
- **Files Changed:**
  - Added `be01a/src/main/java/com/casms/coreiam/MaritimeRouteReferenceCatalog.java` (deterministic SHA-256 verified read-only loader enforcing 174/104/0-approved invariants).
  - Updated `be01a/src/main/java/com/casms/coreiam/MaritimeRoutePreviewService.java` (wired live lookup by real `casms_core.port` UUID → `code`, evidence priority `VERIFIED/APPROVED > REVIEWED > WATER_GEOMETRY_ESTIMATE > RESTRICTED/NO_ROUTE`, preserves legacy `LEGACY_SCENARIO` separately without overwriting, exposes snap offsets, `resolutionSensitivity`, `gridDifferencePct`, `reviewRequired`, `eligibleForAutoConfirmation=false`, ODbL license/attribution).
  - Added `be01a/src/test/java/com/casms/coreiam/MaritimeRouteReferenceCatalogTest.java` & `be01a/src/test/java/com/casms/coreiam/PostgresRouteReferenceIntegrationTest.java`.
- **Database Migration / ACL Impact:** **`NO_SCHEMA_CHANGE`** (Flyway remains **V52**, **107** tables, **198** ACL objects; zero changes to historical `route_leg_version`, `cruise_leg`, `port`, `booking`, `weather_reference`, or approved snapshots).
- **Standalone `IMPORT_REFERENCE_PG.sql` Note:** Local Windows workstation has no native PG17 binary and Docker Desktop daemon was offline; SQLite parity (`30/323/605/30/28/174/104`) was verified locally and live PostgreSQL 17 integration (`PostgresRouteReferenceIntegrationTest`) is verified on official PG17 in GitHub Actions `BE01A Clean Core CI`.
- **API Contract Impact:** Zero new endpoints added (stays at `328` HTTP ops); additive backward-compatible fields on `POST /api/itinerary/route-network/preview` and `GET /api/itinerary/route-network/provenance-audit`. FE should render `estimateStatus`, `provenanceQuality`, `reviewRequired`, `resolutionSensitivity`, and ODbL attribution distinctly from `CONFIRMED` routes (no FE edits made).
- **Rollback:** Pure code rollback (`git revert` or redeploy prior Backend image); zero DB migration rollback needed.
