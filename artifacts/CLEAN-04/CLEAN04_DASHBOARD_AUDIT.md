# CLEAN04-07 & CLEAN04-08 — Supplier & ASM Dashboard Audit

## 1. Single Canonical Analytics Engine (BE07 Preserved)
- **Supplier Own Workspace:**
  - `GET /api/supplier/me/dashboard` (`SupplierDashboardService.own`): active catalog counts.
  - `GET /api/supplier/me/analytics` (`ReportingSettlementService.ownSupplierAnalytics`): full `SupplierDetailedDashboard` (`activeOfferings`, `activeMenus`, `activeProducts`, `activeContracts`, `expiringContracts`, `upcomingCruises`, `inProgressCruises`, `completedCruises`, `distinctEligiblePassengers`, `distinctServedPassengers`, `utilizationPercent`, `validUsageEvents`, `totalProductQuantity`, `avgQuantityPerServedPassenger`, `distinctAttendedPassengers`, `onboardAttendanceEvents`, `onshoreAttendanceEvents`, `commercialGrossVnd`, `commercialCommissionVnd`, `commercialPayableVnd`, `crewRentalPayableVnd`, `totalPayableVnd`, `settledPaidVnd`, `outstandingPayableVnd`, `productBreakdown`, `cruiseBreakdown`).
- **ASM Aggregate & Drill-Down Workspace:**
  - `GET /api/internal/supplier-dashboards` (`SupplierDashboardService.aggregate`): ASM-only (`SUPPLIER` and `ADMIN` rejected `403`).
  - `GET /api/internal/suppliers/{supplierId}/dashboard` (`ReportingSettlementService.asmSupplierDashboard`): calls the exact same canonical aggregation method as `ownSupplierAnalytics`, guaranteeing 100% metric parity for the same supplier & date range.

## 2. Verified Invariants
- Zero denominator (`distinctEligiblePassengers == 0`) -> `utilizationPercent == null` (verified in `PostgresClean04ActivityServiceTest`).
- Commercial vs crew rental payables strictly separated (`commercialPayableVnd` vs `crewRentalPayableVnd`); no commission applied to crew rental teams.
- No unnecessary passenger PII exposed on supplier analytics.
