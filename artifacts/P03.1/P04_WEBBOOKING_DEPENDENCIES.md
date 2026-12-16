# P04 WebBooking Dependencies Backlog (`FE-F05`)

## P04-DEP-01 — Public Package Benefit Projection
- **Status:** `DEFERRED_TO_P04`
- **Blocking P03 / P03.1:** `FALSE`
- **Current P03.1 Contract (`PublicPackage`):**
  - `packageId`, `code`, `name`, `unitPriceVnd`.
- **Target P04 Requirement for WebBooking:**
  - Extend `PublicPackage` / `PublicCruiseDetail` read projection from **approved cruise snapshots only** (never live mutable master catalog) to expose customer-facing package benefits:
    - Commercial onboard services included in the package.
    - Commercial onboard activities included in the package.
    - Shore activities / tours included in the package.
    - Customer-facing names, descriptions, approved program schedule summaries, and usage conditions.
    - Optional cruise-level `SHIP_INCLUDED` benefits where applicable.
- **Strict Non-Disclosure & Invariants for P04:**
  - MUST NOT expose `commissionRate`, `commissionUnitVnd`, `supplierPayableUnitVnd`, internal contract terms, internal cost lines, or internal approval notes.
  - MUST NOT introduce standalone tour checkout.
  - MUST NOT alter package pricing formula or booking calculation.
