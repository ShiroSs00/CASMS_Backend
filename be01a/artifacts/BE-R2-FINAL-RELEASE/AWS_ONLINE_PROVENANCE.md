# AWS Online Provenance (`BE-R2-FINAL-RELEASE`)

## Pre-Release Read-Only Verification Evidence (2026-12-23 ICT)
- **`Verify Clean Core Online` (`include_ssm_check=true`):** Run `51153901740` — **PASS**
- **`Diagnose AWS Deployment` (Read-Only):** Run `51155044001` — **PASS**
- **EC2 Instance:** `i-06e21e7a9772eabe5` (`ap-southeast-1`)
- **Host Resources:** `disk 6591MB free`, `memory 908MB total / 296-316MB avail`
- **Running Backend Container:** `1e37ae751988` (`casms-backend:latest`, Up 2 days, healthy)
  - `module=be01a`
  - `source_digest=4088909066e440b9c2c18e073def5934e8ddba90d353df8157659699f30cffdd`
  - `build_timestamp=2026-12-20T13:35:51Z` (confirms pre-P02 / pre-C01 / pre-V44 / pre-R2)
- **Running Database (`casms-db`):** `48b89e25b5e4` (`postgres:17-alpine`, Up 3 days, healthy)
  - Database: `casms_be01a_demo` (owner `casms_be01a_ddl`), PostgreSQL `17.12` (`170012`)
  - Base tables: `102`, Flyway: `B40 + V41..V43` (4/4), ACL parity: `186/186`
  - Operational data counts: `users=4904, cruises=241, bookings=3029, inspections=241`
- **Loopback API:** `LOCAL_PUBLIC_CRUISES=200`, `LOCAL_AUTH_ME=401`

## Release Execution Status: `PENDING` (Blocked at Gate 2 / Gate 4)
- **CodeCommit Sync Triggered:** **NO** (strictly withheld until AWS Owner executes live `pg_dump -Fc` pre-V44 backup per `V44_BACKUP_ROLLBACK_GATE.md` and authorizes release).
- **`BE_ONLINE_GO`:** `PENDING`
