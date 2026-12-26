# 11 — Online Deployment Report (Phase 07)

## 1. Current Online Deployment Gate Status: **HOLD (BLOCKED BY PHASE 07 PREREQUISITES)**

Per Phase 07 strict guardrails, online deployment (`Sync main to AWS CodeCommit` / CodePipeline / CodeDeploy) and live ship cutover were **NOT** executed because the following mandatory gates are still pending:

| Phase 07 Prerequisite | Status | Evidence / Next Action |
|---|---|---|
| PR #140 merged & post-merge CI GREEN | **PASS** | `main` SHA `0770375d54d333aeb6f62bc0326e0e2e2f2774e6` |
| Migration `V47` & `197/197` ACL parity on PG17 | **PASS** | `BE01A Clean Core CI` (`verify-clean-core-db.sh --require-version=47 LOCAL`) |
| 8-Ship Cutover Rehearsal on PG17 | **PASS** | `PostgresFleetStandard03EightShipRehearsalTest` |
| Rollback & Atomic Guard Rehearsal | **PASS** | `10_ROLLBACK_REHEARSAL.md` |
| **Live Pre-V47 Online Backup (`pg_dump -Fc` + restore verify)** | **PENDING** | Register `CASMS-BackupDemoDbOnly` & `CASMS-FleetReadOnlyAudit` SSM docs + update `CASMS-GitHub-DemoOps-Role` (see `02_BACKUP_RESTORE_REPORT.md`), then run `Fleet Demo Audit & Backup Only` |
| **PO Sign-Off on Capacity & Area Mapping** | **PENDING** | Approve Bhaya=40 / Capella=63 (`03_MODEL_CABIN_VALIDATION.csv`) + resolve 60 blocked offerings (`SHOP` 24, Bhaya indoor `STUDIO` 36 in `05_AREA_OFFERING_POS_MAPPING.csv`) |

## 2. Post-Approval Online Execution Steps

1. Register `CASMS-BackupDemoDbOnly` & `CASMS-FleetReadOnlyAudit` in AWS Systems Manager (`ap-southeast-1`) and apply `infra/aws-ssm/iam-demo-ops-policy.json` to `CASMS-GitHub-DemoOps-Role`.
2. Run `Fleet Demo Audit & Backup Only` (`mode=audit`, then `mode=backup-only`) on `main` and record SSM Command IDs + backup SHA-256.
3. Run `Sync main to AWS CodeCommit` -> verify CodePipeline & CodeDeploy `Succeeded`.
4. Run `Verify Clean Core Online` (`include_ssm_check=true`, `expected_flyway_version=47`) -> confirm `PUBLIC_API_GO=PASS` & `BACKEND_ONLINE_GO=PASS`.
5. Execute Wave 1 (`OCV-04`, `OCV-05`) → Wave 2 (`OCV-01`, `OCV-03`, `OCV-08`) → Wave 3 (`OCV-02`, `OCV-06`, `OCV-07`) cutovers strictly after clearing each ship's operational blockers.
