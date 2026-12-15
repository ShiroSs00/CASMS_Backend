# CASMS Frontend Integration Guide — ITX (Itinerary Planning, Feasibility & Decision Support)
## Key Principle
Frontend NEVER computes ETA, sailing slack, insert-stop max stay, tour eligibility, area conflicts, or readiness gates locally. Display canonical Backend responses and send user actions with current `revision`.

## Core Flows
1. **Route Selection:** `GET /api/route-legs?originPortId=&destinationPortId=&shipId=&onDate=&status=CONFIRMED` (directional A->B only).
2. **Template Materialization:** `POST /api/cruise-templates/{id}/materialize-preview` -> shows computed stops, legs, overnight timestamps (`Asia/Ho_Chi_Minh`), slack, and issues before creating the cruise.
3. **Insert-Stop Preview:** `POST /api/cruises/{id}/itinerary/insert-stop-preview` -> renders both `KEEP_DOWNSTREAM_SCHEDULE` and `SHIFT_DOWNSTREAM_SCHEDULE` options with `candidateEarliestArrivalAt`, `candidateLatestDepartureAt`, `maxStayMinutes`, `remainingSlackMinutes`, and structured `issues`.
4. **Eligible Tours at Stop:** `GET /api/cruises/{id}/stops/{stopId}/eligible-activities?proposedStartAt=&requestedHeadcount=` -> displays BOTH eligible and rejected tours with exact rejection codes (`TOUR_RETURN_DEADLINE_EXCEEDED`, `TOUR_LOCATION_MISMATCH`, `SHORE_WINDOW_UNKNOWN`, `CAPACITY_EXCEEDED`).
5. **Impact Preview & Atomic Commit:** `POST /api/cruises/{id}/itinerary/preview` (read-only diff + `affectedEntities`) -> `PUT /api/cruises/{id}/itinerary` with `revision` (handles `409 Conflict` by reloading latest revision).
6. **13-Group Readiness:** `GET /api/cruises/{id}/readiness` returns `checks[]` (13 groups) + `issues[]` + unified `transactionReady` matching public catalogue.
7. **Weather & T-3 Inspection:** `POST /api/cruises/{id}/weather-references/refresh`, `POST /api/cruises/{id}/weather-reviews` (displays `AVAILABLE|STALE|UNAVAILABLE|OUTSIDE_HORIZON`, never SAFE/UNSAFE); `GET /api/cruises/{id}/inspection` shows `t3Policy` and `dueStatus` (`NOT_DUE|DUE|OVERDUE|IN_PROGRESS|READY|FAILED`).
