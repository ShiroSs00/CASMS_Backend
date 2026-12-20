# P04 Release Baseline

- **Repository:** `ShiroSs00/CASMS_Backend`
- **Canonical Backend Module:** `be01a/`
- **Pre-Release Main SHA:** `32eaa1f5f93b6f98ad351d28d5c5e26c29150d29`
- **PR #123 Branch:** `fix/p04-be-webbooking-hardening`
- **PR #123 Handed-Off SHA:** `757ff6fe872e5f31d7417edb6a115f78d485d12a` (CI run `50603993494`, PASS)
- **PR #123 Final Merged Head SHA (after R01.2 deterministic lock test hardening):** `1d8748f8d175dbab1de3b65663ff0c8bb602100c` (CI run `50610121635`, PASS, 11m53s)
- **New Official Main SHA:** `cfc19c40838368605ee4794d008feb4078ab9638`
- **Post-Merge Main CI Run:** `50611354319` (`BE01A Clean Core CI`, SUCCESS, 12m26s)
- **Expected `be01a/` `SOURCE_DIGEST` for `cfc19c40`:** `8ad567388f4019274bc2e72995d32bda2ac6a466c98720ef68cc38d3a4714497`
- **Database Engine:** PostgreSQL 17.12 (`170012`)
- **Flyway Lineage:** `B40 + V41 + V42 + V43` (zero new migrations; no V44)
- **Schema & API Contract:** 102 base tables in `casms_core`, 313 HTTP operations, 9 HumanRoles
- **Data Baseline:** `DATA-02 V43.2.1` preserved (`casms_be01a_demo`, 186/186 ACL/ownership parity)
- **Regression Suite:** 129/129 Fresh Baseline PASS + Upgrade `V40 / V37 / V36 / V35 / V34 -> V43` PASS
- **Scope Guardrails Preserved:** Zero FE/Mobile/POS edits, zero Legacy restoration, zero shared DB resets, zero mock payments, zero secrets committed.
