# CASMS — FLEET-STANDARD-01 Capacity & Occupancy Decisions

- **Status:** `CAPACITY_SOURCE_REQUIRED`, `AREA_MAPPING_REQUIRED`
- **Operational Capacity Formula Implemented:**
  `effective_capacity = min(approved_ship_operating_capacity, model_design_capacity, sum(approved_cabin_max_occupancy of ACTIVE current-generation cabins))`
- **Confirmed Constraints:**
  - `BHAYA_SOUL`: 20 canonical cabins, 4 types (`BS_SIG` 10, `BS_HOR` 2, `BS_SYM` 6, `BS_LEG` 2). Model design reference = 40 guests.
  - `CAPELLA_CRUISE`: 29 canonical cabins (NOT 30 — 2 double-bay family suites `CP_HFM` & `CP_SFM` remain 1 sellable room each), 8 types. Model design reference = 72 guests. Under conservative demo policy `min=1 / max=2`, sellable ceiling is **58 guests** (`29 × 2`); never auto-inflate to 72 without explicit PO-approved occupancy per suite type.
  - `OCV-03` (old cap 24) and `OCV-04` (old cap 20) MUST NOT silently increase capacity just because Bhaya has 20 cabins.
  - `OCV-05/06/08` historical peak confirmed rooms (30/32/32) prove historical voyages MUST remain pinned to their original `model_version_id` and `ship_cabin` rows.
  - Area `operating_capacity` remains `NULL` until PO-approved capacity is provided (no invented values).
