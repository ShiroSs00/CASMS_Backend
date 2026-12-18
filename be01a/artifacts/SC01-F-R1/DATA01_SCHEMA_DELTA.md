# DATA-01 Schema Delta & Compatibility Handoff (`R1-07`)

- **Compatibility Verdict**: **`READY_FOR_DATA01_REVALIDATION`** *(NOT IMPORTED — no production or DATA-01 SQL files modified)*
- **Target Schema**: `casms_core`, Flyway **`V43`** (`B40 + V41 + V42 + V43` AND full versioned `V1..V43`)
- **Base Tables**: **102** (unchanged from V42)
- **Runtime HTTP Operations**: **313** (unchanged from V42)
- **Migration Checksums**:
  - `B40__casms_core_baseline.sql`: `-79344254`
  - `V41__pre_data_sc01_hardening.sql`: `220170717`
  - `V42__sc01f_planning_eta_and_port_operations.sql`: `1569692058`
  - `V43__sc01f_r1_approved_snapshot_and_integrity.sql`: `1025518274`

## 1. Exact DDL Delta (`V42 -> V43`) for DATA-01 Seed & Manifest Builders

Four additive **nullable** columns were added to `casms_core.cruise_leg` (existing V42 `INSERT INTO casms_core.cruise_leg(...)` statements remain syntactically valid, and new/updated F2 seeds SHOULD populate them for approved cruises):

| Column | SQL Type | Nullable | Check | Recommended F2 Seed Rule (for APPROVED cruises) |
|---|---|---|---|---|
| `buffer_classification_snapshot` | `varchar(24)` | YES | `IN ('MANDATORY','OPTIONAL')` | Copy from `route_leg_version.buffer_classification` at approval. |
| `optional_reserve_minutes_snapshot` | `integer` | YES | `>= 0` | Copy from `route_leg_version.optional_reserve_minutes` at approval. |
| `ship_cruising_speed_knots_snapshot` | `numeric(6,2)` | YES | `> 0` | Copy from `ship.cruising_speed_knots` ONLY when `ship.cruising_speed_source` is non-blank; else `NULL`. |
| `ship_cruising_speed_source_snapshot` | `varchar(200)` | YES | — | Copy from `ship.cruising_speed_source` when `ship_cruising_speed_knots_snapshot IS NOT NULL`; else `NULL`. |

### Additional V43 Trigger Guard to Respect in F1/F2 Seeds
- `casms_core.guard_route_leg_version_integrity()` now also enforces immutability of `buffer_classification` and `optional_reserve_minutes` on `CONFIRMED` `route_leg_version` rows. F1 seed scripts must insert final `buffer_classification` and `optional_reserve_minutes` at `INSERT` time (not `UPDATE` after `CONFIRMED`).

## 2. Canonical Formula Alignment for `flow1/ROUTE_DISTANCE_ESTIMATES.csv` & `flow2/F2_LEG_ETA_VALIDATION.csv`

To resolve the manifest discrepancy noted in Section 7.1 (where 720/720 manifest `minimumMinutes` omitted `max(..., Tconfirm)` while `0/720` planned arrivals violated the canonical minimum):

```text
physicalMinutes    = ceil(60 * D / Vmax)                         [Decimal exact]
minimumMinutes     = max(physicalMinutes, Tconfirm) + M          [M = planning_buffer_minutes if MANDATORY else 0]
normalMinutes      = ceil(60 * D / Vref)                         [Only if Vref > 0 AND cruising_speed_source is non-blank]
recommendedMinutes = max(minimumMinutes, normalMinutes + M + O)  [O = (planning_buffer_minutes if OPTIONAL else 0) + optional_reserve_minutes]
```

## 3. Provenance Policy for Synthetic Demo Data (F1–F3)
- Do **NOT** relax production validators to import demo data.
- Keep synthetic demo labels explicitly marked (e.g., `DEMO_ESTIMATE` / `SYNTHETIC_DEMO_SPEC`) rather than fabricating real maritime certificates.
- Because `V43` requires non-blank `cruising_speed_source` whenever `cruising_speed_knots` is set via API (and engine requires non-blank `cruising_speed_source` to emit `recommendedArrivalAt`), F1 ships that want `recommendedArrivalAt` in demo must carry explicit synthetic provenance (e.g., `DEMO_ESTIMATE_SERVICE_SPEED`); ships without source will cleanly show `earliestArrivalAt` + `SHIP_CRUISING_SPEED_UNCONFIGURED` warning.
- **F4 Boundary**: Confirmed unchanged — no cohort transition to `COMPLETED`, no reconciliation closure (40 OPEN preserved), zero mutation to approved activity windows or bookings.
