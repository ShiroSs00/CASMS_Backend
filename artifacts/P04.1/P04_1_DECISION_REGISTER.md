# P04.1 — Decision & Configuration Register

| ID | Topic | Status | Notes |
|---|---|---|---|
| `CF-10`, `CF-14..CF-24` | Passenger Mobile App + Phone Identity + Auto-Provisioning + Managed Companions + Recovery | **CONFIRMED & IMPLEMENTED (Core)** | Implemented in P04.1 backend with V33 schema & 104/104 tests. |
| `CF-11`, `CF-13`, `CF-19`, `CF-20`, `CF-25` | Out-of-scope exclusions (no in-cruise booking, no timeslot booking, no supplier internal workflow, no GPS) | **CONFIRMED EXCLUDED** | Not implemented. |
| `CF-12` | POS Local Storage & Batch Sync | **DEFERRED_TO_CLEAN07** | Existing POS & offline tables/APIs preserved 100% untouched. |
| `C06-F12` | Refund, Paid Cancellation, Reschedule & Outbound Recovery | **DECISION_REQUIRED** | Manual reconciliation preserved; paid booking cancellation blocked `409`. |
| `PROD-EMAIL-SMS` | Production SMTP (e.g. Gmail SMTP via env secrets) & SMS OTP Provider | **PROVIDER_CONFIGURATION_REQUIRED** | `PassengerNotificationTransport` defaults to `FAIL_CLOSED`; automated tests verify logic via `TEST_MEMORY` without calling live SMTP/SMS. |
| `DEMO-PASS` | Shared Demo Password (`ocevietravel`) | **DISABLED_BY_DEFAULT** | `coreiam.demo.allow-shared-passenger-password=false`; zero hardcoded production passwords. |
