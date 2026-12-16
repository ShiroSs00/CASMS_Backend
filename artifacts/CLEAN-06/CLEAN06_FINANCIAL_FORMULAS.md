# CASMS CLEAN-06 — Canonical Financial Formulas (Management Reporting, Integer VND)

- `RoomRevenue` = `SUM(booking_room.room_price_snapshot_vnd)` for `CONFIRMED` bookings & rooms.
- `PackageGross` = `SUM(booking_offering_snapshot.gross_total_vnd)` for `CONFIRMED` bookings.
- `CompanyCommission` = `SUM(booking_offering_snapshot.commission_total_vnd)` (per-offering snapshot, never master catalog rate).
- `CommercialSupplierPayable` = `PackageGross - CompanyCommission` (`SUM(supplier_payable_total_vnd)`).
- `ConfirmedBookingValue` = `RoomRevenue + PackageGross`.
- `CompanyRevenue` = `RoomRevenue + CompanyCommission`.
- `VerifiedReceipts` = `SUM(verified_bank_transaction.amount_vnd)` (never derived from booking totals; duplicate webhooks excluded).
- `UnallocatedReceipts` = `SUM(received_amount_vnd)` for `UNMATCHED`, `LATE_AFTER_EXPIRY`, `BOOKING_CANCELLED`, `DUPLICATE_PAYMENT`, `CRUISE_CANCELLED_PAID` + `SUM(GREATEST(received - expected, 0))` for `OVERPAID`.
- `ManagementCost` = `SHIP_CREW_RENTAL` + `HOUSEKEEPING_RENTAL` (zero commercial commission).
- `OperatingCost` = `FUEL` + `SHIP_PORT_FEE` + `OTHER`.
- `ActualProfit` = `CompanyRevenue - VerifiedManagementCost - VerifiedOperatingCost` (declared complete only when cruise is `COMPLETED` and all 4 mandatory cost categories are `VERIFIED`; never subtracts commercial supplier payable a second time; never includes retail POS revenue).
- **Golden Verification (CLEAN06-11):** 30 rooms (`90,000,000`) + 60 pax × `1,900,000` (`114,000,000` gross, `22,800,000` comm, `91,200,000` payable) → `ConfirmedBookingValue = 204,000,000`, `CompanyRevenue = 112,800,000`, `VerifiedCosts = 20,000,000 + 45,000,000 = 65,000,000` → **`ActualProfit = 47,800,000 VND`** (verified by `PostgresClean06FinanceSettlementTest`).
