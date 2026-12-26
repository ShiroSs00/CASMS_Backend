# CASMS — IAM-R02 Final Implementation Report

- **Repository:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Base `main` SHA:** `590b8e4f07769dce1e07ef8f36422a30fbc92dfe` (post-PR #137 / IAM-04 & IAM-05 / Flyway V45)
- **Branch:** `fix/iam-r02-passenger-self-service-activation`
- **Pull Request:** [#138](https://github.com/ShiroSs00/CASMS_Backend/pull/138) (**READY FOR REVIEW** — not auto-merged, not deployed)
- **Verified Code Commit SHA:** `587a7853` (CI Run [`51949159766`](https://github.com/ShiroSs00/CASMS_Backend/actions/runs/51949159766), `12m38s`, **SUCCESS**)
- **Migration:** `V46__iam_r02_passenger_self_service_otp.sql` (additive-only; `B40` and `V1..V45` untouched)

## 1. Verified PG17 CI Results (Run `51949159766`, Job `160616932360`)
- **Fresh Baseline (`B40 + V41..V46`, 7 migrations → `v46`):** **156/156 PASS** (incl. `PostgresIamR02PassengerSelfServiceTest` 7/7 PASS), Hibernate `ddl-auto=validate` PASS, OpenAPI/route parity preserved (315 HTTP operations).
- **Upgrade V40 → V46 (`6` migrations → `v46`):** **156/156 PASS**.
- **Upgrade V37 → V46 (`V1..V46`, `9` migrations → `v46`):** **156/156 PASS**.
- **Upgrade V36 / V35 / V34 → V46 compatibility checks:** **PASS**.
- **Single-Backend Root Build & Legacy Absence + Deployment Scripts Contract:** **PASS**.

## 2. Acceptance Flags

| Flag | Status | Evidence / Notes |
|---|---|---|
| `PASSENGER_SELF_SERVICE_ACTIVATION_PASS` | **PASS** | Unified `POST /api/auth/activate-passenger/resend` + `POST /api/auth/activate-passenger`, zero Admin dependency, works after 45d+ & expired invite. |
| `PASSENGER_ADMIN_INVITE_BYPASS_CLOSED` | **PASS** | `POST /api/admin/users` & `POST /api/admin/users/{id}/reset` return `409 PASSENGER_SELF_SERVICE_REQUIRED`; `POST /api/auth/activate` returns `403` without consuming token; V46 DB trigger `trg_user_invite_no_passenger_admin_invite`. |
| `PASSENGER_ACTIVATION_ATOMIC_PASS` | **PASS** | Single-TX `verifyAndConsumeInCurrentTx` (no `REQUIRES_NEW` success split); rollback keeps OTP `ACTIVE` & user `PENDING`; concurrent activation allows exactly 1 success (`{204, 400}`). |
| `OTP_REPLAY_RATE_LIMIT_PASS` | **PASS** | Uniform `otp_rate_limit_event` (60s cooldown, 3/15m phone, 30/15m remoteAddr) for known & unknown numbers; 5th wrong attempt `LOCKED` (`429`); resend cannot bypass lock. |
| `OTP_DELIVERY_FAILURE_SAFE_PASS` | **PASS** | 3-phase `PENDING_DELIVERY -> ACTIVE/DELIVERY_FAILED` preserves prior valid `ACTIVE` OTP; unique partial index `uq_ivc_one_active_per_scope`; zero plaintext OTP in DB/logs. |
| `BOOKING_PROVISIONING_PROVIDER_ISOLATION_PASS` | **PASS** | New `PENDING` passengers provisioned without inline SMS call; `BOOKING_CLAIM` dispatches post-TX with all transport/throttle errors isolated from payment confirmation. |
| `PASSWORD_RECOVERY_SCOPE_PASS` | **PASS** | `ACTIVE` passengers only; bumps `auth_version` (old JWT 401); purpose/destination/auth_version isolated; `DISABLED` blocked and challenges revoked on disable. |
| `IAM_R01_PRESERVED` | **PASS** | V44 `PASSENGER_ROLE_IMMUTABLE` (API + SQL trigger) & last-ADMIN protections intact. |
| `PG17_REGRESSION_PASS` | **PASS** | Run `51949159766`: 156/156 Fresh, 156/156 V40→V46, 156/156 V37→V46, V36/V35/V34→V46 PASS. |
| `FE_UNTOUCHED` | **PASS** | Zero changes to `CASMS_WebAdmin`, `CASMS_WebBooking`, Mobile, or POS. |
| `BE_CODE_GO` | **PASS** | PR #138 ready for review on `fix/iam-r02-passenger-self-service-activation`. |
| `PASSENGER_OTP_PROVIDER_CONFIGURATION_REQUIRED` | **REQUIRED** | Real external SMS provider choice & credentials not provisioned in repo; adapter (`HTTP_WEBHOOK`) & fail-closed verified against loopback gateway. |
| `PASSENGER_OTP_REAL_DELIVERY_PASS` | **PENDING** | Requires owner-approved SMS provider credentials & isolated test recipient. |
| `PASSENGER_ACTIVATION_PROVIDER_E2E_GO` | **PENDING** | Pending real SMS provider E2E test. |
| `BE_ONLINE_GO` | **PENDING** | Not merged/deployed per release guardrail (awaiting review & explicit release approval). |

## 3. Remaining Decisions for Owner
1. **Review & approve PR #138** for merge into `main` (and subsequent V46 deployment/backup gate when ready).
2. **Approve & provision real SMS OTP provider** (`COREIAM_OTP_MODE=HTTP_WEBHOOK`, `COREIAM_OTP_HTTP_ENDPOINT_URL`, `COREIAM_OTP_HTTP_API_KEY`, `COREIAM_OTP_HTTP_ALLOWED_HOSTS`, `COREIAM_OTP_HTTP_SENDER_ID`) per `IAM_R02_OTP_PROVIDER_SETUP.md` and designate 1 isolated test phone for staging E2E receipt verification.
