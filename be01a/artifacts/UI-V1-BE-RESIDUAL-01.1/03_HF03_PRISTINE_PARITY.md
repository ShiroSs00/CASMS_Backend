# 03 — HF03 Pristine V47 → V52 Parity Report (F05)

## 1. Immutable Dump & Restore Proof
- **Source Dump:** `CASMS_DATA03_V47_HF03_FINAL.dump` (immutable, untouched)
- **Verified SHA-256:** `b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`
- **Disposable Target DB:** `casms_be01a_hf03_pristine` on local Docker PostgreSQL 17.12 (`pg_restore` exit code `0`)
- **Pre-Boot Pristine State:** `107` base tables, `196,105` rows, Flyway `V47`
- **Post-Boot Upgraded State:** `107` base tables, `196,107` rows (`+2` non-business startup audit/metadata rows; `0` business row drift), Flyway `V52`, Hibernate `ddl-auto=validate` **PASS**, `0` non-null `due_date` across all `913` legacy settlements (`844 PAID`, `69 FINALIZED`).

## 2. Reusable Sanitized Parity Verifier
Committed in repository at `scripts/verify-hf03-v52-parity.py` (zero hardcoded secrets):
```bash
python scripts/verify-hf03-v52-parity.py \
  --base-url http://127.0.0.1:18084 \
  --finance-user "$FIN_USER" --finance-pass "$FIN_PASS" \
  --asm-user "$ASM_USER" --asm-pass "$ASM_PASS" \
  --supplier-user "$SUP_USER" --supplier-pass "$SUP_PASS" \
  --csv-out be01a/artifacts/UI-V1-BE-RESIDUAL-01.1/03_HF03_PRISTINE_PARITY.csv
```

## 3. Live HTTP Parity Summary (26/26 Suppliers, 1,083/1,083 Grains, 0 Mismatches)
Per-supplier CSV is archived at `03_HF03_PRISTINE_PARITY.csv`.

| Metric | Expected HF03 Pristine (VND) | Actual Live HTTP V52 (VND) | Delta |
|---|---:|---:|---:|
| `paidVnd` | 9,047,621,000 | 9,047,621,000 | **0** |
| `approvedSettlementVnd` | 9,772,904,500 | 9,772,904,500 | **0** |
| `outstandingFinalizedVnd` | 725,283,500 | 725,283,500 | **0** |
| `plannedCommittedVnd` | 568,549,000 | 568,549,000 | **0** |
| `inProgressVnd` | 132,680,500 | 132,680,500 | **0** |
| `pendingSettlementVnd` | 1,133,082,500 | 1,133,082,500 | **0** |
| `unsettledAndCommittedVnd` | 1,834,312,000 | 1,834,312,000 | **0** |
| `totalOpenObligationVnd` | 2,559,595,500 | 2,559,595,500 | **0** |
| `overdueFinalizedVnd` | 0 | 0 | **0** |
| `unknownDueDateOutstandingVnd` | 725,283,500 | 725,283,500 | **0** |

## 4. Multi-Surface Live HTTP Verification
- **Finance Payables (paginated `page=0,1` + `?q=` search):** 26/26 suppliers matched Finance Statement 1:1 with `0` delta.
- **Finance Settlement Detail Spot-Checks:**
  - Legacy `FINALIZED` (`f3685913-0db8-5438-9368-7489fd1c65a3`): `dueDate=null`, `dueDateStatus=UNKNOWN`, `isOverdue=null`, `overdueDays=null`.
  - Legacy `PAID` (`b79f4e29-6f48-55cc-96e1-319723a527b8`): `dueDate=null`, `dueDateStatus=NOT_APPLICABLE`, `isOverdue=false`, `overdueDays=0`.
- **ASM Scope (`/api/suppliers` + `/api/internal/suppliers/{id}/dashboard`):** `26` suppliers visible, dashboard HTTP 200 OK.
- **Supplier Self-Scope (`/api/auth/me` + `/api/supplier/me/dashboard` + `/api/supplier/me/analytics`):** `supplierKind=SERVICE_ACTIVITY`, `supplierStatus=ACTIVE`, `canCreateTeam=false`, `allowedTeamTypes=[]`, `analyticsOutstandingVnd=174,632,000`.
- **Canonical Grains:** 100% `COMMERCIAL` / `CREW_RENTAL` (`0` duplicate `COMMERCIAL_OFFERING`).
