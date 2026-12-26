# FLEET-STANDARD-02 — Online Release & Cutover Runbook (FS02-F)

## 1. Pre-Release Audit Findings (AWS SSM & Deployment Scripts)

| Component | Current State | Required Action Before Online V47 Deploy |
|---|---|---|
| `main` Branch | Merged PR #138 (`V46` IAM-R02) & PR #139 (`V47` Fleet) at `b33480cf` | Wait for post-merge CI + merge FS02 PR (`provision-clean-core.sh` read-only SePay fix) |
| `scripts/verify-clean-core-db.sh` | Supports V43 (102/186), V44 (102/187), V45 (102/187), V46 (103/189), V47 (107/197) | Ready |
| `scripts/deploy.sh` | Dynamically detects highest migration (`47`) and runs `--require-version=47` | Ready |
| `scripts/provision-clean-core.sh` | Live SSM run `51976945603` (`eae11190-...`) revealed `--mode=verify` aborted on `COREIAM_SEPAY_ENABLED=true` | Fixed in FS02 branch (`INFO:` in read-only `verify`/`preflight`; fail-closed kept for `init`/`resume`) |
| `CASMS-VerifyCleanCoreOnline` SSM Doc | Active on AWS Account `759262713060` (`ap-southeast-1`) | Compatible (optional cosmetic banner update in `infra/aws-ssm/CASMS-VerifyCleanCoreOnline.json`) |
| `CASMS-ProvisionCleanCoreDemo` SSM Doc | DefaultVersion `2` Active | Compatible |
| `CASMS-ResetDemoData` SSM Doc | Still points to `CASMS_DATA02_V43_2_1_FINAL.dump` (V43) | **KEEP UNCHANGED** until PO approves post-cutover `DATA-03 V47` baseline |

## 2. Controlled Online Release Sequence (ONLY After PO Sign-Off)

1. **Pre-Migration Backup (Mandatory):** AWS Owner executes `pg_dump -Fc` of `casms_be01a_demo`, verifies `sha256sum` & `pg_restore --list`, and runs `READ_ONLY_FLEET_AUDIT.psql` to refresh live blocker counts.
2. **Deploy V47 Backend:** Run `Sync main to AWS CodeCommit` -> monitor CodeDeploy -> verify `scripts/deploy.sh` passes `--require-version=47` (`107` tables, `197/197` ACL).
3. **Verify Online:** Run `Verify Clean Core Online` (`include_ssm_check=true`, `expected_flyway_version=47`) -> confirm `PUBLIC_API_GO=PASS` and `BACKEND_ONLINE_GO=PASS`.
4. **Import & Approve 2 Canonical Models:** Import unmodified `BHAYA_SOUL` (4/7/20) and `CAPELLA_CRUISE` (6/11/29) ZIPs, create 12 PO-approved cabin types (Bhaya=40, Capella=63), approve 49 cabin profiles, promote both to `STANDARD_APPROVED`, and enable `strict_standard_provisioning = true`.
5. **Per-Ship Controlled Cutover:** For each ship (`OCV-01..OCV-08`), clear operational blockers in business order (complete active/approved voyages, replan/detach drafts, close offline sync, release 4 POS placements & retire 22 onboard offering placements per `AREA_POS_OFFERING_MAPPING.csv`), execute `dry-run` -> verify `eligible=true` -> `apply` -> re-place POS & offerings on materialized target areas.
6. **DATA-03 V47 Baseline Transition (Gated):** ONLY after all 8 ships pass post-cutover verification & PO acceptance, archive `CASMS_DATA02_V43_2_1_FINAL.dump`, generate `CASMS_DATA03_V47_FLEET_STANDARD.dump` + SHA-256 manifest, verify restore on disposable PG17, and update `Reset Demo Data` via dedicated PR.
