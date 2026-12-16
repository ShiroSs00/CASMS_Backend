# CASMS P04.2 -> CLEAN-07 Dependencies

1. **CF-12 Offline Mobile & POS Sync:** P04.2 delivers read-only `TripCacheMetadata` and `ETag` headers for 3D GLB caching; full offline queue / offline QR validation / late-sync conflict resolution remains scoped to **CLEAN-07**.
2. **Production Notification Providers (`P04_2_PROVIDER_CONFIGURATION_REQUIRED`):** Production SMTP credentials (`COREIAM_SMTP_*`) and SMS/OTP gateway integration must be provisioned in deployment secrets before enabling live passenger onboarding emails/SMS.
3. **Passenger-Safe 3D Model Asset Governance:** Admin workflow / UI toggle to inspect, optimize, and mark `ship_model_version_asset.passenger_safe = true` can be wired in CLEAN-07 / Admin UI; until marked `true`, the endpoint safely fails closed (`409`).
4. **C06-F12:** Remains `DECISION_REQUIRED` pending Product Owner decision.
