# CASMS — Clean Core Environment Contract

Authoritative template: [.env.example](../../../.env.example). Protected host file: `/home/ubuntu/casms/.env` (`chmod 600`, owned by `ubuntu:ubuntu`, never committed to Git).

- **Topology:** `COREIAM_DATABASE_NAME` (`^casms_be01a_[a-z0-9_]{1,48}$`; `^casms_be01a_demo[a-z0-9_]*$` for demo init) + `COREIAM_JDBC_URL=jdbc:postgresql://casms-db:5432/${COREIAM_DATABASE_NAME}` + `COREIAM_DATABASE_ALLOW_LOCAL_DOCKER_NETWORK=true`.
- **Roles:** `COREIAM_DDL_USER=casms_be01a_ddl`, `COREIAM_RUNTIME_USER=casms_be01a_runtime` (both non-superuser; strong CSPRNG passwords).
- **Cryptography:** `COREIAM_TOKEN_SECRET` (32-byte Base64 HS256), `COREIAM_OFFLINE_SNAPSHOT_SIGNING_KEY_ID` (never revoked historical key), `COREIAM_OFFLINE_SNAPSHOT_SIGNING_PRIVATE_KEY` (PKCS8 DER Base64 Ed25519), `COREIAM_OFFLINE_SNAPSHOT_SIGNING_PUBLIC_KEY` (X509 SPKI DER Base64 Ed25519). Preserved across retries, updates, and demo resets.
- **Demo Safety Invariants:** `COREIAM_SEPAY_ENABLED=false`, `COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED`, `CASMS_WEATHER_MONITOR_ENABLED=false`, `COREIAM_DEMO_ALLOW_SHARED_PASSENGER_PASSWORD=false`, `COREIAM_CORS_ALLOWED_ORIGINS=https://adminocevie.vercel.app,https://ocevie.vercel.app`, `CASMS_HOST_PORT=8080`.
