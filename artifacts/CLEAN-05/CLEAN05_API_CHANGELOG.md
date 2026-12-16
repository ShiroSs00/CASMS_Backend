# CASMS CLEAN-05 — API Changelog (`246 -> 257` Runtime Operations)

| Change | Method | Path | Notes |
|---|---|---|---|
| BREAKING | PATCH/PUT/POST/DELETE | `/api/cruises/{id}/...` (DRAFT sub-resources) | Mandatory `If-Match` precondition (`428` missing, `400` malformed, `409` stale) |
| HARDENED | ALL 2xx | `/api/cruises/{id}/...` | `X-Cruise-Revision` & `ETag` on 2xx mutations (incl. 204), excluded on read-only POST & errors; CORS exposed |
| ADDED | POST | `/api/cruises/{id}/shore-confirmations/{confirmationId}/revoke` | Revoke trip-specific shore confirmation (DRAFT only; blocks if window depends on it) |
| ADDED | PATCH | `/api/cruise-templates/{id}` | Edit template metadata with optimistic revision |
| ADDED | POST | `/api/cruise-templates/{id}/retire` | Retire template (preserves historical cruises) |
| ADDED | POST | `/api/cruise-templates/{id}/versions/{versionId}/retire` | Retire template version (preserves historical cruises) |
| ADDED | PATCH | `/api/cruises/{id}` | Controlled DRAFT metadata update (`If-Match` required) |
| ADDED | POST | `/api/cruises/{id}/ship-replacement/preview` | Ship replacement impact analysis (read-only) |
| ADDED | POST | `/api/cruises/{id}/ship-replacement` | Controlled DRAFT ship replacement (`If-Match` required) |
| ADDED | POST | `/api/cruises/{id}/cabins/reconcile` | Reconcile DRAFT cabins with active non-maintenance ship cabins (`If-Match` required) |
| ADDED | DELETE | `/api/cruises/{id}/cabin-prices/{cabinTypeId}` | Reset cabin type price in DRAFT (`If-Match` required) |
| ADDED | DELETE | `/api/cruises/{id}/teams/{teamRole}` | Remove rental team & derived MANAGEMENT cost in DRAFT (`If-Match` required) |
| ADDED | GET | `/api/cruises/{id}/regulations` | Read cruise regulation snapshots |
| ENHANCED | GET | `/api/cruise-templates` | Optional `status` and `q` query params |
| ENHANCED | GET | `/api/dashboards/cruise-manager` | Returned/open/upcoming counts, planning blockers, non-fabricated estimated revenue |
| ENHANCED | GET | `/api/dashboards/operations` | Optional `from`, `to`, `status`, `saleControl`, `planningOwnerId`, `shipId`, `blockerCategory` filters |
