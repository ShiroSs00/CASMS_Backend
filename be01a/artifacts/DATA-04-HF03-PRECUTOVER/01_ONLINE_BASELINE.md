# DATA-04 HF03 Pre-Cutover — Online Baseline Audit

- **Timestamp (UTC / ICT):** `2026-12-27T09:25:00Z` / `2026-12-27T16:25:00+07:00`
- **Live EC2 (`Verify Clean Core Online` Run `52059351838`, SSM `0c1cb51c-e826-499e-9e75-d8aafb05ae31`):** `BACKEND_ONLINE_GO=PASS`, `casms_be01a_demo`, PostgreSQL `17.12`, Flyway `B40+V41..V47` (`8/8`), `107` tables, `197/197` ACL, `0` superuser `SECURITY DEFINER`, `users=4904, cruises=241, bookings=3029` (DATA-02 + live test traffic).
- **Diagnostics (`Diagnose AWS Deployment` Run `52059361679`):** `PASS`, CodePipeline/CodeDeploy ReadOnly `DENIED: []`.
- **Online DB Status:** Untouched (DATA-02 preserved as rollback fallback).
