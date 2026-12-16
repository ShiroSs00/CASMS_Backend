# CASMS BE-FINAL-02 — Demo Dataset Preparation Handoff (DATA-01 Gate)

- **Readiness**: `BE_FINAL_DEMO_DATASET_READY` (for local/isolated PG17 dataset preparation).
- **Note**: DATA-01 was NOT started in BE-FINAL-02 per explicit stop gate.
- **Target Contract for DATA-01**:
  - Database: Dedicated PostgreSQL 17 `casms_be01a_*` database migrated via `V1–V37` (`96` base tables).
  - Canonical Ingestion Order: Follow `artifacts/BE-FINAL-01/BE_FINAL_01_DATA_IMPORT_ORDER.md` and `BE_FINAL_01_DEMO_DATASET_BLUEPRINT.md` via canonical APIs (no direct SQL bypassing lifecycle/snapshot triggers).
  - Offline Snapshot Keys: Use a persistent synthetic Ed25519 keypair in staging `.env` so demo snapshots survive backend restarts.
  - Preserved Pending Flags (non-blocking for local dataset prep): `C06-F12_DECISION_REQUIRED`, `C07_DATA_LOSS_OVERRIDE_DECISION_REQUIRED`, `P04_2_PROVIDER_CONFIGURATION_REQUIRED`, `CLEAN07_CLIENT_INTEGRATION_PENDING`, `MANAGED_DB_PROVIDER_COMPATIBILITY_NOT_VERIFIED`, `PRODUCTION_SECRET_PROVISIONING_REQUIRED`, `PRODUCTION_PROXY_CONFIGURATION_REQUIRED`, `PRODUCTION_CUTOVER_NOT_AUTHORIZED`.
