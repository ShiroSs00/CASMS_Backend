# CLEAN-02 Date-Aware Eligibility Contract

## Query Parameters (Existing Catalog GET Endpoints)
Supported on:
- `GET /api/suppliers/{id}/contracts` & `GET /api/supplier/me/contracts`
- `GET /api/suppliers/{id}/contracts/{contractId}/rates` & `GET /api/supplier/me/contracts/{contractId}/rates`
- `GET /api/suppliers/{id}/teams` & `GET /api/supplier/me/teams`

| Parameter | Type | Default | Rules |
|---|---|---|---|
| `useFrom` | ISO `YYYY-MM-DD` | *(optional)* | Start of planned usage window |
| `useTo` | ISO `YYYY-MM-DD` | `useFrom` | End of planned usage window (`useFrom <= useTo`, else `400`) |
| `planningEligibleOnly` | `true \| false` | `false` | Requires `useFrom` or `useTo` (else `400`); filters rows to `planning_eligible = true` |

## Current vs Planning Eligibility
- `eligible` (boolean): Always evaluated against current business date (`Asia/Ho_Chi_Minh`).
- `planning_eligible` (boolean, present when `useFrom`/`useTo` supplied): Evaluated across the full requested window `[useFrom, useTo]`, checking `supplier.status = 'ACTIVE'`, `contract.status = 'ACTIVE'`, `contract.valid_from <= useFrom AND contract.valid_to >= useTo`, plus resource-specific approval/effective-date bounds.
- `planning_blocker_reason` (nullable string): `SUPPLIER_NOT_ACTIVE`, `CONTRACT_NOT_ACTIVE`, `OFFERING_NOT_ACTIVE`, `RATE_NOT_APPROVED`, `TEAM_NOT_APPROVED`, `CONTRACT_DATE_OUT_OF_RANGE`, `RATE_DATE_OUT_OF_RANGE`, or `null`.
