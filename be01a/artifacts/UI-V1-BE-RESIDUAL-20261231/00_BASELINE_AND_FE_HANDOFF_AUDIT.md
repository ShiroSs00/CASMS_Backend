# 00 — Baseline & FE Handoff Audit (`UI-V1-BE-RESIDUAL-20261231`)

## 1. Verified Baseline
- **Repository:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Base `origin/main` SHA:** `a49845eb4e5be466fa8f44e28c183195bfb000c5` (PR #160 MERGED, CI Run `52771186268` SUCCESS; includes PR #161 `cruise_regulation` fix, V50 checksum `477277486`, R01–R05).
- **Working Branch:** `fix/ui-v1-be-residual-20261231` (isolated worktree created directly from `origin/main` — local legacy `77950733` NOT used).
- **New Migrations Added:**
  - `V51__atomic_rate_supersession_and_history_guards.sql` (CRC32 `-266935726`)
  - `V52__supplier_settlement_due_date.sql` (CRC32 `501282928`)
  - Zero edits to `B40..V50` checksums; 107 base tables; 198 ACL objects (`scripts/CLEAN_CORE_V52_ACL_BASELINE.tsv`).

## 2. Independent Audit of FE Handoff vs Actual BE Source (`a49845eb`)
| Area | FE Handoff Assumption / Report | Verified Actual BE Contract | Severity | Action Taken |
|---|---|---|---|---|
| Rate Supersession | Full-span `LEGACY_APPROVAL` rates (41/41 on HF03) returned `409` on `PATCH` | `CommercialCatalog.editRate()` checked overlap including predecessor itself | **P0** | Implemented **R1 (V51)**: atomic tail supersession + deferred commit guard + metadata (`is_referenced`, `can_edit_in_place`, `can_supersede`) |
| Shore Revoke | Only cruise-level `CAN_REVOKE` existed; UI could not disable individual blocked rows | `ShoreTripConfirmationView` lacked per-row `canRevoke`/`revokeBlocker`; discovery field is `existingConfirmations[]` (not `confirmations[]`) | **P1/P2** | Implemented **R2**: shared `evaluateShoreConfirmationRevoke()` + `canRevoke`/`revokeBlocker` on every row |
| Auth Metadata | Assumed `SUPPLIER_ADMIN` or `GET /api/supplier/me` | Role is `SUPPLIER`; profile route is `GET /api/suppliers/{id}`; `/api/auth/me` returned only `id/username/role/supplierId/fleetCapabilities` | **P2** | Implemented **R3**: additive server-derived `supplierKind`, `supplierStatus`, `supplierCapabilities`, `allowedTeamTypes`, `canCreateTeam` on `GET /api/auth/me` (no fake `/api/supplier/me` alias) |
| Settlement Due Date | Needed overdue display without fake NET15/NET30 | `supplier_settlement` had no `due_date`; 913 HF03 legacy settlements have no deadline | **P1 (PO Approved)** | Implemented **R5 (V52)**: mandatory Finance-selected `dueDate` on new positive finalizations; 913 legacy rows remain `NULL` (`dueDateStatus=UNKNOWN`, `isOverdue=null`, `overdueDays=null`) |
| Auto-Code Scope | Questioned expanding beyond 4 groups | PO approved retaining exact 4 V50 groups (`PRD-`, `OFF-`, `ACT-`, `TEAM-`) | **P2 (PO Approved)** | Verified & hardened all 4 groups in **R6** without expansion |
| Route Naming | Some handoff notes dropped `/internal` or used `SERVICE_COMMISSION` | Canonical routes: `/api/supplier/me/analytics`, `/api/internal/suppliers/{id}/dashboard`, `/api/internal/finance/suppliers/{id}/statement`, `/api/internal/finance/supplier-payables`, `/api/internal/finance/settlements`; types: `COMMERCIAL`, `CREW_RENTAL` | Info | Documented exact canonical routes & wire casing in `05_BE_FE_HANDOFF_API.md` |
