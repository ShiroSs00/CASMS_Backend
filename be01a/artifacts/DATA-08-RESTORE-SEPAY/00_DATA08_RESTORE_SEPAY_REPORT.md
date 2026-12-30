# CASMS — DATA-08: RESTORE SEPAY ONLINE (`enable-demo-sepay`) REPORT

## 1. Executive Summary

Implemented **Option A** — guarded mode `enable-demo-sepay` across:
- `.github/workflows/provision-clean-core-demo.yml` (restricted to `refs/heads/main`, GitHub Environment `demo`, `confirmation=ENABLE_DEMO_SEPAY`, `maintenance_ack=true`)
- `infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json` (adds `"enable-demo-sepay"` to `Mode.allowedValues`, passes `CASMS_EXPECTED_ACTIVE_DB=casms_be01a_data03_demo_20261229_072503`; zero `AWS-RunShellScript`, zero new IAM permissions)
- `scripts/provision-clean-core.sh` (full pre-checks, `.env` backup + single-key edit `COREIAM_SEPAY_ENABLED=true`, `casms-backend`-only restart via `--no-deps`, post-restart datasource/Flyway V48/public/sellable/`transactionReady` verification, and automatic SePay-only rollback on failure)

**Scope Guardrails Confirmed:**
- Zero database reset, zero FE/Mobile/APK changes, zero historical data edits, zero business logic changes in `be01a/src/`, zero online execution prior to PR merge & approval.
- `COREIAM_NOTIFICATIONS_MODE=FAIL_CLOSED` is strictly preserved (enforced both before and after restart).

---

## 2. Historical Booking & Payment Instruction Audit (Including the 2 HF03 `PENDING` Instructions)

Audited `F3_NATIVE.sql` in the official HF03 package (`CASMS_DATA03_V47_HF03_FINAL.dump`):

| Booking Code | Booking UUID | Payment Instruction UUID | Payment Ref | Amount (VND) | `expires_at` | Bank / QR Placeholder |
|---|---|---|---|---|---|---|
| `BK-0213-07` | `71aaea69-8606-59b9-9366-578c9588bb5e` | `6ec5d51b-6c97-5d40-b7a6-6723df0cc747` | `OCV6D3FE4D9F2DD4F5` | `19,567,000` | `2026-12-27T00:10:00+07:00` | `********0000` / `https://example.invalid/ocevie-no-payment/BK-0213-07` |
| `BK-0216-11` | `c837d890-7c5d-5c48-8476-b65ad39b1fd6` | `9f516c82-0f06-5533-81fa-d13fe0f7ae91` | `OCV2A56BE47FFD48FD` | `19,477,000` | `2026-12-27T00:10:00+07:00` | `********0000` / `https://example.invalid/ocevie-no-payment/BK-0216-11` |

- Both holds expired on **2026-12-27T00:10:00+07:00** (>2 days prior to reset) and are automatically closed to `EXPIRED` by `BookingPaymentService.expireOverdueBookings()` (`@Scheduled`, 60s).
- `provision-clean-core.sh --mode=enable-demo-sepay` enforces a live SQL fail-closed gate on `casms_be01a_data03_demo_20261229_072503` BEFORE enabling SePay:
  - `SELECT count(*) FROM casms_core.booking WHERE booking_status = 'PENDING_PAYMENT' AND hold_expires_at > now();` MUST equal `0`.
  - `SELECT count(*) FROM casms_core.payment_instruction pi JOIN casms_core.booking b ON b.id = pi.booking_id WHERE pi.status = 'PENDING' AND (b.booking_status = 'PENDING_PAYMENT' OR pi.expires_at > now());` MUST equal `0`.

---

## 3. SePay Configuration, Webhook Auth & Replay Risk Assessment

1. **Pre-enable Credential Presence Gate:** `enable-demo-sepay` verifies all 4 required keys (`COREIAM_SEPAY_API_KEY`, `COREIAM_SEPAY_BANK_NAME`, `COREIAM_SEPAY_ACCOUNT_NUMBER`, `COREIAM_SEPAY_ACCOUNT_NAME`) are present and non-blank in `/home/ubuntu/casms/.env` without ever printing values.
2. **Webhook Authentication (`BookingApi.java:65`, `BookingPaymentService.java:1142-1156`):**
   - `POST /api/payments/sepay/webhook` requires `Authorization: Apikey <key>` verified via constant-time `MessageDigest.isEqual(...)` -> HTTP `401` on missing/invalid key or when `sepayEnabled=false`.
