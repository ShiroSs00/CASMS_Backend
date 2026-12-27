# CASMS — DATA-04 HF03 Pre-Cutover Hardening Baseline (`HF03-PRE-00`)

- **Repository:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Base `main` SHA:** `a0853a2f11a6b82d37d25e0d972638b83435e05a`
- **Active PR / Branch:** PR #143 (`feat/data04-v47-cutover-and-reset-baseline`)
- **Database Engine & Schema:** PostgreSQL 17.12, Flyway `B40 + V41..V47` (8/8), `107` base tables (`1,346` columns), `197/197` ACL & ownership parity, `0` superuser `SECURITY DEFINER` functions, `321` Spring MVC HTTP operations (`9` HumanRoles).
- **Official Pristine Dump (stored outside Git):**
  - File: `CASMS_DATA03_V47_HF03_FINAL.dump` (`60,486,333` bytes)
  - SHA-256: `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`
  - Manifest: `scripts/DATA03_V47_HF03_RELEASE_MANIFEST.sha256`
  - Pristine rows pre-boot: `196,105` (post-boot after hold-expiry scheduler: `196,107`, +2 expired holds)
  - Voyages: `234` (`204` completed, `16` publicly visible at anchor, `8` `OPEN_FOR_BOOKING` with `transactionReady=false`)
  - Offline snapshots: `9/9` Ed25519 verified (`DATA03-HISTORICAL-ED25519`, revoked for new signing)
  - 3D GLB assets: `2/2` (`BHAYA_SOUL` `45,200,260` B, `CAPELLA_CRUISE` `8,359,532` B)
- **Scope & Guardrails:**
  - Zero business logic changes in `be01a/src/`, zero Flyway changes, zero FE/Mobile/POS changes, zero data regeneration, zero secrets/dumps committed to Git.
  - Zero online DB mutation, zero `sync-codecommit.yml` trigger, zero auto-merge of PR #143.
  - Provider payment E2E (`SePay` live/sandbox) and full FE/Mobile/POS UI E2E: **`NOT_RUN`** (out of scope for pre-cutover backend hardening).
