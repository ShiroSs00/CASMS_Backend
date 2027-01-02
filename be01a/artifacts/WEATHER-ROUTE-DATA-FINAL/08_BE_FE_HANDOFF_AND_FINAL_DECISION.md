# 08 — BE → FE Handoff & Final Decision

## 1. New Read-Only API Contract (No FE Changes Made)
- `POST /api/itinerary/route-network/preview` (`OPERATIONS_MANAGER`, `CRUISE_MANAGER`, `SHIP_MANAGER`):
  - Returns `provenanceQuality` (`VERIFIED_REFERENCE`, `VALIDATED_GEOMETRY`, `PROVIDER_ESTIMATE`, `NETWORK_ESTIMATE`, `STRAIGHT_LINE_REFERENCE`, `LEGACY_SCENARIO`, `NO_ROUTE`, `RESTRICTED`), `eligibleForAutoConfirmation: false`, `straightLineLowerBoundNm`, `routeDistanceNm`, `existingConfirmedSourceQuality`, `travelTime` (`COMPUTED` / `INSUFFICIENT_DATA` / `IMPOSSIBLE_SPEED`), `intermediateWaypointIds`, `geometry`, `reason`, `advisories`.
  - FE should render `provenanceQuality` badge and `advisories` distinctly from `CONFIRMED` approval and NEVER treat `STRAIGHT_LINE_REFERENCE` or `LEGACY_SCENARIO` as certified navigation.
- `GET /api/itinerary/route-network/provenance-audit` (`OPERATIONS_MANAGER`):
  - Returns `totalRouteLegVersions`, `countsBySourceQuality`, and per-leg provenance classification so OPS can track replacement of legacy `GEODESIC_X1_6_PLUS_1_NM_SCENARIO_NOT_NAVIGATION` versions with future evidence-backed versions.

## 2. Mandatory Separated Verdicts (Section G)
- **Weather Source:** **`WEATHER_BE_MERGE_READY`** (PR #167, HEAD `82b8fe6aacc77dd86b4b8c2b7a859a63ae3b2e2f`, CI Run `53302985858` SUCCESS)
- **Route Code:** **`ROUTE_DATA_BE_REVIEW_READY`** (pending PR CI GREEN on `feat/route-data-02`)
- **Route Data Coverage:** **`ROUTE_DATA_COVERAGE_PARTIAL`** (`174/174` accounted: `44 LEGACY_SCENARIO`, `14 RESTRICTED`, `116 NO_ROUTE`, `0 VALIDATED_GEOMETRY`; Eurostat SeaRoute 5 km empirically returned 2-vertex straight snaps for all 174 coastal pairs; NGA WPI/Pub151 HTTP 503, UN/LOCODE HTTP 403, Vinamarine SSL error)
- **Online Route Import:** **`ROUTE_DATA_ONLINE_NOT_RUN`**
- **Online Deploy:** **`WAITING_FOR_APPROVAL`**
- **Weather Runtime Online:** **`RUNTIME_NOT_VERIFIED`**

## 3. Exact Next Action for PO
1. Review & approve merge of **PR #167** (Weather) and the new **ROUTE-DATA-02 PR** (or approve Weather-only release first).
2. To advance coastal Vietnam route coverage from `ROUTE_DATA_COVERAGE_PARTIAL` to `VALIDATED_GEOMETRY`, supply high-resolution coastal maritime channel GeoJSON/ENC data or authorized fleet GPS/AIS tracks for the 6 coastal clusters (especially Ha Long / Bai Tu Long / Lan Ha / Da Nang / Ly Son / Nha Trang / Phu Quoc / Con Dao).
