# 02 — Route & Weather Hardening Fix Report

## 1. Defects Found & Fixed on PR #168 (`feat/route-data-02`)

### FIX-01 (R01) — Exact-Byte LF SHA-256 Verification, `.gitattributes` Pinning & Dual-Checksum Manifest
- **Root Cause:** `MaritimeRouteReferenceCatalog.sha256()` silently normalized `\r\n -> \n`, masking potential CRLF drift, while `.gitattributes` did not pin `route-reference/**` to LF and no manifest recorded the original upstream ZIP CRLF SHA-256 (`e5486da2...`) separately from the canonical LF SHA-256 (`5cf7a695...`).
- **Files Changed:**
  - `.gitattributes` (lines 11–14)
  - `be01a/src/main/resources/route-reference/OSM-VN-bbb05050d16ee708-WATERGRID-V2/UPSTREAM_SOURCE_MANIFEST.json`
  - `be01a/src/main/java/com/casms/coreiam/MaritimeRouteReferenceCatalog.java`
- **DB/API Impact:** Zero DB schema change; fail-closed startup verification on exact raw LF bytes.
- **Verification:** `MaritimeRouteReferenceCatalogTest#checksumMismatchAndCrlfDriftFailClosed_andConcurrentIdempotentLoadsMatch` — **PASS**.
- **Residual Risk:** None.

### FIX-02 (R01) — Strict CSV ↔ GeoJSON ↔ Summary Cross-Validation
- **Root Cause:** `MaritimeRouteReferenceCatalog.loadFromBytes()` only verified `route_candidate_id` existence and `size >= 2`, without checking GeoJSON `origin_code`/`destination_code`, `geometry_vertices`, `resolution_sensitivity` enum validity, `outcomes` breakdown, or `new_estimates_without_legacy`.
- **Files Changed:** `be01a/src/main/java/com/casms/coreiam/MaritimeRouteReferenceCatalog.java`
- **DB/API Impact:** Fail-closed startup validation; exposes `countsByResolutionSensitivity()` and `newEstimatesWithoutLegacyCount()`.
- **Verification:** `MaritimeRouteReferenceCatalogTest#rejectsDuplicatePair_andGeometryEndpointOrVertexMismatch` + `loadsCanonical174PairCatalogWithExactStatusSensitivityAndZeroApproved` — **PASS**.
- **Residual Risk:** None.

### FIX-03 (R04) — High-Sensitivity Advisory Enum Mismatch (`DELTA_GT_10_PCT` → `GRID_DELTA_GT_10_PERCENT`)
- **Root Cause:** `MaritimeRoutePreviewService.java:244` checked `"DELTA_GT_10_PCT"` instead of the dataset's actual enum value `"GRID_DELTA_GT_10_PERCENT"`, causing all 4 high-delta legs (up to 45.23% grid difference) to omit the OPS review advisory.
- **Files Changed:** `be01a/src/main/java/com/casms/coreiam/MaritimeRoutePreviewService.java`
- **DB/API Impact:** Emits mandatory OPS sensitivity advisory in `advisories[]` for all 4 `GRID_DELTA_GT_10_PERCENT` legs and all 52 `COARSER_GRID_NO_PATH` legs.
- **Verification:** `PostgresRouteReferenceIntegrationTest` (`HL-TT -> HL-TN`, 45.2% delta) — **PASS on PG17 CI**.
- **Residual Risk:** None.

### FIX-04 (R03) — Prevent Legacy Travel-Time Leakage on `RESTRICTED` / `RETIRED` / `NO_ROUTE`
- **Root Cause:** `MaritimeRoutePreviewService.java:259` computed `distForTime = routeDistanceNm != null ? routeDistanceNm : existingDist`. If a `RESTRICTED`, `RETIRED`, `ENDPOINT_SNAP_TOO_FAR`, or `NO_WATER_GRAPH_PATH` pair had an old `LEGACY_SCENARIO` row, `routeDistanceNm` was `null` while `travelTime.status` leaked `"COMPUTED"`.
- **Files Changed:** `be01a/src/main/java/com/casms/coreiam/MaritimeRoutePreviewService.java`
- **DB/API Impact:** `distForTime` now uses `existingDist` ONLY when `estimateStatus` is `LEGACY_SCENARIO_ONLY`. Restricted/retired/no-route pairs always return `travelTime.status = "INSUFFICIENT_DATA"`.
- **Verification:** `PostgresRouteReferenceIntegrationTest` (seeded legacy leg on `NT-VT -> NT-MUN` restricted pair) — **PASS on PG17 CI**.
- **Residual Risk:** None.

### FIX-05 (R03/R06) — `weightPolicy` Validation & `BE03_OPENAPI.json` Contract Completeness
- **Root Cause:** Invalid `weightPolicy` strings were silently ignored; `BE03_OPENAPI.json` lacked `requestBody` schema and `400`/`403` responses on `/api/itinerary/route-network/preview` and `403` on `/api/itinerary/route-network/provenance-audit`.
- **Files Changed:**
  - `be01a/src/main/java/com/casms/coreiam/MaritimeRoutePreviewService.java`
  - `be01a/docs/BE03_OPENAPI.json`
- **DB/API Impact:** Invalid `weightPolicy` returns HTTP `400 INVALID_WEIGHT_POLICY`; OpenAPI accurately documents request schema and error statuses while preserving 328 HTTP operations.
- **Verification:** `PostgresRouteReferenceIntegrationTest` + `BeHandoffG1G6_20261230UnitTest` + `BeHandoffR3_20261229UnitTest` — **PASS**.
- **Residual Risk:** None.

## 2. Weather Monitoring (PR #167)

- **Fixes Required:** **0** — All W01–W07 and R01–R04 controls verified intact; `WeatherMonitoringService` operates independently of missing route legs. PR #167 (`82b8fe6aacc77dd86b4b8c2b7a859a63ae3b2e2f`, CI Run `53302985858` SUCCESS) untouched.
