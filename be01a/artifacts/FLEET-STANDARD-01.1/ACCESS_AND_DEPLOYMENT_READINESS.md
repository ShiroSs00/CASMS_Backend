# FLEET-STANDARD-01.1 — Access & Deployment Readiness

## 1. Infrastructure & Workflow Reuse

- **CI Pipeline:** `BE01A Clean Core CI` (`.github/workflows/be01a-clean-core-ci.yml`) — runs PostgreSQL 17 Fresh, V40 Upgrade, V37 Upgrade, Hibernate schema validation, OpenAPI route parity, and Single-Backend Docker build.
- **AWS OIDC & SSM Workflows (Already Configured — Zero Re-Setup Needed):**
  - `.github/workflows/verify-clean-core-online.yml`
  - `.github/workflows/provision-clean-core-demo.yml`
  - `.github/workflows/sync-codecommit.yml`
  - `.github/workflows/reset-demo-data.yml`
- **Deployment Status:** Online deployment was **NOT** triggered in this hardening phase (per strict guardrails).

## 2. Pre-Deployment Checklist (When Approved by Product Owner)

1. Resolve merge order between PR #138 (IAM-R02) and PR #139 (FLEET-STANDARD-01.1) per `MIGRATION_CONFLICT_RESOLUTION.md` (renumber second-to-merge `V46 -> V47`).
2. Obtain Product Owner decisions on:
   - Official `min_occupancy` / `max_occupancy` for all 12 cabin types (`CAPACITY_SOURCE_REQUIRED`).
   - Legacy-to-standard area & POS/offering remapping plan for any existing ships (`AREA_MAPPING_REQUIRED`).
   - Live cutover approval & maintenance window (`LIVE_DB_ACCESS_REQUIRED`).
3. Verify Mobile App WebP texture rendering on iOS/Android (`CLIENT_TEST_PENDING`).
4. Take verified `BACKUP_ONLY` snapshot before any online schema upgrade or ship cutover.
