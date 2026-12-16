# CLEAN-06 — Settlement Payment Idempotency & Bounds Contract

## 1. Endpoint
`POST /api/internal/finance/settlements/{settlementId}/payments`

## 2. Request Validation
- `amountVnd`: MUST be `> 0` (`400` otherwise).
- `paymentDate`: MUST NOT be in the future relative to `LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"))` (`400` otherwise).
- `clientPaymentId`: non-blank idempotency key.
- `evidenceRef`: non-blank transfer reference / receipt proof.

## 3. Strict 4-Field Idempotency Replay Semantics (C06-F06)
When an existing row in `casms_core.supplier_settlement_payment` already has `client_payment_id = request.clientPaymentId`:
- Compare ALL 4 fields:
  1. `settlement_id == settlementId`
  2. `amount_vnd == request.amountVnd`
  3. `payment_date == request.paymentDate`
  4. `evidence_ref == request.evidenceRef`
- **All 4 match**: idempotent replay -> return existing payment record (no duplicate insert, no double-counting).
- **Any field differs** (different settlement, different amount, different date, or different evidence): **HTTP `409 CONFLICT`** (`Idempotency key conflict`).

## 4. Overpayment & State Guards
- Parent settlement MUST be in `FINALIZED` status (`DRAFT` or already `PAID` -> **HTTP `409 CONFLICT`**).
- Row lock `SELECT ... FOR UPDATE` on `supplier_settlement` serializes concurrent payment posts.
- `existingPaid + request.amountVnd > approved_amount_vnd` -> **HTTP `409 CONFLICT`** in Java AND blocked by V31 trigger `supplier_settlement_payment_bounds_guard` in PostgreSQL.
- When `existingPaid + request.amountVnd == approved_amount_vnd`, settlement transitions atomically to `PAID`.
