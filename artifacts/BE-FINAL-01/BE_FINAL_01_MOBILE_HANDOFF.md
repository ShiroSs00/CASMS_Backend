# BE-FINAL-01 Passenger Mobile App Handoff (Contract Freeze)

- **Scope Lock:** Read-only for onboard service usage and attendance; zero passenger-generated offline operational writes, zero onboard service booking, zero offline payments.
- **Auth & Identity:** Phone-based login (`POST /api/auth/login`), activation (`POST /api/auth/activate-passenger`), password recovery.
- **Workspace APIs (`/api/passenger/me/*`):**
  - Profile, Home summary, Upcoming/Current/Completed trips, Trip detail (cabin, itinerary, entitlements, managed companions, personal QR metadata, ship deck/area map, passenger-safe 3D asset download, personal service usage & attendance history, honest `syncCompleteness` badge).
  - Personal QR issuance/rotation/revocation: `POST /api/bookings/{id}/passengers/{pid}/qr` & `/qr/revoke`.
