# CASMS — RBAC & Business Fix Report (`01_RBAC_AND_BUSINESS_FIX_REPORT`)

## 1. Files Modified (Backend Only)

1. `be01a/src/main/java/com/casms/coreiam/CruisePlanningService.java`
   - **BE-01:** Changed `store.authorize(actor, CRUISE_MANAGER, OPERATIONS_MANAGER)` to `store.authorize(actor, CRUISE_MANAGER)` in:
     - `createTemplate` (`POST /api/cruise-templates`)
     - `updateTemplate` (`PATCH /api/cruise-templates/{id}`)
     - `retireTemplate` (`POST /api/cruise-templates/{id}/retire`)
     - `retireTemplateVersion` (`POST /api/cruise-templates/{id}/versions/{versionId}/retire`)
   - **BE-04:**
     - `listAssignments` (`GET /api/cruises/{id}/assignments`): joined `casms_core.app_user u ON u.id = cm.manager_user_id` to return `managerUsername`.
     - `assignManager` (`PUT /api/cruises/{id}/manager`): selected `username` from `casms_core.app_user` and returned it in `CruiseManagerView.managerUsername`.
2. `be01a/src/main/java/com/casms/coreiam/ItineraryService.java`
   - **BE-01:** Changed `createTemplateVersion` (`POST /api/cruise-templates/{id}/versions`) to `store.authorize(actor, CRUISE_MANAGER)`.
   - **BE-01 Lifecycle Guard:** Selected `id, status` with `FOR UPDATE` from `casms_core.cruise_template` and enforced `store.state(tpl, "ACTIVE")` so creating a new `ACTIVE` version on a `RETIRED` template fails closed with `409 CONFLICT`.
3. `be01a/src/main/java/com/casms/coreiam/VoyagePortOperationsService.java`
   - **BE-02:** Changed `authorizeOperationalWritePreview` and `requireOperationalWrite` to `store.authorize(actor, STAFF_MANAGER)` with unconditional `requireAssignedRole(actor.id(), cruiseId, "STAFF_MANAGER")`. Retained `OPERATIONS_MANAGER` in `authorizeOperationalRead`.
   - **BE-03:** Hardened `recordActualStopEvent` with stop-type sequence checks:
     - Queries `MAX(seq)` for the cruise.
     - `stopSeq == 1` (Departure port): allows `ACTUAL_DEPARTURE` directly without requiring `ACTUAL_ARRIVAL`.
     - `stopSeq > 1` (Intermediate & Final ports): requires canonical `ACTUAL_ARRIVAL` before `ACTUAL_DISEMBARK`, `ACTUAL_RETURN_TO_SHIP`, or `ACTUAL_DEPARTURE` (`422 ACTUAL_ARRIVAL_REQUIRED`).
     - Any stop: requires canonical `ACTUAL_DISEMBARK` before `ACTUAL_RETURN_TO_SHIP` (`422 ACTUAL_DISEMBARK_REQUIRED`).
     - `maxSeq > 1 && stopSeq == maxSeq` (Final port): rejects `ACTUAL_DEPARTURE` (`422 FINAL_PORT_DEPARTURE_NOT_ALLOWED`).
     - Preserves append-only corrections (`supersedesEventId` + `correctionReason`), idempotency (`clientEventId`), future-time guard, `sync CLOSED` guard, and never auto-completes the cruise.
4. `be01a/src/main/java/com/casms/coreiam/CruiseDtos.java`
   - **BE-04:** Added `String managerUsername` to `CruiseDtos.CruiseManagerView` (with 7-arg backward-compatible constructor).
5. `be01a/docs/BE03_OPENAPI.json`
   - Updated operation summaries for `/api/cruise-templates`, `/api/cruises/{id}/manager`, and `/api/cruises/{id}/assignments` while keeping the exact 326 HTTP operations unchanged.

## 2. Preserved Invariants
- Zero edits to migrations `B40..V52`.
- Zero edits to `CASMS_Frontend`, Mobile, or APK.
- Zero changes to auto-code groups (`PRD-`, `OFF-`, `ACT-`, `TEAM-`) or Finance-selected `dueDate`.
- Zero changes to SePay, SMTP, OTP, or AWS deployment/database state.
