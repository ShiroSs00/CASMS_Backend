# Real PostgreSQL 17 Reset-Twice Drill (`HF03-PRE-02`)

Executed directly against a disposable PostgreSQL 17.12 container (`casms-hf03-pre-pg17`) using the official 60,486,333-byte `CASMS_DATA03_V47_HF03_FINAL.dump` (SHA-256 `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`) and the compiled Clean Core `be01a` JAR (`main` `a0853a2f`).

## Sequential Cycle Summary

| Cycle | Source DB -> Candidate DB | Quiesce Remaining Sessions | Pre-Reset Backup (`pg_dump -Fc`) | Disposable Restore Verify of Exact Saved Backup | Candidate Restore & Official `verify-clean-core-db.sh --mode=initial` |
|---:|---|---:|---|---|---|
| **Cycle 1** | `casms_be01a_demo` -> `casms_be01a_data03_cand_1` | `0` | `60,486,619` B, SHA-256 `af06a516ced5a484...`, `1,278` TOC lines | **PASS** (`107` tables, `196,107` post-boot rows) | **PASS** (`107` tables, `196,105` exact pristine rows, `197/197` ACL, Flyway V47) |
| **Cycle 2** | `casms_be01a_data03_cand_1` -> `casms_be01a_data03_cand_2` | `0` | `60,486,583` B, SHA-256 `c2d226a516dd2f39...`, `1,278` TOC lines | **PASS** (`107` tables, `196,105` pristine rows) | **PASS** (`107` tables, `196,105` exact pristine rows, `197/197` ACL, Flyway V47) |

## Live Clean Core JAR Verification on Cycle 2 Candidate (`casms_be01a_data03_cand_2`)
- `GET /api/public/cruises`: **HTTP 200** (`16` visible cruises, `transactionReady=true` count = `0`)
- `GET /api/auth/me` (unauthenticated): **HTTP 401**
- Live `pg_stat_activity` active `casms_be01a_runtime` pool connections on `casms_be01a_data03_cand_2`: **`10`**

## Script-Level Sequential Reset-Twice (`scripts/test-reset-hardening.sh` T18)
- Executed `scripts/reset-demo-data.sh` twice in sequence (`casms_be01a_demo -> casms_be01a_data03_demo_<ts1> -> casms_be01a_data03_demo_<ts2>`):
  - Atomic Python `.env` switch verified on both cycles.
  - All 6 runtime negative DB/ACL guards verified on both cycles.
  - `maintenance.active` created at Step 4 and cleanly removed at Step 15.
  - `last-demo-reset.env` ledger written with `PREVIOUS_DB`, `ACTIVE_DB`, `PINNED_IMAGE_ID`, `BACKUP_SHA256`, `PRISTINE_PRE_BOOT_ROWS=196105`.
