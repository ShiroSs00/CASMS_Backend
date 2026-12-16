# CASMS CLEAN-05 — Template, Cruise Management, Replacement, Capacity, Economics & Approval Contracts

## 1. Template Lifecycle (`CLEAN05-02`)
- `GET /api/cruise-templates?status=&q=`: filter by `ACTIVE|RETIRED` and search by code/name.
- `PATCH /api/cruise-templates/{id}`: edit `name`, `durationDays` (1..30), `standardRegulationIds` with optimistic `revision`.
- `POST /api/cruise-templates/{id}/retire` & `POST /api/cruise-templates/{id}/versions/{versionId}/retire`: marks template/version `RETIRED`; preserves all historical cruises while blocking new cruise creation (`409`).
- `V30` DB trigger `cruise_template_immutability_guard` forbids changing `cruise.template_id` or `cruise.template_version_id` once bound.

## 2. Draft Cruise Management (`CLEAN05-03`)
- `PATCH /api/cruises/{id}` (`If-Match` mandatory): updates `title`, `scopeCountry`, `maxPassengers`, `saleOpenAt`, `saleCloseAt` on `DRAFT` cruises only. Rejects `saleCloseAt <= saleOpenAt`, `saleCloseAt > departureAt` (`400`), or `maxPassengers > MIN(ship.operating_capacity, usableCabinCapacity)` (`409`). Never allows mutating `status`, `approvedBy`, `shipId`, `templateVersionId`, or `departureAt/returnAt`.
- `POST /api/cruises/{id}/cancel`: assigned `CRUISE_MANAGER` may cancel own `DRAFT` cruise; `OPERATIONS_MANAGER` may cancel non-terminal cruises; blocked (`409`) whenever active `PENDING_PAYMENT`/`CONFIRMED` bookings exist (no silent booking cancellation or fake refunds).

## 3. Ship Replacement & Cabin Inventory (`CLEAN05-04`)
- `POST /api/cruises/{id}/ship-replacement/preview`: read-only impact analysis (no revision header emitted) returning ship availability, available cabins, usable capacity, `capacityUpperBound`, invalidated onboard offering/window IDs, affected cabin type IDs, incompatible route leg IDs, blockers, and required actions.
- `POST /api/cruises/{id}/ship-replacement` (`If-Match` mandatory): requires `confirmInvalidateResources=true` when onboard placements/windows would be cleared; atomically updates `cruise.ship_id` + `model_version_id` (cascading to `ship_inspection` via `V30`), rebuilds `cruise_cabin` inventory, and removes orphaned `cruise_cabin_price` rows.
- `POST /api/cruises/{id}/cabins/reconcile` (`If-Match` mandatory): syncs `DRAFT` `cruise_cabin` inventory with current `ACTIVE` non-maintenance `ship_cabin` rows.

## 4. Pricing, Rental Teams & Economics (`CLEAN05-05` / `CLEAN05-07`)
- `PUT /api/cruises/{id}/cabin-prices` (`If-Match` mandatory): rejects `cabinTypeId` absent from `cruise_cabin` (`422`).
- `DELETE /api/cruises/{id}/cabin-prices/{cabinTypeId}` (`204`, `If-Match` mandatory): resets price in `DRAFT` and emits `X-Cruise-Revision` + `ETag`.
- `DELETE /api/cruises/{id}/teams/{teamRole}` (`204`, `If-Match` mandatory): removes `SHIP_CREW` or `HOUSEKEEPING_CREW` team and atomically removes its derived `MANAGEMENT` `cruise_cost` line (`TEAM:<role>`).
- `PUT /api/cruises/{id}/itinerary`: atomically recalculates `cruise_team.billable_days`, `total_cost_vnd`, and derived `MANAGEMENT` `cruise_cost` lines whenever cruise dates change.
- Economics (`CruiseEconomicsEngine`) preserved intact: `Company revenue = Room revenue + Company commission`; `Estimated profit = Company revenue - Management costs - Operating costs` (never double-subtracts supplier payable, never adds retail POS revenue).

## 5. Approval & Review (`CLEAN05-08`)
- Maker != Checker enforced at service and DB level; append-only `cruise_review_event`; readiness evaluated at both `submit` and `approve`; `publicDisplayEligible`, `sellable`, `transactionReady`, and `departureReady` remain strictly separated.
