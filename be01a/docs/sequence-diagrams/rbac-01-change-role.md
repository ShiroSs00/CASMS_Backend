# PUT /api/admin/users/{id}/role

```mermaid
sequenceDiagram
  ADMIN->>RbacAdminApi: PUT /api/admin/users/{id}/role
  RbacAdminApi->>AccountService: changeRole(actor, id, role, supplierId)
  AccountService->>PostgreSQL: UPDATE app_user SET role=?, auth_version=auth_version+1
  AccountService-->>ADMIN: 200 Identity
```
