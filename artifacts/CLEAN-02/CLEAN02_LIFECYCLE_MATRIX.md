# CLEAN-02 Supplier & Catalog Lifecycle Matrix

| Resource | States | Allowed Transitions | Guard / Blocker |
|---|---|---|---|
| `supplier` | `DRAFT`, `ACTIVE`, `INACTIVE` | `DRAFT->ACTIVE`, `ACTIVE->INACTIVE`, `INACTIVE->ACTIVE` | Activate requires >=1 capability; Deactivate requires no active offerings/unexpired active contracts/approved teams (`V3`), atomically disables `ACTIVE`+`PENDING` users & revokes invite/reset tokens + offline sessions; Hard-delete forbidden (`V3`). |
| `supplier_contract` | `DRAFT`, `ACTIVE`, `EXPIRED`, `TERMINATED` | `DRAFT(submit)->DRAFT->ACTIVE(approve)->TERMINATED` | Duration > 3 months; ASM creates/submits, OPS approves/terminates; Terminate blocked (`409 OPERATIONAL_BLOCKER` + `V23`) if referenced by `APPROVED`/`IN_PROGRESS` cruise. |
| `offering` | `DRAFT`, `ACTIVE`, `RETIRED` | `DRAFT->ACTIVE`, `DRAFT/ACTIVE->RETIRED` | Retire requires no active menu (`V3`) and no `APPROVED`/`IN_PROGRESS` cruise commitment (`409 OPERATIONAL_BLOCKER` + `V23`). |
| `contract_offering` (rate) | `PROPOSED`, `APPROVED`, `REJECTED`, `RETIRED` | `PROPOSED->APPROVED/REJECTED`, `APPROVED->RETIRED` | Supplier proposes, ASM approves/rejects/retires; non-overlapping date ranges (`V3`); Retire blocked (`409 OPERATIONAL_BLOCKER` + `V23`) if referenced by `APPROVED`/`IN_PROGRESS` cruise. |
| `supplier_team` | `PROPOSED`, `APPROVED`, `RETIRED` | `PROPOSED->APPROVED`, `APPROVED->RETIRED` | ASM/Supplier proposes, OPS approves/retires; Manual retire blocked (`409 OPERATIONAL_BLOCKER` + `V23`) if referenced by `APPROVED`/`IN_PROGRESS` cruise; Successor version approval (`previous_team_id`) retires predecessor in catalog without mutating existing cruise snapshots. |
