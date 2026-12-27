# CASMS — DATA-04 RELEASE FINAL Baseline

- **Repository:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **PR #143 Branch:** `feat/data04-v47-cutover-and-reset-baseline` (`OPEN`, NOT auto-merged)
- **Synced `origin/main` SHA:** `6f0f51997116671e587c7aac09c7031b62362c8f` (PR #144 & #145 `feat/be-dashboard-p0-operations-finance` merged cleanly into PR #143 via `e49099c8` with **zero conflicts** and **zero overwrites** of dashboard/finance code).
- **Official V47 HF03 Database Dump (unchanged, stored outside Git):**
  - File: `CASMS_DATA03_V47_HF03_FINAL.dump` (`60,486,333` bytes)
  - Verified SHA-256: `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`
  - Manifest: `scripts/DATA03_V47_HF03_RELEASE_MANIFEST.sha256`
  - Static baseline: `107` tables, `1,346` columns, `196,105` exact static rows (`+2` post-boot hold-expiry rows tracked separately as runtime delta), `197/197` ACL, Flyway `B40 + V41..V47` (8/8).
- **Synced Backend JAR Build & Live Verification:**
  - `mvn -B -f be01a/pom.xml -DskipTests package` -> **BUILD SUCCESS** on synced `main` commit (`84` main source files, `46` test files).
  - Verified on disposable PG 17.12 + restored HF03 (`02_SYNCED_DASHBOARD_FINANCE_VERIFY.csv`): **6/6 PASS** including new PR #144/#145 endpoints (`GET /api/dashboards/operations?windowFrom=...&windowToExclusive=...` 200, `GET /api/internal/finance/reconciliations` 200 for `FINANCE_OFFICER` / 403 for `PASSENGER`, `GET /api/internal/finance/dashboard` 200 `confirmedBookings=3571` / `verifiedReceiptsVnd=41384206000`, `GET /api/public/cruises` exact UUID set match `16/16` public & `8/8` sellable at UTC `2026-12-27T12:26:18Z`, `GET /api/internal/finance/settlements` `913`).
- **Online Read-Only Check (`https://fcraft.io.vn`):**
  - `GET https://fcraft.io.vn/api/public/cruises`: **HTTP 200** (`2,177` bytes).
  - `GET https://fcraft.io.vn/api/auth/me` (unauthenticated): **HTTP 401**.
  - Prior SSM read-only proof: `Verify Clean Core Online` Run `52059351838` (PASS), `Diagnose AWS Deployment` Run `52059361679` (`DENIED: []`, PASS).
