# FINAL-03 — Pristine Dump & Restore Drill Report (HF03)

- **Pristine Dump File (Outside Git):** `C:\Users\DELL\Downloads\CASMS_DATA03_V47_HF03_FINAL.dump`
- **Size:** `60,486,333` bytes (`pg_restore --list`: `1,278` entries)
- **SHA-256:** `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`
- **Private Accounts TXT (Outside Git, 54 accounts / 9 roles):** `C:\Users\DELL\Downloads\CASMS_DATA03_V47_HF03_PRIVATE_ACCOUNTS.txt`
- **Restore Drill Target:** `casms_be01a_data03_hf03_restore` (PostgreSQL `17.12`, full `pg_restore` preserving ownership/ACL)
- **Verified Parity:** `107/107` tables (`95` populated, `12` empty), `196,105` rows (`0` delta), `197/197` ACL (`0` superuser `SECURITY DEFINER`), `8/8` Flyway checksums, `9/9` Ed25519 rows, `2/2` GLB SHA match, Gross `39,822,357,000 VND`, Settlements `913` (`9,772,904,500 VND`).
