# Raw Verification Log Index (`HF03-PRE-00`)

Root `.gitignore` excludes `*.log` files, which prevented the original raw `.log` files in `be01a/artifacts/DATA-03-V47-HF03-FINAL-VERIFY/` from being committed to Git. All 7 sanitized logs have been archived below as tracked `.txt` files (with zero secrets or PII) so every claim is directly auditable in PR #143.

| Original Log File | Archived Tracked Copy | Lines | Bytes | Coverage |
|---|---|---:|---:|---|
| `01_IMPORT.log` | `raw_logs/01_IMPORT_RAW.txt` | 157 | 4,040 | Clean PG17 Flyway B40+V41..V47 + `IMPORT_DATA03_V47.psql` exit 0 |
| `04_RUNTIME.log` | `raw_logs/04_RUNTIME_RAW.txt` | 9 | 479 | Local Clean Core JAR boot & `verify_runtime.py` summary |
| `ACL.log` | `raw_logs/ACL_RAW.txt` | 37 | 2,620 | Official `verify-clean-core-db.sh` 197/197 ACL parity on fresh import |
| `PACKAGE_SHA256.log` | `raw_logs/PACKAGE_SHA256_RAW.txt` | 10 | 379 | HF03 ZIP & 103/103 internal SHA-256 verification |
| `RESTORE_ACL.log` | `raw_logs/RESTORE_ACL_RAW.txt` | 37 | 2,652 | Official `verify-clean-core-db.sh` 197/197 ACL parity after restore drill |
| `RESTORE_FINANCE_SIGNATURE_ASSETS.log` | `raw_logs/RESTORE_FINANCE_SIGNATURE_ASSETS_RAW.txt` | 4 | 586 | Post-restore finance totals, 9/9 Ed25519 signatures, 2/2 GLB SHA-256 |
| `SIGNATURE_ASSET.log` | `raw_logs/SIGNATURE_ASSET_RAW.txt` | 8 | 800 | Fresh import 9/9 Ed25519 signatures & 2/2 GLB SHA-256 verification |
