# Restore & V44 Migration Rehearsal (`RELEASE-02C`)

## Status
- **`DB_V44_RESTORE_PASS`:** `BLOCKED_PENDING_LIVE_BACKUP` (live EC2 `pg_dump -Fc` backup has not yet been taken by AWS Owner; local Docker daemon unavailable on Windows workstation during this run).
- **`V44_MIGRATION_CLONE_PASS`:** `BLOCKED_PENDING_LIVE_BACKUP` (note: GitHub Actions PG17 CI Run `51161938261` already proved Fresh `B40+V41..V44`, Upgrade `V40 -> V44`, and Full Lineage `V37 -> V44` with `142/142 PASS`, V44 checksum `1129286435`, 102 tables, and 187/187 ACL, but CI does NOT substitute for restoring and migrating the actual live `casms_be01a_demo` backup clone).
- **Local Pristine DATA-02 Dump Check:** Verified `C:\Users\DELL\Downloads\CASMS_DATA02_V43_2_1_FINAL.dump` (15,294,022 bytes) matches canonical SHA-256 `73f78cd1f34ce3d1f899f0f5ec9270a9afaad249c316ce090ec1bdbccbeb7a6d`. Not used as a substitute for live backup.

## Required Rehearsal Steps Once Live Backup Is Available on Disposable PG17 Host
1. Restore live backup into disposable PG17 DB (`casms_be01a_rehearsal_*`, non-superuser `casms_be01a_ddl` / `casms_be01a_runtime`); verify exit 0, 102 tables, Flyway `B40+V41..V43` (4/4), ACL `186/186`.
2. Boot `65bb09ac` artifact against the clone; verify V44 (`1129286435`) applies cleanly, Hibernate validate PASS, 102 tables, ACL `187/187`, 315 HTTP operations, and business row parity (logging any natural scheduler transitions separately).
