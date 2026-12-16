# CASMS P04.2 — Personal Entitlement Contract

- **Source of Truth:** `casms_core.passenger_entitlement` joined with `casms_core.cruise_offering` (frozen at cruise approval via V32 + V34).
- **V34 Provenance (`benefit_snapshot_provenance`):**
  - `APPROVAL_FREEZE`: Frozen during `CruisePlanningService.approve()`.
  - `V32_BACKFILL`: Backfilled for cruises approved prior to V32.
- **Fields Exposed:** `entitlementId`, `cruiseOfferingId`, `benefitCategory`, `offeringName`, `description`, `entitlementSource` (`PACKAGE` | `SHIP_INCLUDED`), `status`, `validFrom`, `validTo`, `locationSummary`, `deckCode`, `modelAreaId`, `usageConditions`, `entitlementState`, `currentlyScheduled`, `scheduledWindows`.
- **No Fabrication:** Never invents entitlements outside `passenger_entitlement`; never exposes supplier rate, unit cost, or commission.
