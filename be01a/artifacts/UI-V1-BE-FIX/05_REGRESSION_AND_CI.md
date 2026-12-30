# BE-05 — Regression & CI Verification Ledger

## 1. Summary & Verdict
- **Verdict:** **`BE_READY_FOR_FE`**
- **Repository:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Branch:** `fix/ui-v1-be-business-hardening`
- **Pull Request:** [#160](https://github.com/ShiroSs00/CASMS_Backend/pull/160)
- **Base `origin/main` SHA:** `39b31238c9db419ee22a6275d82a7104a0156f3b` (Flyway `V49`, 107 base tables, 197 ACL objects)
- **Verified Code HEAD SHA:** `dd73378f55e87b3fe7c7ae6705099aeaa4bbeac1`
- **Target Schema:** Flyway `B40 + V41..V50` (`V50__direct_rate_activation_and_edit_guards.sql`, CRC32 `477277486`), 107 base tables, 197 ACL objects (`scripts/CLEAN_CORE_V50_ACL_BASELINE.tsv`), 324 HTTP operations (+1 `PATCH /api/supplier/me/contracts/{contractId}/rates/{rateId}`).

## 2. Verified GitHub Actions CI Evidence
- **Workflow:** `BE01A Clean Core CI`
- **GREEN Run ID (Code HEAD `dd73378f`):** [`52735963499`](https://github.com/ShiroSs00/CASMS_Backend/actions/runs/52735963499) — **`success`** (17/17 steps PASS, 19m10s)
- **Key Gates Verified on Real PostgreSQL 17:**
  1. **Fresh Baseline (`B40 + V41..V50`) + Hibernate `ddl-auto=validate` + OpenAPI/Sequence Parity + Full Regression:** **195/195 PASS** (0 failures, 0 errors, 0 skipped), including all 4 new integration suites in `PostgresUiV1BeBusinessHardeningTest` (`be01`, `be02`, `be03`, `be04`).
  2. **Official PG17 Deployment DB Gate:** `scripts/verify-clean-core-db.sh --require-version=50` on real V50 database — **PASS** (107 tables, V50 checksum `477277486`, 197/197 ACL parity).
  3. **Upgrade Compatibility Lineages:** `V46 -> V50`, `V45 -> V50`, `V40 -> V50`, `V37 -> V50`, `V36 -> V50`, `V35 -> V50`, `V34 -> V50` — **ALL PASS**.
  4. **Single-Backend Root Build & Legacy Absence (V50 JAR check):** **PASS**.
  5. **Deployment Scripts, Compose Contract & Provisioning Preflight:** **PASS**.

## 3. Local Verification Notes & Guardrails
- **Local Compilation:** `mvn -B -f be01a/pom.xml test-compile` — **BUILD SUCCESS** (84 main sources + 52 test sources).
- **Local Docker Desktop Note:** Local Docker engine was unavailable on host during this session (`DOCKER_RC=1`); all real PostgreSQL 17 integration tests, Flyway V50 migrations, ACL parity checks, and upgrade lineages were executed and verified authoritatively on GitHub Actions `BE01A Clean Core CI` (`ubuntu-latest` + official PG17 PGDG APT).
- **Strict Scope Guardrails Confirmed:**
  - Zero edits to `CASMS_Frontend`, Mobile, or APK.
  - Zero mutations to online DB (`https://fcraft.io.vn`), AWS IAM/SSM, SePay, SMTP, or OTP.
  - PR #160 is left open for human review & merge; no auto-merge or AWS deployment was triggered.
