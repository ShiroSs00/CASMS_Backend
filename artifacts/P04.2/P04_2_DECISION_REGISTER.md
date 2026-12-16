# CASMS P04.2 — Decision Register

| ID | Topic | Decision | Status |
|---|---|---|---|
| **P04.2-D01** | 3D GLB Passenger Exposure | Fail-closed via `ship_model_version_asset.passenger_safe boolean NOT NULL DEFAULT false`; return `409 CONFLICT` unless explicitly cleared for passengers. | LOCKED & IMPLEMENTED |
| **P04.2-D02** | Service Menu Provenance | Label menus in personal trip detail as `CURRENT_INFORMATIONAL` and strip all internal cost fields. | LOCKED & IMPLEMENTED |
| **P04.2-D03** | Adult Without Phone | Classify blank/invalid phone with age >= 18 at departure as `UNLINKED_ADULT` (`VERIFICATION_REQUIRED`), never `MANAGED_COMPANION`. | LOCKED & IMPLEMENTED |
| **P04.2-D04** | Production Email/SMS Credentials | Keep `FAIL_CLOSED` default; forbid `TEST_MEMORY` in `prod`/`production`; externalize SMTP config via env vars; do not store secrets or call live external services in CI. | LOCKED & IMPLEMENTED (`P04_2_PROVIDER_CONFIGURATION_REQUIRED`) |
| **CF-12** | Mobile Offline Scope | Deferred to CLEAN-07; P04.2 provides read-only cache metadata & ETags. | DEFERRED_CLEAN07 |
| **C06-F12** | Finance Reconciliation Policy | Preserved untouched pending Product Owner confirmation. | DECISION_REQUIRED |
