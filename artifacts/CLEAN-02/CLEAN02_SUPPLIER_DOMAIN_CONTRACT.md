# CLEAN-02 Supplier Domain Contract

## Canonical Enums (Locked)
- **SupplierKind (2):** `SERVICE_ACTIVITY`, `CREW`
- **Capability (5):**
  - `SERVICE_ACTIVITY` -> `ONBOARD_SERVICE`, `ONBOARD_ACTIVITY`, `SHORE_ACTIVITY`
  - `CREW` -> `SHIP_CREW`, `HOUSEKEEPING_CREW`
- **TeamType (2):** `SHIP_CREW`, `HOUSEKEEPING_CREW`
- **Offering Source:** `SUPPLIER` (commercial) | `SHIP_INCLUDED` (internal onboard activity, no fake company supplier)

## Non-Negotiable Boundaries
- Zero individual supplier employee rosters, payroll, shift schedules, or personal certificates.
- Zero standalone Tour domain; shore activities use `offering(kind='ACTIVITY', location_type='ONSHORE')` with capability `SHORE_ACTIVITY`.
- Commission rate unit: decimal fraction `0 <= commission_rate <= 1` (max 6 decimal places), rounded per offering via `BigDecimal.multiply(rate).setScale(0, RoundingMode.HALF_UP)`. Crew rental has `0` commission.
