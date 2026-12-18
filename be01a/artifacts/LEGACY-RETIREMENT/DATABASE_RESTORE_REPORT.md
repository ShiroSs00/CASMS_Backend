# CASMS — Database Restore Report (LEG-05)

- **Official Pristine Dump (external to Git):** `CASMS_DATA02_V43_2_1_FINAL.dump`
- **SHA-256:** `73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d`
- **Size:** `15,294,022` bytes
- **Rehearsal Target:** Private `casms-db` (`postgres:17-alpine`, dedicated volume `casms_pg17_data`, initialized by `scripts/init-clean-core-db.sh` with non-superuser roles `casms_be01a_ddl` & `casms_be01a_runtime` + `pgcrypto`).
- **Restore Result:** `pg_restore --exit-on-error` exited `0`.
- **Pre-Boot Static Parity:** `102/102` tables in `casms_core`, exact **`170,571`** pristine rows (`240` inspections: `220 READY`, `20 PENDING`; `1,920` items).
- **Flyway & Hibernate Validation:** `B40 (-79344254)`, `V41 (220170717)`, `V42 (1569692058)`, `V43 (1025518274)` validated; Hibernate `ddl-auto: validate` PASS on containerized `casms-backend`.
- **Online Safety:** Zero online database touched or reset; legacy database untouched until explicit owner backup + cutover approval.
