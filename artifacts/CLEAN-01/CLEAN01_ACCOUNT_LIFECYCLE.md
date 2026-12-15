# CLEAN-01 Account State Transition Matrix & Error Contract

## Canonical Statuses (`casms_core.app_user.status`)
- `PENDING` — Invited by ADMIN, `password_hash IS NULL`, awaiting single-use activation token.
- `ACTIVE` — Valid credential (`password_hash IS NOT NULL`), eligible to login (and for `SUPPLIER`, bound `supplier.status = 'ACTIVE'`).
- `DISABLED` — Locked by ADMIN; cannot login, cannot activate, cannot receive new assignments; historical records preserved.

## State Transition Matrix
| From | Action | Preconditions | To | HTTP | Notes |
|---|---|---|---|---|---|
| `PENDING` | `POST /api/auth/activate` | Valid unexpired token; if `SUPPLIER`, active supplier | `ACTIVE` | `204` | Sets `password_hash`, deletes token, V1 trigger bumps `auth_version` |
| `PENDING` | `POST /api/admin/users/{id}/disable` | ADMIN actor | `DISABLED` | `200` | Deletes pending invite tokens, bumps `auth_version` |
| `PENDING` | `POST /api/admin/users/{id}/enable` | — | *(rejected)* | `409` | `code = ACCOUNT_PENDING_ACTIVATION` |
| `ACTIVE` | `POST /api/admin/users/{id}/disable` | Not last active ADMIN; no active ship/non-terminal cruise blockers | `DISABLED` | `200` | Deletes pending reset tokens, revokes `offline_session`, bumps `auth_version` |
| `ACTIVE` | `POST /api/admin/users/{id}/enable` | ADMIN actor | `ACTIVE` | `200` | Idempotent no-op (does not disturb active sessions) |
| `DISABLED` | `POST /api/admin/users/{id}/disable` | ADMIN actor | `DISABLED` | `200` | Idempotent; ensures zero stray invite/reset tokens |
| `DISABLED` | `POST /api/admin/users/{id}/enable` | `password_hash IS NOT NULL`; if `SUPPLIER`, `supplier.status = 'ACTIVE'` | `ACTIVE` | `200` | V1 trigger bumps `auth_version` so pre-disable JWTs stay `401`; does NOT restore revoked assignments |
| `DISABLED` | `POST /api/admin/users/{id}/enable` | `password_hash IS NULL` | *(rejected)* | `409` | `code = CREDENTIAL_REQUIRED` |
| `DISABLED` | `POST /api/admin/users/{id}/enable` | `SUPPLIER` with inactive/missing supplier | *(rejected)* | `409` | `code = SUPPLIER_INACTIVE` |
| `DISABLED` | `PUT /api/admin/users/{id}/role` | — | *(rejected)* | `409` | `code = ACCOUNT_DISABLED` |
| `ANY` | `DELETE FROM app_user` | — | *(rejected)* | SQL `23514` | Hard-delete forbidden by V22 trigger |

## Structured Error Codes (HTTP 409)
- `LAST_ACTIVE_ADMIN` — Attempt to disable or demote the last `ACTIVE` `ADMIN`.
- `OPERATIONAL_BLOCKER` — Account holds active ship or non-terminal cruise assignment (`blockers[]` included).
- `ACCOUNT_PENDING_ACTIVATION` — Attempt to `enable` a `PENDING` account before invitation activation.
- `CREDENTIAL_REQUIRED` — Attempt to `enable` a `DISABLED` account that has no `password_hash`.
- `SUPPLIER_INACTIVE` — Attempt to `enable` a `SUPPLIER` account whose bound supplier is not `ACTIVE`.
- `ACCOUNT_DISABLED` — Attempt to `changeRole` on a `DISABLED` account.
