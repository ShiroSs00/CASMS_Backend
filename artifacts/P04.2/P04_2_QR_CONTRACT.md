# CASMS P04.2 — Passenger QR Workspace Contract

- **Workspace Detail (`PersonalTripDetailView.qrMetadata`):**
  - Returns ONLY non-secret metadata: `qrIssuanceEligible`, `activeCredentialStatus`, `activeCredentialExpiresAt`, `allowedActions` (`ISSUE_QR`, `ROTATE_QR`, `REVOKE_QR`).
  - **NEVER** returns raw `qrToken` inside `GET /api/passenger/me/home` or `GET /api/passenger/me/trips/{bookingId}`.
- **Token Issuance & Rotation:** Performed exclusively via the dedicated BE06/P04 endpoints (`POST /api/bookings/{id}/passengers/{passengerId}/qr`, `POST /api/bookings/{id}/passengers/{passengerId}/qr/revoke`), preserving single-display opaque token security.
- **Eligibility:** `qrIssuanceEligible = true` ONLY for active linked participants on `APPROVED` or `IN_PROGRESS` cruises (never `COMPLETED` or `CANCELLED`).
