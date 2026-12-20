# P04-BE — WebBooking integration handoff (2026-12-20, UTC+07)

Baseline: `32eaa1f5f93b6f98ad351d28d5c5e26c29150d29`. Backend only, no new endpoint,
no Flyway delta, no shared DB mutation, no deployment, no mock payment.
All endpoint paths below retain the existing /api prefix.

## P04-BE-01 — provider readiness and safe test gate (P0)

Public read-only and quote-only probe through https://ocevie.vercel.app:
9 public cruises, 6 OPEN/sellable and 3 NOT_YET_OPEN. All 9 transactionReady=false.
Open sample F2-CR-0221 (8a3534d8-9c4d-5581-9103-b553dc3f7536):
9 available cabins, package d28fdef3-e1c3-5d24-acdf-d6682f6c3921,
two available cabins 18fb733c-0cf8-5c26-8bac-53f17c5c6eb7 and
4e908407-ba97-5c72-bb07-0cd956cd3c42, one passenger per room,
quote totalAmountVnd=7070000, sellable=true, transactionReady=false.
Availability and sale windows can change; re-query before reuse.
Non-open sample F2-CR-0233 (724aefd8-765e-5ef4-a4bd-631855af3707).
Quote does not reserve a room. No booking or webhook sent online.

Quote takes transactionReady directly from BookingPaymentService.isPaymentInfrastructureReady().
List/detail require selling eligibility AND payment readiness AND a feasible booking option.
Provisioning intentionally requires/writes COREIAM_SEPAY_ENABLED=false for demo;
Compose defaults to false. This explains the observed result IF the deployed source/config
matches. Actual runtime provenance, profile, SePay field presence, and provider webhook
delivery are not verified by this public probe.

Authorized AWS operator: read-only, output flags only, no .env or account/key values.
Run on the relevant EC2 host, not in FE:

```sh
docker exec casms-backend cat /app/BUILD_PROVENANCE.txt
docker exec casms-backend sh -c '
case "${COREIAM_SEPAY_ENABLED:-false}" in
 true) echo COREIAM_SEPAY_ENABLED=true;;
 false) echo COREIAM_SEPAY_ENABLED=false;;
 *) echo COREIAM_SEPAY_ENABLED=INVALID;;
esac
for k in COREIAM_SEPAY_API_KEY COREIAM_SEPAY_BANK_NAME COREIAM_SEPAY_ACCOUNT_NUMBER COREIAM_SEPAY_ACCOUNT_NAME; do
 v="$(printenv "$k" 2>/dev/null || :)"
 if [ -n "$(printf "%s" "$v" | tr -d "[:space:]")" ]; then
   printf "%s=PRESENT\n" "$k"
 else
   printf "%s=MISSING\n" "$k"
 fi
done
case "${COREIAM_NOTIFICATIONS_MODE:-FAIL_CLOSED}" in
 SMTP) echo NOTIFICATIONS_MODE=SMTP;;
 FAIL_CLOSED) echo NOTIFICATIONS_MODE=FAIL_CLOSED;;
 TEST_MEMORY) echo NOTIFICATIONS_MODE=TEST_MEMORY;;
 *) echo NOTIFICATIONS_MODE=OTHER;;
esac
printf "SPRING_PROFILES_ACTIVE=%s\n" "${SPRING_PROFILES_ACTIVE:-DEFAULT}"
'
```

No secrets in Git/logs. These are environment flags, not proof the provider is connected.
Check actual profile/property overrides and live build provenance. The current shared
demo safety gate must remain off. A separate approved test deployment and isolated PG17
database is required for actual transactions. Use SePay official Test Mode and its
test transaction facility with a separate test webhook and test account; confirm provider
supports the chosen test setup and that no real transfer is possible. Configure
COREIAM_SEPAY_ENABLED and four required fields only there. COREIAM_SEPAY_API_KEY is
the inbound webhook authentication key (Authorization: Apikey), not a public FE key.
Webhook URL /api/payments/sepay/webhook with TLS, configured on provider side.
Do not use a real payable QR for testing or send fabricated webhooks to shared demo.
Provision two test PASSENGER accounts via approved private channels; validate notification/
OTP provider separately. Recreate the two-cabin fixture through approved test setup.
Verify pending 201, provider-reported payment, expiry, cancellation and duplicates;
never submit real funds or enable shared demo to force readiness.
Documentation: https://docs.sepay.vn/ (Test Mode and webhook configuration).

## BE-02 / BE-03 behavior

Idempotency-Key remains optional and scoped to booker; FE should generate one per confirmed
intent and reuse for unknown-outcome retries. Equal normalized persisted fields return
the same booking ID (201); order of rooms/passengers within a room is not significant.
Changing email, phone, document type/number, name, DOB, nationality, cabin or package
changes fingerprint and returns 409 IDEMPOTENCY_CONFLICT. Null/blank optional fields are
equivalent; names/docs trim, nationality uppercases, email lowercases, valid phones
normalize to E.164. The v2 fingerprint fits the existing 64-character column. Old
hex or absent fingerprints compare the complete stored intent; cannot prove equality
=> conflict; never rewrite history or create a duplicate.

