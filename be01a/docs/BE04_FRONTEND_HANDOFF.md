# CASMS Clean Core BE04 Frontend Handoff
- Adds 33 endpoints for Cruise Planning, Multi-Cabin-Type Pricing, Commercial Setup, Economics/Break-Even, Maker!=Checker Approval, T-3 Inspection Scaffold, and Anonymous Public Catalogue.
- `transactionReady` is explicitly `false` until BE05 Booking/Payment.
- `actualRevenueVnd`, `actualCostVnd`, `actualProfitVnd` are explicitly `null` in BE04.

# BE04 Frontend Integration Guide
1. Configure `cabin-types` and `ships/{shipId}/cabins`.
2. Create `cruise` -> `PUT /ports` -> `PUT /cabin-prices` (all cabin types on ship required) -> `PUT /manager` (ASM) -> `PUT /teams` (`SHIP_CREW` & `HOUSEKEEPING_CREW`) -> `POST /offerings` & `/windows` -> `POST /packages` -> `POST /costs`.
3. Preview economics via `POST /api/cruises/{id}/economics` (render `statedMixBreakEven` vs `optimisticBreakEven` distinctly; never render `null` actuals as 0).
4. Check `GET /readiness` -> `POST /submit` (OPS 1) -> `POST /approve` (OPS 2, maker!=checker) -> `POST /sale/open`.
5. Public booking web consumes `GET /api/public/cruises` and `GET /api/public/cruises/{id}` anonymously; disable checkout CTA while `transactionReady === false`.
