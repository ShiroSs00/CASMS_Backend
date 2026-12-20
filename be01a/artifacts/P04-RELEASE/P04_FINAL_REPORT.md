# P04 Release & Provider Integration Verification — Final Report

## 1. Executive Gate Summary
| Final Gate | Status | Summary |
|---|---|---|
| `P04_BACKEND_CODE_GO` | **PASS** | PR #123 hardened (`1d8748f8`, deterministic `pg_blocking_pids` lock test) and merged to `main` (`cfc19c40838368605ee4794d008feb4078ab9638`). Post-merge CI `50611354319` **SUCCESS** (129/129 Fresh + Upgrade `V40/V37/V36/V35/V34`). |
| `P04_BACKEND_ONLINE_GO` | **BLOCKED** | `Sync main to AWS CodeCommit` (`50612754062`) succeeded, but AWS CodeDeploy rolled `/home/ubuntu/casms/docker-compose.yml` back to Legacy (`services.backend`), causing SSM `Verify Clean Core Online` (`50613137235`) to fail. Live HTTPS (`200`/`401`) and shared DB (`casms_be01a_demo`) remain intact and healthy on the prior `be01a` container. |
| `P04_PROVIDER_E2E_GO` | **BLOCKED** | Isolated staging environment, SePay Test Mode credentials, staging SMTP credentials, and SMS/OTP provider adapter are not yet provisioned (`PROVIDER_CONFIGURATION_REQUIRED`). |
| `P04_FE_INTEGRATION_READY` | **CONDITIONAL** | Full P04 API contract frozen and documented in `P04_FE_CONTRACT_HANDOFF.md` & `be01a/docs/P04_BE_WEBBOOKING_HANDOFF.md`; FE can integrate against frozen contract & read-only demo, while checkout/OTP E2E requires staging. |

## 2. Key Technical Findings
1. **R01.2 Deterministic Lock Test Fixed:** Replaced `Thread.sleep(350)` in `PostgresBookingPaymentTest.webhookLockAcrossDeadlineCancelVsExpiryAndQrAccessMatrix` with exact `pg_blocking_pids(pid)` lock-graph detection, safe `try/finally` release, and post-expiry/cancel DB consistency checks (`1d8748f8`, CI `50610121635` PASS).
2. **R01.4 AWS CodeDeploy Rollback Root Cause:** Prior Clean Core deployment bypassed CodeDeploy (SSM/manual), leaving Legacy `77950733` as CodeDeploy's last successful revision. Pushing `cfc19c40` triggered a CodeDeploy failure and auto-rollback of `/home/ubuntu/casms/docker-compose.yml` to Legacy `services.backend`.
3. **R02.2 SePay Webhook Response Contract Mismatch Found & Fixed:** Official SePay docs (`https://docs.sepay.vn/tich-hop-webhooks.html`) require `{"success": true}` in the 200/201 JSON response body or SePay retries 7 times on Fibonacci backoff. Added backward-compatible `@JsonProperty("success") public boolean success() { return accepted; }` to `BookingDtos.SepayWebhookResponse` on branch `feat/p04-release-verification-and-sepay-contract`.
4. **R02.4 SMS/OTP Provider Gap Confirmed:** `PassengerNotificationTransport.sendOtp()` has no external SMS/OTP gateway adapter and unconditionally throws `PROVIDER_CONFIGURATION_REQUIRED` whenever `activeMode != TEST_MEMORY`.

## 3. Single Consolidated Owner Action Checklist
1. **AWS Owner (Unblock `P04_BACKEND_ONLINE_GO`):**
   - Inspect `/var/log/aws/codedeploy-agent/codedeploy-agent.log` on `i-06e21e7a9772eabe5` for the failed `cfc19c40` deployment.
   - Configure CodeDeploy `file_exists_behavior=OVERWRITE` (preserving `.env` and `/var/backups/casms/cutover-checkpoint`), redeploy `main`, and re-run `Verify Clean Core Online` (`include_ssm_check=true`).
2. **AWS + SePay Owner (Unblock `P04_PROVIDER_E2E_GO`):**
   - Provision isolated staging container/EC2 + PostgreSQL 17 `casms_be01a_staging` + HTTPS subdomain.
   - Configure SePay **Test Mode** bank account & webhook (`Authorization: Apikey <key>`) pointing ONLY to staging `/api/payments/sepay/webhook`.
   - Provide staging SMTP credentials restricted to test recipients.
3. **Product Owner (Unblock `PASSENGER_NOTIFICATION_PROVIDER_VERIFIED`):**
   - Approve an external SMS/OTP gateway vendor (or email-OTP fallback) for `PassengerNotificationTransport.sendOtp()`.
