# V41 Baseline Evidence (Frozen Checkpoint Before SC01-F / V42)

## 1. Local Branches & Base SHAs
- **BE Repo**: `ShiroSs00/CASMS_Backend` (`be01a/`)
  - Local branch: `fix/pre-data-sc01-hardening`
  - Base `origin/main` SHA: `ddc5ab4c48897bd11316187ce0d2be8e0c894bb5` (PR #113 merged, V40/B40)
  - Frozen V41 migration: `be01a/src/main/resources/db/core-migration/V41__pre_data_sc01_hardening.sql` (bytes preserved verbatim when adding `V42`)
  - V41 OpenAPI / Runtime Parity: **306 HTTP operations** (`305 - 1 + 2 = 306`)
- **FE Repo**: `ShiroSs00/CASMS_Frontend` (`CASMS_WebAdmin`)
  - Local branch: `fix/pre-data-sc01-webadmin`
  - Base `origin/main` SHA: `7c0f82a779f17693d28d1747fefffa01cad0a750`

## 2. Executed V41 Verification Logs (Preserved)
| Verification Stage | Status | Result | Evidence Log |
|---|---|---|---|
| BE Fresh `B40 + V41` Full Regression (PG 17.12) | PASS | **117/117 PASS** (0 fail, 0 err, 0 skip) | `be01a/artifacts/PRE-DATA-SC01/BE_FRESH_B40_V41_TESTS.log` |
| BE Upgrade `V37 (a6f32909) -> V1..V41` (PG 17.12) | PASS | **15/15 PASS** (`PostgresFleetTest` + `PostgresSc01AndDbFinalTest`) | `be01a/artifacts/PRE-DATA-SC01/BE_UPGRADE_V37_TO_V41_TESTS.log` |
| BE Upgrade `V40 (ddc5ab4c) -> B40 + V41` (PG 17.12) | PASS | **15/15 PASS** (`PostgresFleetTest` + `PostgresSc01AndDbFinalTest`) | `be01a/artifacts/PRE-DATA-SC01/BE_UPGRADE_V40_TO_V41_TESTS.log` |
| WebAdmin `fix/pre-data-sc01-webadmin` Static + Unit + Build | PASS | **34/34 unit PASS**, `tsc -b` PASS, `eslint src --max-warnings 0` PASS, `vite build` PASS | Captured pre-SC01-F; superseded by final V42 `FE_CHECKS.log` |

## 3. Pending Items Carried Forward Into V42 Final Verification
- Schema parity SHA-256 (`V1..V42` vs `B40 + V41 + V42`)
- Populated `pg_dump`/`pg_restore` drill on both supported lineages
- Full Flow Replay `F01–F09` + `F08.1–F08.4` against real PG17 + BE + WebAdmin
- Separate BE & FE PRs, CI green verification, and GO/NO-GO before `DATA-01`
