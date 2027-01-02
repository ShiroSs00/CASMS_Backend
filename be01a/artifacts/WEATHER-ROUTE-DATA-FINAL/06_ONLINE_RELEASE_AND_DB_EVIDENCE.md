# 06 — Online Release & Database Evidence

- **Online Deployment Status:** **`WAITING_FOR_APPROVAL`**
- Neither PR #167 (`WEATHER-BE-FINAL-01.1`) nor the new `ROUTE-DATA-02` PR has been merged or deployed to AWS, because explicit PO approval for merge and online cutover has not yet been issued.
- **No online mutations performed:** zero CodeCommit sync, zero DB reset, zero `route_leg_version` modification, zero Weather flag/secret modification.
- **Recommended Safe Rollout Order (once PO approves):**
  1. Approve & merge PR #167 (`WEATHER-BE-FINAL-01.1`) → post-merge CI GREEN.
  2. Approve & merge `ROUTE-DATA-02` PR (after rebasing/verifying against updated `main` if needed) → post-merge CI GREEN.
  3. Run `Fleet Demo Audit & Backup Only` (`mode=audit` → `mode=backup-only` with restore proof).
  4. Single unified `Sync main to AWS CodeCommit` deploy (still Flyway V52, 107 tables, 198 ACL, `NO_SCHEMA_CHANGE`).
  5. Run `Verify Clean Core Online` + Weather runtime acceptance (`07_WEATHER_RUNTIME_ACCEPTANCE.md`).
