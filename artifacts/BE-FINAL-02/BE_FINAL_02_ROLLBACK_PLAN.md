# CASMS BE-FINAL-02 — Rollback Plan & Boundaries

1. **Runtime Isolation**: Clean Core (`casms-clean-core-backend`, port `8081`) runs completely isolated from the legacy root runtime (`Dockerfile`, `docker-compose.yml`, port `8080`, AWS CodeDeploy target).
2. **Instant Traffic Rollback**: If a future staging/production cutover encounters an issue, route reverse-proxy upstream traffic back to the legacy backend and stop `docker compose -p casms-clean-core down`.
3. **Database Rollback Boundary**:
   - Clean Core uses a dedicated `casms_be01a_*` PostgreSQL 17 database; legacy production data is untouched.
   - Flyway `V1–V37` migrations are forward-only (`clean-disabled=true`). Never run `flyway clean` or rewrite applied migration checksums. Restore from a pre-deployment `pg_dump` snapshot if a Clean Core DB rollback is ever required.
4. **Signing Key Rollback**: Because `SnapshotSigningKeyProvider` supports retired trusted public keys, reverting to a previous active key requires keeping the newly issued key's public key in `COREIAM_OFFLINE_SNAPSHOT_TRUSTED_PUBLIC_KEYS` during the upload grace window.
