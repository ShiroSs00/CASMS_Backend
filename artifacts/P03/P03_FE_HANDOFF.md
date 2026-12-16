# CASMS P03 — Frontend Handoff (Main Flow 2: Cruise Planning Studio)

## 1. Breaking / New Contract Changes for FE
1. **`POST /api/cruises` now REQUIRES both `templateId` and `templateVersionId`:**
   - Missing either field returns `400 Bad Request`.
   - Use `GET /api/cruise-templates`, `GET /api/cruise-templates/{id}`, `GET /api/cruise-templates/{id}/versions`, and `GET /api/cruise-templates/{id}/versions/{versionId}` to let `CRUISE_MANAGER` pick an explicit `ACTIVE` version.
   - `CruiseDetail` now includes `templateVersionId` and `latestReviewEvent`.
2. **CF-09 `coverageMode` on `CruiseOffering`:**
   - `POST /api/cruises/{id}/offerings` and `PATCH /api/cruises/{id}/offerings/{offeringId}` accept `coverageMode`: `"FULL_VOYAGE"` (default) or `"SCHEDULED_WINDOWS"`.
   - `SCHEDULED_WINDOWS` allows attaching a commercial offering whose contract/rate covers only specific supply days in `Asia/Ho_Chi_Minh`, but requires >= 1 valid `offering_window` before submit/approve (`OFFERING_WINDOWS_REQUIRED` readiness blocker).
3. **Full Backend Reloadability (remove any FE `localStorage` draft workarounds):**
   - Offerings: `GET/PATCH/DELETE /api/cruises/{id}/offerings(/{offeringId})` (writes allowed for assigned `CRUISE_MANAGER` or assigned `ACTIVITY_SERVICE_MANAGER`)
   - Windows: `GET /api/cruises/{id}/windows` (select detail by `id` from list; no `GET /{windowId}` route), `PATCH/DELETE /api/cruises/{id}/windows/{windowId}`
   - Packages: `GET/PATCH/DELETE /api/cruises/{id}/packages(/{packageId})`
   - Note: See `artifacts/P03.1/P03_1_FE_HANDOFF.md` and `artifacts/P03.1/P03_1_BREAKING_CHANGES.md` for P03.1 (`V28`) updates (`returnAt` consistency, `If-Match` / aggregate revision bumps, and `eligible-activities` CF-09 fields).
   - Costs: `GET/PATCH/DELETE /api/cruises/{id}/costs(/{costId})` (`409` on derived `TEAM:*`/`ITINERARY:*` rows)
   - Shore Terms: `GET /api/offerings/{offeringId}/shore-terms`
   - Ports & Destinations: `GET /api/ports`, `GET /api/ports/{portId}/destinations` (now readable by `CRUISE_MANAGER`, `SHIP_MANAGER`, `STAFF_MANAGER`)
4. **Maker-Checker Return Reason Persistence:**
   - `POST /api/cruises/{id}/reject` requires non-blank `reason` (`400` if blank).
   - `CruiseDetail.latestReviewEvent` returns the latest `SUBMITTED`/`RETURNED`/`APPROVED` event; `GET /api/cruises/{id}/review-history` returns the complete append-only timeline.

## 2. Sample Request / Response Snippets

### Create Cruise (`POST /api/cruises`)
```json
{
  "code": "P3CR-26H01",
  "title": "Ha Long 3D2N Studio",
  "shipId": "<ship-uuid>",
  "templateId": "<template-uuid>",
  "templateVersionId": "<template-version-uuid>",
  "departureAt": "2027-02-14T01:00:00Z",
  "returnAt": "2027-02-16T11:00:00Z",
  "saleOpenAt": "2026-12-15T17:00:00Z",
  "saleCloseAt": "2027-02-12T17:00:00Z",
  "scopeCountry": "VN",
  "maxPassengers": 60
}
```

### Attach Offering with CF-09 `SCHEDULED_WINDOWS` (`POST /api/cruises/{id}/offerings`)
```json
{
  "offeringId": "<offering-uuid>",
  "placementId": "<placement-uuid>",
  "rateId": "<approved-rate-uuid>",
  "coverageMode": "SCHEDULED_WINDOWS"
}
```

### Reject / Return Cruise (`POST /api/cruises/{id}/reject`)
```json
{
  "revision": 3,
  "reason": "Please update fuel estimate before approval"
}
```
Response excerpt:
```json
{
  "status": "DRAFT",
  "latestReviewEvent": {
    "decision": "RETURNED",
    "reason": "Please update fuel estimate before approval",
    "reviewedRevision": 3
  }
}
```

## 3. Authoritative Spec
- OpenAPI 3.0.3 (`239` operations): `artifacts/P03/P03_OPENAPI.json` (synchronized with `be01a/docs/BE03_OPENAPI.json`).
