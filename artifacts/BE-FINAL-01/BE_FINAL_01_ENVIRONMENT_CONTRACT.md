# BE-FINAL-01 Clean Core Environment Variable Contract

| Variable | Required in Prod | Default | Purpose |
|---|---|---|---|
| `SPRING_PROFILES_ACTIVE` | YES (`prod`) | `default` | Activates fail-closed Ed25519 & prod guards |
| `SERVER_ADDRESS` | YES (`0.0.0.0` in Docker; requires `BEF01-P0-02` fix) | `127.0.0.1` | HTTP bind address |
| `COREIAM_DATABASE_NAME` | YES | none | Logical DB identity check |
| `COREIAM_JDBC_URL` | YES (TLS required in prod) | none | PostgreSQL 17 JDBC URL |
| `COREIAM_DDL_USER` / `COREIAM_DDL_PASSWORD` | YES | none | Flyway schema owner / migrator role |
| `COREIAM_RUNTIME_USER` / `COREIAM_RUNTIME_PASSWORD` | YES | none | Least-privilege runtime role |
| `COREIAM_TOKEN_SECRET` | YES (32+ bytes Base64) | none | JWT signing secret |
| `COREIAM_BOOTSTRAP_ADMIN_USERNAME` / `_PASSWORD` | Initial boot only | empty | One-time initial ADMIN bootstrap |
| `COREIAM_OFFLINE_SNAPSHOT_SIGNING_KEY_ID` | YES | `casms-ed25519-v1` | Active Ed25519 key identifier |
| `COREIAM_OFFLINE_SNAPSHOT_SIGNING_PRIVATE_KEY` | YES (fail-closed in `prod`) | empty | Server-only Ed25519 PKCS#8 Base64 key |
| `COREIAM_OFFLINE_SNAPSHOT_SIGNING_PUBLIC_KEY` | YES | empty | X.509 SPKI Base64 public key |
| `COREIAM_OFFLINE_MAX_CAPTURE_DAYS` / `UPLOAD_GRACE_DAYS` | Optional | `30` / `7` | Multi-day capture & post-voyage grace windows |
| `COREIAM_SEPAY_ENABLED` | YES | `false` | Fail-closed payment webhook toggle |
| `COREIAM_SEPAY_API_KEY` / `_BANK_NAME` / `_ACCOUNT_NUMBER` / `_ACCOUNT_NAME` | When SePay enabled | empty | Incoming SePay webhook verification |
| `COREIAM_NOTIFICATIONS_MODE` / `COREIAM_SMTP_*` | When email enabled | `FAIL_CLOSED` | Passenger activation & booking email SMTP (`P04_2_PROVIDER_CONFIGURATION_REQUIRED`) |
| `COREIAM_DEMO_ALLOW_SHARED_PASSENGER_PASSWORD` | MUST be `false` in prod | `false` | Strictly disabled in production |
| `CASMS_WEATHER_OPEN_METEO_ENABLED` | Optional | `false` | Optional live Open-Meteo advisory lookup |
