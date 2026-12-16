# CLEAN-07 Decision Register

| Decision ID | Topic | Status | Backend Behavior |
|---|---|---|---|
| `C07-D01` | Multi-day offline capture & post-voyage grace window | **DECIDED (Implemented)** | `captureValidFrom = departure - 12h`, `captureValidUntil = min(return + 6h, +30d)`, `uploadValidUntil = captureValidUntil + 7d`. |
| `C07-D02` | Lost/damaged POS device data-loss override policy | **`C07_DATA_LOSS_OVERRIDE_DECISION_REQUIRED`** | Backend supports `MISSING_DIAGNOSTIC` tagging for investigation, but **NEVER** forces `RECONCILED` or allows forced closure without explicit Product Owner override policy. |
| `C06-F12` | Overpayment / late payment / refund settlement policy | **`C06-F12_DECISION_REQUIRED`** | Preserved unchanged from CLEAN-06 / P04. |
| `P04.2-EXT` | External SMTP / SMS OTP provider credentials | **`P04_2_PROVIDER_CONFIGURATION_REQUIRED`** | Preserved unchanged from P04.2 (runtime fail-closed / deferred log when provider unconfigured). |
| `C07-CLIENT` | POS App / Mobile App / Admin FE UI integration | **`CLEAN07_CLIENT_INTEGRATION_PENDING`** | Backend contracts, OpenAPI (`290` ops), and handoffs delivered; client apps out of scope for Backend CLEAN-07. |
