# FINAL-00 — Baseline, Environment & Verification Scope

- **Generated (UTC):** `2026-12-27T09:13:00Z`
- **Generated (ICT):** `2026-12-27T16:13:00+07:00`
- **Repository / Module:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Official `origin/main` SHA:** `a0853a2f11a6b82d37d25e0d972638b83435e05a`
- **PR #143 State:** `OPEN` (not merged), base `a0853a2f11a6b82d37d25e0d972638b83435e05a`, head `ff4f4703761169e97def29cda6243af32616e9a7`, CI Run `52078822865` (`SUCCESS`, currently pinning HF02 — will be updated to HF03 in FINAL-05 only after FINAL-01..04 PASS).
- **Input Package:** `CASMS_DATA03_V47_NATIVE_SQL_HF03.zip` (`57,247,633` bytes)
- **Input Package SHA-256:** `c03f6edc6fee5c8e893d7d12ab236298b8928e96663923b506dc924b5456ec0c`
- **ZIP CRC Integrity:** `PASS` (`testzip() == None`)
- **Manifest Verification (`prepare_import.py --verify-only`):** `126/126 PASS`
- **Source Verifier (`source/verify_source.py`):** `167,500` checks, `0` errors
- **Native Field Verifier (`review/verify_native_fields.py`):** `5,098,155` checks (`8` migration SHAs, `107` tables, `1,346` columns), `0` errors
- **Disposable PG17 Target:** Local isolated Docker container `casms-data03-hf03-pg17` (`127.0.0.1:55433`, PostgreSQL `17.12`), DB `casms_be01a_data03_hf03`, owner `casms_be01a_ddl` (NOSUPERUSER), runtime role `casms_be01a_runtime` (NOSUPERUSER). Completely isolated from online AWS DB `casms_be01a_demo`.
