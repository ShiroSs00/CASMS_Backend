# BE-FINAL-01 Clean Core Deployment Cutover Plan (Track K)

1. **Dedicated Clean Core Container Build:** Add `be01a/Dockerfile` (multi-stage Temurin 21 JDK/JRE building `be01a/pom.xml` -> `casms-be01a.jar`, non-root user) without deleting legacy root `Dockerfile` until cutover sign-off.
2. **Container Networking & Bind Address:** Parameterize `server.address: ${SERVER_ADDRESS:127.0.0.1}` in `be01a/application.yml`; set `SERVER_ADDRESS=0.0.0.0` in container while publishing `127.0.0.1:8080:8080` to host Nginx/ALB.
3. **New Clean Core Database & Lineage:** Provision a dedicated PostgreSQL 17 database (do NOT run `V1–V36` on the legacy V214 database!). Provision separate least-privilege `ddl` (owner/migrator) and `runtime` login roles; enforce TLS (`sslmode=verify-full`).
4. **Profile-Aware `IsolatedFlywayConfiguration`:** Keep strict loopback guard in `default`/`test`; in `prod` profile validate TLS `sslmode`, PostgreSQL 17, `classpath:db/core-migration`, and distinct runtime vs DDL roles.
5. **Secrets & Cryptographic Keys (Secret Manager / `.env` 0600):**
   - `COREIAM_TOKEN_SECRET` (256-bit Base64 JWT HMAC key)
   - `COREIAM_OFFLINE_SNAPSHOT_SIGNING_KEY_ID`, `COREIAM_OFFLINE_SNAPSHOT_SIGNING_PRIVATE_KEY` (Ed25519 PKCS#8), `COREIAM_OFFLINE_SNAPSHOT_SIGNING_PUBLIC_KEY` (X.509 SPKI), plus retired-key verification map
   - `COREIAM_SEPAY_ENABLED`, `COREIAM_SEPAY_API_KEY`, `COREIAM_SEPAY_BANK_NAME`, `COREIAM_SEPAY_ACCOUNT_NUMBER`, `COREIAM_SEPAY_ACCOUNT_NAME`
   - `COREIAM_NOTIFICATIONS_MODE=SMTP` + `COREIAM_SMTP_*` credentials (`P04_2_PROVIDER_CONFIGURATION_REQUIRED`)
   - `COREIAM_CORS_ALLOWED_ORIGINS` (explicit Admin/Public/Mobile origins, removing wildcard `*`)
6. **Reverse Proxy & Rate Limiting:** Configure Nginx/ALB TLS termination, rate-limit zones on `/api/auth/*` and `/api/payments/sepay/webhook`, and path/host isolation between legacy API and Clean Core API during client cutover.
7. **Backup, Smoke Verification & Rollback:** Take `pg_dump -Fc` pre-cutover snapshot; verify Flyway `V1–V36`, Hibernate validate, `/api/public/cruises`, and Ed25519 `/api/offline/snapshots/public-key` before switching FE/Mobile/POS base URLs; rollback by reverting reverse-proxy upstream to legacy container.
