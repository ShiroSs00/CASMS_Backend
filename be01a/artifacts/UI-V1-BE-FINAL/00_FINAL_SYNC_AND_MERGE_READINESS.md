# CASMS — UI V1 BE Final Sync & Merge Readiness (`UI-V1-BE-FINAL`)

## 1. Sync & Baseline Summary
- **Repository:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Pull Request:** [#160](https://github.com/ShiroSs00/CASMS_Backend/pull/160) (`fix/ui-v1-be-business-hardening`)
- **Synchronized `origin/main` SHA:** `8b0442b6eed7fe0143fc975aacd38bc315137cfc` (PR #161 — `fix(be01a): fix P0 HTTP 500 in materializeForNewCruise (invalid cruise_regulation.attached_by column)`)
- **Merge Commit:** `2ed3ac6bba45b2a2cf03c238a0cc19214babc625` (zero conflicts, clean `ort` merge)
- **Preserved from `origin/main` (PR #161):**
  - `be01a/src/main/java/com/casms/coreiam/ItineraryService.java`: `cruise_regulation` fix in `materializeForNewCruise` preserved 100% intact (zero diff against `origin/main` on `cruise_regulation`).
  - `be01a/src/test/java/com/casms/coreiam/BeHandoffG1G6_20261230UnitTest.java`: preserved 100% intact (**7/7 PASS**).
- **Preserved from PR #160 (BE-01..BE-05 + R01..R05):**
  - Migration `V50__direct_rate_activation_and_edit_guards.sql` (CRC32 `477277486`), 107 base tables, 197 ACL objects (`scripts/CLEAN_CORE_V50_ACL_BASELINE.tsv`), 324 HTTP operations.
  - All R01 (`COMMERCIAL` canonical grain), R02 (`evaluateSettlementReadinessInternal` reuse), R03 (HF03 parity + regression), R04 (`CAN_CONFIRM`/`CAN_REVOKE` alignment via `validateOfferingWindowRules`), R05 (referenced & legacy rate successor + immutability), and BE-03 (crew team capability prechecks & optional auto-code).

## 2. Post-Sync HF03 @ V50 Live Parity Re-Verification
Executed after merging `origin/main` (`8b0442b6`) using the freshly built `casms-be01a-0.0.1-SNAPSHOT.jar` against disposable PostgreSQL 17 restored from `CASMS_DATA03_V47_HF03_FINAL.dump` (`SHA-256: b5bedaed2d4ae256c7d586523a3a348d302f30883a351596306ca6638ce59bae`) and migrated `V47 → V48 → V49 → V50`:

| Metric | Target (VND / Count) | Post-Sync Live API Actual | Delta | Status |
|---|---:|---:|---:|---|
| Flyway Latest Version | `50` (`477277486`) | `50` (`477277486`, `success=t`) | 0 | **PASS** |
| Base Tables | `107` | `107` | 0 | **PASS** |
| Settlements | `913` (`844 PAID` / `69 FINALIZED`) | `913` (`844 PAID` / `69 FINALIZED`) | 0 | **EXACT_MATCH** |
| `totalPaidVnd` | `9,047,621,000` | `9,047,621,000` | `0` | **EXACT_MATCH** |
| `totalFinalizedOutstandingVnd` | `725,283,500` | `725,283,500` | `0` | **EXACT_MATCH** |
| Unsettled + Committed | `1,834,312,000` | `1,834,312,000` | `0` | **EXACT_MATCH** |
| `totalOpenObligationVnd` | `2,559,595,500` | `2,559,595,500` | `0` | **EXACT_MATCH** |
| Supplier Statement Parity | `26/26`, `0` mismatches | `26/26` (`1,083` grains, `0` mismatches) | `0` | **EXACT_MATCH** |

## 3. API Handoff & Guardrails Check
- **API Handoff (`be01a/artifacts/UI-V1-BE-FIX/04_BE_FE_HANDOFF_API.md`):** No unexpected changes introduced by `origin/main` sync.
- **Guardrails Confirmed:**
  - Zero online DB mutations or resets.
  - Zero changes to SePay, SMTP, OTP, FE (`CASMS_Frontend`), Mobile, APK, or AWS deployment.
  - PR #160 remains open for human review & merge approval.
