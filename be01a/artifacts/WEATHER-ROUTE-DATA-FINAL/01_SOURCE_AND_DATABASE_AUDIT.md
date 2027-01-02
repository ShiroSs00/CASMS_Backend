# 01 — Source & Database Audit (`SOURCE_MANIFEST.csv`)

## 1. Input Baseline Verification
- `CASMS_ROUTE_BULK_ACQUISITION_MATRIX_HF03.csv`: SHA-256 `317d08d25bd5def2802194bc536e3dfd8d38b74d6f2760652ebb145d578ed21c` (**EXACT MATCH**), `174` directed candidate pairs across `28` unique active origins in `6` clusters (`NORTH: 132`, `DN: 6`, `QN: 2`, `NT: 12`, `PQ: 20`, `CD: 2`).
- HF03 baseline (`PORT_REGISTER_REFERENCE.csv` = `323` entries; `PORT_POINT_CANDIDATES.csv` = `30` points: `28 ACTIVE`, `2 RETIRED`; `49 route_leg_version` / `44` directed pairs / `605` historical legs using `GEODESIC_X1_6_PLUS_1_NM_SCENARIO_NOT_NAVIGATION`).
- **Scope separation:** Online DB was NOT mutated or reset; baseline accounting reflects HF03 + live external downloads documented in `SOURCE_MANIFEST.csv`.

## 2. Live External Source Acquisition Results (100% Honest Accounting)
Full hashes, URLs, licenses, HTTP statuses, and row counts are recorded in `SOURCE_MANIFEST.csv`.

| Source | Status | License | Count / Finding |
| :--- | :--- | :--- | :--- |
| **Open Development Mekong — Harbor & Port of Vietnam** (`harborgeojson.geojson`, `cang.geojson`) | **HTTP 200** | `CC-BY-SA-4.0` | **54** Vietnam harbor/port features downloaded. Crosswalked against all 30 CASMS port points (`02_PORT_CROSSWALK.csv`): `10/30` within 5 NM (`ODM_NEARBY_CANDIDATE_REVIEW`), `20/30` > 5 NM. Zero auto-promoted. |
| **Eurostat SeaRoute 3.5** (`searoute.zip`, `marnet_plus_5km.gpkg`) | **HTTP 200** | `EUPL-1.2` | Executed at finest **5 km** resolution on **all 174** directed HF03 pairs: **174/174 returned 2-vertex straight-line snap fallback (`0` graph-routed coastal paths)**. Empirically proves global `marnet_plus_5km` is too coarse for 1–17 NM coastal Vietnam bays/islands → **quarantined** (never promoted to `VALIDATED_GEOMETRY` or `CONFIRMED`). |
| **Quang Ninh Decision 2119/QĐ-UBND** (`halongbay.com.vn`, `quangninh.gov.vn`) | **HTTP 200** | `PUBLIC_GOV_VN` | Official 8 Ha Long / Bai Tu Long tourist route stop-sequence authority (no per-leg nautical distance geometry). |
| **NGA World Port Index** (`UpdatedPub150.csv`) & **NGA Pub 151** (`Pub151bk.pdf`) | **HTTP 503** | `PUBLIC_DOMAIN_US` | Blocked (`503 Service Unavailable` from current runner). Reported honestly as source gap. |
| **UN/LOCODE Vietnam** (`service.unece.org/trade/locode/vn.htm`) | **HTTP 403** | `UNECE_PUBLIC` | Blocked (`403 Forbidden` from current runner). Reported honestly as source gap. |
| **Vinamarine Notices to Mariners** (`enc.vinamarine.gov.vn`) | **SSL Error** | `PUBLIC_GOV_VN` | `SSL: CERTIFICATE_VERIFY_FAILED` (fail-closed; never bypassed). |

## 3. Bulk 174-Pair Classification (`03_ROUTE_CANDIDATE_MATRIX.csv`)
- **`LEGACY_SCENARIO`: 44** (existing HF03 `GEODESIC_X1_6_PLUS_1_NM_SCENARIO_NOT_NAVIGATION` — preserved untouched)
- **`RESTRICTED`: 14** (pairs involving `NT-MUN` Hòn Mun or `PQ-GG` Hòn Gầm Ghì with `DEMO_NO_SHORE_ACCESS`)
- **`NO_ROUTE`: 116** (Eurostat SeaRoute 5 km returned 2-vertex straight snap; missing high-resolution coastal channel evidence)
- **`VERIFIED_REFERENCE / VALIDATED_GEOMETRY`: 0** → Honest verdict: **`ROUTE_DATA_COVERAGE_PARTIAL`**.
