# BE01A specification

Source is BE00R Agent Prompt and the master contract. Acceptance applies to the isolated backend only.

- One explicit human role from the six-role allowlist and no person-level POS role. Register only an explicit PASSENGER. Admin invites and resets, ASM creates and reads suppliers, supplier A reads its own record. Disallowed role is 403 and cross-owner is 404.
- Supplier accounts and their bindings are atomic. An active supplier account always points to one active supplier. Validate database state when authorizing JWT, including revocation after role, status, password or ownership change.
- Flyway migrates one location against a named loopback PostgreSQL 17 database. Public holds history; casms_core holds business data. Runtime and DDL roles are separate. Hibernate validates. Verify fresh migrate, second validate and positive and negative HTTP/SQL behavior.
- Isolated scope excludes legacy migrations, production integration, business catalog, dashboards, devices, account transfer and cutover. Authorization contracts for supplier aggregate and writes are independently tested.
