# CASMS P04.2 — Travel Companions & Managed Children Contract

- **`travelCompanions` (visible to all linked participants in the booking):**
  - Strictly privacy-safe projection: `bookingPassengerId`, `displayName`, `managedCompanion`, `self`.
  - **NEVER exposes:** phone number, email, date of birth, identity document, QR token, or booker payment details.
- **`managedCompanions` (visible ONLY to `isBooker == true`):**
  - Lists children (`age < 18` at cruise departure without personal phone, `link_kind = 'MANAGED_COMPANION'`, `managed_by_booker_id = actor.id`).
  - Excludes adults without phone (classified as `UNLINKED_ADULT` with `VERIFICATION_REQUIRED` per `P041-R05`).
- **Cabin Marker Isolation:** On `/ship-map`, non-booker participants see ONLY their own cabin marker; the booker sees their own cabin + their managed children's cabins.
