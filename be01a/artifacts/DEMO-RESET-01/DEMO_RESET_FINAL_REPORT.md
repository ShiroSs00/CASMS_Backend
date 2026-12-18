# CASMS — DEMO-RESET-01 Final Report

## 1. Executive Summary
- **Repository:** `ShiroSs00/CASMS_Backend`
- **Base `origin/main` SHA:** `546ff776e42423efa2d3b1a040f5a945c9323f27` (`BACKEND_FINAL_BASELINE_GO`)
- **Feature Branch:** `feat/manual-demo-data-reset`
- **Deliverables Added:**
  - `.github/workflows/reset-demo-data.yml` (`Reset Demo Data`, manual `workflow_dispatch` on `main` only)
  - `scripts/reset-demo-data.sh` (15-step safe blue-green demo database reset lifecycle)
  - Shared atomic concurrency lock (`casms-ops.lock`) integrated into `scripts/deploy.sh` and `scripts/reset-demo-data.sh`
- **Scope & Security Lock Verified:**
  - Zero changes to `be01a/src/` business logic, zero changes to `B40`–`V43` migrations, zero `V44` added.
  - Zero changes to `.github/workflows/be01a-clean-core-ci.yml` or `.github/workflows/sync-codecommit.yml`.
  - Zero changes to FE/WebAdmin/WebBooking/Mobile/POS.
  - Zero secrets, passwords, or `.dump` files committed to Git (`CREDENTIAL_LEAKS=0`).
  - Zero online database or AWS mutations performed during development.

## 2. RESET-01 Audit Finding (`ACCESS_REQUIRED`)
- Current `sync-codecommit.yml` only holds HTTPS Git credentials (`CODECOMMIT_USERNAME`, `CODECOMMIT_PASSWORD`) to push `main` to AWS CodeCommit; it has **no** EC2, SSM, or database access.
- GitHub Environments currently contains only `copilot`; the `demo` GitHub Environment does **not** exist yet.
- Therefore, live execution from GitHub Actions is **fail-closed (`ACCESS_REQUIRED`)** until the project owner completes the one-time least-privilege setup documented in [RESET_WORKFLOW_CONFIGURATION.md](RESET_WORKFLOW_CONFIGURATION.md) (GitHub Environment `demo`, OIDC IAM role scoped solely to `ssm:SendCommand` + `ssm:GetCommandInvocation` on the demo EC2 instance, and staging `CASMS_DATA02_V43_2_1_FINAL.dump` on the EC2 host).

## 3. RESET-05 Rehearsal Summary (`14/14 PASS`)
Executed end-to-end on disposable Docker + PostgreSQL 17 using the actual repository scripts:
- **Reset #1:** Mutated live demo DB with `FE_TEST_CYCLE_MARKER_DEMO_RESET_01` → ran `scripts/reset-demo-data.sh` → created backup with verified SHA-256 → provisioned fresh DB → restored `CASMS_DATA02_V43_2_1_FINAL.dump` (`102/102` tables, **`170,571` pristine rows pre-boot**, **`186/186` exact ACL/ownership/`SECURITY DEFINER` parity**, `0` superuser `SECURITY DEFINER`) → passed all 5 runtime negative DB/ACL guards → switched `.env` preserving JWT secret, Ed25519 keys, `SEPAY=false`, `FAIL_CLOSED` → verified real Finance Officer login + `GET /api/internal/finance/dashboard` (`HTTP 200`).
- **Reset #2:** Consecutive reset succeeded cleanly (`casms_be01a_demo_20261218_145936` → `casms_be01a_demo_20261218_150101`), catching and fixing a real GNU `awk sub()` backreference bug on `COREIAM_JDBC_URL` during rehearsal.
- **Negative & Failure-Injection Gates:** Wrong SHA-256 blocked, non-demo target (`casms_be01a_prod`) blocked, wrong confirmation blocked, concurrent reset/deploy blocked via `casms-ops.lock`, mid-restore failure rolled back automatically to pre-reset DB with Backend healthy (`HTTP 200`), and pre-reset backup restored cleanly with `FE_TEST_CYCLE_MARKER_DEMO_RESET_01` intact (`count=1`).
