# Rollback Rehearsal Plan & Audit (`RELEASE-02C`)

## Status: `APP_ROLLBACK_REHEARSAL_PASS = BLOCKED_PENDING_CLONE_REHEARSAL`

### 1. Flyway & Configuration Audit (No Unverified Assumptions)
- **Flyway Version & Config:** Spring Boot 3.3.4 (`flyway-core 10.x`), `validate-on-migrate: true`, `baseline-on-migrate: false`, `clean-disabled: true`, `create-schemas: false` (`be01a/src/main/resources/application.yml`).
- **Redgate Flyway 10 `ignoreMigrationPatterns`:** Defaults to `*:future`. Therefore, a V44 migration applied in DB may be classified as `future` (not `missing`) by the running pre-V44 binary (`source_digest=40889090...`). We explicitly retract any unverified claim that the pre-V44 image is guaranteed to fail Flyway validation; **actual behavior MUST be proven empirically** by booting the running pre-V44 image against a V44-migrated PG17 clone.
- **`IsolatedFlywayConfiguration.java` Audit:** Validates PG17, `casms_be01a_*` DB identity, DDL vs runtime least-privilege separation, absence of legacy `public.*` objects, and `public.flyway_schema_history` (`success = true`, numeric versions). It does NOT hardcode max version `43`.
- **`scripts/verify-clean-core-db.sh` Audit:** Dynamically verifies B40+V41..V43 (186 ACL) or B40+V41..V44 (187 ACL, checksum `1129286435`).

### 2. Required Empirical Rehearsal Matrix (Before Setting `DB_V44_DEPLOY_READY = PASS`)
1. **Pre-V44 Running Image (`40889090...`) on V44-Migrated Clone:** Boot actual image, verify Flyway startup result, `/api/public/cruises` 200, `/api/auth/me` 401, and V44 SQL trigger enforcement on `casms_core.app_user`.
2. **V44-Without-R2 Fallback (`c89f3900`, PR #130):** Build & pin immutable image from `c89f3900`, boot on V44-migrated clone, verify readiness + `PUT /api/admin/users/{id}/role` HTTP `409 PASSENGER_ROLE_IMMUTABLE` + SQL guard.
3. **DB Recovery Fallback (RPO/RTO):** If DB recovery is ever required, restore pre-V44 live backup into a **new** Clean Core DB target after explicit operator approval, preserving both old and new DBs for investigation; never drop V44 trigger, never delete `flyway_schema_history`, never revert to Legacy backend.
