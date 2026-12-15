# CLEAN-01 Operational Blocker Contract

## Blocker Classification
| Assignment Source | Active Condition | Terminal / Historical (NOT a blocker) | Handoff Mechanism |
|---|---|---|---|
| `casms_core.ship_manager_assignment` | `assignment_status = 'ACTIVE'` | `assignment_status = 'CLOSED'` | `POST /api/ships/{id}/manager/reassign` (`OPERATIONS_MANAGER`) |
| `casms_core.cruise_manager` (`CRUISE_MANAGER`, `ACTIVITY_SERVICE_MANAGER`, `STAFF_MANAGER`) | `cm.active = true` AND `cruise.status IN ('DRAFT','PENDING_APPROVAL','APPROVED','IN_PROGRESS')` | `cm.active = false` OR `cruise.status IN ('COMPLETED','CANCELLED')` | `PUT /api/cruises/{id}/manager` (`OPERATIONS_MANAGER`) |

## HTTP 409 Response Schema (ADMIN-safe scope)
```json
{
  "status": 409,
  "error": "Conflict",
  "code": "OPERATIONAL_BLOCKER",
  "message": "Account holds active operational assignments; hand off before disabling",
  "blockers": [
    {
      "entityType": "CRUISE",
      "entityId": "00000000-0000-0000-0000-000000000000",
      "entityCode": "CR-2027-01",
      "assignmentType": "STAFF_MANAGER",
      "entityStatus": "APPROVED",
      "reason": "Active STAFF_MANAGER assignment on APPROVED cruise CR-2027-01; reassign cruise role first"
    }
  ]
}
```
- **Data Minimization:** Exposes only entity type/ID/code/status and assignment type — zero financial figures, zero passenger PII, zero supplier contract terms.
- **Database Parity:** `V22` trigger `app_user_lifecycle_safety_guard` enforces the exact same blocker rules on direct SQL updates, serialized with `serialize_cruise_manager_write` and `serialize_fleet_writes` via `identity_write_lock`.
