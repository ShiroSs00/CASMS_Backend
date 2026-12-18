# API Contract Delta & FE Handoff — SC01-F-R1 (`V43`)

- **Runtime HTTP Operations**: **313** (no endpoints added or removed; `POST /api/route-legs/estimate` remains removed; 100% OpenAPI & sequence diagram parity verified by `PostgresFleetTest`).
- **FE Code Modified in This Batch**: **NONE** (BE-only batch; FE consumes this handoff separately).

## 1. Contract Changes Summary (Old V42 → New V43)

| Consumer Surface | Endpoint | Field / Behavior Delta | Nullability / Type | Compatibility Impact |
|---|---|---|---|---|
| **P03 Planning Studio** | `POST /api/itinerary/legs/preview` | `legs[].allocatedSailingMinutes` | `long` → `Long` (`null` when `to.arrivalAt == null`) | **Additive-safe for selected arrivals**; FE must handle `null` (not `0`) when user has not yet chosen arrival time. |
| **P03 Planning Studio** | `POST /api/itinerary/legs/preview` | `legs[].requiredAverageSpeedKnots` & `legs[].slackMinutes` | `null` when `to.arrivalAt == null` (removed fake `+365d` sentinel) | **Bug fix**: FE must render `—` instead of a bogus tiny speed when arrival is unselected. |
| **P03 Planning Studio** | `POST /api/itinerary/legs/preview` | `overallStatus` & `legs[].status` when `arrivalAt == null` | `UNKNOWN` (was falsely `FEASIBLE`) + new issue code `ARRIVAL_TIME_NOT_SELECTED` (`UNKNOWN`) | FE should treat `UNKNOWN` with `ARRIVAL_TIME_NOT_SELECTED` as "reference ETA ready, awaiting user arrival selection". |
| **P03 Planning Studio** | `POST /api/itinerary/legs/preview` | Port eligibility & duplicate leg pins | Inactive / `WAYPOINT` port emits `STOP_NOT_ELIGIBLE` (`BLOCKER`); duplicate or non-adjacent `legs[]` pins return `400 Bad Request`. | FE should filter out `WAYPOINT`/inactive ports and send at most 1 pin per `(fromStopSeq, toStopSeq)`. |
| **P03 Planning Studio** | `POST /api/cruises/{id}/itinerary/insert-stop-preview` | Canonical physical minimum (`max(ceil(60*D/Vmax), Tconfirm) + M`) & overnight shift downstream check | May now return `KEEP_DOWNSTREAM_SCHEDULE = BLOCKED` and/or `ROUTE_EXPIRED_AFTER_SHIFT` (`BLOCKER`) on `SHIFT_DOWNSTREAM_SCHEDULE`. | **NO DTO SHAPE CHANGE** — strictly enforces parity with commit/submit. |
| **P02 Fleet / OPS** | `POST /api/ships`, `PATCH /api/ships/{id}`, `PATCH /api/ships/{id}/planning-speed` | Unified provenance validation for `cruisingSpeedKnots` | Supplying or changing `cruisingSpeedKnots` without non-blank `cruisingSpeedSource` now returns `400 Bad Request`. Omitting `cruisingSpeedKnots` on `PATCH /api/ships/{id}` preserves existing values. Speed precision finer than 2 decimals (e.g., `0.001`) returns `400`. | FE ship create/edit forms must require `cruisingSpeedSource` whenever `cruisingSpeedKnots` is entered/changed. |
| **OPS Route Legs** | `POST /api/route-legs` | Numeric bounds & concurrency | `distanceNauticalMiles` precision `> 2` decimals or `> 999999.99`, `confirmedTravelMinutes > 525600`, or buffer `> 100000` returns `400`. Concurrent creates on same scope serialize cleanly without duplicate version errors. | **NO DTO SHAPE CHANGE**. |
| **P03 Approved Read / P04** | `GET /api/cruises/{id}/itinerary`, `GET /api/public/cruises/{id}` | **NO CONTRACT CHANGE** (DTO unchanged) | Approved legs now preserve exact `mandatoryBufferMinutes`, `optionalReserveMinutes`, `minimumTravelMinutes`, `recommendedTravelMinutes`, and frozen `vesselCruisingSpeedKnots` / `cruisingSpeedSource` independently of post-approval master edits. | Fully backward-compatible; fixes post-approval `OPTIONAL -> MANDATORY` drift. |
| **Trip Operations (V42)** | `/operational-timeline`, `/timing-incidents`, `/operational-estimates*`, `/actual-events`, `/passenger/me/trips/{bookingId}` | **NO CONTRACT CHANGE** | Verified regression PASS (`PostgresSc01FPlanningAndPortOpsTest`). | Fully backward-compatible. |

## 2. Actual Integration Test Response Example (`POST /api/itinerary/legs/preview` with unselected `arrivalAt`)

```json
{
  "cruiseId": null,
  "shipId": "<uuid>",
  "modelVersionId": "<uuid>",
  "shipMaxSpeedKnots": 15.00,
  "shipMaxSpeedSource": "SYNTHETIC_CERT",
  "shipCruisingSpeedKnots": 12.00,
  "shipCruisingSpeedSource": "SYNTHETIC_SPEC",
  "overallStatus": "UNKNOWN",
  "legs": [
    {
      "seq": 1,
      "fromStopSeq": 1,
      "toStopSeq": 2,
      "plannedDepartureAt": "2027-06-10T01:00:00Z",
      "plannedArrivalAt": null,
      "confirmedTravelMinutes": 220,
      "planningBufferMinutes": 30,
      "mandatoryBufferMinutes": 0,
      "optionalReserveMinutes": 30,
      "minimumTravelMinutes": 240,
      "recommendedTravelMinutes": 330,
      "earliestArrivalAt": "2027-06-10T05:00:00Z",
      "recommendedArrivalAt": "2027-06-10T06:30:00Z",
      "allocatedSailingMinutes": null,
      "slackMinutes": null,
      "confirmedDistanceNauticalMiles": 60.00,
      "vesselMaxSpeedKnots": 15.00,
      "vesselCruisingSpeedKnots": 12.00,
      "cruisingSpeedSource": "SYNTHETIC_SPEC",
      "requiredAverageSpeedKnots": null,
      "status": "UNKNOWN",
      "issues": [
        {
          "code": "ARRIVAL_TIME_NOT_SELECTED",
          "severity": "UNKNOWN",
          "gate": "SUBMIT",
          "entityType": "CRUISE_LEG",
          "field": "plannedArrivalAt",
          "message": "Chưa chọn giờ đến dự kiến cho chặng này; hiển thị mốc đến sớm nhất và mốc gợi ý tham khảo."
        }
      ]
    }
  ]
}
```
