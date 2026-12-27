# DATA-04C — Database Restore & Candidate Verification Report

- **Official Pristine Dump:** `CASMS_DATA03_V47_HF02_FINAL.dump` (`60,397,364` bytes)
- **Official SHA-256:** `077450ac84b447bfc278fcb3fabe398b67c7c8507a27ba7e37bf594a03af070e`

## 1. Isolated PG17 Candidate Restore & Verification (Verified Local)

- **PostgreSQL:** `17.12` (`casms_be01a_data03_restore_drill`)
- **Flyway History:** `B40 + V41..V47` (`8/8` exact checksums matching `FLYWAY_CONTRACT.csv`)
- **Tables & Rows:** `107` base tables (`95` populated, `12` empty), **`196,107` pristine rows**
- **ACL & Security:** **`197/197`** exact object-by-object ACL/ownership parity, **`0`** superuser `SECURITY DEFINER`, `0` legacy `public.*` objects
- **Ed25519 Signatures:** **`9/9`** historical review signatures verified
- **3D GLB Binary Assets:** `BHAYA_SOUL` (`45,200,260` B, `aa2c006b...`) & `CAPELLA_CRUISE` (`8,359,532` B, `6a042ceb...`) byte-identical in DB and HTTP `200`
- **Financial Parity (204 Completed Voyages):** Gross `39,822,357,000 VND`, Room `33,700,432,000 VND`, Package `6,121,925,000 VND`, `913` settlements (`844` PAID + `69` FINALIZED, `9,772,904,500 VND`)
- **Isolated BE V47 Runtime Gate:** `54/54` logins (9 roles), `234/234` readiness (`READINESS_234_BLOCKERS={}`), **`16` public / `8` sellable** at anchor, `0` `transactionReady`, `409 PASSENGER_ROLE_IMMUTABLE`, Supplier tenant isolation (`overlap=0`).

## 2. EC2 Candidate Database Staging Status

- **Status:** **`PENDING_AWS_OWNER_STAGE_AND_PRE_BACKUP`**
- **Reason:** Staging `CASMS_DATA03_V47_HF02_FINAL.dump` to `/var/lib/casms/baselines/` (`0750/0440 root:ubuntu`) and executing the live pre-cutover backup on EC2 require AWS Owner transfer/SSM registration. Zero online DB mutations or JDBC switches have been performed.
