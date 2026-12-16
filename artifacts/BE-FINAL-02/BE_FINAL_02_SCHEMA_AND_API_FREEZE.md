# CASMS BE-FINAL-02 — Schema & API Contract Freeze

## 1. Database Schema Freeze
- **Canonical Schema**: `casms_core` on PostgreSQL 17
- **Migration Lineage**: `V1–V37` (`V1–V36` checksums untouched; `V37__be_final_02_release_integrity.sql` checksum `1915952179`)
- **Base Table Count**: `96` (unchanged from BE-FINAL-01)
- **V37 Additive Change**: Widened `casms_core.cruise_sync_state.source_inventory_status` CHECK constraint to include `'LEGACY_V35_SESSION_ONLY'` and honestly reclassified pre-V36 session-only rows without `inventory_frozen_at` or `PREPARATION_FROZEN` sources, preserving `CLOSED` sync status and all finalized/paid settlements.

## 2. Runtime API Freeze
- **Total Runtime HTTP Operations**: `292` (verified by `PostgresFleetTest.openApiAndSequenceDiagramsMatchEveryRuntimeOperation`)
- **OpenAPI & Sequence Diagram Parity**: `100% PASS`
- **Additive Backward-Compatible DTO Extension**: `GET /api/offline/snapshots/public-key` (`SnapshotPublicKeyView`) retains all existing fields and adds `trustedKeys` for Ed25519 key rotation verification.
