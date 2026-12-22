# PostgreSQL 17 Regression & Restore Evidence

## Verified Official CI Runs (`BE01A Clean Core CI`, PG17)
1. **PR #130 Pre-merge (`978dfb62`):** Run `51119043546` — **PASS**
   - Fresh (`B40 + V41..V44`): `136/136 PASS`
   - Upgrade `V40 -> V44`: `136/136 PASS`
   - Full Lineage `V37 -> V44`: `136/136 PASS`
   - Targeted `V36 / V35 / V34`: **PASS** (targeted compatibility suites, not 136-test full runs)
2. **Post-merge `main` after PR #130 (`c89f3900`):** Run `51154956282` (12m36s) — **PASS** (`136/136` Fresh/V40/V37 + V36/V35/V34 targeted)
3. **PR #133 R2 Baseline (`8d2b7da2`):** Run `51136695833` (15m22s) — **PASS** (`141/141` Fresh/V40/V37 + V36/V35/V34 targeted)
4. **PR #133 R2 Final Hotfix B1+B2+B3 (`a85cf9f0`):** Run `51154814441` (15m33s) — **PASS**
   - Fresh (`B40 + V41..V44`): **`142/142 PASS`, 0 skipped** (includes 6/6 in `PostgresOpsSupplierR2HardeningTest`, 4/4 in `PostgresP02WebAdminHandoffTest`, 1/1 in `PostgresP02C01PlacementMetadataTest`, IAM-R01 V44 suite, OpenAPI/Sequence parity for 315 HTTP operations)
   - Upgrade `V40 -> V44`: **`142/142 PASS`**
   - Full Lineage `V37 -> V44`: **`142/142 PASS`**
   - Targeted `V36 / V35 / V34`: **PASS**
   - Single-backend root JAR build & legacy absence: **PASS**
   - Deployment scripts, Compose contract & provisioning preflight: **PASS**

## V43 -> V44 Disposable Clone Restore & ACL Parity
- `scripts/verify-clean-core-db.sh` verified compatible with both pre-V44 (`CLEAN_CORE_V43_ACL_BASELINE.tsv`, 186 objects) and post-V44 (`CLEAN_CORE_V44_ACL_BASELINE.tsv`, 187 objects, V44 checksum `1129286435`).
- Local DATA-02 pristine dump V43 -> V44 live-clone drill on EC2 is not executable without AWS live backup access (see `V44_BACKUP_ROLLBACK_GATE.md`).
