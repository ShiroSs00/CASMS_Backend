# P03.1 — Template Version Ownership & Materialization Contract (`R04` / `FE-F03`)

## 1. Strict Ownership & Lifecycle Rules
- **Database (`V28`):** Composite FK `cruise(template_version_id, template_id) REFERENCES cruise_template_version(id, template_id)`.
- **Preview (`POST /api/cruise-templates/{id}/materialize-preview`):**
  - Template MUST exist and be `ACTIVE`.
  - If `templateVersionId` is supplied, it MUST belong to `templateId` (`422` if mismatched) and be `ACTIVE` (`409` if `RETIRED`).
  - Checks `SHIP_MAINTENANCE_CONFLICT` and committed ship overlap (`RESOURCE_TIME_CONFLICT`).
- **Create (`POST /api/cruises`):**
  - Both `templateId` and `templateVersionId` are **MANDATORY** (`400` if omitted; never auto-picks latest).
  - Creating V2 after previewing V1 does NOT affect a create request pinning V1 (as long as V1 remains `ACTIVE`).
  - `returnAt` consistency: `computedReturnAt` cannot exceed `returnAt` (`422`), and for multi-stop templates (`stops.size() >= 2`), `returnAt` MUST equal `computedReturnAt` (`422` on mismatch).
  - Structural blockers from `computeMaterialization()` abort and roll back the entire transaction atomically (0 cruise, cabin, or stop rows persisted).
  - Overlapping `SHIP` maintenance block or 100% cabin maintenance block rejects creation with `409 Conflict`.
  - Historical cruises without templates are preserved untouched (no synthetic template backfill).
