# CASMS DATA-03 V47 HF02 — Final Import, Restore & Runtime Verification Report

- **Date (ICT):** 2026-12-27
- **Repository / Module:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Verified `main` SHA:** `a0853a2f11a6b82d37d25e0d972638b83435e05a`
- **Input Bundle:** `CASMS_DATA03_V47_NATIVE_SQL_HF02.zip` (`54,582,914` bytes)
- **Input Bundle SHA-256:** `7fb732f19a64ae24493fc8eea1c7b2928496ad836f3acc1f930d1287968db216`
- **Overall Release Gate:** **`DATA03_V47_HF02_FINAL_GO`**
  - `DATA03_PG17_IMPORT_PASS = PASS`
  - `DATA03_RESTORE_PASS = PASS`
  - `DATA03_RUNTIME_PASS = PASS`

---

## 1. Master Gate Summary

| Gate | Status | Verified Evidence |
| --- | --- | --- |
| Package Manifest (`SHA256SUMS.txt`) | **PASS** | `106/106` files verified; `BHAYA_SOUL` & `CAPELLA_CRUISE` GLB SHA-256 PASS |
| Real Flyway `B40 + V41..V47` + Hibernate `validate` | **PASS** | PostgreSQL `17.12`, `8/8` exact checksums matching `FLYWAY_CONTRACT.csv`, `107` base tables, `FLYWAY_HIBERNATE_BOOT_OK=True` |
| Verbatim `IMPORT_DATA03_V47.psql` | **PASS** | Exit code `0` (single transaction, 3m21s), `HF02_BOUNDARY_AND_SNAPSHOT_PASS`, `107` tables (`95` populated, `12` empty), `196,107` pristine rows, `234` voyages |
| Official DB & ACL Gate (`verify-clean-core-db.sh --require-version=47`) | **PASS** | `197/197` exact ACL/ownership parity, `0` superuser `SECURITY DEFINER`, `0` legacy `public.*` objects |
| Ed25519 Historical Review Signatures | **PASS** | `ED25519_HISTORICAL_REVIEW_SNAPSHOT_VERIFY=9/9` |
| 3D Model GLB Assets (DB & HTTP) | **PASS** | `BHAYA_SOUL` (`45,200,260` B, `aa2c006b...`) & `CAPELLA_CRUISE` (`8,359,532` B, `6a042ceb...`) byte-identical (`sha_match=True`) |
| UI Display-Name Audit | **PASS** | `0` forbidden `demo/mock/fake/synthetic/test` markers across all UI-facing entities & non-passenger accounts |
| Pristine Dump & Restore Drill (`DATA03_RESTORE_PASS`) | **PASS** | `CASMS_DATA03_V47_HF02_FINAL.dump` (`60,397,364` B, SHA-256 `077450ac84b447bfc278fcb3fabe398b67c7c8507a27ba7e37bf594a03af070e`) restored to `casms_be01a_data03_restore_drill`: `107` tables, `196,107` rows, `197/197` ACL, exact financial parity |
| Verbatim `verify_runtime.py` (`DATA03_RUNTIME_PASS`) | **PASS** | Exit code `0`: `54/54` logins across `9` roles, `234/234` readiness (`0` failures, `READINESS_234_BLOCKERS={}`), **`16` public cruises / `8` sellable** at anchor, `0` `transactionReady` |
| Extended Runtime Security & API Smoke | **PASS** | Finance Dashboard HTTP `200`, `PUT /api/admin/users/{id}/role` -> `409 PASSENGER_ROLE_IMMUTABLE`, `OPERATIONS_MANAGER`=`8` ships, `SHIP_MANAGER` (`sm-01`)=`1` ship, Supplier isolation (`sup-s01` vs `sup-s02` overlap=`0`), `ASM`/`STAFF`/`PASSENGER` dashboards HTTP `200` |

---

## 2. Financial & Operational Parity (Pristine & Restored DB)

- **Completed Voyages (`204`):** `3,459` confirmed bookings
  - Gross revenue: **`39,822,357,000 VND`**
  - Room revenue: **`33,700,432,000 VND`**
  - Package revenue: **`6,121,925,000 VND`**
- **All Confirmed Bookings (`3,571` via Finance Dashboard HTTP 200):**
  - `verifiedReceiptsVnd`: **`41,384,206,000 VND`**
  - `roomRevenueVnd`: **`35,058,791,000 VND`**
  - `companyCommissionVnd`: **`1,235,598,500 VND`**
- **Supplier Settlements:** **`913`** (`844` `PAID` + `69` `FINALIZED`, total `payable_amount_vnd = 9,772,904,500`).
- **Public Catalogue at Anchor (`2026-12-27T04:41Z`):** **`16` public cruises**, **`8` open/sellable**, **`0` `transactionReady`** (payment provider remains disabled).

---

## 3. Official Deliverables (Outside Git — Never Committed)

- **Official Pristine Dump:** `C:\Users\DELL\Downloads\CASMS_DATA03_V47_HF02_FINAL.dump`
  - Size: `60,397,364` bytes
  - SHA-256: `077450ac84b447bfc278fcb3fabe398b67c7c8507a27ba7e37bf594a03af070e`
  - Checksum sidecar: `C:\Users\DELL\Downloads\CASMS_DATA03_V47_HF02_FINAL.dump.sha256`
- **Private Local Test Accounts (54 accounts / 9 roles):** `C:\Users\DELL\Downloads\CASMS_DATA03_V47_HF02_PRIVATE_ACCOUNTS.txt`
- **Online DB & Guardrails:** Zero modifications to BE, FE, Mobile, POS, Flyway migrations, or online DB (`DATA-02` preserved for rollback; no CodeCommit sync or online reset triggered). Ready for PO cutover approval after AWS Owner registers the 2 scoped SSM documents (`CASMS-FleetReadOnlyAudit`, `CASMS-BackupDemoDbOnly`) and captures the pre-cutover online backup.
