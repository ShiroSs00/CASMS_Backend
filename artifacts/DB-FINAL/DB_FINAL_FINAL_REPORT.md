# CASMS — DB-FINAL + SC-01 V2 Final Release Report

- **Repository**: `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Starting `origin/main` SHA**: `a6f32909b6bac41b871ee5eeba02f92242176367`
- **Branch**: `refactor/db-final-sc01-normalization`
- **Final Frozen Schema**: `V1–V40` (Versioned) & `B40__casms_core_baseline.sql` (Baseline, checksum `-79344254`)
- **Catalog Equivalence SHA-256**: `070df046af211afb008159a3f002a06c31a02d5454aa328f1be2bcc94df2c6fc` (`EQUIVALENT: true` — 98 tables, 1,194 columns, 948 constraints, 286 indexes, 170 triggers, 80 functions, 991 grants)
- **API Contract**: **305 HTTP operations** (292 V37 + 13 approved SC-01 extensions, 100% OpenAPI & Sequence parity, V37 backward compatible)
- **Automated Verification**:
  - Fresh Baseline (`B40`): **117/117 PASS**
  - Versioned Upgrade (`V37 -> V40`): **117/117 PASS**
  - Historical Upgrades (`V36 -> V40`, `V35 -> V40`): **PASS**
  - Backup & Restore Drill (`B40` + `V1–V40` + 4 negative guards + post-restore Spring Boot): **PASS**
  - Executable JAR (`casms-be01a-0.0.1-SNAPSHOT.jar`): **PASS**
- **Stop Gate**: Stopped strictly after DB-FINAL. Zero edits to FE/Mobile/POS, legacy root runtime, `V1–V37`, `sync-codecommit.yml`, or production database. DATA-01/DATA-02 NOT started.
