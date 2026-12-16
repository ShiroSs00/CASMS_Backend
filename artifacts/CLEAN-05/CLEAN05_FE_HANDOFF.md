# CASMS CLEAN-05 — API Changelog & Frontend Handoff

## BREAKING CHANGE (F01 — Mandatory `If-Match` Precondition)
All `DRAFT` cruise sub-resource mutations now **REQUIRE** an `If-Match: "<revision>"` header (sourced from `X-Cruise-Revision`, `ETag`, or `CruiseDetail.revision`):
- Missing `If-Match` -> **`428 Precondition Required`**
- Malformed `If-Match` -> **`400 Bad Request`**
- Stale `If-Match` -> **`409 Conflict`**
- Affected endpoints: `PATCH /api/cruises/{id}`, `PUT /api/cruises/{id}/ports`, `PUT/DELETE /api/cruises/{id}/cabin-prices`, `PUT /api/cruises/{id}/manager` (ASM/CM), `PUT/DELETE /api/cruises/{id}/teams`, `POST/PATCH/DELETE /api/cruises/{id}/offerings`, `POST/PATCH/DELETE /api/cruises/{id}/windows`, `POST/PATCH/DELETE /api/cruises/{id}/packages`, `POST/PATCH/DELETE /api/cruises/{id}/costs`, `POST /api/cruises/{id}/ship-replacement`, `POST /api/cruises/{id}/cabins/reconcile`.
- Unchanged body-revision endpoints: `PUT /api/cruises/{id}/itinerary`, `POST /submit`, `approve`, `reject`, `cancel`, `sale/*`.
- CORS now exposes `X-Cruise-Revision` and `ETag` and allows `If-Match`.
- Read-only POST endpoints (`/economics`, `.../preview`) do NOT emit mutated revision headers; `204 No Content` DELETE endpoints DO emit `X-Cruise-Revision` and `ETag`; error responses (`4xx`/`5xx`) NEVER emit revision headers.

## New Endpoints (`+11`, total `257` runtime HTTP operations)
1. `POST /api/cruises/{id}/shore-confirmations/{confirmationId}/revoke`
2. `PATCH /api/cruise-templates/{id}`
3. `POST /api/cruise-templates/{id}/retire`
4. `POST /api/cruise-templates/{id}/versions/{versionId}/retire`
5. `PATCH /api/cruises/{id}`
6. `POST /api/cruises/{id}/ship-replacement/preview`
7. `POST /api/cruises/{id}/ship-replacement`
8. `POST /api/cruises/{id}/cabins/reconcile`
9. `DELETE /api/cruises/{id}/cabin-prices/{cabinTypeId}`
10. `DELETE /api/cruises/{id}/teams/{teamRole}`
11. `GET /api/cruises/{id}/regulations`

## Enriched Existing Endpoints
- `GET /api/cruise-templates`: optional `status`, `q` filters.
- `GET /api/dashboards/cruise-manager`: added `returnedCount`, `openSaleCount`, `upcomingDepartureCount`, plus per-cruise `saleControl`, `returnAt`, `saleOpenAt`, `saleCloseAt`, `shipId`, `shipCode`, `maxPassengers`, `confirmedPassengers`, `missingPricing`, `missingTeams`, `missingItinerary`, `blockerCount`, `latestReviewDecision`, `latestReviewReason`, `estimatedRoomRevenueVnd` (`null` when unpriced).
- `GET /api/dashboards/operations`: optional `from`, `to`, `status`, `saleControl`, `planningOwnerId`, `shipId`, `blockerCategory` filters + enriched item fields.
- `P04-DEP-01` (`Public Package Benefit Projection`): remains **`DEFERRED_TO_P04`**.
