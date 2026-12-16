# CASMS P04.2 — Personal Trip Detail Contract (`GET /api/passenger/me/trips/{bookingId}`)

- **Auth & Ownership:** `PASSENGER` only; caller MUST be either an active linked participant (`booking_passenger_account_link.link_status = 'ACTIVE'`) or the booking's `booker_user_id`. Unrelated passengers receive `403 FORBIDDEN`.
- **Sections Returned:**
  - Core voyage metadata (`bookingCode`, `cruiseCode`, `cruiseTitle`, `cruiseStatus`, `departureAt`, `returnAt`, `actualStartAt`, `actualCompletionAt`, `durationDays`, `scopeCountry`, `shipSummary`).
  - Personal role & cabin (`isBooker`, `isParticipant`, `myBookingPassengerId`, `myFullName`, `myPassengerStatus`, `myCheckinStatus`, `myCabinCode`, `myCabinTypeName`, `myDeckCode`, `packageName`).
  - `qrMetadata`: Issuance eligibility & active status/expiry/allowed actions — **never raw QR token**.
  - `itinerary`: Planned stops + actual arrival/departure timestamps from `actual_stop_event` (`ACTUAL_ARRIVAL`, `ACTUAL_DEPARTURE`).
  - `entitlements`: V32/V34 frozen personal entitlements with `deckCode`, `modelAreaId`, `scheduledWindows`, and `currentlyScheduled`.
  - `menus`: `CURRENT_INFORMATIONAL` menus for entitled offerings (zero internal cost).
  - `regulations`: Public cruise regulations.
  - `travelCompanions`: Privacy-safe list (`bookingPassengerId`, `displayName`, `managedCompanion`, `self` — zero phone/email/ID/QR).
  - `managedCompanions`: Populated ONLY for `isBooker == true` (`link_kind = 'MANAGED_COMPANION'`).
  - `usageHistory`: Non-reversed `service_usage_event` (`reversed = false`) + `activity_attendance` + honest `syncCompleteness`.
  - `shipMapAvailable`, `assetAvailability`, `cacheMetadata`.
- **Strict Isolation:** Zero `totalAmountVnd` / booker payment leakage for non-booker participants; zero internal supplier cost/commission leakage.
