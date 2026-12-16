# CLEAN04-00 — P03.1 Residual Closure (`D01`, `D02`, `D03`, `D06`)

## D01 — Unified Stale-Write Precondition & Revision Response Headers
- `CruiseRevisionResponseAdvice.java` emits `X-Cruise-Revision` and `ETag: "<rev>"` headers after every successful `POST`/`PUT`/`PATCH`/`DELETE` on `/api/cruises/{cruiseId}/...`.
- `CruisePlanningService.lockEditableCruise()` enforces `If-Match` inside `SELECT ... FOR UPDATE` (`400` malformed, `409` stale) while preserving `V28` transaction-coalesced `bump_cruise_aggregate_revision()` triggers.

## D02 — Documentation Correction (`PUT /api/cruises/{id}/itinerary`)
- Corrected all references from erroneous `POST /api/cruises/{id}/itinerary/commit` to the canonical runtime route `PUT /api/cruises/{id}/itinerary` across `P03_1_REVISION_CONTRACT.md`, `P03_1_API_CHANGELOG.md`, and `P03_1_FE_HANDOFF.md`.

## D03 — Original Acceptance Traceability
- Verified all `AC01–AC30` original criteria against runtime tests (`P03_ORIGINAL_ACCEPTANCE_TRACEABILITY.csv` + `CLEAN04_ACCEPTANCE_MATRIX.csv`), adding targeted tests for true concurrency, placement lifecycle, and trip-specific shore confirmation.

## D06 — True Concurrent Mutation Verification
- `PostgresClean04ActivityServiceTest.d01AndD06ConcurrentPlanningMutationsAndPreconditionHeaders()` uses `CompletableFuture` + `CountDownLatch`:
  - Two simultaneous HTTP writers with identical `If-Match` revision -> `containsExactlyInAnyOrder(201, 409)`.
  - Concurrent ASM edit vs CM `POST /submit` from same revision -> serialized cleanly under row lock with zero silent overwrites.
