# DB-FINAL & SC-01 Decision Register

| ID | Topic | Status | Disposition / Owner Action |
|---|---|---|---|
| SC-DEC-01 | Structured Operational Conditions (Option C) | APPROVED | Implemented in SC-BE01..08 (`V38`, `V39`) |
| SC-BE05-BATCH | Optional Batch Cabin Provisioning | DEFERRED_MVP | Single cabin create + `GET /api/ships/{id}/model-cabin-candidates` sufficient for MVP |
| SC-BE06-ENUM | Closed vs Extensible POS Device Types | RESOLVED | Extensible `varchar(60)` preserved + canonical reference endpoint `GET /api/pos-device-types` |
| C06-F12 | Refund / Overpayment / Late-Payment Policy | `C06-F12_DECISION_REQUIRED` | Preserved open for PO decision |
| C07-OVERRIDE | Offline Data-Loss Override Policy | `C07_DATA_LOSS_OVERRIDE_DECISION_REQUIRED` | Preserved open for PO decision |
| POST-APPROVAL-RESCHEDULE | Approved/Sold Voyage Weather Rescheduling & Refund Policy | `POST_APPROVAL_RESCHEDULE_DECISION_REQUIRED` | Read-only preview implemented; approved/sold voyages remain strictly immutable |
| OFFICIAL-WEATHER-FEED | Live Official Vietnam Weather Warning Feed (NCHMF) | `OFFICIAL_WEATHER_WARNING_FEED_CONFIGURATION_REQUIRED` | Manual OPS bulletin ingestion implemented; live feed pending verified endpoint |
| MARITIME-ROUTE-API | Licensed Maritime Routing Provider / Chart Dataset | `MARITIME_ROUTE_PROVIDER_CONFIGURATION_REQUIRED` | Confirmed legs, operator distance & caveated Haversine lower-bound implemented |
| OPS-EMAIL | OPS Alert Email SMTP Recipients | `OPS_EMAIL_CONFIGURATION_PENDING` | In-app inbox durable; email honestly marked `NOT_CONFIGURED` until SMTP configured |
| P04.2-EMAIL | Production Passenger Email Provider | `P04_2_PROVIDER_CONFIGURATION_REQUIRED` | Preserved pending |
| MANAGED-DB | Managed PG17 Provider Cutover Verification | `MANAGED_DB_PROVIDER_COMPATIBILITY_NOT_VERIFIED` | Preserved pending staging/production provisioning |
| PROD-CUTOVER | Production Secrets, Proxy & Cutover | `PRODUCTION_CUTOVER_NOT_AUTHORIZED` | Preserved pending explicit authorization |
