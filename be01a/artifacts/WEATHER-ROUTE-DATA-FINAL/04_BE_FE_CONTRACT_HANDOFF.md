# 04 — Backend ↔ Frontend Contract Handoff (Route Network Preview & Provenance Audit)

- **OpenAPI Source:** `be01a/docs/BE03_OPENAPI.json` (328 HTTP operations, Flyway V52)
- **Scope:** Backend-only contract documentation. Frontend (`CASMS_WebAdmin`, `CASMS_WebBooking`), Mobile, and POS were NOT modified.

## 1. `POST /api/itinerary/route-network/preview`

- **Allowed Roles:** `OPERATIONS_MANAGER`, `CRUISE_MANAGER`, `SHIP_MANAGER` (`PASSENGER` and other roles → HTTP `403`).
- **Side Effects:** Strictly read-only (`@Transactional(readOnly = true)`). Never mutates `route_leg_version`, `cruise_leg`, `port`, or `weather_reference`.
- **Request Body (`RouteNetworkPreviewRequest`):**
  - `originPortId` (UUID, required)
  - `destinationPortId` (UUID, required; `originPortId == destinationPortId` → HTTP `400 SAME_PORT_LEG_FORBIDDEN`)
  - `shipId` (UUID, optional; if omitted, `travelTime.status = "INSUFFICIENT_DATA"`)
  - `effectiveDate` (ISO date `YYYY-MM-DD`, optional; defaults to current VN date)
  - `weightPolicy` (optional enum: `SHORTEST_DISTANCE`, `FASTEST_TIME`; invalid → HTTP `400 INVALID_WEIGHT_POLICY`)
  - `mandatoryBufferMinutes` (integer `>= 0`, optional; `< 0` → HTTP `400 INVALID_BUFFER`)
  - `optionalReserveMinutes` (integer `>= 0`, optional; `< 0` → HTTP `400 INVALID_BUFFER`)
- **Key Response Fields (`RouteNetworkPreviewResponse`):**
  - `provenanceQuality`: `VERIFIED_REFERENCE | VALIDATED_GEOMETRY | PROVIDER_ESTIMATE | NETWORK_ESTIMATE | LEGACY_SCENARIO | NO_ROUTE | RESTRICTED`
  - `estimateStatus`: `VERIFIED_CONFIRMED_ROUTE | REVIEWED_PROVIDER_ROUTE | WATER_GEOMETRY_ESTIMATE | NO_WATER_GRAPH_PATH | ENDPOINT_SNAP_TOO_FAR | RESTRICTED_PASSENGER_ENDPOINT | RETIRED_OR_INACTIVE_PORT | LEGACY_SCENARIO_ONLY | OUT_OF_REFERENCE_MATRIX`
  - `networkVersion`: `"OSM-VN-bbb05050d16ee708-WATERGRID-V2"`
  - `routeCandidateId`, `routeDistanceNm`, `straightLineLowerBoundNm`, `originSnapMeters`, `destinationSnapMeters`
  - `resolutionSensitivity`: `GRID_DELTA_LE_10_PERCENT | GRID_DELTA_GT_10_PERCENT | COARSER_GRID_NO_PATH | null`
  - `gridDifferencePct`: percentage delta vs 100m coarse grid (when available)
  - `reviewRequired`: `true` for all unverified estimates; `false` ONLY when backed by an official `VERIFIED_REFERENCE`/`VALIDATED_GEOMETRY` `route_leg_version`
  - `eligibleForAutoConfirmation`: **always `false`**
  - `dataLicense`: `"ODbL-1.0"`, `dataAttribution`: `"© OpenStreetMap contributors; extract by Geofabrik."`
  - `existingConfirmedRouteLegVersionId`, `existingConfirmedDistanceNm`, `existingConfirmedSourceReference`, `existingConfirmedSourceQuality` (legacy preserved separately without overwriting)
  - `travelTime`: `{ status, physicalMinimumMinutes, nominalTravelMinutes, mandatoryBufferMinutes, planningMinimumMinutes, optionalReserveMinutes, recommendedMinutes, reason }`
  - `geometry`: `[{ lat, lon }, ...]` (empty when `NO_ROUTE` or `RESTRICTED`)
  - `advisories`: non-empty Vietnamese planning notices including high-sensitivity alert for `GRID_DELTA_GT_10_PERCENT` and `COARSER_GRID_NO_PATH`

## 2. `GET /api/itinerary/route-network/provenance-audit`

- **Allowed Roles:** `OPERATIONS_MANAGER` only (`CRUISE_MANAGER`, `PASSENGER`, etc. → HTTP `403`).
- **Response (`LegacyRouteProvenanceAuditResponse`):**
  - `totalRouteLegVersions`, `referenceCatalogVersion`, `referenceCatalogStatusCounts` (`104/42/14/14`), `countsBySourceQuality`, `items[]`.

## 3. UI Presentation Rules for FE Teams

- Always display `dataAttribution` (`ODbL-1.0`) when rendering OSM water-grid estimates.
- Never label `WATER_GEOMETRY_ESTIMATE` as a verified nautical route or auto-confirm it.
- Highlight `advisories[]` prominently when `resolutionSensitivity` is `GRID_DELTA_GT_10_PERCENT` or `COARSER_GRID_NO_PATH`.