3. **Old Webhook Replay / Duplicate Risk Mitigation (`BookingPaymentService.java:510-680`):**
   - Zero outbound SePay poller in `be01a/src/`.
   - Concurrent/replayed events are serialized with `pg_advisory_xact_lock` and deduplicated by `(provider_event_id OR bank_reference_code)` in `casms_core.payment_provider_event` (with payload fingerprint tampering check -> HTTP `409`).
   - Outgoing transfers (`transferType != "in"`) are ignored (`IGNORED_OUTGOING`).
   - Any old bank transfer webhook referencing a historical `CONFIRMED`, `CANCELLED`, or `EXPIRED` booking (or non-matching `payment_reference`) can **never** confirm or alter a booking — it is isolated in `payment_reconciliation` (`DUPLICATE_PAYMENT` / `LATE_AFTER_EXPIRY` / `UNMATCHED`).
4. **Automatic Rollback Safety:** On any post-edit or post-restart failure (including `transactionReady=false` or datasource drift), `rollback_enable_sepay()` restores ONLY the just-taken backup of the **current** `.env` (`COREIAM_DATABASE_NAME=casms_be01a_data03_demo_20261229_072503`, `COREIAM_SEPAY_ENABLED=false`) and restarts `casms-backend` via `--no-deps`. It **never** restores pre-cutover `.env` or switches back to the old database.

---

## 4. Regression Coverage (`scripts/test-reset-hardening.sh`) & DATA-08.1 / DATA-08.2 Hardening

Synced with latest `origin/main` (`39b31238c9db419ee22a6275d82a7104a0156f3b`, preserving all business logic & Flyway V49 changes untouched).

DATA-08.1 / DATA-08.2 final hardening applied to `scripts/provision-clean-core.sh`:
- **Lock-before-prechecks:** Exclusive `casms-ops.lock` and recovery-marker check run BEFORE reading `.env` or querying DB/container gates.
- **Zero shell env override across all 4 prefixes on Docker Compose (DATA-08.2 fix):** `run_clean_compose_up_backend()` iterates `while IFS= read -r v; do case "$v" in COREIAM_*|SPRING_*|CASMS_WEATHER_*|POSTGRES_*) unset "$v" ;; esac; done < <(compgen -e)` in a subshell on both forward and rollback restarts (fixing Bash's single-prefix `compgen -e` behavior so `--env-file` is always authoritative across all 4 groups).
- **Strict rollback verification (zero `|| true`):** `rollback_enable_sepay()` emits `ROLLBACK_COMPLETE` ONLY after rollback `docker compose up` succeeds AND live container verifies `State.Running=true`, `COREIAM_SEPAY_ENABLED=false`, active DB/JDBC == `casms_be01a_data03_demo_20261229_072503`, and HTTP `200`; otherwise it persists `recovery-failed-enable-demo-sepay-*.report` to block subsequent operations.
- **Zero DB gate bypass in runtime:** Removed `CASMS_SKIP_DB_GATE_FOR_TEST` from `scripts/provision-clean-core.sh`.

Added 9 dedicated tests (`T44`–`T52`, total **52/52 PASS**):
- `T44`: Happy path `enable-demo-sepay` (flips ONLY `COREIAM_SEPAY_ENABLED=true`, preserves DB/JDBC/credentials/`FAIL_CLOSED`, zero secret leaks, restarts only backend, verifies `transactionReady=true`, writes `last-enable-demo-sepay.env`).
- `T45`: Rejects invalid confirmation (`ENABLE_DEMO_SEPAY` required).
- `T46`: Rejects mismatched active DB (must equal `casms_be01a_data03_demo_20261229_072503`).
- `T47`: Rejects open transactable historical hold (`open_holds > 0`).
- `T48`: Rejects missing SePay configuration keys.
- `T49`: Auto-rolls back ONLY SePay + restarts backend + verifies live container state (`sepay=false`, `db=casms_be01a_data03_demo_20261229_072503`, `running=true`, HTTP `200`, 0 recovery markers).
- `T50`: Static workflow & SSM document contract for `enable-demo-sepay` + zero `CASMS_SKIP_DB_GATE_FOR_TEST` in `provision-clean-core.sh`.
- `T51`: Stale exported shell env across **all 4 groups** (`COREIAM_*`, `SPRING_*`, `CASMS_WEATHER_*`, `POSTGRES_*`) is sanitized on **both** forward and rollback `docker compose up` (0 leaked vars).
- `T52`: Rollback restart failure omits `ROLLBACK_COMPLETE`, persists `recovery-failed-enable-demo-sepay-*.report`, and blocks subsequent operations.

**Release Status:** `READY_FOR_MERGE` (SSM `CASMS-ProvisionCleanCoreDemo` SHA-256 `73875381cfa378b14f796dca1461bde04343d24731a7c45f049acf6d17c14ba2`; zero new AWS IAM permissions required).
