# DATA-04A — Live Infrastructure & Baseline Audit

- **Audit Date (ICT):** 2026-12-27
- **Repository / Module:** `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Verified `main` SHA:** `a0853a2f11a6b82d37d25e0d972638b83435e05a`
- **Official DATA-03 Candidate Dump:** `CASMS_DATA03_V47_HF02_FINAL.dump` (`60,397,364` B, SHA-256 `077450ac84b447bfc278fcb3fabe398b67c7c8507a27ba7e37bf594a03af070e`)

## 1. Live AWS Verification Results (Read-Only)

| Workflow | Run ID | Status | Key Verified Evidence |
| --- | --- | --- | --- |
| `Verify Clean Core Online` (`include_ssm_check=true`) | `52059351838` | **PASS** | `PUBLIC_API_GO=PASS`, `AWS_ONLINE_VERIFICATION=VERIFIED`, `BACKEND_ONLINE_GO=PASS`, SSM CommandId `0c1cb51c-e826-499e-9e75-d8aafb05ae31` |
| `Diagnose AWS Deployment` | `52059361679` | **PASS** | All CodePipeline/CodeDeploy ReadOnly permissions **GRANTED** (`DENIED: []`) |
| `Fleet Demo Audit & Backup Only` (`mode=audit`) | `52059370597` | **ACCESS_REQUIRED** | `AccessDeniedException` on `ssm:SendCommand` for `CASMS-FleetReadOnlyAudit` (and `CASMS-BackupDemoDbOnly`) on `CASMS-GitHub-DemoOps-Role` |

## 2. Live Online Runtime & Database State (Run `52059351838`)

- **EC2 Instance:** `i-06e21e7a9772eabe5` (`ap-southeast-1`), Disk `5124 MB` free, Memory `908 MB` total (`281 MB` avail).
- **Running Backend:** `module=be01a`, `source_digest=4c861bc176f7227401cd2f1b24e7fe26e800bac36058ccf5ee116cc469092f0f`, `LOCAL_PUBLIC_CRUISES=200`, `LOCAL_AUTH_ME=401`.
- **Active Database:** `casms_be01a_demo` (PostgreSQL `17.12`, owned by `casms_be01a_ddl`).
- **Active Schema:** Flyway `B40 + V41..V47` (`8/8` checksums verified), `107` base tables, `197/197` exact ACL parity, `0` superuser `SECURITY DEFINER`.
- **Active Data (Pre-Cutover DATA-02 + Live Test Traffic):** `users=4904`, `cruises=241`, `bookings=3029`, `inspections=241`.
- **CodeDeploy Note (Run `52059361679`):** Historical failed deployment was on legacy `Dockerfile` line 17 (`mvn package` on low-RAM EC2); existing permissions for CodePipeline/CodeDeploy/Verify/Provision are already intact — do NOT ask AWS Owner to re-setup existing roles or OIDC.
