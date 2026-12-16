# CASMS P04.1 — Passenger Identity, Automatic Account Provisioning & Account Lifecycle Final Report

## 1. Release Metadata
- **Repository**: `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Base `main` SHA**: `275e6f7d29f8cdc39ba850c1e9eb428cea5b37cf` (P04 PR #107)
- **Working Branch**: `feature/p04-1-passenger-identity`
- **Migration Lineage**: `V1–V33` (`V1–V32` bytes & checksums unchanged)
- **New Migration**: `V33__p04_1_passenger_identity_provisioning_and_recovery.sql`
  - **Flyway Checksum**: `-1599020085` (`success = true`)
- **Base Tables (`casms_core`)**: `92` (`+5` tables: `passenger_profile`, `booking_passenger_account_link`, `passenger_provisioning_task`, `email_notification_outbox`, `identity_verification_challenge`)
- **Runtime HTTP Operations**: `276` (`+12` Passenger Identity endpoints; `276/276` OpenAPI & sequence inventory parity)
- **Canonical HumanRoles**: `9` (unchanged)
- **Production JAR SHA-256**: `ACBEF8B4FDFFE96E101BBF91785CFB2791B8C00E1CC54FDAEFE766D9996F26AC`

## 2. Verification Evidence
| Gate | Command / Environment | Result |
|---|---|---|
| Fresh `V1–V33` PostgreSQL 17 | `mvn -f be01a/pom.xml -B clean test` (`casms_be01a_p041_fresh`) | **104/104 PASS** |
| Upgrade `V32 -> V33` PostgreSQL 17 | Seeded at `275e6f7d` -> upgraded & tested at HEAD (`casms_be01a_p041_upgrade`) | **104/104 PASS** |
| Golden 4-Passenger Flow (A/B/C/D) | `PostgresP041PassengerIdentityTest#goldenFourPassengerProvisioningLinkingEmailActivationAndRecovery` | **PASS** (all 25 steps) |
| Security, Conflicts, Resilience & Concurrency | `PostgresP041PassengerIdentityTest#securityConflictsEmailFailureResilienceAndConcurrentPhoneRegistration` | **PASS** (race 1x201/3x409, OTP 429 lockout, DISABLED/DOB conflicts, SMTP fail resilience & retry) |
| OpenAPI, Sequence & Core Route Parity | `PostgresFleetTest` (11/11) + `PostgresIamTest` (9/9) | **PASS** (`276/276` ops) |
| Flyway Checksum Lock (`V1–V32`) | `public.flyway_schema_history` | **PASS** (`V32=1432703572`, `V31=1254601291`, `V33=-1599020085`) |
| Deployment Safety | `.github/workflows/sync-codecommit.yml` | **PASS** (manual `workflow_dispatch` only) |

## 3. Final Acceptance Status
- `P04_1_PHONE_IDENTITY_PASS`: **PASS**
- `P04_1_ACCOUNT_PROVISIONING_PASS`: **PASS**
- `P04_1_EXISTING_ACCOUNT_REUSE_PASS`: **PASS**
- `P04_1_ACCOUNT_ACTIVATION_PASS`: **PASS** (verified via `TEST_MEMORY` OTP adapter; production SMS/OTP provider is `PROVIDER_CONFIGURATION_REQUIRED`)
- `P04_1_EMAIL_DELIVERY_PASS`: **PASS (Test Adapter)** / **`PROVIDER_CONFIGURATION_REQUIRED` (Production SMTP)**
- `P04_1_MANAGED_COMPANION_PASS`: **PASS**
- `P04_1_HISTORICAL_LINKING_PASS`: **PASS**
- `P04_1_PASSWORD_RECOVERY_PASS`: **PASS**
- `P04_1_PASSWORD_CHANGE_PASS`: **PASS**
- `P04_1_PASSENGER_AUTHORIZATION_PASS`: **PASS**
- `P04_1_QR_ENTITLEMENT_PASS`: **PASS**
- `P04_1_FINANCE_REGRESSION_PASS`: **PASS**
- `P04_1_MOBILE_POS_OFFLINE_REGRESSION_PASS`: **PASS**
- `P04_1_RBAC_PASS`: **PASS**
- `P04_1_REGRESSION_PASS`: **PASS**
- `P04_1_CORE_PASS`: **PASS**
- `P04_1_MAIN_MERGED`: **PENDING_PR_MERGE** (updated upon PR merge)
- `PROVIDER_CONFIGURATION_REQUIRED`: **YES** (production SMTP & SMS OTP credentials must be provided via environment secrets; defaults `FAIL_CLOSED`)
- `C06_F12`: **DECISION_REQUIRED**
- `CF_12`: **DEFERRED_TO_CLEAN07**
