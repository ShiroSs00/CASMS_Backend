# 01 — Database & Source Integrity Parity (`OSM-VN-bbb05050d16ee708-WATERGRID-V2`)

## 1. Upstream Archive & Dual-Checksum Provenance (CRLF vs Canonical LF)

- **Upstream Archive:** `CASMS_ROUTE_DATA_REFERENCE_20270102.zip`
- **Archive SHA-256:** `7a7270c65a4eba3600579981265555fe418e665c8486c5abbfd3c4c9fab52c14` (`29/29` files verified against ZIP `SHA256SUMS.txt`, `ok=29, bad=0`)
- **License & Attribution:** `ODbL-1.0` — `© OpenStreetMap contributors; extract by Geofabrik.` (Zero ODM commercial-restricted records included.)
- **Line-Ending Policy:** `.gitattributes` pins `be01a/src/main/resources/route-reference/**` (`*.csv`, `*.geojson`, `*.json`, `*.txt`) to `text eol=lf`. `UPSTREAM_SOURCE_MANIFEST.json` records BOTH the upstream raw ZIP checksum and the canonical LF checksum without conflating them. `MaritimeRouteReferenceCatalog` verifies exact raw bytes against `SHA256SUMS.txt` (LF) and fails closed on any mismatch or CRLF drift.

| Bundled Resource | Upstream ZIP EOL | Upstream Raw ZIP SHA-256 | Canonical LF SHA-256 (Verified at Runtime) |
|---|---|---|---|
| `ROUTE_CANDIDATE_MATRIX_174.csv` | CRLF (175 lines, 62,748 B) | `e5486da2177918f42715810fb311bf888f4a8041b8a0c91f9633b801ff16a825` | `5cf7a695b56e4b1e5e3c7189af29de171d1ada5acb306ba3828fda45423b68c6` |
| `ROUTE_CANDIDATE_GEOMETRIES.geojson` | LF (90,789 B) | `a53b315383e9db72284cedc7ece2166f54dc9afcc816df3914c82ec0527e29d6` | `a53b315383e9db72284cedc7ece2166f54dc9afcc816df3914c82ec0527e29d6` |
| `ROUTE_BUILD_SUMMARY.json` | LF (484 B) | `f03026cf7b351146b4d1f43f681288df47086fdbd7f7e2572ef5d6c2219b5f7c` | `f03026cf7b351146b4d1f43f681288df47086fdbd7f7e2572ef5d6c2219b5f7c` |

## 2. Canonical Database Parity Table

| Metric | Expected | Verified Actual | Verification Source |
|---|---:|---:|---|
| HF03 Port Points | 30 | **30** | SQLite `port_snapshot=30`, `port_crosswalk=30` |
| ACTIVE Points | 28 | **28** | SQLite `port_approach=28` |
| Port Registry | 323 | **323** | SQLite `registry_snapshot=323` |
| Historical Legs | 605 | **605** | SQLite `historical_leg_snapshot=605` |
| Intra-Cluster Directed Pairs | 174 | **174** | `MaritimeRouteReferenceCatalog` + PG17 CI |
| `WATER_GEOMETRY_ESTIMATE` | 104 | **104** | `MaritimeRouteReferenceCatalog` + PG17 CI |
| New Estimates Without Legacy | 77 | **77** | `MaritimeRouteReferenceCatalog` + PG17 CI |
| `NO_WATER_GRAPH_PATH` | 42 | **42** | `MaritimeRouteReferenceCatalog` + PG17 CI |
| `ENDPOINT_SNAP_TOO_FAR` | 14 | **14** | `MaritimeRouteReferenceCatalog` + PG17 CI |
| `RESTRICTED_PASSENGER_ENDPOINT` | 14 | **14** | `MaritimeRouteReferenceCatalog` + PG17 CI |
| Verified / Approved Maritime Geometry | 0 | **0** | Fail-closed assertion on CSV + GeoJSON + Summary |

## 3. Resolution Sensitivity Parity (104 Estimates)

| `resolution_sensitivity` | Count | Behavior |
|---|---:|---|
| `GRID_DELTA_LE_10_PERCENT` | **48** | Estimate returned with `reviewRequired=true`, `eligibleForAutoConfirmation=false` |
| `GRID_DELTA_GT_10_PERCENT` | **4** | Estimate returned + explicit OPS high-sensitivity advisory (`HL-TT>HL-TN` 45.2%, `HL-TN>HL-TT` 45.23%, `LH-ST>HL-TN` 14.69%, `HL-TT>BTL-TCS` 10.4%) |
| `COARSER_GRID_NO_PATH` | **52** | Estimate returned + explicit OPS high-sensitivity advisory |

## 4. PostgreSQL 17 Verification Note

- Local Windows workstation has no native PostgreSQL 17 binary and Docker Desktop daemon is stopped; standalone `out/IMPORT_REFERENCE_PG.sql` (which creates an isolated review-only schema `casms_route_reference_stage` in `casms_route_ref_<suffix>`) was audited for DDL/count assertions and is NOT part of `casms_core` runtime schema.
- Official PostgreSQL 17 runtime verification runs in GitHub Actions `BE01A Clean Core CI` (`PostgresRouteReferenceIntegrationTest` + `verify-clean-core-db.sh --mode=update --require-version=52` on fresh PG17 and V46/V45/V40/V37/V36/V35/V34 upgrade lineage).
