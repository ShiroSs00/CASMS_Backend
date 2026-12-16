# CLEAN-07A Intermediate Verification Report

- **Scope:** Offline Operational Foundation & Data Integrity (`V35` schema foundation, multi-day offline sessions, immutable signed snapshots, SHA-256 QR-at-occurrence validation, unified idempotency/replay protection, action-specific RBAC).
- **Status:** `PASS`
- **Key Verified Controls:**
  - 5-day voyage (> 72h) offline session & snapshot issuance succeeded with 7-day upload grace window.
  - Snapshot payload verified HMAC-SHA256 signature and zero plaintext QR/password/PII/cost leakage.
  - `POS_DEVICE` restricted strictly to `SERVICE_USAGE`; `ASM` restricted strictly to `ACTIVITY_ATTENDANCE`; `PASSENGER` blocked from all offline operational endpoints.
  - Cross-device/cross-voyage replay (`CROSS_SOURCE_REPLAY_REJECTED` / `403`) and payload mutation (`IDEMPOTENCY_PAYLOAD_CONFLICT`) verified.
