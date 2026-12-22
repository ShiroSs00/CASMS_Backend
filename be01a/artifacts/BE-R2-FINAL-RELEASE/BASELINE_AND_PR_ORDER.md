# Baseline & PR Merge Order (`BE-R2-FINAL-RELEASE`)

- **Repository:** `ShiroSs00/CASMS_Backend` (canonical runtime `be01a/`)
- **Prior `origin/main` SHA:** `6363b79fb4755acdeb9fc0339f3b6e8b79cec8a7` (PR #131 P02 + PR #132 P02-C01)
- **Step 1 — PR #130 (`fix/iam-r01-passenger-role-immutability`) MERGED FIRST:**
  - Head SHA: `978dfb62781a4011dbff6af9838bc26135821ebc`
  - Pre-merge CI: Run `51119043546` PASS (136/136 Fresh/V40/V37, V36/V35/V34 targeted)
  - Merge commit on `main`: `c89f3900e9eacb073732758524ce3020b2749095`
  - Post-merge `main` CI: Run `51154956282` (Job `157984964458`, 12m36s) **PASS**
  - Flyway V44 (`V44__iam_r01_passenger_role_immutability.sql`, checksum `1129286435`, 187 ACL objects) intact on `main`.
- **Step 2 — PR #133 (`feat/be-ops-supplier-r2-hardening`) Final Hotfix + Merge:**
  - Verified ancestry: `978dfb62` is a direct ancestor of PR #133 (`git merge-base --is-ancestor = True`); zero duplicate V44 migration files in `origin/main..HEAD`.
  - B1/B2/B3 hotfix commit: `a85cf9f0` -> CI Run `51154814441` (Job `157984484510`, 15m33s) **142/142 PASS**.
  - Release artifacts added under `be01a/artifacts/BE-R2-FINAL-RELEASE/` before final merge into `main`.
- **FE Reference (Read-Only):** `ShiroSs00/CASMS_Frontend` `main` `771e84e80368fc22fb6e0574b3cd34f2ee49a24c` (zero FE edits).
- **CodeCommit Auto-Sync Guard:** `.github/workflows/sync-codecommit.yml` verified strictly `on: workflow_dispatch` (no auto-deploy between merges).
