# CASMS Clean Core Backend (`be01a`) — Deployment Guide

## 1. Local / Isolated Staging Start Procedure
1. Copy `be01a/.env.example` to `be01a/.env` and populate synthetic/staging values (never commit `.env` or real production secrets).
2. Generate an Ed25519 keypair (PKCS#8 DER base64 private key + X.509 SPKI DER base64 public key) and set `COREIAM_OFFLINE_SNAPSHOT_SIGNING_KEY_ID`, `COREIAM_OFFLINE_SNAPSHOT_SIGNING_PRIVATE_KEY`, and `COREIAM_OFFLINE_SNAPSHOT_SIGNING_PUBLIC_KEY`.
3. Run from `be01a/`:
   ```sh
   sh deploy/deploy-clean-core.sh
   ```
   This builds ONLY `be01a/pom.xml` + `be01a/src/` into a Java 21 non-root container (`casms-clean-core-backend`), binds host loopback `127.0.0.1:${CLEAN_CORE_HOST_PORT:-8081}:8080`, and leaves any legacy root containers untouched.

## 2. Required Environment Variables
| Variable | Required In | Purpose |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | `staging`, `prod` | Activates profile-aware DB, CORS, and signing-key fail-closed guards |
| `SERVER_ADDRESS` | Container (`0.0.0.0`) | Defaults to `127.0.0.1` for local dev; set `0.0.0.0` inside containers |
| `COREIAM_DATABASE_NAME` | All | Dedicated DB matching `^casms_be01a_[a-z0-9_]{1,48}$` |
| `COREIAM_JDBC_URL` | All | PostgreSQL 17 JDBC URL; remote `prod` requires `sslmode=verify-full` or `verify-ca` |
| `COREIAM_DDL_USER` / `COREIAM_DDL_PASSWORD` | All | Canonical migration role `casms_be01a_ddl` |
| `COREIAM_RUNTIME_USER` / `COREIAM_RUNTIME_PASSWORD` | All | Canonical least-privilege runtime role `casms_be01a_runtime` |
| `COREIAM_TOKEN_SECRET` | All | Base64-encoded HS256 secret (>= 32 bytes) |
| `COREIAM_CORS_ALLOWED_ORIGINS` | `staging`, `prod` | Explicit comma-separated origin allow-list (wildcard `*` rejected in `prod`) |
| `COREIAM_OFFLINE_SNAPSHOT_SIGNING_KEY_ID` | `staging`, `prod` | Explicit active Ed25519 key ID |
| `COREIAM_OFFLINE_SNAPSHOT_SIGNING_PRIVATE_KEY` | `staging`, `prod` | PKCS#8 DER base64 Ed25519 private key (fail-closed if absent) |
| `COREIAM_OFFLINE_SNAPSHOT_SIGNING_PUBLIC_KEY` | `staging`, `prod` | Matching X.509 SPKI DER base64 Ed25519 public key |
| `COREIAM_OFFLINE_SNAPSHOT_TRUSTED_PUBLIC_KEYS` | Optional | Retired public keys (`keyId=spkiB64,...`) for zero-downtime key rotation |
| `COREIAM_SEPAY_ENABLED` / `API_KEY` / `ACCOUNT_NUMBER` | Optional | Fail-closed disabled by default outside test fixtures |
| `COREIAM_MAIL_PROVIDER` | Optional | Defaults to `LOG_ONLY`; configure SMTP credentials before production cutover |

## 3. Database Provisioning Requirements
- **PostgreSQL 17** dedicated database named `casms_be01a_*` (V1–V37 contain canonical naming and role grants).
- **Two distinct non-superuser login roles**: `casms_be01a_ddl` (owns DB & runs Flyway `classpath:db/core-migration`) and `casms_be01a_runtime` (DML-only grants on `casms_core.*`, no `CREATE` on schemas, no write access to `public.flyway_schema_history`).
- **Clean `public` schema**: no pre-existing legacy tables outside `public.flyway_schema_history`.
- **Managed provider note**: Compatibility with Prisma/RDS/managed PostgreSQL role provisioning is currently `MANAGED_DB_PROVIDER_COMPATIBILITY_NOT_VERIFIED` until verified with authorized provider access.

## 4. Safe Startup Checks (Fail-Closed)
On startup, `IsolatedFlywayConfiguration`, `SnapshotSigningKeyProvider`, and `CoreSecurity` enforce:
- PostgreSQL major version == 17 and exact `casms_be01a_*` database identity on both runtime and migration connections.
- Authenticated TLS (`sslmode=verify-full|verify-ca` + live `pg_stat_ssl.ssl = true`) for remote production connections.
- Distinct `casms_be01a_ddl` and `casms_be01a_runtime` privilege separation.
- Rejection of legacy `public.*` tables or incompatible/failed Flyway histories.
- Active Ed25519 private/public cryptographic keypair match and non-ephemeral key presence in `staging`/`prod`.
- Explicit non-wildcard CORS origin allow-list in `prod`.

## 5. Secret Configuration Requirements
- Never commit `.env`, Ed25519 private keys, JWT secrets, DB passwords, SePay API keys, or SMTP credentials.
- Inject secrets via secret manager / host environment at deployment time (`PRODUCTION_SECRET_PROVISIONING_REQUIRED`).
- Place `deploy/nginx-rate-limit.conf` (or equivalent reverse proxy) in front of `127.0.0.1:8081` (`PRODUCTION_PROXY_CONFIGURATION_REQUIRED`).

## 6. Staging Verification
1. Run `sh deploy/verify-clean-core-db.sh casms-clean-core-db`.
2. Verify `GET http://127.0.0.1:8081/api/public/cruises` returns HTTP 200.
3. Verify `GET /api/offline/snapshots/public-key` (with valid auth/POS token) returns the configured active `keyId` and `trustedKeys`.
4. Verify container provenance: `docker exec casms-clean-core-backend cat /app/BUILD_PROVENANCE.txt`.

## 7. Rollback Boundaries
- Because Clean Core uses a dedicated container (`casms-clean-core-backend`), dedicated port (`8081`), and dedicated database (`casms_be01a_*`), rollback is stopping `casms-clean-core` and routing traffic back to the untouched legacy runtime.
- Never run `flyway clean` or mutate `V1–V37` checksums. Forward-only migrations apply.
