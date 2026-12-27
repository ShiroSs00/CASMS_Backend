# DATA-04 — Private Account & Official Dump Handoff (Zero Passwords in Git)

> [!CAUTION]
> This file contains **ONLY** local file paths and SHA-256 checksums. **NO passwords, tokens, JDBC secrets, or private signing keys** are stored in Git.

## 1. Official Pristine Database Dump (DATA-03 V47 HF02)

- **Local Path:** `C:\Users\DELL\Downloads\CASMS_DATA03_V47_HF02_FINAL.dump`
- **Size:** `60,397,364` bytes
- **SHA-256:** `077450ac84b447bfc278fcb3fabe398b67c7c8507a27ba7e37bf594a03af070e`
- **Checksum Sidecar:** `C:\Users\DELL\Downloads\CASMS_DATA03_V47_HF02_FINAL.dump.sha256`
- **Target EC2 Staging Path:** `/var/lib/casms/baselines/CASMS_DATA03_V47_HF02_FINAL.dump` (directory `0750 root:ubuntu`, file `0440 root:ubuntu`)

## 2. Private Local Test Accounts (54 Accounts / 9 Roles)

- **Local Private TXT Path:** `C:\Users\DELL\Downloads\CASMS_DATA03_V47_HF02_PRIVATE_ACCOUNTS.txt`
- **Distribution Policy:** Deliver out-of-band exclusively to authorized QA / Product Owner reviewers; never commit to Git or paste into public issues/logs.
- **Account Scope:** `53` internal/partner accounts (`ADMIN`, `OPERATIONS_MANAGER`, `CRUISE_MANAGER`, `SHIP_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `STAFF_MANAGER`, `FINANCE_OFFICER`, `SUPPLIER`) + `1` test `PASSENGER` account. All other historical passenger accounts have inaccessible random bcrypt hashes.
