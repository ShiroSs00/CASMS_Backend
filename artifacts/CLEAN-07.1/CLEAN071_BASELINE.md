# CLEAN-07.1 Baseline Verification

- **Repository:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Baseline `origin/main` SHA:** `c426f944a66493b4e8b531ce566b100442a196d2` (CLEAN-07 PR #110)
- **Working Branch:** `fix/clean07-1-offline-integrity-hardening`
- **Prior Baseline:**
  - Flyway `V1–V35` (`V34=-778497501`, `V35=813499695`)
  - `95` base tables, `290` HTTP operations, `108/108` Fresh & Upgrade tests
  - Post-merge `main` CI (`49895000092`, `49895000196`) failed at `Initialize containers` due to Docker Hub `429 Too Many Requests`
- **Post-CLEAN-07.1 Metrics:**
  - Flyway `V1–V36` (`V36` checksum `85799347`; `V1–V35` byte-identical & checksum-unchanged)
  - `96` base tables (`+1`: `cruise_sync_audit_event`)
  - `292` HTTP operations (`+2`: `GET /api/offline/snapshots/public-key`, `POST /api/cruises/{id}/sync/confirm-zero-sources`; 100% OpenAPI & sequence parity)
  - Local PG 17.12 verification: `110/110` Fresh (`V1–V36`), `110/110` Upgrade (`V35 c426f944 -> V36 HEAD`), `17/17` Upgrade (`V34 72c20648 -> V36 HEAD`), Executable JAR `BUILD SUCCESS`
- **Deployment Safety:** `.github/workflows/sync-codecommit.yml` untouched (manual `workflow_dispatch` only); zero FE/Mobile/legacy root runtime modifications; zero production DB access.
