# CASMS BE-FINAL-02 — Environment Variable Contract

Template reference: [`be01a/.env.example`](../../be01a/.env.example)

| Variable | Default | Staging/Prod Requirement | Notes |
|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | `default` | `staging` or `prod` | Enables fail-closed TLS, signing key, and CORS guards |
| `SERVER_ADDRESS` | `127.0.0.1` | `0.0.0.0` (in container) | Local dev stays loopback; host port binds `127.0.0.1:8081` |
| `SERVER_PORT` | `8080` | `8080` | Container internal port |
| `COREIAM_DATABASE_NAME` | *required* | `casms_be01a_*` | Verified against JDBC URL and `current_database()` |
| `COREIAM_JDBC_URL` | *required* | PG17 URL (`sslmode=verify-full` in `prod`) | Query params supported |
| `COREIAM_DATABASE_ALLOW_LOCAL_DOCKER_NETWORK` | `false` | `true` in local Docker staging only | Ignored in `prod` |
| `COREIAM_DDL_USER` / `COREIAM_DDL_PASSWORD` | *required* | `casms_be01a_ddl` | Migration privilege only |
| `COREIAM_RUNTIME_USER` / `COREIAM_RUNTIME_PASSWORD` | *required* | `casms_be01a_runtime` | Least-privilege DML runtime |
| `COREIAM_TOKEN_SECRET` | *required* | >=32B base64 secret | HS256 JWT signing; `PRODUCTION_SECRET_PROVISIONING_REQUIRED` |
| `COREIAM_CORS_ALLOWED_ORIGINS` | Explicit dev list | Explicit HTTPS list in `prod` | Wildcard `*` and `http://` rejected in `prod` |
| `COREIAM_OFFLINE_SNAPSHOT_SIGNING_KEY_ID` | `casms-ed25519-v1` | Explicit key ID | Active Ed25519 key identifier |
| `COREIAM_OFFLINE_SNAPSHOT_SIGNING_PRIVATE_KEY` | empty (dev ephemeral) | Required PKCS#8 DER base64 | Fail-closed in `staging` and `prod` |
| `COREIAM_OFFLINE_SNAPSHOT_SIGNING_PUBLIC_KEY` | empty (dev ephemeral) | Required X.509 SPKI DER base64 | Cryptographic match with private key verified at boot |
| `COREIAM_OFFLINE_SNAPSHOT_TRUSTED_PUBLIC_KEYS` | empty | Optional `keyId=spkiB64,...` | Retired public keys for zero-downtime rotation |
| `COREIAM_SEPAY_ENABLED` / `API_KEY` / `ACCOUNT_NUMBER` | `false` | Secret store if enabled | Fail-closed disabled outside test fixtures |
| `COREIAM_MAIL_PROVIDER` | `LOG_ONLY` | `SMTP` when configured | `P04_2_PROVIDER_CONFIGURATION_REQUIRED` |
