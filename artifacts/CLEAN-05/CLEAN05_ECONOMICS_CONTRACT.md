# CASMS CLEAN-05 — Economics & Break-Even Contract (CLEAN05-07)
- Single canonical engine: `CruiseEconomicsEngine.java` (`BigDecimal`, VND rounding).
- `Company revenue = Room revenue + Company commission`; `Supplier payable = Package gross - Company commission`; `Estimated profit = Company revenue - Management costs - Operating costs` (never double-subtracts supplier payable, never includes retail POS revenue).
- Derived `MANAGEMENT` costs (`SHIP_CREW_RENTAL`, `HOUSEKEEPING_RENTAL`) are recalculated atomically on team assignment, team removal (`DELETE /teams/{teamRole}`), and itinerary date changes (`PUT /itinerary`).
- Unpriced drafts report `estimatedRoomRevenueVnd = null` on Cruise Manager dashboard and explicit missing-price blockers in economics/readiness (never fabricated zero profit/revenue).
