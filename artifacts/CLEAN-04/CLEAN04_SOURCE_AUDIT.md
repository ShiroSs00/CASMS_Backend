# CLEAN04-01 — Source & Workspace Audit Summary

- Audited `CatalogApi`, `CommercialCatalog`, `SupplierCatalog`, `SupplierContent`, `CatalogStore`, `FleetLocations`, `FleetApi`, `FleetAccess`, `CruisePlanningService`, `ItineraryService`, `ItineraryFeasibilityEngine`, `SupplierDashboardService`, `ReportingSettlementApi`, `ReportingSettlementService`, `ReportingSettlementDtos`, `BookingPaymentService`, `TripOperationsService`, and `V1–V28`.
- **Already COMPLETE from CLEAN-02 / BE07 / P03.1 (Preserved without duplication):**
  - Supplier commercial catalog CRUD + activation/retirement + tenant isolation (`CatalogApi`, `SupplierContent`, `CommercialCatalog`).
  - Canonical Supplier & ASM detailed analytics engine (`GET /api/supplier/me/analytics`, `GET /api/internal/suppliers/{id}/dashboard`, `GET /api/internal/supplier-dashboards`) with distinct passenger counts, zero-denominator `null` utilization, commercial vs crew payable separation, and product/cruise breakdowns.
  - Cruise Planning Studio Main Flow 2 (`P03` + `P03.1`).
- **Confirmed CLEAN-04 Gaps Closed:**
  1. `GET /api/internal/ship-activities/{id}` detail endpoint (`CLEAN04-04`).
  2. Full `offering_placement` lifecycle (`status`, `revision`, detail with affected cruise/window/POS counts, `PATCH` operating conditions, `POST /retire` preserving historical references, safe `DELETE` only when unreferenced) (`CLEAN04-05`, `V29`).
  3. Trip-specific `shore_trip_confirmation` table + `GET/POST /api/cruises/{id}/shore-confirmations` integrated into `validateOfferingWindowRules()` (`CLEAN04-06` / `D04`, `V29`).
  4. `X-Cruise-Revision` / `ETag` response headers (`D01`), `PUT /api/cruises/{id}/itinerary` doc correction (`D02`), and true concurrent HTTP mutation tests (`D06`).