Deadline is [createdAt, holdExpiresAt). GET reads effective EXPIRED after the deadline
without writing to DB. The expiry job still releases inventory; GET does not claim that
release is already committed. List filter uses the same effective status. Cancellation
at/after deadline returns 409 HOLD_EXPIRED, not CANCELLED. Booking details return no
paymentInstruction or PAY if expired, paid, cancelled, exceptional, instruction no longer
valid, or provider unavailable. Webhook processing time is sampled after locks; bank
transaction timestamp is not substituted. Existing late/duplicate/wrong-amount
reconciliation rules remain unchanged. Paid cancellation still disallowed.

## BE-04 / BE-05 contract

Existing paths, status codes and success DTOs unchanged; additive error metadata
`code` and optional `field` on targeted booking errors. Example:
`{"status":409,"error":"Conflict","code":"CABIN_UNAVAILABLE","field":"rooms[0].cruiseCabinId"}`.
Generic errors for other cases retain existing status/error envelope.
No public reason enum added: FE can use neutral transaction-not-ready message.
No change in scope of authorization.

| HTTP | code | FE action |
|---|---|---|
| 400 | PASSENGER_INVALID | highlight field (including bookerContactEmail) |
| 400 | BOOKING_ROOMS_INVALID | correct missing/duplicate room or empty passengers |
| 422 | ROOM_OCCUPANCY_INVALID | redistribute passengers; field points to room |
| 409 | CABIN_UNAVAILABLE | refresh available cabins |
| 409 | CRUISE_CAPACITY_EXCEEDED / OFFERING_CAPACITY_EXCEEDED | reduce party or change selection |
| 409 | SALE_UNAVAILABLE | reload catalogue |
| 409 | IDEMPOTENCY_CONFLICT | recover existing booking before starting another intent |
| 409 | HOLD_EXPIRED / STALE_REVISION | refresh detail; do not retry payment/cancel blindly |
| 409 | QR_UNAVAILABLE | reload trip; no issue on nonactive voyage |
| 503 | PAYMENT_UNAVAILABLE | no new hold; retain quote as informational |

Passenger validation uses Vietnam date, future DOB disallowed; name <=200, doc type <=32,
doc no <=80, phone <=40 (normalized valid values stored). Missing optional documents/phone
stay allowed; unparseable nonblank phone within bounds retains existing UNLINKED_ADULT
identity-review path. No newly imposed minimum age or compulsory CCCD.
QR issuing: confirmed paid booking, confirmed passenger, voyage APPROVED or IN_PROGRESS,
scope check at server. Existing booking owner may issue shared tickets for own booking
(including booking on behalf of others), linked PASSENGER only their own row, managed
companion by booker, outsider 403; operational roles keep assignment/RBAC checks.
Personal workspace shows self/managed only, not all shared booking passengers' credentials.
No issue/rotate on COMPLETED or CANCELLED; no raw token on workspace metadata.
IN_PROGRESS delayed voyage may extend credential if planned return elapsed; completion
blocks new issuance. Existing revoke and offline verification are not expanded.

Success DTO illustrations (fragments, not fabricated test results; actual ids and amounts
come from server, do not copy as data):
```json
{"sellable":true,"transactionReady":false,"totalAmountVnd":7070000,"currency":"VND"}
```
| Booking status | Payment status | allowedActions (booker) | paymentInstruction |
|---|---|---|---|
| PENDING_PAYMENT, active valid hold/provider | UNPAID | PAY,CANCEL | object, actual server fields |
| PENDING_PAYMENT, unavailable provider/invalid instruction | UNPAID or EXCEPTION | CANCEL | null |
| CONFIRMED, active voyage | PAID | VIEW_ENTITLEMENTS,ISSUE_QR (if eligible) | null |
| CONFIRMED, completed voyage | PAID | VIEW_ENTITLEMENTS | null |
| EXPIRED | current persisted payment state | [] | null |
| CANCELLED | current persisted payment state | [] | null |

Create HTTP 201 keeps BookingDetail (id, bookingCode, status, totalAmountVnd, revision,
holdExpiresAt, rooms, passengers, allowedActions, nullable paymentInstruction).
Use server flags, not FE timers to assert payment success. Render payment QR only when
PAY is allowed and paymentInstruction non-null; refresh on timeout; do not call webhook on FE.
The read projection EXPIRED may precede inventory release and persisted expiry by scheduler.

## Verification matrix

- Runtime public list and quote: verified read-only previously on shared WebBooking.
- New BookingPayloadTest: normalized contact intent, room membership/multiplicity,
  validation, QR lifecycle unit tests.
- New PostgresBookingPaymentTest case: future DOB field, retries, contact mismatch,
  legacy null fingerprint, multi-room atomic failure, before/equal/after deadline,
  expiry job. Existing PG suite covers same-key concurrency, competing cabin,
  webhook duplicate/late, authorization and paid cancellation.
- Local Java 21 compiler API parsed all 9 changed Java files (PASS). A standalone
  harness executed actual normalized payload/validation/QR helper logic 15/15 PASS
  using minimal compile-only Spring/Jackson stand-ins, not a production build or payment test.
  Full Maven/PG17 assertions require CI. No Maven or
  PostgreSQL/Docker available in current workspace. Do not label these automated
  test cases PASS before CI runs. Real SePay test payments and OTP: BLOCKED until
  dedicated test deployment and provider configuration are approved and proven.
