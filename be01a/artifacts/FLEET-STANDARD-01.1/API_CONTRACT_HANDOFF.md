# FLEET-STANDARD-01.1 — API Contract Handoff (321 Operations)

- **OpenAPI Source of Truth:** `be01a/docs/BE03_OPENAPI.json`
- **API Inventory:** `be01a/docs/sequence-diagrams/BE03_API_INVENTORY.md`
- **Sequence Diagram:** `be01a/docs/sequence-diagrams/fleet-standard-01.md`
- **Total HTTP Operations:** **321** (+1 new operation over FLEET-STANDARD-01's 320)

## 1. New / Updated Endpoints

| Method | Path | Roles | Purpose & Contract Changes |
|---|---|---|---|
| `POST` | `/api/ship-models/{id}/versions/{versionId}/standard-eligibility` | `ADMIN`, `OPERATIONS_MANAGER` | **NEW (FS-R03):** Transitions `standard_eligibility` (`STANDARD_DRAFT`, `STANDARD_APPROVED`, `LEGACY_RESTRICTED`). `STANDARD_APPROVED` requires `ACTIVE` model/version, verified GLB asset, decks/areas/cabins > 0, and 100% `APPROVED` cabin profiles with valid occupancy (`409 CABIN_PROFILE_UNAPPROVED` otherwise). |
| `PUT` | `/api/ship-models/{id}/versions/{versionId}/cabin-profiles` | `ADMIN`, `OPERATIONS_MANAGER` | **HARDENED (FS-R04, FS-R05):** Moved `allowedCabinTypeIds` from request root onto each `ModelCabinProfileUpsertItem` (per-cabin-profile scope). When `approvalStatus == APPROVED`, requires non-null `approvedMinOccupancy` and `approvedMaxOccupancy` matching `cabin_type` (`422 OCCUPANCY_REQUIRED_FOR_APPROVAL`, `422 OCCUPANCY_MISMATCH_WITH_CABIN_TYPE`). Never exposes `PENDING_APPROVAL` types. |
| `GET` | `/api/cabin-types?modelVersionId=&activeOnly=` | Internal fleet/cruise roles | **HARDENED (FS-R05):** Returns ONLY cabin types referenced by `APPROVED` profiles (default or per-profile approved alternatives). |
| `POST` | `/api/ships` | `SHIP_PROVISION` + `SHIP_MANAGER_ASSIGN` | **HARDENED (FS-R03, FS-R04):** Blocks `STANDARD_DRAFT` and `LEGACY_RESTRICTED` (`409 MODEL_NOT_STANDARD_ELIGIBLE`). Auto-materializes 100% cabins & areas on `STANDARD_APPROVED` with zero silent occupancy fallback. |
| `PATCH` | `/api/ships/{shipId}/cabins/{cabinId}` | `SHIP_MANAGER` (assigned) | **HARDENED (FS-R06):** Rejects edits/reactivation of `HISTORICAL` generation cabins with `409 HISTORICAL_CABIN_IMMUTABLE`. |
| `POST` | `/api/ships/{id}/model-cutover/dry-run` | `ADMIN`, `OPERATIONS_MANAGER` | **HARDENED (FS-R07):** Evaluates cruises, maintenance, active POS placements, active offering placements, open offline sessions/sync states, open settlements, and `STANDARD_APPROVED` eligibility. `planHash` covers profile revisions & dependency counts. |
| `POST` | `/api/ships/{id}/model-cutover/apply` | `ADMIN`, `OPERATIONS_MANAGER` | **HARDENED (FS-R02, FS-R07):** Executes via DB `SECURITY DEFINER` function `casms_core.execute_authorized_ship_model_cutover(...)` after validating `planHash`, CAS `revision`, and `confirmation = APPLY_SHIP_MODEL_CUTOVER`. |

## 2. Client Handoff Notes (FE / Mobile / POS — Not Modified in This Phase)

- WebAdmin / WebBooking / Mobile / POS were **not** modified.
- Mobile WebP texture compatibility on real iOS/Android devices remains `CLIENT_TEST_PENDING`.
