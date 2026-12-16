# CASMS P04.1 — Baseline Verification

- **Repository**: `ShiroSs00/CASMS_Backend` (`be01a/`)
- **Base `main` SHA**: `275e6f7d29f8cdc39ba850c1e9eb428cea5b37cf` (P04 PR #107)
- **Working Branch**: `feature/p04-1-passenger-identity`
- **Java / Spring Boot / PostgreSQL**: Java 21, Spring Boot 3.3.4, PostgreSQL 17.12
- **Prior Migration Lineage**: `V1–V32` (`V32` checksum `1432703572`; zero byte/checksum changes to `V1–V32`)
- **Prior Base Tables (`casms_core`)**: `87` (V33 adds 5 tables -> `92` base tables)
- **Prior Runtime HTTP Operations**: `264` (P04.1 adds 12 endpoints -> `276` runtime HTTP operations)
- **Prior Regression Baseline**: `102/102` Fresh & `102/102` Upgrade
- **Canonical HumanRoles**: `9` (unchanged)
- **Preserved Scope**:
  - `CF-10` (Mobile App kept for online passenger experience), `CF-14..CF-24` (identity/provisioning/companion/recovery foundation).
  - `CF-12` (POS local batch sync): deferred to CLEAN-07; all existing POS/offline tables and APIs preserved untouched.
  - `C06-F12` (Refund / paid cancellation / reschedule): remains `DECISION_REQUIRED`.
  - `sync-codecommit.yml`: manual `workflow_dispatch` only.
