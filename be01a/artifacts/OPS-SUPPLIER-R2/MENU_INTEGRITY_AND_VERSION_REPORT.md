# Supplier Menu Integrity & Versioning Audit (BE-S02)

## Disposition: `EXISTING_FE_HANDOFF` (Zero BE Defect)

### Verified Backend Invariants (`SupplierContent.java`)
1. **Tenant Isolation & Locking:** All mutations acquire `store.lockOwn(actor)` and filter strictly by `supplier_id = tenant`. Cross-supplier reads/writes return `404 Not Found`.
2. **Optimistic Concurrency:** `editMenu`, `replaceItems`, `publishMenu`, and `retireMenu` validate `revision` against DB row; stale revisions fail with `409 Conflict`.
3. **Lifecycle Immutability:** Editing metadata or replacing items on `ACTIVE` or `RETIRED` menus is blocked by `store.state(row, "DRAFT")` -> `409 Conflict`.
4. **Atomic Item Replacement:** `PUT /api/supplier/me/menus/{id}/items` runs inside `@Transactional`:
   - Validates `items.size() <= 500`, `sortOrder >= 0`, no duplicate `productId` (`409`), and every `productId` belongs to the supplier and is `ACTIVE`.
   - Any invalid/foreign `productId` rolls back the entire transaction so existing menu items remain intact.
5. **Version Independence:** `POST /api/supplier/me/menus/{id}/versions` creates a new `DRAFT` version (`version + 1`) while leaving the published `ACTIVE` version untouched.
6. **List Summary Counts (P02-BE-03):** `GET /api/supplier/me/menus` and `GET /api/suppliers/{id}/menus` return `item_count` and `enabled_item_count` directly without N+1 detail calls.

### Regression Evidence
- `PostgresP02WebAdminHandoffTest.be03_supplierMenuItemCountAndEnabledCount_T11ToT15`
- `PostgresOpsSupplierR2HardeningTest.beS02_supplierMenuIntegrityAndVersioning`
