# CASMS — BE OPS/Supplier Residual Hardening (R2) Final Report

## Executive Summary
- **BE-S00 (PR #130 Reconcile):** Merged `origin/main` (`6363b79fb4755acdeb9fc0339f3b6e8b79cec8a7`) into `fix/iam-r01-passenger-role-immutability` (`978dfb62781a4011dbff6af9838bc26135821ebc`) with zero conflicts. Official PG17 CI Run `51119043546` **PASSED** (136/136 tests, V44 checksum `1129286435`, 187 ACL objects). PR #130 remains OPEN awaiting owner merge.
- **BE-S04 (Smoking Gun Defect Fixed):** Fixed `ReportingSettlementService.java` `activeMenus` bug (`status = 'PUBLISHED'` -> `status = 'ACTIVE' AND effective_from <= today(ICT) AND effective_to >= today(ICT)`).
- **BE-S01 (Search Hardening):** Added pure-SQL Vietnamese accent & `Đ`/`đ` folding (`CatalogStore.pageOrdered()`) and expanded `code` + `name` search on `/api/ships`, `/api/supplier/me/offerings`, `/api/supplier/me/products`, `/api/suppliers/{id}/offerings`, `/api/suppliers/{id}/products`, while preserving P02 T10 destination `name`-only search.
- **BE-O01 (Cruise List N+1 Remediation):** Added additive constant 2-query `GET /api/cruises/summary` with exact role-scope parity, accent-insensitive search, strict validation, and OpenAPI/sequence parity (315 runtime HTTP operations). Legacy `GET /api/cruises` remains untouched.
- **BE-S02 / BE-S03 / BE-O02 (Audited & Verified):** Confirmed zero BE defects; documented FE handoff contracts and added negative/boundary PG17 regression tests (`PostgresOpsSupplierR2HardeningTest`, 5 test methods).

## Release Gates
| Gate | Status | Evidence |
|---|---|---|
| `BE_CODE_GO` | `PASS` | PR #130 CI `51119043546` (136/136 PASS) + PR #133 CI `51136695833` (141/141 PASS, updated in BE-R2-FINAL-RELEASE) |
| `BE_ONLINE_GO` | `PENDING` | Live `https://fcraft.io.vn` verified via run `51153901740` (pre-V44/R2); awaits authorized release |
| `FE_INTEGRATION` | `PENDING` | Zero FE modifications per strict guardrail; see `FE_CONTRACT_HANDOFF.md` |
| `PROVIDER_E2E` | `PENDING` | SePay/SMTP/OTP untouched per strict guardrail |
