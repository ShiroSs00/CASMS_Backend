# ITX QA Execution Report (PostgreSQL 17.12 Disposable)
- **Fresh V1-V17 (`casms_be01a_itx_fresh`):** 55/55 PASS, 0 failures, 0 errors, 0 skips (`ITX_FRESH_TEST.log`)
- **Upgrade from H05 (`51985e59 V14 -> V17`, `casms_be01a_h05_fresh`):** 55/55 PASS, 0 failures, 0 errors, 0 skips (`ITX_UPGRADE_FROM_H05_TEST.log`)
- **Upgrade from BE05 (`3bc4e932 V13 -> V17`, `casms_be01a_itx_from_be05`):** 55/55 PASS, 0 failures, 0 errors, 0 skips (`ITX_UPGRADE_FROM_BE05_TEST.log`)
- **Hibernate `ddl-auto=validate`:** PASS (67 tables)
- **Flyway validate & repeat migrate:** PASS (17 applied, 0 executed on repeat)
- **OpenAPI / Runtime / Sequence consistency:** 161/161 operations PASS
- **Legacy Credential Notice (from H05):** `src/main/java/com/casms/payment/config/SepayProperties.java` in legacy root still contains default `accountNumber = "0901452366"`; owner should verify/rotate if real.
