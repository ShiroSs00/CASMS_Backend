# CASMS BE-FINAL-02 — Pre-Cutover Checklist (Cutover NOT Executed)

- **Cutover Authorization Status**: `PRODUCTION_CUTOVER_NOT_AUTHORIZED`
- [ ] Provision dedicated PostgreSQL 17 instance & verify `casms_be01a_*` naming + `casms_be01a_ddl`/`casms_be01a_runtime` role separation (`MANAGED_DB_PROVIDER_COMPATIBILITY_NOT_VERIFIED`).
- [ ] Provision production secrets in secret manager: `COREIAM_TOKEN_SECRET`, DB credentials, persistent Ed25519 signing keypair, SePay API key/account, SMTP/SMS provider credentials (`PRODUCTION_SECRET_PROVISIONING_REQUIRED`, `P04_2_PROVIDER_CONFIGURATION_REQUIRED`).
- [ ] Configure production reverse proxy with TLS termination and `be01a/deploy/nginx-rate-limit.conf` policies (`PRODUCTION_PROXY_CONFIGURATION_REQUIRED`).
- [ ] Resolve open product owner decisions (`C06-F12_DECISION_REQUIRED`, `C07_DATA_LOSS_OVERRIDE_DECISION_REQUIRED`).
- [ ] Execute DATA-01 demo/operational dataset preparation in an isolated staging environment after owner approval.
- [ ] Complete FE, Passenger Mobile, and physical POS client integration (`CLEAN07_CLIENT_INTEGRATION_PENDING`).
- [ ] Perform explicit owner-approved cutover; keep `sync-codecommit.yml` manual-only until authorized.
