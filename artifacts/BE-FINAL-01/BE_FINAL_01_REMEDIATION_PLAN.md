# BE-FINAL-01 Targeted Remediation Plan (Prioritized, Non-Refactor)

## Track 1 — Mandatory Deployment Cutover Blockers (Before AWS Production Deploy ONLY; Does NOT Block Contract Freeze or Local Demo Dataset)
1. **`BEF01-P0-01`:** Add dedicated `be01a/Dockerfile`, `be01a/docker-compose.yml`, and Clean Core cutover script (preserving legacy root runtime until switchover).
2. **`BEF01-P0-02`:** Parameterize `server.address: ${SERVER_ADDRESS:127.0.0.1}` in `be01a/src/main/resources/application.yml`.
3. **`BEF01-P0-03`:** Make `IsolatedFlywayConfiguration` profile-aware (`prod` profile allows remote TLS PostgreSQL 17 + configured DDL/runtime roles while keeping fail-closed checks).
4. **`BEF01-P1-02`:** Extend `SnapshotSigningKeyProvider` to accept a retired-public-keys map (`keyId -> SPKI`) for zero-downtime Ed25519 key rotation across restarts.

## Track 2 — Optional Small Code Polish (Recommended Before Pilot / Live Operations, ~30 Lines Total, Zero Schema Change)
5. **`BEF01-P2-03`:** Remove live `supplier_menu_item` fallback in `OfflineSyncService.java:930-938` when `snapshotNode != null && menuId != null`.
6. **`BEF01-P2-04`:** Add `if (isCruiseSyncClosed(cruiseId)) throw error(CONFLICT);` in `OfflineSyncService.confirmZeroSources()`.
7. **`BEF01-P2-02`:** Inject `BookingClock` into `FleetDevices.java` for `pos_placement.placed_at/released_at` and add deterministic historical POS relocation regression test.
8. **`BEF01-P2-05` & `BEF01-P2-06`:** Externalize `coreiam.cors.allowed-origins` in `CoreSecurity.java` and configure reverse-proxy rate limiting on auth/webhook endpoints.
9. **`BEF01-P2-01`:** Only needed if upgrading an existing live V35 database (greenfield Clean Core DB has zero pre-V36 rows).
