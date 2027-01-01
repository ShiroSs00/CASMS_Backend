# CASMS — WEATHER-ACTIVATE-01 Implementation & Regression (`00_IMPLEMENTATION_AND_REGRESSION`)

- **Repository:** `ShiroSs00/CASMS_Backend` (`feat/weather-activate-01`)
- **Base `origin/main` SHA:** `5a2cee96701687993600e0c01c448a6a1acdc9ec` (Backend online V52, `CASMS-FleetReadOnlyAudit` DefaultVersion 3, Live Audit Run `53108610368` `WEATHER_RUNTIME_STATUS=MONITOR_DISABLED`)
- **Java / SQL / FE Changes:** **0 files** (infrastructure, shell regression, and runbooks only).

## 1. Implementation Summary (D01 .. D05)

| Requirement | Implementation | Files |
| :--- | :--- | :--- |
| **D01 — Authorization & Locking** | Restricted strictly to `main` + GitHub Environment `demo`, `confirmation=ENABLE_DEMO_WEATHER`, `maintenance_ack=true`, demo DB regex (`^casms_be01a_(demo\|data03_demo)[a-z0-9_]*$`), non-production profile check, shared `casms-ops.lock`, and canonical `recovery-failed-*.report` / `maintenance.active` fail-closed guards. | `.github/workflows/provision-clean-core-demo.yml`, `scripts/provision-clean-core.sh`, `infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json` |
| **D02 — Minimal `.env` Mutation** | Verifies running `casms-backend` container, DB identity, Flyway `V52` (`0` failed, `107` tables), and image provenance; rejects duplicate/ambiguous `.env` keys; backs up `.env` with `0600` permissions; atomically rewrites **ONLY** `CASMS_WEATHER_MONITOR_ENABLED=true` and `CASMS_WEATHER_OPEN_METEO_ENABLED=true`; asserts every non-weather line (SePay, SMTP, OTP, notifications, `CASMS_WEATHER_ALERT_EMAIL_ENABLED=false`, datasource, credentials, signing keys) is byte-for-byte identical. Idempotent no-op (`ALREADY_ENABLED`) if already enabled and healthy. | `scripts/provision-clean-core.sh`, `infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json` |
| **D03 — Clean Backend-Only Recreate** | Clears `COREIAM_*`, `SPRING_*`, `CASMS_WEATHER_*`, `POSTGRES_*` from shell env and runs `docker compose -f docker-compose.yml --env-file .env up -d --no-deps --no-build --force-recreate backend`. Never restarts `casms-db`, never rebuilds image. Post-recreate checks verify container running+healthy, local `/api/public/cruises` HTTP 200, public HTTPS HTTP 200, identical image digest, identical DB & Flyway `V52`, both weather flags `true`, and out-of-scope flags unchanged. | `scripts/provision-clean-core.sh`, `infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json` |
| **D04 — Automatic Rollback & Recovery Marker** | On any recreate or post-check failure, restores `.env` from backup (`0600`), recreates `casms-backend` with the same image, and verifies container health + restored weather flags + image/DB identity (`WEATHER_ACTIVATION_ROLLBACK=COMPLETE`). If rollback verification fails, writes fail-closed `recovery-failed-enable-demo-weather-<TS>.report` (`0600`) blocking all further mutating CASMS operations. Zero secrets logged. | `scripts/provision-clean-core.sh`, `infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json` |
| **D05 — EC2 Script Provenance Gate** | `CASMS-ProvisionCleanCoreDemo.json` checks SHA-256 of `/home/ubuntu/casms/scripts/provision-clean-core.sh` against the approved commit (`bdf8cebaf7ad7ac12c9f239bc465d0913f03b05eee5dc8c79cde29b9a73b9235`). If EC2 has not been redeployed with the new script (normal case to avoid rebuilding Backend V52), `Mode=enable-demo-weather` executes its audited, strictly-scoped self-contained branch (`SCRIPT_PROVENANCE=SSM_SELF_CONTAINED`) with zero CodeDeploy rebuild, zero IAM expansion, and zero `AWS-RunShellScript`. | `infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json` |

## 2. Release Artifact Checksums
- `scripts/provision-clean-core.sh` (LF SHA-256): `bdf8cebaf7ad7ac12c9f239bc465d0913f03b05eee5dc8c79cde29b9a73b9235`
- `infra/aws-ssm/CASMS-ProvisionCleanCoreDemo.json` (LF SHA-256): `15704975f073969eaffbb1e908848d380fc553b51388d5fc8a897ff1a04c38da`

## 3. Regression Results
- `scripts/test-weather-activation.sh`: **14/14 PASS** (auth/confirmation/maintenance_ack, non-demo DB, lock contention, happy path + shell override immunity + SePay/DB preserved + no DB restart + no secrets, idempotent no-op, duplicate `.env` key, health-fail auto-rollback, rollback-fail recovery marker, D05 self-contained SSM provenance).
- Full shell regression (`test-deploy-01c-regression.sh --fast`, `test-fleet-backup-audit.sh`, `test-reset-hardening.sh`, `test-weather-activation.sh`) executed in Linux container + mandatory PR CI (`be01a-clean-core-ci.yml`).
