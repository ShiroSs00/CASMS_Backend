# CASMS P04.2 — Ship Map Contract (`GET /api/passenger/me/trips/{bookingId}/ship-map`)

- **Auth & Ownership:** Same strict participant/booker isolation as `/trips/{bookingId}` (`403` for unrelated passengers).
- **Model Version Pinning:** Strictly pinned to `cruise.model_version_id` (immutable after cruise approval; future ship model versions never alter historical cruise maps).
- **Structure:**
  - `decks`: Ordered by `ordinal ASC`, each containing `areas` (`modelAreaId`, `physicalAreaId`, `areaCode`, `displayName`, `areaType`, `deckCode`, `capacity`, raw `geometryJson`).
  - `cabinMarkers`: Own cabin marker (`managedCompanion = false`), plus managed children's cabin markers ONLY when `isBooker == true`. Never leaks other adult passengers' cabins!
  - `onboardServices`: Uses V34 frozen `deck_code_snapshot`, `ship_area_id_snapshot`, `model_area_id_snapshot`, `location_summary_snapshot`, per-offering `hasEntitlement` boolean, `entitlementSource`, and `scheduledWindows`.
  - `shoreActivities`: Separated from onboard ship decks (`location_type = 'ONSHORE'`), never falsely pinned onto a deck.
  - `assetAvailability`: `AVAILABLE` | `PASSENGER_SAFE_ASSET_PENDING` | `UNAVAILABLE`, plus `assetEndpointPath` and `cacheMetadata`.
