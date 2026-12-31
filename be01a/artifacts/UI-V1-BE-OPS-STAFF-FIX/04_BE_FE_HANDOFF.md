# CASMS — BE → FE Handoff Contract (`04_BE_FE_HANDOFF`)

> **Read-only FE audit only:** Zero files in `CASMS_Frontend` were modified in this task. Below are the exact BE contract changes FE should consume when FE sync resumes.

## 1. BE-01 — Cruise Templates RBAC (`CRUISE_MANAGER` Only Writes)
- **Affected Endpoints:**
  - `POST /api/cruise-templates` -> `CRUISE_MANAGER` only (`OPERATIONS_MANAGER` now gets `403`).
  - `PATCH /api/cruise-templates/{id}` -> `CRUISE_MANAGER` only (`OPERATIONS_MANAGER` now gets `403`).
  - `POST /api/cruise-templates/{id}/retire` -> `CRUISE_MANAGER` only (`OPERATIONS_MANAGER` now gets `403`).
  - `POST /api/cruise-templates/{id}/versions` -> `CRUISE_MANAGER` only (`OPERATIONS_MANAGER` gets `403`; creating a version on a `RETIRED` template now returns `409 CONFLICT`).
  - `POST /api/cruise-templates/{id}/versions/{versionId}/retire` -> `CRUISE_MANAGER` only (`OPERATIONS_MANAGER` now gets `403`).
- **Unchanged Read/Preview:** `GET /api/cruise-templates*` and `POST /api/cruise-templates/{id}/materialize-preview` remain accessible to `OPERATIONS_MANAGER`.
- **FE Consumers Audited (Read-Only):** `shared/api/clean-core-roles.ts`, `features/planning-clean-core/planning-api.ts`, `features/planning-clean-core/CruiseStudioPage.tsx`, `features/planning-clean-core/StudioItineraryTab.tsx`.
  - **Action for FE:** Hide/disable template create/edit/retire/version-create buttons for `OPERATIONS_MANAGER` (read-only view); disable "New Version" when template `status === 'RETIRED'`.

## 2. BE-02 — Port Operations RBAC (Assigned `STAFF_MANAGER` Only Writes)
- **Affected Endpoints:**
  - `POST /api/cruises/{id}/stops/{stopId}/actual-events` -> assigned `STAFF_MANAGER` only (`OPERATIONS_MANAGER` now gets `403`).
  - `POST /api/cruises/{id}/timing-incidents` -> assigned `STAFF_MANAGER` only (`403` for OPS).
  - `PATCH /api/cruises/{id}/timing-incidents/{incidentId}` -> assigned `STAFF_MANAGER` only (`403` for OPS).
  - `POST /api/cruises/{id}/operational-estimates/preview` -> assigned `STAFF_MANAGER` only (`403` for OPS).
  - `POST /api/cruises/{id}/operational-estimates` -> assigned `STAFF_MANAGER` only (`403` for OPS).
- **Unchanged Read:** `GET /api/cruises/{id}/operational-timeline` and `GET /api/cruises/{id}/actual-itinerary` remain readable by `OPERATIONS_MANAGER`.
- **FE Consumers Audited (Read-Only):** `features/planning-clean-core/trip-operations-api.ts`, `features/cruises/components/DepartureDelay.tsx`, `features/cruises/components/DepartureDelayHistory.tsx`, `features/dashboard-clean-core/OperationsOverviewView.tsx`.
  - **Action for FE:** Render port-operations controls as read-only for `OPERATIONS_MANAGER`; show mutation forms only for assigned `STAFF_MANAGER` when cruise is `IN_PROGRESS`.

## 3. BE-03 — Actual Stop Event Sequence by Stop Type
- **Departure port (`seq == 1`):** FE should offer `ACTUAL_DEPARTURE` directly without forcing `ACTUAL_ARRIVAL`.
- **Intermediate port (`1 < seq < maxSeq`):** Enforce UI progression `ACTUAL_ARRIVAL` -> `ACTUAL_DISEMBARK` -> `ACTUAL_RETURN_TO_SHIP` -> `ACTUAL_DEPARTURE`. Out-of-order requests return `422` (`ACTUAL_ARRIVAL_REQUIRED`, `ACTUAL_DISEMBARK_REQUIRED`).
- **Final port (`seq == maxSeq`):** Offer `ACTUAL_ARRIVAL` only (never `ACTUAL_DEPARTURE`, which returns `422 FINAL_PORT_DEPARTURE_NOT_ALLOWED`).

## 4. BE-04 — `managerUsername` in Cruise Assignments
- **Updated DTO (`CruiseManagerView`)** on `GET /api/cruises/{id}/assignments` and `PUT /api/cruises/{id}/manager`:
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
  - **Action for FE:** Display `managerUsername` instead of raw `managerUserId` UUID.

## 5. BE-06 — Weather Monitoring UI Note
- `features/planning-clean-core/WeatherMonitoringPage.tsx` and `weather-monitoring-api.ts` should gracefully display `UNAVAILABLE` / `OUTSIDE_HORIZON` / `STALE` states while live AWS weather flags remain `false` until PO approves activation.
