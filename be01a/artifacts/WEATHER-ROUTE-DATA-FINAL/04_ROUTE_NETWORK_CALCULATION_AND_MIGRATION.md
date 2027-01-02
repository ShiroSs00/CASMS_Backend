# 04 — Route Network Calculation & Schema/Migration Impact

## 1. Database Schema & Migration Impact
- **Status:** **`NO_SCHEMA_CHANGE`** (stays on Flyway **V52**, **107** base tables, **198** ACL objects, zero modification to existing migrations or historical `route_leg_version` / `cruise_leg` / approved snapshot rows).
- **HTTP Operations:** `326 → 328` (adds 2 read-only endpoints documented in `BE03_OPENAPI.json`, `BE03_API_INVENTORY.md`, and Mermaid sequence diagrams `itx-21-routenetworkpreview.md`, `itx-22-routenetworkprovenanceaudit.md`; never resurrects retired `/api/route-legs/estimate`).

## 2. Backend Implementation (`be01a/`)
- **`be01a/pom.xml`:** Added official **`net.sf.geographiclib:GeographicLib-Java:2.0`** (MIT, Charles Karney WGS84 ellipsoid geodesic).
- **`MaritimeRouteNetworkEngine.java`:**
  - Exact WGS84 inverse geodesic (`Geodesic.WGS84.Inverse`), exact `1 NM = 1852.0 m` conversion, polyline distance sum, and endpoint WGS84 straight-line lower-bound sanity check.
  - Directed graph (`NetworkNode`, `NetworkEdge`) with strict quarantine guards (`SAME_PORT_OR_MISSING_ENDPOINTS`, `LAND_INTERSECTION`, `EXCESSIVE_SNAP_DISTANCE`, `ZERO_OR_NEGATIVE_DISTANCE`, `GEOMETRY_SHORTER_THAN_GEODESIC_LOWER_BOUND`, `COARSE_2_VERTEX_STRAIGHT_LINE_NOT_VALIDATED`).
  - Directed **Dijkstra** shortest-path router supporting `SHORTEST_DISTANCE` and `FASTEST_TIME` policies, cluster isolation, network version, date validity (`effectiveFrom/effectiveTo`), vessel `draft`/`beam`/`shipScopeId`, per-edge speed caps, and `RESTRICTED` endpoint blocking.
  - Preserves intermediate waypoints and concatenated polyline geometry without adding dwell time at pass-through waypoints.
  - Travel-time formula strictly aligned with `ItineraryFeasibilityEngine`: `physicalMin = ceil(60 * NM / maxKnots)`, `nominalMin = ceil(60 * NM / planningKnots)`, `planningMin = max(nominalMin, physicalMin) + mandatoryBuffer`, `recommendedMin = planningMin + optionalReserve`. Rejects `planningKnots > maxKnots` (`IMPOSSIBLE_SPEED`) and returns `INSUFFICIENT_DATA` on missing speed/distance (never fills `0`).
  - Versioned `RouteComputationCache` keyed by `(origin, dest, shipId, modelVersionId, policy, networkVersion, coordinateRevision, effectiveDate)`.
  - `IdempotentEdgeImporter` with SHA-256 deduplication, quarantine accounting, and atomic rollback on hash conflict.
- **`MaritimeRoutePreviewService.java` & `MaritimeRoutePreviewApi.java`:**
  - `POST /api/itinerary/route-network/preview` (`OPERATIONS_MANAGER`, `CRUISE_MANAGER`, `SHIP_MANAGER`): read-only preview returning `provenanceQuality`, `eligibleForAutoConfirmation=false`, WGS84 lower bound, existing `route_leg_version` inspection, travel-time breakdown, and advisories.
  - `GET /api/itinerary/route-network/provenance-audit` (`OPERATIONS_MANAGER`): read-only classification of all `casms_core.route_leg_version` rows separating `LEGACY_SCENARIO` from `status=CONFIRMED`.

## 3. Weather – Route Isolation (Section C4)
- Zero edits to `ItineraryService.java`, `WeatherProviderAdapter.java`, or `WeatherMonitoringService.java`.
- Reference ports and transit waypoints do NOT enter `casms_core.port` as `ACTIVE` and NEVER trigger Weather scheduler calls or alerts.
- Preview endpoints are `@Transactional(readOnly = true)` and NEVER mutate itinerary or weather tables.
