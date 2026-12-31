# CASMS — BE → FE Handoff Contract (`04_BE_FE_HANDOFF`)

> **Read-only FE audit only:** Zero files in `CASMS_Frontend` were modified in this task. All contracts below are synchronized with `be01a/docs/BE03_OPENAPI.json` (exact **326 HTTP operations**) and `be01a/docs/sequence-diagrams/BE03_API_INVENTORY.md`.

## 1. BE-01 — Cruise Templates RBAC (`CRUISE_MANAGER` Only Writes)
- **5 Write Endpoints (`x-roles: ["CRUISE_MANAGER"]`):**
  - `POST /api/cruise-templates` (`403` for non-CM; `409` on `TEMPLATE_CODE_EXISTS`)
  - `PATCH /api/cruise-templates/{id}` (`403` for non-CM; `409` on `RETIRED` or revision mismatch)
  - `POST /api/cruise-templates/{id}/retire` (`403` for non-CM; `409` if already `RETIRED`)
  - `POST /api/cruise-templates/{id}/versions` (`403` for non-CM; `409` if parent template is `RETIRED`)
  - `POST /api/cruise-templates/{id}/versions/{versionId}/retire` (`403` for non-CM; `409` if already `RETIRED`)
- **Read & Preview Unchanged:** `GET /api/cruise-templates*` and `POST /api/cruise-templates/{id}/materialize-preview` remain accessible to `OPERATIONS_MANAGER`.
- **FE Consumers Audited (Read-Only):** `shared/api/clean-core-roles.ts`, `features/planning-clean-core/planning-api.ts`, `features/planning-clean-core/CruiseStudioPage.tsx`, `features/planning-clean-core/StudioItineraryTab.tsx`.

## 2. BE-02 + R02 — Port Operations RBAC & Sync-Closed Guard (Assigned `STAFF_MANAGER` Only)
- **5 Write / Preview Endpoints (`x-roles: ["STAFF_MANAGER"]`, must be actively assigned on `IN_PROGRESS` cruise with offline sync NOT `CLOSED`):**
  - `POST /api/cruises/{id}/stops/{stopId}/actual-events` (`403` for OPS & unassigned STAFF; `409` if not `IN_PROGRESS`, sync `CLOSED`, or duplicate without `supersedesEventId` + `correctionReason`; `422` on sequence/chronology violation)
  - `POST /api/cruises/{id}/timing-incidents` (`403` for OPS & unassigned STAFF; `409` if not `IN_PROGRESS` or sync `CLOSED`)
  - `PATCH /api/cruises/{id}/timing-incidents/{incidentId}` (`403` for OPS & unassigned STAFF; `409` if revision mismatch, not `IN_PROGRESS`, or sync `CLOSED`)
  - `POST /api/cruises/{id}/operational-estimates/preview` (`403` for OPS & unassigned STAFF; **`409` if not `IN_PROGRESS` or offline sync `CLOSED`** — synchronized with commit!)
  - `POST /api/cruises/{id}/operational-estimates` (`403` for OPS & unassigned STAFF; `409` if not `IN_PROGRESS`, sync `CLOSED`, or `baseRevision` mismatch)
- **Read Access Preserved:** `GET /api/cruises/{id}/operational-timeline` and `GET /api/cruises/{id}/actual-itinerary` remain `200` for `OPERATIONS_MANAGER` and assigned `STAFF_MANAGER` (even after offline sync is `CLOSED`).
- **FE Consumers Audited (Read-Only):** `features/planning-clean-core/trip-operations-api.ts`, `features/cruises/components/DepartureDelay.tsx`, `features/cruises/components/DepartureDelayHistory.tsx`, `features/dashboard-clean-core/OperationsOverviewView.tsx`.

## 3. BE-03 + R01 — Actual Stop Event Sequence Contract by Stop Type
- **Departure port (`seq == 1`):**
  - `ACTUAL_DEPARTURE` is allowed directly **without** requiring `ACTUAL_ARRIVAL`.
- **Intermediate port (`1 < seq < maxSeq`):**
  - `ACTUAL_ARRIVAL` MUST be recorded before `ACTUAL_DISEMBARK`, `ACTUAL_RETURN_TO_SHIP`, or `ACTUAL_DEPARTURE` (`422 ACTUAL_ARRIVAL_REQUIRED`).
  - **No passengers disembarked:** `ACTUAL_ARRIVAL` → `ACTUAL_DEPARTURE` directly is **VALID** (`201`).
  - **Passengers disembarked (`ACTUAL_DISEMBARK` recorded):** `ACTUAL_RETURN_TO_SHIP` MUST be recorded before normal `ACTUAL_DEPARTURE` (`422 ACTUAL_RETURN_TO_SHIP_REQUIRED`); `ACTUAL_RETURN_TO_SHIP` requires `ACTUAL_DISEMBARK` (`422 ACTUAL_DISEMBARK_REQUIRED`).
- **Final port (`seq == maxSeq && maxSeq > 1`):**
  - `ACTUAL_ARRIVAL` is allowed (`201`); `ACTUAL_DEPARTURE` is strictly rejected (`422 FINAL_PORT_DEPARTURE_NOT_ALLOWED`).
  - Recording final-port `ACTUAL_ARRIVAL` **never** auto-completes the cruise.
- **Inter-stop chronology & Historical Corrections:**
  - `ACTUAL_ARRIVAL` at stop `seq > 1` cannot precede previous stop's `ACTUAL_DEPARTURE` or `ACTUAL_ARRIVAL` (`422`).
  - Append-only corrections (`supersedesEventId` + `correctionReason`) preserve legacy history compatibility without creating synthetic events or blocking valid historical timestamp fixes.

## 4. BE-04 — `CruiseManagerView` Schema (`managerUsername`)
- OpenAPI schema `#/components/schemas/CruiseManagerView` linked on `PUT /api/cruises/{id}/manager` and `GET /api/cruises/{id}/assignments`:
  ```json
  {
    "id": "uuid",
    "cruiseId": "uuid",
    "managerUserId": "uuid",
    "managerUsername": "staff_manager_01",
    "assignmentType": "STAFF_MANAGER",
    "assignedBy": "uuid",
    "assignedAt": "2027-01-01T00:00:00Z",
    "active": true
  }
  ```
- **FE Consumers Audited (Read-Only):** `features/assignments/assignment-candidates-api.ts`, `features/planning-clean-core/StudioResourcesTab.tsx`, `features/planning-clean-core/planning-api.ts`.

## 5. BE-06 — Weather Monitoring Endpoint Reference
- Manual execution endpoint is **`POST /api/ops/weather-monitoring/run`** (`OPERATIONS_MANAGER`, mutating). Read endpoints: `GET /api/ops/weather-alerts`, `GET /api/ops/weather-alerts/{id}/history`, `GET /api/ops/weather-bulletins`, `GET /api/cruises/{id}/weather-references`.
