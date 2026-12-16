# BE-FINAL-01 Product Owner Decision Register

| Decision Flag | Status | Owner Action Required |
|---|---|---|
| `C06-F12_DECISION_REQUIRED` | **DEFERRED / OPEN** | Confirm outbound refund / overpayment recovery disbursement workflow before implementing refund payouts. |
| `C07_DATA_LOSS_OVERRIDE_DECISION_REQUIRED` | **DEFERRED / OPEN** | Confirm formal governance policy if a POS device is permanently destroyed/lost and cannot acknowledge its manifest. |
| `P04_2_PROVIDER_CONFIGURATION_REQUIRED` | **CONFIG REQUIRED** | Supply production SMTP/SMS provider credentials (`COREIAM_SMTP_*`) before enabling live passenger activation/recovery delivery. |
| `CLEAN07_CLIENT_INTEGRATION_PENDING` | **PENDING NEXT PHASE** | Integrate Admin FE, Public FE, Passenger Mobile, and POS Client against frozen 292-operation OpenAPI contract. |
| `BE_FINAL_CUTOVER_CONFIG_REQUIRED` | **NEW — REQUIRED FOR DEPLOY** | Approve dedicated Clean Core cutover PR (`be01a/Dockerfile`, `SERVER_ADDRESS`, profile-aware `IsolatedFlywayConfiguration`, Ed25519 keyring rotation, production CORS allow-list, and fresh PG 17 DB provisioning). |
