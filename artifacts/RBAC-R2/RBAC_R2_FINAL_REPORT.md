# RBAC-R2 Final Report — Responsibility Redistribution & OPS Scope Reduction

- **Baseline Main SHA:** `ffb76982d1411e1baafe5dafdb91c0d39cdeb844`
- **Branch:** `refactor/rbac-r2-responsibility-redistribution`
- **Migration Count:** `25` (`V1–V24` untouched checksums; `V25__rbac_r2_responsibility_redistribution.sql` checksum `1264025346`)
- **Base Table Count (`casms_core`):** `83`
- **Runtime API Count:** `206` (`205` baseline + `1` new `GET /api/assignments/candidates`; `206/206` OpenAPI & sequence parity)
- **Fresh PG 17.12 Test Suite (`V1–V25`):** `75/75 PASS` (`RBAC_R2_FRESH_TEST.log`)
- **Upgrade PG 17.12 Test Suite (`V24 ffb76982 -> V25`):** `75/75 PASS` (`RBAC_R2_UPGRADE_TEST.log`)
- **JAR Build (`mvn -B package -DskipTests`):** `PASS`
- **CI Upgrade Path:** Updated `.github/workflows/be01a-clean-core-ci.yml` upgrade seed to `ffb76982` (`V24 -> HEAD`); AWS `sync-codecommit.yml` manual gate untouched.
