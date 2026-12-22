# CASMS — OPS/Supplier Residual Hardening (R2) Baseline

- **Repository:** `ShiroSs00/CASMS_Backend`
- **Canonical Module:** `be01a/`
- **Verified `origin/main` SHA:** `6363b79fb4755acdeb9fc0339f3b6e8b79cec8a7` (PR #131 P02 + PR #132 P02-C01 merged, CI run `51042799694`, 135/135 PASS)
- **Prerequisite PR #130 (`fix/iam-r01-passenger-role-immutability`):**
  - Merged `origin/main` (`6363b79f`) cleanly with zero conflicts -> HEAD `978dfb62781a4011dbff6af9838bc26135821ebc`
  - Official PG17 CI Run: `51119043546` (`BE01A Clean Core CI`, 136/136 PASS, 9m34s)
  - Status: OPEN (awaiting owner approval/merge; not auto-merged)
- **Stacked Branch:** `feat/be-ops-supplier-r2-hardening` (branched from `978dfb62781a4011dbff6af9838bc26135821ebc`)
- **Database & Schema Baseline:**
  - PostgreSQL 17, schema `casms_core`, 102 base tables
  - Flyway lineage: `B40 + V41..V44` (V44 `V44__iam_r01_passenger_role_immutability.sql`, checksum `1129286435`, 187 ACL objects)
  - Zero new migrations added in R2 (no V45)
- **HTTP Operations:** 315 (314 from P02 + 1 additive `GET /api/cruises/summary`)
- **Scope Guardrails:** Backend `be01a/` ONLY. Zero changes to `CASMS_WebAdmin`, `CASMS_WebBooking`, `CASMS_MobileApp`, `POS`, shared DB `casms_be01a_demo`, DATA-02 dump, SePay/SMTP/OTP, or AWS IAM/SSM/CodePipeline.
