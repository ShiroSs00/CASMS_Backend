# Baseline & Contract Fix (`BE-R2-RELEASE-02`)

- **Repository:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Verified `origin/main` SHA:** `65bb09acee5ffa10c28796613a71eb6c0a2f04b8`
- **PR #130 (IAM-R01 V44):** Merged (`c89f3900e9eacb073732758524ce3020b2749095`), Post-merge CI `51154956282` PASS (136/136 Fresh/V40/V37, V36/V35/V34 targeted).
- **PR #133 (OPS/Supplier R2 + B1/B2/B3):** Merged (`65bb09acee5ffa10c28796613a71eb6c0a2f04b8`), Post-merge CI `51161938261` / Job `158009238968` PASS (142/142 Fresh/V40/V37, V36/V35/V34 targeted, 315 HTTP ops, JAR PASS).
- **Migration Contract:** Flyway `B40 + V41..V44`, V44 checksum `1129286435`, 102 base tables, 187/187 canonical ACL objects. No V45 added.
- **CodeCommit Workflow:** `.github/workflows/sync-codecommit.yml` verified strictly `on: workflow_dispatch` (manual-only).
- **FE Reference (Read-Only):** `ShiroSs00/CASMS_Frontend` `main` `771e84e80368fc22fb6e0574b3cd34f2ee49a24c` (PR #147 merged — P02 FE; R2 FE integration remains `FE_INTEGRATION = PENDING`).

## Contract Documentation Corrections Applied (`RELEASE-02A`)
1. Fixed IAM-R01 HTTP method typo in `be01a/artifacts/BE-R2-FINAL-RELEASE/FE_CONTRACT_HANDOFF.md` and `be01a/artifacts/OPS-SUPPLIER-R2/ROLE_OBJECT_SCOPE_MATRIX.csv`: **`PUT /api/admin/users/{id}/role`** (`RbacAdminApi` `@PutMapping`), NOT `PATCH`. Zero runtime code changed.
2. Updated `be01a/artifacts/BE-R2-FINAL-RELEASE/ACCEPTANCE_MATRIX.csv` and `FINAL_REPORT.md`: `BE_R2_MAIN_GO = PASS` (Run `51161938261`), keeping `DB_V44_DEPLOY_READY` and `BE_ONLINE_GO` strictly `ACCESS_REQUIRED` / `PENDING`.
3. Corrected `be01a/artifacts/BE-R2-FINAL-RELEASE/V44_BACKUP_ROLLBACK_GATE.md` to remove the unverified `*:missing` Flyway assumption (acknowledging Flyway 10 default `ignoreMigrationPatterns = *:future` per Redgate docs) and updated the AWS Owner backup command to `sudo bash <<'CASMS_BACKUP' ...` using `docker exec -i casms-db pg_restore --list`.
