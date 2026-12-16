# CLEAN-06 — Date Basis & Timezone Contract

## 1. Timezone Standard
- Canonical reporting timezone: **`Asia/Ho_Chi_Minh`** (`UTC+7`, no DST).
- All `LocalDate from` / `LocalDate to` query parameters are interpreted as calendar dates in `Asia/Ho_Chi_Minh`.
- Lower bound: `from.atStartOfDay(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant()` (inclusive, `>=`).
- Upper bound: `to.plusDays(1).atStartOfDay(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant()` (exclusive, `<`), making `to` **fully inclusive** through `23:59:59.999999+07:00`.
- JDBC binding uses `java.sql.Timestamp.from(instant)` for PostgreSQL `timestamptz` compatibility.

## 2. Date Range Validation
- If both `from` and `to` are provided and `from.isAfter(to)` -> **HTTP `400 BAD_REQUEST`** (`Invalid date range: from must be <= to`).
- Same-day range `from == to` is valid and returns all events occurring on that VN calendar day.
- Open-ended ranges (`from` only, `to` only, or both `null`) are permitted.

## 3. Canonical `dateBasis` Allowlists

### 3.1. Finance Reporting Endpoints
Applies to:
- `GET /api/internal/dashboards/finance`
- `GET /api/internal/reports/finance/revenue`
- `GET /api/internal/reports/finance/costs`
- `GET /api/internal/reports/finance/profitability`

| `dateBasis` | Default | Filter Column | Semantics |
|---|---|---|---|
| `PLANNED_DEPARTURE` | Yes | `cruise.planned_departure_at` | Cruises departing within `[from, to]` |
| `BOOKING_CREATED` | No | `booking.created_at` (correlated) | Cruises with bookings created within `[from, to]` |
| `PAYMENT_RECEIVED` | No | `verified_bank_transaction.transferred_at` (correlated) | Cruises with verified receipts transferred within `[from, to]` |
| `ACTUAL_COMPLETION` | No | `cruise.actual_arrival_at` (completed cruises) | Cruises completed within `[from, to]` |

- Any unsupported `dateBasis` -> **HTTP `400 BAD_REQUEST`** (`Unsupported dateBasis ...`).
- Response payload echoes the resolved `dateBasis`, `from`, `to`, and `timezone: "Asia/Ho_Chi_Minh"`.

### 3.2. Supplier Reporting Endpoints
Applies to:
- `GET /api/internal/dashboards/supplier`
- `GET /api/internal/reports/suppliers/{supplierId}/financial-statement`

| `dateBasis` | Default | Filter Column | Semantics |
|---|---|---|---|
| `PLANNED_DEPARTURE` | Yes | `cruise.planned_departure_at` | Cruises departing within `[from, to]` |
| `USAGE_OCCURRED` | No | `service_usage_log.occurred_at` (correlated) | Cruises with usage logs occurring within `[from, to]` |

- Any unsupported `dateBasis` -> **HTTP `400 BAD_REQUEST`**.
- `supplierFinancialStatement` filters `settlements` to the exact `cruise_id` cohort selected by `(from, to, dateBasis)`.
