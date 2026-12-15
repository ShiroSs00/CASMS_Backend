# RBAC-R2 Frontend Handoff

- **Runtime API Count:** `206` (`be01a/docs/BE03_OPENAPI.json`).
- **Role UI Menu Redistribution:**
  - **Admin Console:** Add Ship Model & Bundle Import screens (`POST /api/ship-models*`, `POST /api/ship-models/{id}/versions*`).
  - **Ship Manager Console:** Enable "Create Ship" using `GET /api/ship-models` (model catalog now accessible before owning any ship); omit `managerUserId` field on `POST /api/ships` (server auto-assigns self).
  - **Cruise Manager Console:** Enable ASM assignment picker on own cruises using `GET /api/assignments/candidates?role=ACTIVITY_SERVICE_MANAGER` and `PUT /api/cruises/{id}/manager`.
  - **Finance Console:** Move Supplier Contract Approve/Terminate and Commercial Rate Approve/Reject/Retire actions here.
  - **ASM Console:** Move Crew Package Approve/Retire actions here; remove Commercial Rate approval buttons.
  - **OPS Console:** Remove Ship Model import, Ship create, ASM assignment, Contract/Rate/Crew approval buttons; retain Cruise Approve/Reject, Sale Control, Staff Manager assignment, Ship/Cruise Manager handoff (via `GET /api/assignments/candidates`), and Ship Decommission.
